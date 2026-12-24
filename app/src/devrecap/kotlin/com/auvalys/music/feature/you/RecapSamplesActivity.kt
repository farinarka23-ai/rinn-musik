package com.auvalys.music.feature.you

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.auvalys.music.core.db.SongEntity
import com.auvalys.music.ui.theme.Au
import com.auvalys.music.ui.theme.AuvalysTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.ZoneId

/**
 * Developer samples of the recap (round b57), only in a build made with -PauDevRecap=true: the story, the share picture
 * and the Rekap page with sample listening, for screenshots and frame measurements on an emulator without history.
 * Nothing is read from or written to the database; the covers, photos and the profile photo are drawn here (abstract
 * shapes, no real artwork or people).
 *
 * `adb shell am start -n com.auvalys.music.preview/com.auvalys.music.feature.you.RecapSamplesActivity
 *   --es show story|poster|page|emblems --es data small|big|long|tiny --es cover bw|warm|cool|purple|none
 *   --es who photo|letter|long|none [--ez smooth true|false] [--es page SONGS] [--es character OWL] [--es genre none]`
 * `--es page` starts the story at that page (RecapPageKind) with its clock held. A poster is also saved as
 * files/recap-<data>-<cover>-<who>[-nogenre][-<character>].png in the app's external files folder.
 */
class RecapSamplesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val show = intent?.getStringExtra("show") ?: "story"
        val data = intent?.getStringExtra("data") ?: "small"
        val cover = intent?.getStringExtra("cover") ?: "bw"
        val who = intent?.getStringExtra("who") ?: "photo"
        // --ez smooth true|false: the recap's motion on or off whatever "Mode performa" says (an emulator with little memory runs Hemat)
        val smooth: Boolean? = if (intent?.hasExtra("smooth") == true) intent.getBooleanExtra("smooth", true) else null
        // b58: --es page <RecapPageKind> starts the story there with its clock held (screenshots of one page);
        // --es character OWL shows that character (any RecapCharacter); --es genre none hides the genre
        val page = intent?.getStringExtra("page")?.let { n -> RecapPageKind.entries.firstOrNull { it.name.equals(n, ignoreCase = true) } }
        val character = intent?.getStringExtra("character")?.let { n -> RecapCharacter.entries.firstOrNull { it.name == n } }
        val noGenre = intent?.getStringExtra("genre") == "none"
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalRecapMotion provides smooth) { AuvalysTheme {
                val context = this
                Box(Modifier.fillMaxSize().background(Au.colors.background))
                var sample by remember { mutableStateOf<RecapSamples.Sample?>(null) }
                LaunchedEffect(Unit) {
                    sample = withContext(Dispatchers.Default) {
                        RecapSamples.draw(context)
                        RecapSamples.of(context, data, cover, who, noGenre)
                    }
                }
                val s = sample ?: return@AuvalysTheme
                when (show) {
                    "emblems" -> RecapSampleHooks.Emblems()
                    "poster" -> PosterSample(s, character, "$data-$cover-$who" + (if (noGenre) "-nogenre" else "") + (character?.let { "-" + it.name.lowercase() } ?: ""))
                    "page" -> RecapSampleHooks.Page(s)
                    else -> RecapSampleHooks.Story(s, page, character) { finish() }
                }
            } }
        }
    }
}

