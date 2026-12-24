package com.auvalys.music.feature.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import com.auvalys.music.AppGraph
import com.auvalys.music.BuildConfig
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.playback.PlaybackHub

/**
 * Debug builds only (never registered in preview or release builds): a pretend room on this phone, to look at the room's
 * parts and the queue order without a second phone and without the server (tester round b56). While it runs
 * [LiveRoom.fake] keeps everything off the server (no playback frames, clock pings, rejoin or leave).
 *
 * `adb shell am broadcast -p <app id> -a com.auvalys.music.debug.LIVE --es do <what>` with:
 * - `host` a room where this phone is the host (three members; `--ei n <count>` for 2 to 50, `--es control <username>`
 *   for "everyone may control" with that member controlling now); `member` a room where it only listens (suggestions on)
 * - `suggest --es title <t> [--es id <videoId>] [--es by <username>]` a member's suggestion arrives at the host
 * - `add --es id <videoId> --es title <t> [--ez next true]` the host's "Tambah lagu" ("Putar berikutnya" with next)
 * - `queue` writes the play order to logcat (tag AuvalysLiveDebug; "room" = added in the room)
 * - `echo` the room's playback as the server would send it back to the host (so the room screen shows what plays)
 * - `shuffle [--ez on false]` shuffle on (off) on the player
 * - `end` the room ends
 */
internal object LiveDebug {
    private const val TAG = "AuvalysLiveDebug"
    private const val ACTION = "com.auvalys.music.debug.LIVE"
    private var registered = false
    private var count = 0

    fun register(graph: AppGraph) {
        if (!BuildConfig.DEBUG || registered) return
        registered = true
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    runCatching { handle(intent) }.onFailure { Log.w(TAG, "failed: $it") }
                }
            }
        ContextCompat.registerReceiver(graph.app, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_EXPORTED)
    }

    private fun handle(intent: Intent) {
        when (intent.getStringExtra("do")) {
            "host", "member" -> {
                val host = intent.getStringExtra("do") == "host"
                val me = SocialIdentity.state.value?.id ?: "u_debug_me"
                LiveRoom.debugMe = if (SocialIdentity.state.value == null) me else null
                LiveRoom.fake = true
                // `--ei n <count>` (round b57): that many members (2 to 50), to look at the member strip and list
                val members = debugMembers(me, intent.getIntExtra("n", 3))
                // `--es control <username>`: everyone may control, and that member controls the music now
                val control = intent.getStringExtra("control")?.let { "u_debug_$it" }
                val room =
                    LiveRoomInfo(
                        id = "r_debug" + (++count),
                        code = "DEBUG" + count,
                        name = if (host) "Ruang uji" else "Ruang teman",
                        host = if (host) me else "u_debug_rizal",
                        suggest = true,
                        members = members,
                        control = if (control != null) LiveRoomInfo.CONTROL_ALL else LiveRoomInfo.CONTROL_HOST,
                    )
                LiveRoom.onFrame(LiveFrame.RoomState(room))
                // the fake flag is cleared when a room ends; a new pretend room keeps it on
                LiveRoom.fake = true
                LiveRoom.debugControl(control)
                Log.i(TAG, "pretend room ${room.id}, host=$host, me=$me")
            }
            "suggest" -> {
                val title = intent.getStringExtra("title") ?: "About You"
                val id = intent.getStringExtra("id") ?: "lWZHxHy6Lmc"
                val by = intent.getStringExtra("by") ?: "rizal"
                val song = LiveSong(id, title, listOf(intent.getStringExtra("artist") ?: "The 1975"), "https://i.ytimg.com/vi/$id/hqdefault.jpg", 200)
                LiveRoom.onFrame(LiveFrame.Suggestion(song, "u_debug_$by"))
                Log.i(TAG, "suggestion $title by $by")
            }
            "add" -> {
                val id = intent.getStringExtra("id") ?: return
                val title = intent.getStringExtra("title") ?: id
                val song = LiveSong(id, title, listOf("Debug"), null, 180)
                val done = LivePlayback.addFromRoom(listOf(song), intent.getBooleanExtra("next", false))
                Log.i(TAG, "add $id next=${intent.getBooleanExtra("next", false)} done=$done")
            }
            "queue" -> LivePlayback.debugQueue().forEach { Log.i(TAG, it) }
            "echo" -> LivePlayback.debugEcho()?.let { LiveRoom.onFrame(LiveFrame.Play(it)) }
            "shuffle" -> PlaybackHub.service?.player?.shuffleModeEnabled = intent.getBooleanExtra("on", true)
            "end" -> LiveRoom.onFrame(LiveFrame.Ended)
        }
    }

    /** Names of pretend members: short, long, two words and one long word, as people write them. */
    private val NAMES =
        listOf(
            "Rizal", "Nadia", "Bagas Saputra", "Kezia", "Muhammad Alfarizi", "Salsabila", "Yoga", "Anindyakusumawardhani",
            "Christopher", "Putri Ayu", "Fajar", "Rania", "Gilang Ramadhan", "Tiara", "Aldo", "Nayla", "Raka Pratama",
            "Intan", "Bima", "Cahya", "Dewi Lestari", "Eka", "Farhan", "Gita", "Hana", "Ilham", "Jessica", "Kevin",
            "Laras", "Mega", "Nando", "Oktaviani", "Pandu", "Qory", "Rafi", "Sinta", "Taufik", "Ulfa", "Vino", "Wulan",
            "Xaviera", "Yudha", "Zahra", "Ardi", "Bunga", "Citra", "Dimas", "Elsa", "Fikri",
        )

    /** The user first, then [n] - 1 pretend members (a room holds 50 at most). */
    private fun debugMembers(me: String, n: Int): List<LiveMember> {
        val self = SocialIdentity.state.value
        val list = ArrayList<LiveMember>()
        list += LiveMember(me, self?.username ?: "kamu", self?.name?.ifBlank { null } ?: "Kamu", 1L, self?.avatar)
        for (i in 0 until (n.coerceIn(1, 50) - 1)) {
            val name = NAMES[i % NAMES.size]
            val user = name.lowercase().replace(" ", "")
            list += LiveMember("u_debug_$user", user, name, 2L + i)
        }
        return list
    }
}
