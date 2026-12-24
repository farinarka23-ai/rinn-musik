package com.auvalys.music.feature.live

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.R
import com.auvalys.music.ui.components.Toasts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Obrolan umum and the room chats (DENGAR-BERSAMA.md section 5): one state per channel (history, new messages,
 * deletions, the online count of the public chat), sending with the slow mode, reports, blocks and the admins'
 * actions. A channel is subscribed while a screen shows it; after a reconnect it is subscribed again.
 */
internal object LiveChat {
    data class Channel(
        val msgs: List<LiveMsg> = emptyList(),
        val loaded: Boolean = false,
        val online: Int? = null,
        /** When the send button is ready again (wall clock ms). */
        val readyAt: Long = 0L,
    )

    private val channels = ConcurrentHashMap<String, MutableStateFlow<Channel>>()
    private val subs = ConcurrentHashMap<String, Int>()
    private val lastSent = ConcurrentHashMap<String, Long>()

    fun state(ch: String): StateFlow<Channel> = channels.getOrPut(ch) { MutableStateFlow(Channel()) }

    private fun flow(ch: String) = channels.getOrPut(ch) { MutableStateFlow(Channel()) }

    fun start(graph: AppGraph) {
        graph.scope.launch {
            // after every welcome the shown channels are subscribed again (their history comes anew)
            LiveConnection.generation.drop(1).collect { for ((ch, n) in subs) if (n > 0) LiveConnection.send(LiveOut.chatSub(ch)) }
        }
    }

    private fun holder(ch: String) = "chat:$ch"

    /** A screen shows [ch]: the connection stays open and the channel is subscribed. */
    fun subscribe(graph: AppGraph, ch: String) {
        val n = (subs[ch] ?: 0) + 1
        subs[ch] = n
        LiveConnection.hold(graph, holder(ch))
        if (n == 1) LiveConnection.send(LiveOut.chatSub(ch))
    }

    fun unsubscribe(ch: String) {
        val n = (subs[ch] ?: 1) - 1
        if (n <= 0) {
            subs.remove(ch)
            LiveConnection.send(LiveOut.chatUnsub(ch))
            // a room chat is not kept; the public chat keeps its last messages for the next visit
            if (!LiveChannels.isGlobal(ch)) channels.remove(ch)
            LiveConnection.release(holder(ch))
        } else {
            subs[ch] = n
        }
    }

    /** Sends [text] (already [ChatText.clean]ed) to [ch], as a reply to [reply]. */
    suspend fun send(ch: String, text: String, reply: String?): LiveResult {
        val now = System.currentTimeMillis()
        val f = flow(ch)
        if (f.value.readyAt > now) return LiveResult.Failed("slow_mode")
        lastSent[ch] = now
        f.value = f.value.copy(readyAt = SlowMode.readyAt(ch, now, 0L))
        val res = LiveConnection.request({ n -> LiveOut.chatSend(ch, text, reply, n) }, timeoutMs = 8_000)
        return when {
            res is LiveFrame.Error -> {
                val retry = res.retryMs?.let { System.currentTimeMillis() + it } ?: 0L
                if (retry > 0) f.value = f.value.copy(readyAt = SlowMode.readyAt(ch, lastSent[ch] ?: 0L, retry))
                LiveResult.Failed(res.code, res.retryMs)
            }
            res == null && LiveConnection.status.value != LiveConnection.Status.ONLINE -> LiveResult.Failed(LiveConnection.OFFLINE)
            else -> LiveResult.Done
        }
    }

    /**
     * Edits the user's own message [id] in [ch] to [text] (already [ChatText.clean]ed; server 0.7.0, b56 contract 3.2).
     * Server 0.7.0 sends the author its `chat.edited` before the `ok` (and none for the same words), so the answer here
     * changes nothing when the broadcast was already applied ([ChatEdit.apply] with `local`); it only fills in for a
     * broadcast that did not come. No slow mode for edits (only the server's 20 a minute, `slow_mode` with a wait). A
     * request without an answer while online counts as failed, so the edited text stays in the field for another try.
     */
    suspend fun edit(ch: String, id: String, text: String): LiveResult {
        val res = LiveConnection.request({ n -> LiveOut.chatEdit(ch, id, text, n) }, timeoutMs = 8_000)
        return when {
            res is LiveFrame.Error -> LiveResult.Failed(res.code, res.retryMs)
            res == null && LiveConnection.status.value != LiveConnection.Status.ONLINE -> LiveResult.Failed(LiveConnection.OFFLINE)
            res == null -> LiveResult.Failed("server")
            else -> {
                val s = channels[ch]
                if (s != null) s.value = s.value.copy(msgs = ChatEdit.apply(s.value.msgs, id, text, LiveConnection.serverNow(), local = true))
                LiveResult.Done
            }
        }
    }

    suspend fun report(id: String, reason: String): LiveResult = answer { n -> LiveOut.chatReport(id, reason, n) }

    // ---------------------------------------------------------------- room invites (DENGAR-BERSAMA-2.md 2.3)

    private val _endedInvites = MutableStateFlow<Set<String>>(emptySet())

    /** Room codes of invite cards whose room is gone ("Ruang sudah berakhir"), for this run of the app. */
    val endedInvites: StateFlow<Set<String>> = _endedInvites