@androidx.compose.runtime.Composable
private fun PosterSample(s: RecapSamples.Sample, character: RecapCharacter?, tag: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var img by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(Unit) {
        val bmp = RecapPoster.render(context, RecapSampleHooks.v6(context, s, character), 1f)
        withContext(Dispatchers.IO) {
            val out = File(context.getExternalFilesDir(null), "recap-$tag.png")
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        img = bmp.asImageBitmap()
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

/** The sample recaps and their pictures (developer samples only). */
internal object RecapSamples {
    class Sample(val r: Rankings, val extra: RecapExtra, val period: String, val label: String, val name: String?, val photo: String?, val genres: RecapGenreResult = RecapGenreResult.NONE)

    private fun dir(context: Context): File = File(context.cacheDir, "recap-samples").apply { mkdirs() }

    fun url(context: Context, name: String): String = "file://" + File(dir(context), "$name.png").absolutePath

    // ---- pictures --------------------------------------------------------------------------------------------------

    /** Draws every sample picture once (abstract shapes). */
    fun draw(context: Context) {
        val d = dir(context)
        if (File(d, "done-v3").exists()) return
        save(d, "cover-bw") { c, s -> bwCover(c, s) }
        save(d, "cover-warm") { c, s -> sunCover(c, s, 0xFFB83A1E.toInt(), 0xFFF2A03D.toInt(), 0xFF5A160C.toInt()) }
        save(d, "cover-cool") { c, s -> waveCover(c, s, 0xFF1B4E7A.toInt(), 0xFF7FC4D8.toInt()) }
        save(d, "cover-purple") { c, s -> sunCover(c, s, 0xFF5B2A86.toInt(), 0xFFC79BEA.toInt(), 0xFF2A1240.toInt()) }
        val others = intArrayOf(0xFF6E8F4E.toInt(), 0xFFD8D2C8.toInt(), 0xFF2B2B2B.toInt(), 0xFF101010.toInt(), 0xFFC9803A.toInt(), 0xFF3F6C8E.toInt(), 0xFF8E3B3B.toInt(), 0xFF4E7F73.toInt(), 0xFFB9A26A.toInt())
        others.forEachIndexed { i, col ->
            save(d, "song-$i") { c, s -> if (i % 2 == 0) sunCover(c, s, col, mix(col, 0xFFFFFFFF.toInt(), 0.55f), mix(col, 0xFF000000.toInt(), 0.6f)) else waveCover(c, s, col, mix(col, 0xFFFFFFFF.toInt(), 0.6f)) }
        }
        val tones = intArrayOf(0xFF9A9A9A.toInt(), 0xFFC7B299.toInt(), 0xFF6F8796.toInt(), 0xFF3E3A36.toInt(), 0xFF7E9A6A.toInt(), 0xFFB5865E.toInt(), 0xFF56657A.toInt())
        tones.forEachIndexed { i, col -> save(d, "artist-$i") { c, s -> person(c, s, col) } }
        save(d, "me") { c, s -> person(c, s, 0xFF2F5D62.toInt()) }
        File(d, "done-v3").writeText("1")
    }

    private fun save(dir: File, name: String, paint: (Canvas, Float) -> Unit) {
        val side = 600
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        paint(Canvas(bmp), side.toFloat())
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
    }

    private fun mix(a: Int, b: Int, t: Float): Int = RecapColors.mix(a, b, t)

    /** A grey sea photo: a pale sky, a darker sea line, a beach and a dark shape on it (black and white). */
    private fun bwCover(c: Canvas, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, s * 0.55f, 0xFFE9E9E9.toInt(), 0xFFB9B9B9.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s * 0.55f, p)
        p.shader = null
        p.color = 0xFF7A7A7A.toInt()
        c.drawRect(0f, s * 0.55f, s, s * 0.62f, p)
        p.shader = LinearGradient(0f, s * 0.62f, 0f, s, 0xFFA6A6A6.toInt(), 0xFF5E5E5E.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, s * 0.62f, s, s, p)
        p.shader = null
        p.color = 0xFF1E1E1E.toInt()
        c.drawRoundRect(RectF(s * 0.30f, s * 0.60f, s * 0.70f, s * 0.70f), s * 0.03f, s * 0.03f, p)
        val fig = Path()
        fig.moveTo(s * 0.44f, s * 0.60f)
        fig.lineTo(s * 0.47f, s * 0.47f)
        fig.lineTo(s * 0.40f, s * 0.43f)
        fig.lineTo(s * 0.58f, s * 0.42f)
        fig.lineTo(s * 0.52f, s * 0.47f)
        fig.lineTo(s * 0.55f, s * 0.60f)
        fig.close()
        c.drawPath(fig, p)
        c.drawCircle(s * 0.495f, s * 0.40f, s * 0.025f, p)
    }

    private fun sunCover(c: Canvas, s: Float, ground: Int, sun: Int, deep: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, s, ground, deep, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s, s, p)
        p.shader = null
        p.color = sun
        c.drawCircle(s * 0.5f, s * 0.52f, s * 0.22f, p)
        p.color = deep
        for (i in 0 until 4) c.drawRect(0f, s * (0.58f + i * 0.07f), s, s * (0.61f + i * 0.07f), p)
    }

    private fun waveCover(c: Canvas, s: Float, ground: Int, line: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = ground
        c.drawRect(0f, 0f, s, s, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.018f
        p.color = line
        for (k in 0 until 7) {
            val path = Path()
            val y0 = s * (0.22f + k * 0.09f)
            path.moveTo(-10f, y0)
            var x = 0f
            while (x <= s + 20f) {
                path.lineTo(x, y0 + kotlin.math.sin((x / s) * 6.28f * 1.5f + k) * s * 0.03f)
                x += 8f
            }
            c.drawPath(path, p)
        }
    }

    /** A head and shoulders on a flat ground. */
    private fun person(c: Canvas, s: Float, ground: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = ground
        c.drawRect(0f, 0f, s, s, p)
        p.color = mix(ground, 0xFF14110E.toInt(), 0.62f)
        c.drawCircle(s * 0.5f, s * 0.40f, s * 0.17f, p)
        c.drawOval(RectF(s * 0.16f, s * 0.62f, s * 0.84f, s * 1.30f), p)
    }

    // ---- data ------------------------------------------------------------------------------------------------------

    private fun at(date: LocalDate, hour: Int, minute: Int = 0): Long = date.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private class S(val id: String, val title: String, val artist: String, val pic: String?, val plays: Int, val ms: Long, val energy: Float?)

    fun of(context: Context, data: String, cover: String, who: String, noGenre: Boolean = false): Sample {
        val year = LocalDate.now().year
        val top: String? = if (cover == "none") null else url(context, "cover-$cover")
        fun pic(name: String): String? = if (cover == "none") null else url(context, name)
        val songs: List<S>
        val artists: List<Triple<String, String?, Long>>
        val plays = ArrayList<RecapPlay>()
        val totalSongs: Int
        val totalArtists: Int
        when (data) {
            "big", "long" -> {
                val long = data == "long"
                val titles =
                    if (long) {
                        listOf(
                            "Sebuah Lagu dengan Judul yang Sangat Panjang Sekali (Versi Akustik Live)",
                            "Pulang ke Rumah Sebelum Hujan Turun di Kota Ini",
                            "Langit Biru Muda (Versi Akustik Panjang Sekali)",
                            "Midnight Ferry Across the Northern Harbour Lights",
                            "Catatan Kecil",
                            "Jalan Pulang", "Kopi Pagi", "Hujan Bulan Juni", "Rumah", "Selamat Tinggal",
                        )
                    } else {
                        listOf("Langit Sore di Kota Lama", "Pulang ke Utara", "Kopi Pagi", "Hujan Bulan Juni", "Jalan Pulang", "Rumah Kaca", "Senandung", "Lampu Kota", "Pelan-Pelan", "Satu Hari Lagi")
                    }
                val names =
                    if (long) {
                        listOf("Orkes Keroncong Bintang Timur dan Kawan Kawan", "Penyanyi dengan Nama Panjang", "Duo Senja", "Nara", "Lembayung", "Arunika", "Sore Hari")
                    } else {
                        listOf("Rumah Senja", "Nara", "Sore Hari", "Arunika", "Lembayung", "Duo Senja", "Kirana")
                    }
                val energies = floatArrayOf(0.66f, 0.71f, 0.30f, 0.45f, 0.62f, 0.25f, 0.70f, 0.50f, 0.64f, 0.33f)
                songs = titles.mapIndexed { i, t ->
                    val ms = (1480L - i * 105L) * 60_000L
                    S("big$i", t, names[i % names.size], if (i == 0) top else pic("song-${i % 9}"), (ms / 210_000L).toInt(), ms, energies[i])
                }
                artists = names.mapIndexed { i, n -> Triple(n, pic("artist-$i"), (2400L - i * 260L) * 60_000L) }
                totalSongs = 312
                totalArtists = 85
                // plays over the whole year so far: busiest in October, evenings, a 23-day run in Oct-Nov
                val weights = intArrayOf(820, 640, 900, 1100, 760, 980, 1300, 1240, 1500, 2140, 1720, 60)
                val today = LocalDate.now()
                for (m in 1..12) {
                    val first = LocalDate.of(year, m, 1)
                    if (first.isAfter(today)) break
                    val minutes = weights[m - 1]
                    val days = if (m == 12) 1 else first.lengthOfMonth()
                    var left = minutes.toLong()
                    var k = 0
                    while (left > 0) {
                        val day = first.plusDays((k * 7L) % days)
                        if (day.isAfter(today)) {
                            k++
                            continue
                        }
                        val s = songs[k % songs.size]
                        val len = minOf(left, 4L)
                        plays += RecapPlay(s.id, at(day, if (k % 5 == 0) 8 else if (k % 3 == 0) 16 else 21, k % 50), len * 60_000L)
                        left -= len
                        k++
                    }
                }
                // the busiest day with one song on repeat
                val busy = LocalDate.of(year, 10, 18)
                repeat(9) { plays += RecapPlay(songs[0].id, at(busy, 20, it * 5), 4 * 60_000L) }
            }
            "tiny" -> {
                songs = listOf(S("tiny0", "About You", "The 1975", top, 1, 5 * 60_000L, null), S("tiny1", "Robbers", "The 1975", pic("song-2"), 1, 4 * 60_000L, null))
                artists = listOf(Triple("The 1975", pic("artist-0"), 9 * 60_000L))
                totalSongs = 2
                totalArtists = 1
                val day = LocalDate.of(year, 11, 29)
                plays += RecapPlay("tiny0", at(day, 21), 5 * 60_000L)
                plays += RecapPlay("tiny1", at(day, 21, 6), 4 * 60_000L)
            }
            else -> {
                // the owner's real recap of beta 56: 36 minutes, 10 songs, 7 artists, three days in a row, one month
                val list =
                    listOf(
                        Triple("About You", "The 1975", 326),
                        Triple("What If I Call", "Alex Crichton", 300),
                        Triple("back to friends", "sombr", 280),
                        Triple("Robbers", "The 1975", 254),
                        Triple("No. 1 Party Anthem", "Arctic Monkeys", 243),
                        Triple("End of Beginning", "Djo", 159),
                        Triple("Do I Wanna Know?", "Arctic Monkeys", 180),
                        Triple("Somebody Else", "The 1975", 150),
                        Triple("Bags", "Clairo", 140),
                        Triple("Seasons", "wave to earth", 130),
                    )
                val energies = floatArrayOf(0.30f, 0.62f, 0.64f, 0.66f, 0.29f, 0.70f, 0.60f, 0.45f, 0.42f, 0.69f)
                songs = list.mapIndexed { i, (t, a, sec) -> S("own$i", t, a, if (i == 0) top else pic("song-${i % 9}"), 1, sec * 1000L, energies[i]) }.sortedByDescending { it.ms }
                val names = listOf("The 1975", "Arctic Monkeys", "Alex Crichton", "sombr", "Djo", "Clairo", "wave to earth")
                artists = names.mapIndexed { i, n -> Triple(n, pic("artist-$i"), (900L - i * 110L) * 1000L) }
                totalSongs = 10
                totalArtists = 7
                val first = LocalDate.of(year, 11, 27)
                list.forEachIndexed { i, (_, _, sec) -> plays += RecapPlay("own$i", at(first.plusDays((i % 3).toLong()), 21, i * 4), sec * 1000L) }
            }
        }
        val totalMs = plays.sumOf { it.ms }
        val entities = songs.map { s -> SongEntity(id = s.id, title = s.title, artistNames = s.artist, thumbnailUrl = s.pic) }
        val ranked = Rankings(
            songs = songs.mapIndexed { i, s -> RankedSong(entities[i], s.plays, s.ms, listOf(s.artist), null) },
            artists = artists.mapIndexed { i, (n, p, ms) -> RankedArtist("a$i", null, n, p, (ms / 200_000L).toInt().coerceAtLeast(1), ms) },
            albums = emptyList(),
            totalMs = totalMs,
            songCount = totalSongs,
            artistCount = totalArtists,
        )
        val energy = songs.associate { it.id to it.energy }
        val from = LocalDate.of(year, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val facts = RecapFigures.compute(plays, PeriodKind.YEAR, year, from, Long.MAX_VALUE, System.currentTimeMillis(), ZoneId.systemDefault()) { energy[it] }
        val daySong = facts.daySongId?.let { id -> entities.firstOrNull { it.id == id } }
        val name = when (who) {
            "none" -> null
            "long" -> "Alexandria Kusumawardhani Putri"
            else -> "Dapz.Dev"
        }
        val photo = if (who == "photo" || who == "long") url(context, "me") else null
        // b58: the genres a sample would get (the owner's own: The 1975, Arctic Monkeys, Djo, Clairo, wave to earth)
        val genres =
            if (noGenre) RecapGenreResult.NONE else when (data) {
                "big", "long" -> RecapGenreResult(listOf(GenreShare(Genre.POP_ID, 46), GenreShare(Genre.INDIE, 31), GenreShare(Genre.DANGDUT, 12)), 0.8f, 4)
                "tiny" -> RecapGenreResult(listOf(GenreShare(Genre.INDIE, 100)), 1f, 1)
                else -> RecapGenreResult(listOf(GenreShare(Genre.INDIE, 58), GenreShare(Genre.ROCK, 24), GenreShare(Genre.POP, 18)), 0.86f, 3)
            }
        return Sample(ranked, RecapExtra(facts, daySong), year.toString(), "Recap kamu $year", name, photo, genres)
    }
}
