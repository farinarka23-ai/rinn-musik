package com.auvalys.music.feature.sync

import android.os.Build
import android.util.Log
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException

enum class SyncStep {
    CONNECTING,
    CONTACTING,
    READING,
    SENDING,
    WAITING,
    BACKUP,
    MERGING,
    FINISHING,
    ;

    /** Once the safety backup starts, the work runs to the end in one piece. */
    val cancellable: Boolean get() = ordinal < BACKUP.ordinal
}

enum class SyncFailure { CONNECT, CLOSED, TIMEOUT, VERSION, PC_ERROR, UNEXPECTED, PHONE, BACKUP, LOST }

sealed interface SyncState {
    data object Idle : SyncState

    data class Running(val step: SyncStep, val pcName: String) : SyncState

    data class Finished(val pcName: String, val summary: MergeSummary, val backup: File) : SyncState

    /** The PC user did not choose Merge; nothing changed on the phone. */
    data class Declined(val pcName: String) : SyncState

    data class Failed(val reason: SyncFailure, val pcName: String, val pcMessage: String? = null) : SyncState
}

private class SyncFailedException(val reason: SyncFailure, val pcMessage: String? = null) : Exception(reason.name)

/**
 * One sync with the PC: connect, hello, send the phone's snapshot, wait for the PC's, back up, merge, done. Lives as long
 * as the screen that started it ([scope]); [cancel] closes the socket at once.
 */