    fun inviteEnded(code: String) {
        _endedInvites.value = _endedInvites.value + code
    }

    @Volatile private var inviteReadyAt = 0L

    /**
     * Invites the public chat to the room this phone is in: `chat.send` with `invite:true`; the server adds the room
     * (code, name, host, listeners, song) and everyone sees the card. A server before 0.5.0 answers `bad_request`.
     */
    suspend fun sendInvite(): LiveResult {
        if (LiveRoom.room.value == null) return LiveResult.Failed(ChatInvites.NOT_IN_ROOM)
        val now = System.currentTimeMillis()
        if (inviteReadyAt > now) return LiveResult.Failed("slow_mode", inviteReadyAt - now)
        val res = LiveConnection.request({ n -> ChatInvites.frame(n) }, timeoutMs = 8_000)
        return when {
            res is LiveFrame.Error -> {
                if (res.code == "slow_mode" && res.retryMs != null) inviteReadyAt = System.currentTimeMillis() + res.retryMs
                LiveResult.Failed(res.code, res.retryMs)
            }
            res == null && LiveConnection.status.value != LiveConnection.Status.ONLINE -> LiveResult.Failed(LiveConnection.OFFLINE)
            else -> {
                inviteReadyAt = now + ChatInvites.EVERY_MS
                // the invite is a message of the public chat: its slow mode starts again
                val f = flow(LiveChannels.GLOBAL)
                lastSent[LiveChannels.GLOBAL] = now
                f.value = f.value.copy(readyAt = maxOf(f.value.readyAt, SlowMode.readyAt(LiveChannels.GLOBAL, now, 0L)))
                LiveResult.Done
            }
        }
    }

    /**
     * For the room screen's "Undang" menu, row "Kirim ke Obrolan umum" ([R.string.live_chat_invite_to_global]): sends
     * the invite card to the public chat and says how it went in a short message.
     */
    fun sendRoomInvite(graph: AppGraph) {
        graph.scope.launch {
            val r = sendInvite()
            val text = if (r is LiveResult.Failed) ChatInvites.error(r.code, r.retryMs) else R.string.live_chat_invite_sent
            Toasts.show(graph.app.getString(text))
        }
    }

    /** Blocks [user]: their messages are hidden here at once and the server stops sending them. */
    suspend fun block(context: Context, user: LiveChatUser) {
        LiveStore.block(context, user.id, user.username)
        LiveConnection.send(LiveOut.userBlock(user.id, LiveConnection.nonce()))
    }

    // ---------------------------------------------------------------- admins

    suspend fun modDelete(id: String): LiveResult = answer { n -> LiveOut.modDelete(id, n) }

    suspend fun modMute(user: String, minutes: Int): LiveResult = answer { n -> LiveOut.modMute(user, minutes, n) }

    suspend fun modBan(user: String, minutes: Int, reason: String): LiveResult = answer { n -> LiveOut.modBan(user, minutes, reason, n) }

    suspend fun modClear(id: String): LiveResult = answer { n -> LiveOut.modClear(id, n) }

    suspend fun modAvatar(user: String): LiveResult = answer { n -> LiveOut.modAvatar(user, n) }

    /** The reported messages (admins), or null when they could not be read. */
    suspend fun reports(): List<LiveReport>? {
        val res = LiveConnection.request({ n -> LiveOut.modReports(n) }, match = { f -> f is LiveFrame.Reports })
        return (res as? LiveFrame.Reports)?.items
    }

    private suspend fun answer(build: (String) -> String): LiveResult {
        val res = LiveConnection.request(build, timeoutMs = 6_000)
        return when {
            res is LiveFrame.Error -> LiveResult.Failed(res.code, res.retryMs)
            res == null && LiveConnection.status.value != LiveConnection.Status.ONLINE -> LiveResult.Failed(LiveConnection.OFFLINE)
            else -> LiveResult.Done
        }
    }

    // ---------------------------------------------------------------- frames (connection thread)

    fun onFrame(f: LiveFrame) {
        when (f) {
            is LiveFrame.ChatHistory -> {
                val s = flow(f.channel)
                s.value = s.value.copy(msgs = f.msgs.sortedBy { it.at }.takeLast(300), loaded = true)
            }
            is LiveFrame.ChatMsg -> {
                val s = flow(f.channel)
                s.value = s.value.copy(msgs = ChatLayout.append(s.value.msgs, f.msg))
            }
            is LiveFrame.ChatDeleted -> {
                val s = channels[f.channel] ?: return
                s.value = s.value.copy(msgs = s.value.msgs.filter { it.id != f.id })
            }
            is LiveFrame.ChatEdited -> {
                val s = channels[f.channel] ?: return
                val at = if (f.edited > 0) f.edited else LiveConnection.serverNow()
                s.value = s.value.copy(msgs = ChatEdit.apply(s.value.msgs, f.id, f.text, at))
            }
            is LiveFrame.Presence -> {
                val s = flow(LiveChannels.GLOBAL)
                s.value = s.value.copy(online = f.online)
            }
            else -> {}
        }
    }

    /** The message was removed by an admin here (the server sends `chat.deleted` too). */
    fun dropLocally(ch: String, id: String) {
        val s = channels[ch] ?: return
        s.value = s.value.copy(msgs = s.value.msgs.filter { it.id != id })
    }
}

