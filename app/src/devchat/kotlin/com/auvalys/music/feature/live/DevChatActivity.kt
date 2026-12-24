package com.auvalys.music.feature.live

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.graph
import com.auvalys.music.ui.components.AuSegmented
import com.auvalys.music.ui.components.ToastHost
import com.auvalys.music.ui.components.Ts
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuvalysTheme
import com.auvalys.music.ui.theme.LocalLook
import com.auvalys.music.ui.theme.LocalPalette
import com.auvalys.music.ui.theme.PressPoint.watchPresses
import com.auvalys.music.ui.theme.contentOn
import com.auvalys.music.ui.theme.neutralPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.random.Random

/**
 * Developer preview of the chat look (round b56), only in builds made with -PauDevChat=true: Obrolan umum with sample
 * messages (several people, groups, replies, an edited message, an invite, long text, big emoji), sending and editing
 * locally. Extras: `dark` (bool), `look` ("kaca" | "datar"), `accent` (hex, a picked colour instead of the ink),
 * `count` (messages, default 200), `variant` ("old" = the beta 55 look for the before/after comparison).
 */
class DevChatActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = intent.getBooleanExtra("dark", true)
        enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val glass = intent.getStringExtra("look") != "datar"
        val old = intent.getStringExtra("variant") == "old"
        val accent = intent.getStringExtra("accent")?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
        val count = intent.getIntExtra("count", 200).coerceIn(14, 300)
        val sample = DevChatSample.build(System.currentTimeMillis(), count)
        val msgs = MutableStateFlow(sample)
        val ops = DevOps(msgs)
        val appGraph = this.graph
        setContent {
            AuvalysTheme {
                val base = remember { neutralPalette(dark, false) }
                val palette = remember { if (accent == null) base else base.copy(accent = accent, onAccent = contentOn(accent), accentSoft = accent.copy(alpha = 0.12f), neutral = false) }
                val look = LocalLook.current.copy(glass = glass)
                CompositionLocalProvider(LocalPalette provides palette, LocalLook provides look) {
                    val c = Au.colors
                    val list by msgs.collectAsState()
                    var tab by remember { mutableIntStateOf(1) }
                    Box(Modifier.fillMaxSize().background(c.background).watchPresses()) {
                        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                            Text("Dengar Bersama", style = Au.type.item.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = c.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp))
                            Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                                AuSegmented(listOf(0, 1), tab, { tab = it }) { i -> if (i == 0) "Ruang" else "Obrolan umum" }
                            }
                            Text("128 orang online", style = Ts.caption, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
                            val mod = Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)
                            if (old) {
                                com.auvalys.music.feature.live.old.OldChat(list, DevChatSample.ME.id, mod)
                            } else {
                                ChatPane(
                                    graph = appGraph,
                                    global = true,
                                    msgs = list,
                                    notice = null,
                                    reconnecting = false,
                                    readyAt = 0L,
                                    enabled = true,
                                    meId = DevChatSample.ME.id,
                                    meUsername = DevChatSample.ME.username,
                                    admin = false,
                                    editMin = 60,
                                    serverNow = System::currentTimeMillis,
                                    ops = ops,
                                    onDeleted = {},
                                    bottom = 0.dp,
                                    modifier = mod,
                                )
                            }
                        }
                        ToastHost(0.dp)
                    }
                }
            }
        }
    }
}

/** Sends and edits on the phone only (a short wait, like the server). */
private class DevOps(private val msgs: MutableStateFlow<List<LiveMsg>>) : ChatOps {
    private var n = 0

    override suspend fun send(text: String, reply: String?): LiveResult {
        delay(150)
        val target = reply?.let { id -> msgs.value.firstOrNull { it.id == id } }
        val m = LiveMsg("d_${SystemClock.uptimeMillis()}_${n++}", System.currentTimeMillis(), DevChatSample.ME, text, reply = target?.let { LiveReply(it.id, it.user.username, ChatText.firstCodePoints(it.text, ChatEdit.QUOTE_MAX)) })
        msgs.value = ChatLayout.append(msgs.value, m)
        return LiveResult.Done
    }

    override suspend fun edit(id: String, text: String): LiveResult {
        delay(200)
        msgs.value = ChatEdit.apply(msgs.value, id, text, System.currentTimeMillis())
        return LiveResult.Done
    }

    override suspend fun invite(): LiveResult = LiveResult.Failed("bad_request")
}

/** The sample: older talk (yesterday and this morning) from a fixed seed, then the scene the screenshots show. */
internal object DevChatSample {
    val ME = LiveChatUser("u_me", "dapz", "Dapz")
    private val RIZAL = LiveChatUser("u_rizal", "rizal", "Rizal", role = "admin")
    private val NADIA = LiveChatUser("u_nadia", "nadia.r", "Nadia")
    private val BUDI = LiveChatUser("u_budi", "budisan", "Budi Santoso")
    private val SINTA = LiveChatUser("u_sinta", "sintaa", "Sinta")
    private val YOGA = LiveChatUser("u_yoga", "yogapratama", "Yoga")
    private val people = listOf(RIZAL, NADIA, BUDI, SINTA, YOGA, ME)

