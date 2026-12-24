package com.auvalys.music.feature.downloads

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import com.auvalys.music.AppGraph
import com.auvalys.music.core.db.CachedSongEntity
import com.auvalys.music.core.feature.PlayerPlugin
import com.auvalys.music.feature.library.LocalIds
import com.auvalys.music.playback.SongUris
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Lets the player read phone songs and finished downloads from the phone (before the cache and the network), marks
 * songs that finished fully cached, keeps the now-playing cover for offline use and starts the background cover pass.
 */
@OptIn(UnstableApi::class)
internal object DownloadsPlugin : PlayerPlugin {
    private const val TAG = "AuvalysDownloads"

    @Volatile private var graphRef: AppGraph? = null
    private var listener: Player.Listener? = null
    private var player: ExoPlayer? = null

    /** content:// addresses of phone songs, so a replay does not ask the database again. */
    private val localUris = ConcurrentHashMap<String, String>()

    override fun wrapDataSource(context: Context, graph: AppGraph, upstream: DataSource.Factory): DataSource.Factory {
        graphRef = graph
        val app = context.applicationContext
        val device = DefaultDataSource.Factory(app)
        return DataSource.Factory { LibraryDataSource(app, graph, device, upstream) }
    }

    override fun onPlayerCreated(context: Context, graph: AppGraph, player: ExoPlayer) {
        graphRef = graph
        this.player = player
        val app = context.applicationContext
        val l =
            object : Player.Listener {
                private var lastId: String? = player.currentMediaItem?.mediaId

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val previous = lastId
                    lastId = mediaItem?.mediaId
                    if (previous != null && (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)) {
                        markIfCached(app, graph, previous)
                    }
                    keepCover(app, graph, mediaItem)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) player.currentMediaItem?.mediaId?.let { markIfCached(app, graph, it) }
                }
            }
        listener = l
        player.addListener(l)
        keepCover(app, graph, player.currentMediaItem)
        graph.scope.launch(Dispatchers.IO) {
            delay(30_000)
            OfflineCovers.backgroundPass(app, graph)
        }
    }

    override fun onPlayerReleased() {
        listener?.let { l -> runCatching { player?.removeListener(l) } }
        listener = null
        player = null
    }

    private fun markIfCached(context: Context, graph: AppGraph, songId: String) {
        if (LocalIds.isLocal(songId) || DownloadEngine.isDownloaded(songId)) return
        graph.scope.launch(Dispatchers.IO) {
            runCatching {
                if (!SongCache.active) return@runCatching
                val length = SongCache.fullyCached(songId) ?: return@runCatching
                graph.db.downloads().markCached(CachedSongEntity(songId, System.currentTimeMillis(), length))
            }.onFailure { Log.w(TAG, "marking $songId cached failed", it) }
        }
    }

    private fun keepCover(context: Context, graph: AppGraph, item: MediaItem?) {
        val url = item?.mediaMetadata?.artworkUri?.toString() ?: return
        if (!url.startsWith("http")) return
        graph.scope.launch(Dispatchers.IO) { OfflineCovers.save(context, graph, url) }
    }

    /** Where a phone song's bytes are (its content:// address). */
    fun localUriOf(graph: AppGraph, songId: String): String {
        localUris[songId]?.let { return it }
        val stored = runCatching { runBlocking { graph.db.songs().get(songId)?.localUri } }.getOrNull()
        val uri =
            stored?.takeIf { it.startsWith("content://") || it.startsWith("file://") || it.startsWith("/") }
                ?: "content://media/external/audio/media/${songId.removePrefix(LocalIds.PREFIX)}"
        localUris[songId] = uri
        return uri
    }

    fun forgetLocal(songId: String) {
        localUris.remove(songId)
    }
}

/**
 * One read of a song. "auvalys://song/local:<id>" (or the older "zaneva://" and "auralys://" forms) reads the phone file, a finished download reads its file, and
 * everything else goes to the cache / network chain unchanged.
 */
@OptIn(UnstableApi::class)
private class LibraryDataSource(
    private val context: Context,
    private val graph: AppGraph,
    private val device: DataSource.Factory,
    private val upstream: DataSource.Factory,
) : DataSource {
    private val listeners = ArrayList<TransferListener>()
    private var current: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        var spec = dataSpec
        val target: DataSource =
            when {
                SongUris.isSongScheme(uri.scheme) -> {
                    val id = uri.lastPathSegment.orEmpty()
                    when {
                        LocalIds.isLocal(id) -> {
                            val local = DownloadsPlugin.localUriOf(graph, id)
                            spec = dataSpec.withUri(if (local.startsWith("/")) Uri.fromFile(File(local)) else Uri.parse(local))
                            device.createDataSource()
                        }
                        else -> {
                            val done = DownloadEngine.doneFile(id)
                            val file = done?.let { File(it.path) }
                            if (done != null && file != null && file.exists() && file.length() == done.size && done.size > 0) {
                                spec = dataSpec.withUri(Uri.fromFile(file))
                                device.createDataSource()
                            } else {
                                if (done != null) DownloadEngine.onDamaged(context, id)
                                upstream.createDataSource()
                            }
                        }
                    }
                }
                uri.scheme == "content" || uri.scheme == "file" -> device.createDataSource()
                else -> upstream.createDataSource()
            }
        for (l in listeners) target.addTransferListener(l)
        current = target
        return target.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = current?.read(buffer, offset, length) ?: throw java.io.IOException("not open")

    override fun getUri(): Uri? = current?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()

    override fun close() {
        val c = current
        current = null
        c?.close()
    }
}
