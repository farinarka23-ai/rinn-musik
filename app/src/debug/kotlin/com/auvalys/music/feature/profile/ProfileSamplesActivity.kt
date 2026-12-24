package com.auvalys.music.feature.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuvalysTheme
import com.auvalys.music.ui.theme.LocalLook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.sin

/**
 * Debug builds only (declared in src/debug): the public profile sheet with sample profiles, for screenshots and frame
 * measurements on an emulator that is not signed in. Nothing goes to the server; the photos, covers and artist
 * pictures are drawn here (abstract shapes, no real people or artwork).
 *
 * `adb shell am start -n com.auvalys.music.preview/com.auvalys.music.feature.profile.ProfileSamplesActivity
 *   --es sample rich|zero|hidden|nophoto|long|own|admin|ember [--ez flat true]`
 */
class ProfileSamplesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val name = intent?.getStringExtra("sample") ?: "rich"
        val flat = intent?.getBooleanExtra("flat", false) == true
        setContent {
            AuvalysTheme {
                val look = Au.look
                val context = this
                CompositionLocalProvider(
                    LocalLook provides if (flat) look.copy(glass = false) else look,
                    LocalAvatarSample provides { url -> ProfileSamples.avatarFile(context, url) },
                ) {
                    Box(Modifier.fillMaxSize().background(Au.colors.background))
                    var ready by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        withContext(Dispatchers.Default) { ProfileSamples.draw(context) }
                        ready = true
                    }
                    if (ready) {
                        val s = remember { ProfileSamples.of(context, name) }
                        PublicProfileSampleSheet(s.profile, s.viewer, onDismiss = ::finish, onBlock = s.block, onRemovePhoto = s.remove)
                    }
                }
            }
        }
    }
}

/** The sample profiles and their pictures (debug only). */
internal object ProfileSamples {
    class Sample(val profile: PublicProfile, val viewer: ProfileViewer, val block: (() -> Unit)?, val remove: (() -> Unit)?)

    private fun dir(context: Context): File = File(context.cacheDir, "profile-samples").apply { mkdirs() }

    private fun url(context: Context, file: String): String = "file://" + File(dir(context), "$file.png").absolutePath

    /** A sample photo link ("/v1/avatars/<name>.jpg?v=1", made a server link by Avatars.clean) to its local picture. */
    fun avatarFile(context: Context, url: String): Any? {
        val name = url.substringAfterLast('/').substringBefore('?').substringBefore('.')
        return File(dir(context), "$name.png").takeIf { it.isFile }
    }

    private fun joined(year: Int, month: Int): Long = LocalDate.of(year, month, 14).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun songs(context: Context, long: Boolean): List<ProfileSong> {
        val titles =
            if (long) {
                listOf(
                    "Sebuah Lagu dengan Judul yang Sangat Panjang untuk Menguji Baris",
                    "Pulang ke Rumah Sebelum Hujan Turun di Kota Ini",
                    "Langit Biru Muda (Versi Akustik Panjang Sekali)",
                    "Midnight Ferry Across the Northern Harbour Lights",
                    "Catatan Kecil",
                )
            } else {
                listOf("Senja di Ujung Kota", "Pulang", "Langit Biru Muda", "Midnight Ferry", "Catatan Kecil")
            }
        val artists = listOf(listOf("Laras Wening"), listOf("Arka & Teman"), listOf("Nadira"), listOf("The Harbour Lights"), listOf("Bayu Samudra", "Kirana"))
        return titles.mapIndexed { i, t -> ProfileSong("smp${i}xxxxxx", t, artists[i], url(context, "cover-$i"), 200 + i * 17) }
    }

    private fun artists(context: Context, long: Boolean): List<ProfileArtist> {
        val names =
            if (long) {
                listOf("Laras Wening dan Orkes Malam Minggu", "Nadira", "Arka & Teman", "The Harbour Lights", "Bayu Samudra")
            } else {
                listOf("Laras Wening", "Nadira", "Arka & Teman", "The Harbour Lights", "Bayu Samudra")
            }
        return names.mapIndexed { i, n -> ProfileArtist(n, url(context, "artist-$i")) }
    }

