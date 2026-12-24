package com.auvalys.music.feature.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.R
import com.auvalys.music.playback.PlaybackHub
import com.auvalys.music.playback.QueueRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Debug builds only (never registered in preview or release builds), next to [LiveDebug]'s pretend room (round b57): the
 * requests, the limits and a long queue, to look at the room's request parts without a second phone or the server.
 *
 * `adb shell am broadcast -p <app id> -a com.auvalys.music.debug.LIVE_REQ --es do <what>` with:
 * - `limits [--ei queueMax 50] [--ei perUser 5] [--ei frameBytes 32768] [--ei everyMs 5000]` the welcome's limits as a
 *   server would announce them (`--ez old true`: server 0.7.0's, no per-member cap)
 * - `requests [--ei count 12]` that many requests of the pretend members (songs from the phone's history and library)
 * - `mine [--ei count 5]` that many requests of this user (a member's view)
 * - `fill [--ei count 50]` the host's queue: the playing song and that many songs after it
 * - `requested [--ei count 4]` that many requests taken into the room's block ("Tambah ke antrean"), with who asked
 * - `jump --ei pos 4` a tap on the song at that place of "Berikutnya" (1 = next)
 * - `playlist [--ei count 24] [--es title <t>]` a playlist in Koleksi ("Uji · <t>") for the host's playlist sheet;
 *   `playlist --ez remove true` deletes those again
 * - `clear` no requests
 */
internal object LiveDebugRequests {
    private const val TAG = "AuvalysLiveDebug"
    private const val ACTION = "com.auvalys.music.debug.LIVE_REQ"
    private const val PLAYLIST_PREFIX = "Uji · "
    private var registered = false
    private var keys = 0

    private val people =
        listOf(
            LiveSuggestionBy("u_debug_rizal", "rizal", "Rizal"),
            LiveSuggestionBy("u_debug_nadia", "nadia", "Nadia Putri"),
            LiveSuggestionBy("u_debug_bima", "bima.s", "Bima Satria"),
        )

    fun register(graph: AppGraph) {
        if (!BuildConfig.DEBUG || registered) return
        registered = true
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    graph.scope.launch(Dispatchers.Main) { runCatching { handle(graph, intent) }.onFailure { Log.w(TAG, "failed: $it") } }
                }
            }
        ContextCompat.registerReceiver(graph.app, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_EXPORTED)
    }

    private suspend fun handle(graph: AppGraph, intent: Intent) {
        val count = intent.getIntExtra("count", -1)
        when (intent.getStringExtra("do")) {
            "limits" -> {
                val l =
                    if (intent.getBooleanExtra("old", false)) {
                        LiveLimits.DEFAULT
                    } else {
                        LiveLimits(
                            queueMax = intent.getIntExtra("queueMax", 50),
                            frameBytes = intent.getIntExtra("frameBytes", 32_768),
                            suggestEveryMs = intent.getIntExtra("everyMs", 5_000).toLong(),
                            suggestPerUser = intent.getIntExtra("perUser", 5),
                        )
                    }
                LiveConnection.debugLimits(l)
                Log.i(TAG, "limits $l")
            }
            "requests" -> {
                val songs = songs(graph, if (count > 0) count else 12)
                val items = songs.mapIndexed { i, s -> LiveSuggestion("s_debug" + (++keys), s, people[i % people.size], System.currentTimeMillis() - (songs.size - i) * 40_000L) }
                val others = people.mapTo(HashSet()) { it.id }
                LiveRoom.onFrame(LiveSuggestionsFrame(LiveRoom.suggestions.value.filter { it.by.id !in others } + items))
                Log.i(TAG, "${items.size} requests")
            }
            "mine" -> {
                val me = LiveRoom.myId ?: return
                val songs = songs(graph, if (count > 0) count else 5)
                val items = songs.map { s -> LiveSuggestion("s_debug" + (++keys), s, LiveSuggestionBy(me, "kamu", "Kamu"), System.currentTimeMillis()) }
                LiveRoom.onFrame(LiveSuggestionsFrame(LiveRoom.suggestions.value + items))
                Log.i(TAG, "${items.size} own requests")
            }
            "clear" -> LiveRoom.onFrame(LiveSuggestionsFrame(emptyList()))
            "playlist" -> {
                // a playlist of Koleksi for the host's playlist sheet ("--ez remove true" deletes the ones made here)
                val db = graph.db
                if (intent.getBooleanExtra("remove", false)) {
                    withContext(Dispatchers.IO) { db.playlists().allNow().filter { it.title.startsWith(PLAYLIST_PREFIX) }.forEach { com.auvalys.music.feature.playlists.PlaylistRepo.delete(graph, it.id) } }
                    Log.i(TAG, "test playlists removed")
                    return
                }
                val ids = songs(graph, if (count > 0) count else 24).map { it.id }
                val entities = withContext(Dispatchers.IO) { ids.chunked(200).flatMap { db.songs().getMany(it) } }
                val made = com.auvalys.music.feature.playlists.PlaylistRepo.create(graph, PLAYLIST_PREFIX + (intent.getStringExtra("title") ?: "Sore santai"), songs = entities)
                Log.i(TAG, "playlist ${made.id} with ${entities.size} songs")
            }
            "fill" -> {
                val service = PlaybackHub.service ?: return
                val n = if (count > 0) count else 50
                val songs = songs(graph, n + 1)
                val p = service.player
                val now = p.currentMediaItem
                val items = (listOfNotNull(now) + songs.filter { it.id != now?.mediaId }.take(n).map { it.toMediaItem() })
                service.setQueue(QueueRequest(items, 0, startPositionMs = p.currentPosition.coerceAtLeast(0L), title = graph.app.getString(R.string.live_title), shuffle = false))
                Log.i(TAG, "queue of ${items.size}")
            }
            "requested" -> {
                val n = if (count > 0) count else 4
                val p = PlaybackHub.service?.player ?: return
                val have = (0 until p.mediaItemCount).mapTo(HashSet()) { p.getMediaItemAt(it).mediaId }
                val picked = songs(graph, n + have.size).filter { it.id !in have }.take(n).mapIndexed { i, s -> s.copy(by = people[i % people.size]) }
                val done = LivePlayback.addFromRoom(picked, next = false)
                Log.i(TAG, "requested ${picked.size} into the block, done=$done")
            }
            "jump" -> {
                val p = PlaybackHub.service?.player ?: return
                val pos = intent.getIntExtra("pos", 1).coerceAtLeast(1)
                val order = LivePlayback.debugOrder()
                val cur = order.indexOf(p.currentMediaItemIndex)
                val index = order.getOrNull(cur + pos) ?: return
                LivePlayback.playNow(index, p.getMediaItemAt(index).mediaId)
                Log.i(TAG, "jump to place $pos (queue index $index)")
            }
        }
    }

    /** Songs others could play, with covers: the phone's history, liked and library songs (made-up ones when too few). */
    private suspend fun songs(graph: AppGraph, n: Int): List<LiveSong> =
        withContext(Dispatchers.IO) {
            val db = graph.db
            val recent = db.history().recent(600).first().map { it.songId }.distinct()
            val fromHistory = recent.chunked(200).flatMap { db.songs().getMany(it) }
            val pool = (fromHistory + db.songs().liked().first() + db.songs().library().first()).distinctBy { it.id }
            val real = pool.mapNotNull { it.toLiveSong() }.filter { it.thumb != null }
            val made = List((n - real.size).coerceAtLeast(0)) { i -> LiveSong("debugsong%02d".format(i), "Lagu uji ${i + 1}", listOf("Penyanyi"), null, 200) }
            (real + made).take(n)
        }
}