    private val lines =
        listOf(
            "Ada yang lagi dengerin Hindia juga?",
            "Rekomendasi lagu buat nyetir malam dong",
            "Coba Nadin Amizah, yang Bertaut",
            "Lagi muter playlist galau dari tadi sore",
            "Enak banget ini, makasih rekomendasinya",
            "Ruang aku masih kosong, gabung yuk",
            "Hahaha iya bener",
            "Lirik lagunya pas banget sama hari ini",
            "Kalian dengerin lagu apa sambil kerja?",
            "Lo-fi biasanya, biar fokus",
            "Barasuara kalau lagi butuh semangat",
            "Setuju sih",
            "Baru tahu ada fitur dengar bersama di sini",
            "Iya, tinggal buat ruang terus bagikan kodenya",
            "Suaranya sinkron banget ternyata",
            "Ada yang tahu judul lagu yang ada siulannya di awal?",
            "Mungkin Sal Priadi?",
            "Nah itu dia, makasih",
            "Selamat malam semua",
            "Jangan lupa istirahat",
            "Playlist kalian dong, mau nambah koleksi",
            "Aku suka yang akustik",
            "Kalau pagi enaknya City Pop",
            "😂",
            "🔥🔥",
            "Mantap",
            "Wah lagu lama ini, jadi ingat SMA",
            "Ini lagunya masih sering diputar di radio",
        )

    private fun at(now: Long, minutesAgo: Double) = now - (minutesAgo * 60_000).toLong()

    fun build(now: Long, count: Int): List<LiveMsg> {
        val scene = scene(now)
        val older = (count - scene.size).coerceAtLeast(0)
        val rnd = Random(56)
        val out = ArrayList<LiveMsg>(count)
        // older talk, ending an hour before the scene, in bursts by one person (times laid out backwards)
        val times = LongArray(older)
        var t = scene.first().at - 70 * 60_000L
        for (k in older - 1 downTo 0) {
            times[k] = t
            t -= when (rnd.nextInt(10)) {
                0 -> 40 * 60_000L
                1, 2 -> 6 * 60_000L
                else -> (20 + rnd.nextInt(90)) * 1_000L
            }
        }
        var who = people[0]
        for (i in 0 until older) {
            if (rnd.nextInt(3) == 0 || i == 0) who = people[rnd.nextInt(people.size)]
            val text = lines[rnd.nextInt(lines.size)]
            val reply =
                if (out.size > 3 && rnd.nextInt(9) == 0) {
                    val target = out[out.size - 1 - rnd.nextInt(3)]
                    LiveReply(target.id, target.user.username, ChatText.firstCodePoints(target.text, ChatEdit.QUOTE_MAX))
                } else {
                    null
                }
            out += LiveMsg("o_$i", times[i], who, text, reply = reply)
        }
        return out + scene
    }

    /** The newest messages: what the screenshots show. */
    private fun scene(now: Long): List<LiveMsg> {
        val inv =
            LiveInvite(
                code = "K7P2QX9M",
                name = "Malam Minggu Akustik",
                host = LiveHostInfo("rizal", "Rizal"),
                members = 4,
                song = LiveSong("devsong", "Kita Usahakan Rumah Itu", listOf("Sal Priadi"), null, 245),
            )
        val q1 = "Ada yang mau dengar bareng nanti malam? Aku bikin ruang jam 8"
        return listOf(
            LiveMsg("s_1", at(now, 48.0), NADIA, "Pagi semua ☀️ ada yang lagi dengerin apa?"),
            LiveMsg("s_2", at(now, 47.6), NADIA, "Aku muter Hindia dari tadi"),
            LiveMsg("s_3", at(now, 46.0), BUDI, "Baskara terus. Membasuh pas banget buat pagi"),
            LiveMsg("s_4", at(now, 45.2), ME, "Setuju! Aku masih muter Evaluasi", reply = LiveReply("s_3", "budisan", "Baskara terus. Membasuh pas banget buat pagi")),
            LiveMsg("s_5", at(now, 44.8), ME, q1, edited = at(now, 44.0)),
            LiveMsg("s_6", at(now, 31.0), RIZAL, "", invite = inv),
            LiveMsg("s_7", at(now, 30.4), RIZAL, "Ruang aku udah jalan, langsung gabung aja"),
            LiveMsg("s_8", at(now, 12.0), SINTA, "Aku ikut ya, nanti malam jam berapa?", reply = LiveReply("s_5", "dapz", q1)),
            LiveMsg("s_9", at(now, 11.5), ME, "Jam 8. Nanti aku kirim undangan di sini"),
            LiveMsg("s_10", at(now, 11.0), BUDI, "😂🙌"),
            LiveMsg("s_11", at(now, 6.0), NADIA, "Buat yang baru gabung: usul lagu di ruang lewat tombol Usulkan lagu ya. Host yang pilih masuk antrean atau tidak. Jangan spam, nanti dibisukan 🙏"),
            LiveMsg("s_12", at(now, 5.6), SINTA, "Siap kak"),
            LiveMsg("s_13", at(now, 5.4), SINTA, "Makasih infonya"),
            LiveMsg("s_14", at(now, 1.0), ME, "🔥"),
        )
    }
}