    fun of(context: Context, name: String): Sample {
        val other = ProfileViewer("viewer-1", admin = false)
        val rich =
            ProfileStatsData(
                streak = 12,
                best = 30,
                minutesWeek = 380,
                minutesMonth = 1_240,
                minutesTotal = 5_320,
                plays = 812,
                topSongs = songs(context, false),
                topArtists = artists(context, false),
                at = System.currentTimeMillis(),
            )
        val noop = {}
        return when (name) {
            "zero" ->
                Sample(
                    PublicProfile(ProfileUser("u-raka", "Raka Pratama", "rakap", "/v1/avatars/sample-b.jpg?v=1", null, joined(2026, 12)), ProfileStatsData(at = System.currentTimeMillis())),
                    other,
                    noop,
                    null,
                )
            "hidden" ->
                Sample(PublicProfile(ProfileUser("u-sinta", "Sinta Maharani", "sinta.m", "/v1/avatars/sample-c.jpg?v=1", null, joined(2026, 9)), null), other, noop, null)
            "nophoto" ->
                Sample(
                    PublicProfile(
                        ProfileUser("u-bima", "Bima", "bimaa", null, null, joined(2026, 11)),
                        ProfileStatsData(streak = 0, best = 21, minutesWeek = 40, minutesMonth = 95, minutesTotal = 95, plays = 40, topSongs = songs(context, false).take(3), topArtists = artists(context, false).take(2)),
                    ),
                    other,
                    noop,
                    null,
                )
            "long" ->
                Sample(
                    PublicProfile(
                        ProfileUser("u-alex", "Alexandria Kusumawardhani Putri Ayu Lestari", "alexandria.kusumawardhani", "/v1/avatars/sample-d.jpg?v=1", "admin", joined(2026, 1)),
                        ProfileStatsData(
                            streak = 400,
                            best = 400,
                            minutesWeek = 2_100,
                            minutesMonth = 12_345,
                            minutesTotal = 98_765,
                            plays = 23_456,
                            topSongs = songs(context, true),
                            topArtists = artists(context, true),
                        ),
                    ),
                    other,
                    noop,
                    null,
                )
            "ember" ->
                Sample(
                    PublicProfile(
                        ProfileUser("u-dewi", "Dewi", "dewi.s", "/v1/avatars/sample-c.jpg?v=1", null, joined(2026, 10)),
                        ProfileStatsData(streak = 1, best = 1, minutesWeek = 12, minutesMonth = 12, minutesTotal = 12, plays = 4, topSongs = songs(context, false).take(1)),
                    ),
                    other,
                    noop,
                    null,
                )
            "own" ->
                Sample(
                    PublicProfile(ProfileUser("u-me", "Nadia Kirana", "nadiakirana", "/v1/avatars/sample-a.jpg?v=1", null, joined(2026, 3)), rich),
                    ProfileViewer("u-me", admin = false, onEdit = noop),
                    null,
                    null,
                )
            "admin" ->
                Sample(
                    PublicProfile(ProfileUser("u-nadia", "Nadia Kirana", "nadiakirana", "/v1/avatars/sample-a.jpg?v=1", null, joined(2026, 3)), rich),
                    ProfileViewer("viewer-1", admin = true),
                    noop,
                    noop,
                )
            else ->
                Sample(PublicProfile(ProfileUser("u-nadia", "Nadia Kirana", "nadiakirana", "/v1/avatars/sample-a.jpg?v=1", null, joined(2026, 3)), rich), other, noop, null)
        }
    }

    // ---- the pictures (drawn once into the cache folder) ------------------------------------------------------------