class SyncSession(private val graph: AppGraph, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state

    @Volatile private var socket: Socket? = null
    private var job: Job? = null

    fun start(code: SyncCode) {
        if (job?.isActive == true) return
        _state.value = SyncState.Running(SyncStep.CONNECTING, code.pcName)
        job = scope.launch { run(code) }
    }

    /** Stops a sync that has not reached the merge yet. */
    fun cancel() {
        val s = _state.value
        if (s is SyncState.Running && !s.step.cancellable) return
        job?.cancel()
        closeSocket()
        _state.value = SyncState.Idle
    }

    fun reset() {
        if (job?.isActive == true) return
        _state.value = SyncState.Idle
    }

    /** The screen is going away: end the session (a merge already running still finishes as one step). */
    fun close() {
        job?.cancel()
        val s = _state.value
        if (!(s is SyncState.Running && !s.step.cancellable)) closeSocket()
    }

    private fun closeSocket() {
        val s = socket ?: return
        socket = null
        // closing can touch the network stack; keep it off the main thread
        graph.scope.launch(Dispatchers.IO) { runCatching { s.close() } }
    }

    private suspend fun run(code: SyncCode) {
        var pcName = code.pcName
        fun step(s: SyncStep) {
            _state.value = SyncState.Running(s, pcName)
        }
        try {
            step(SyncStep.CONNECTING)
            val sock =
                try {
                    SyncConnector.connect(graph.app, code)
                } catch (e: ConnectFailedException) {
                    throw SyncFailedException(SyncFailure.CONNECT)
                }
            socket = sock
            sock.soTimeout = READ_TIMEOUT_MS
            val wire = SyncWire(sock.getInputStream().buffered(64 * 1024), sock.getOutputStream().buffered(64 * 1024), code.key)

            step(SyncStep.CONTACTING)
            io { wire.send(SyncProtocol.hello(deviceName(), BuildConfig.VERSION_NAME)) }
            when (val reply = io { SyncProtocol.parse(wire.receive(SyncWire.HELLO_MAX_FRAME, SyncWire.HELLO_MAX_MESSAGE)) }) {
                is PcMessage.HelloOk -> {
                    if (reply.version != null && reply.version != SyncProtocol.VERSION) throw SyncFailedException(SyncFailure.VERSION)
                    reply.name?.takeIf { it.isNotBlank() }?.let { pcName = it.take(80) }
                }
                is PcMessage.Error -> throw pcError(reply)
                else -> throw SyncFailedException(SyncFailure.UNEXPECTED)
            }

            step(SyncStep.READING)
            val mine =
                try {
                    PhoneDataReader(graph).read()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "reading phone data failed: ${e.javaClass.simpleName}")
                    runCatching { io { wire.send(SyncProtocol.error("phone could not read its data")) } }
                    throw SyncFailedException(SyncFailure.PHONE)
                }

            step(SyncStep.SENDING)
            io { wire.send(SyncProtocol.snapshot(mine)) }

            step(SyncStep.WAITING)
            sock.soTimeout = CONFIRM_TIMEOUT_MS
            val answer = io { SyncProtocol.parse(wire.receive()) }
            sock.soTimeout = READ_TIMEOUT_MS
            val theirs =
                when (answer) {
                    is PcMessage.Snapshot -> answer.snapshot
                    is PcMessage.Declined -> {
                        _state.value = SyncState.Declined(pcName)
                        return
                    }
                    is PcMessage.Error -> throw pcError(answer)
                    else -> throw SyncFailedException(SyncFailure.UNEXPECTED)
                }
            Log.i(TAG, "PC data: ${theirs.songs.size} songs, ${theirs.liked.size} liked, ${theirs.playlists.size} playlists, ${theirs.saved.size} saved, ${theirs.plays.size} plays, ${theirs.searches.size} searches")

            // from here the work is one piece: leaving the screen does not cut it in half
            withContext(NonCancellable) {
                step(SyncStep.BACKUP)
                val backup =
                    try {
                        SafetyBackups.create(graph)
                    } catch (e: Exception) {
                        Log.w(TAG, "safety backup failed: ${e.javaClass.simpleName}")
                        runCatching { io { wire.send(SyncProtocol.error("phone could not create its safety backup")) } }
                        throw SyncFailedException(SyncFailure.BACKUP)
                    }
                step(SyncStep.MERGING)
                val summary =
                    try {
                        SyncMerger(graph).merge(theirs)
                    } catch (e: Exception) {
                        Log.w(TAG, "merge failed: ${e.javaClass.simpleName}")
                        runCatching { io { wire.send(SyncProtocol.error("phone could not merge")) } }
                        throw SyncFailedException(SyncFailure.PHONE)
                    }
                step(SyncStep.FINISHING)
                // the phone's side is done even if the PC is gone by now
                runCatching { io { wire.send(SyncProtocol.done(summary)) } }
                _state.value = SyncState.Finished(pcName, summary, backup)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SyncFailedException) {
            _state.value = SyncState.Failed(e.reason, pcName, e.pcMessage)
        } catch (e: PcClosedException) {
            _state.value = SyncState.Failed(SyncFailure.CLOSED, pcName)
        } catch (e: SocketTimeoutException) {
            _state.value = SyncState.Failed(SyncFailure.TIMEOUT, pcName)
        } catch (e: SyncProtocolException) {
            _state.value = SyncState.Failed(SyncFailure.UNEXPECTED, pcName)
        } catch (e: IOException) {
            _state.value = SyncState.Failed(SyncFailure.LOST, pcName)
        } catch (e: Exception) {
            Log.w(TAG, "sync failed: ${e.javaClass.simpleName}")
            _state.value = SyncState.Failed(SyncFailure.PHONE, pcName)
        } finally {
            closeSocket()
        }
    }

    private fun pcError(e: PcMessage.Error): SyncFailedException =
        if (e.isVersion) SyncFailedException(SyncFailure.VERSION) else SyncFailedException(SyncFailure.PC_ERROR, e.message?.take(200))

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        private const val READ_TIMEOUT_MS = 60_000
        private const val CONFIRM_TIMEOUT_MS = 5 * 60_000

        fun deviceName(): String {
            val maker = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar { it.uppercase() }
            val model = Build.MODEL.orEmpty().trim()
            val name = if (maker.isEmpty() || model.startsWith(maker, ignoreCase = true)) model else "$maker $model"
            return name.ifBlank { "Android" }.take(60)
        }
    }
}