    fun draw(context: Context) {
        val d = dir(context)
        fun save(name: String, size: Int, paint: (Canvas, Float) -> Unit) {
            val f = File(d, "$name.png")
            if (f.isFile) return
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            paint(Canvas(b), size.toFloat())
            f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            b.recycle()
        }
        // photos: a warm sunset, a cool night, a bright wall, a dark room
        save("sample-a", 512) { c, s -> portrait(c, s, intArrayOf(0xFFF7B267.toInt(), 0xFFF4845F.toInt(), 0xFF7D3C98.toInt()), 0xFFFFE3A3.toInt(), 0xFFE0A47E.toInt(), 0xFF2E2A3F.toInt(), 0xFF3B2416.toInt()) }
        save("sample-b", 512) { c, s -> portrait(c, s, intArrayOf(0xFF0F2027.toInt(), 0xFF203A43.toInt(), 0xFF2C5364.toInt()), 0xFF6FD3E8.toInt(), 0xFFC99A7A.toInt(), 0xFFE8EEF2.toInt(), 0xFF111111.toInt()) }
        save("sample-c", 512) { c, s -> portrait(c, s, intArrayOf(0xFFF5F1EA.toInt(), 0xFFEDE6DA.toInt(), 0xFFD9CFC0.toInt()), 0xFFFFFFFF.toInt(), 0xFFF1C7A5.toInt(), 0xFFC0392B.toInt(), 0xFF4A2C1D.toInt()) }
        save("sample-d", 512) { c, s -> portrait(c, s, intArrayOf(0xFF101014.toInt(), 0xFF1A1A22.toInt(), 0xFF0A0A0C.toInt()), 0xFF4A5BFF.toInt(), 0xFFB88A6A.toInt(), 0xFF22252E.toInt(), 0xFF0E0E10.toInt()) }
        // covers
        save("cover-0", 300) { c, s -> sunCover(c, s) }
        save("cover-1", 300) { c, s -> ringsCover(c, s) }
        save("cover-2", 300) { c, s -> stripesCover(c, s) }
        save("cover-3", 300) { c, s -> wavesCover(c, s) }
        save("cover-4", 300) { c, s -> gridCover(c, s) }
        // artists
        save("artist-0", 300) { c, s -> portrait(c, s, intArrayOf(0xFF3A1C71.toInt(), 0xFFD76D77.toInt(), 0xFFFFAF7B.toInt()), 0xFFFFD1A1.toInt(), 0xFFD9A07E.toInt(), 0xFF1B1B2F.toInt(), 0xFF2B1B10.toInt()) }
        save("artist-1", 300) { c, s -> portrait(c, s, intArrayOf(0xFF134E5E.toInt(), 0xFF71B280.toInt(), 0xFFB9E4C9.toInt()), 0xFFFFFFFF.toInt(), 0xFF8D5B3E.toInt(), 0xFFF2F2F2.toInt(), 0xFF0B0B0B.toInt()) }
        save("artist-2", 300) { c, s -> portrait(c, s, intArrayOf(0xFF232526.toInt(), 0xFF414345.toInt(), 0xFF232526.toInt()), 0xFFFFB347.toInt(), 0xFFE2B48C.toInt(), 0xFFB22222.toInt(), 0xFF3A2A1A.toInt()) }
        save("artist-3", 300) { c, s -> portrait(c, s, intArrayOf(0xFF4B79A1.toInt(), 0xFF283E51.toInt(), 0xFF0F1A24.toInt()), 0xFFB3E5FC.toInt(), 0xFFF0C8A8.toInt(), 0xFF1F2A44.toInt(), 0xFFD8B86A.toInt()) }
        save("artist-4", 300) { c, s -> portrait(c, s, intArrayOf(0xFFFFE259.toInt(), 0xFFFFA751.toInt(), 0xFFE55D87.toInt()), 0xFFFFFFFF.toInt(), 0xFF6B4226.toInt(), 0xFF2D3436.toInt(), 0xFF101010.toInt()) }
    }

    /** A stylised head-and-shoulders picture: [bg] top to bottom, a soft [glow], the face, the shirt and the hair. */
    private fun portrait(c: Canvas, s: Float, bg: IntArray, glow: Int, skin: Int, shirt: Int, hair: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, s, bg, floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s, p)
        p.shader = RadialGradient(s * 0.74f, s * 0.24f, s * 0.5f, intArrayOf(glow, glow and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s, p)
        p.shader = null
        // shoulders
        p.shader = LinearGradient(0f, s * 0.68f, 0f, s, intArrayOf(lighten(shirt, 0.12f), shirt), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(s * 0.14f, s * 0.70f, s * 0.86f, s * 1.3f), s * 0.24f, s * 0.24f, p)
        p.shader = null
        // neck
        p.color = darken(skin, 0.12f)
        c.drawRect(s * 0.44f, s * 0.52f, s * 0.56f, s * 0.74f, p)
        // hair behind, then the face, then the fringe
        p.color = hair
        c.drawOval(RectF(s * 0.315f, s * 0.20f, s * 0.685f, s * 0.60f), p)
        p.shader = RadialGradient(s * 0.46f, s * 0.38f, s * 0.2f, intArrayOf(lighten(skin, 0.08f), skin), null, Shader.TileMode.CLAMP)
        c.drawOval(RectF(s * 0.355f, s * 0.26f, s * 0.645f, s * 0.61f), p)
        p.shader = null
        p.color = hair
        val fringe = Path().apply {
            moveTo(s * 0.33f, s * 0.36f)
            cubicTo(s * 0.36f, s * 0.20f, s * 0.64f, s * 0.18f, s * 0.67f, s * 0.36f)
            cubicTo(s * 0.60f, s * 0.29f, s * 0.46f, s * 0.27f, s * 0.33f, s * 0.36f)
            close()
        }
        c.drawPath(fringe, p)
    }

    private fun sunCover(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, s, intArrayOf(0xFF1D2B64.toInt(), 0xFFF8CDDA.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s, p)
        p.shader = null
        p.color = 0xFFFFC371.toInt()
        c.drawCircle(s * 0.5f, s * 0.62f, s * 0.22f, p)
        p.color = 0xFF2B2D42.toInt()
        val hills = Path().apply {
            moveTo(0f, s * 0.72f)
            cubicTo(s * 0.3f, s * 0.6f, s * 0.6f, s * 0.84f, s, s * 0.68f)
            lineTo(s, s)
            lineTo(0f, s)
            close()
        }
        c.drawPath(hills, p)
    }

    private fun ringsCover(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF0B3D2E.toInt())
        val colors = intArrayOf(0xFFE9C46A.toInt(), 0xFF2A9D8F.toInt(), 0xFFF4A261.toInt(), 0xFF264653.toInt(), 0xFFE76F51.toInt(), 0xFFF1FAEE.toInt())
        for (i in colors.indices) {
            p.color = colors[i]
            c.drawCircle(s * 0.3f, s * 0.7f, s * (0.95f - i * 0.15f), p)
        }
    }

    private fun stripesCover(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFFF1E3D3.toInt())
        val colors = intArrayOf(0xFF6D597A.toInt(), 0xFFB56576.toInt(), 0xFFE56B6F.toInt(), 0xFFEAAC8B.toInt())
        c.save()
        c.rotate(-30f, s / 2f, s / 2f)
        for (i in -4..8) {
            p.color = colors[(i + 8) % colors.size]
            c.drawRect(-s, i * s * 0.14f, s * 2f, i * s * 0.14f + s * 0.08f, p)
        }
        c.restore()
    }

    private fun wavesCover(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF03045E.toInt())
        val colors = intArrayOf(0xFF023E8A.toInt(), 0xFF0077B6.toInt(), 0xFF00B4D8.toInt(), 0xFF90E0EF.toInt(), 0xFFCAF0F8.toInt())
        for (k in colors.indices) {
            p.color = colors[k]
            val base = s * (0.35f + k * 0.13f)
            val path = Path().apply {
                moveTo(0f, base)
                var x = 0f
                while (x <= s) {
                    lineTo(x, base + sin((x / s) * 2f * PI.toFloat() * 1.5f + k).toFloat() * s * 0.04f)
                    x += s / 60f
                }
                lineTo(s, s)
                lineTo(0f, s)
                close()
            }
            c.drawPath(path, p)
        }
    }

    private fun gridCover(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF111111.toInt())
        val colors = intArrayOf(0xFFFF006E.toInt(), 0xFFFB5607.toInt(), 0xFFFFBE0B.toInt(), 0xFF3A86FF.toInt(), 0xFF8338EC.toInt())
        val n = 4
        val cell = s / n
        for (y in 0 until n) for (x in 0 until n) {
            p.color = colors[(x * 3 + y * 7) % colors.size]
            val inset = cell * 0.08f
            if ((x + y) % 3 == 0) c.drawCircle(x * cell + cell / 2, y * cell + cell / 2, cell / 2 - inset, p)
            else c.drawRect(x * cell + inset, y * cell + inset, (x + 1) * cell - inset, (y + 1) * cell - inset, p)
        }
    }

    private fun lighten(c: Int, t: Float): Int = mix(c, 0xFFFFFFFF.toInt(), t)

    private fun darken(c: Int, t: Float): Int = mix(c, 0xFF000000.toInt(), t)

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(sh: Int) = (((a shr sh) and 0xFF) + ((((b shr sh) and 0xFF) - ((a shr sh) and 0xFF)) * t)).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
