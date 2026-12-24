package com.auvalys.music.feature.you

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.graph
import com.auvalys.music.playback.PlayerConnection
import com.auvalys.music.ui.components.ItemActions
import com.auvalys.music.ui.nav.Entry
import com.auvalys.music.ui.nav.Route

/** How the samples call the recap (developer samples only). */
internal object RecapSampleHooks {
    private fun who(s: RecapSamples.Sample) = RecapIdentity(s.name, s.photo)

    /** The story of a sample, from [page] (its clock held) or from the start, showing [character] when given. */
    @Composable
    fun Story(s: RecapSamples.Sample, page: RecapPageKind?, character: RecapCharacter?, onClose: () -> Unit) {
        val context = LocalContext.current
        val v = androidx.compose.runtime.produceState<RecapV6?>(null) { value = v6(context, s, character) }.value ?: return
        val start = page?.let { k -> pagesOf(v).indexOf(k).takeIf { it >= 0 }?.let { it to true } }
        CompositionLocalProvider(LocalRecapIdentity provides who(s), LocalRecapStoryStart provides start) {
            RecapStoryDialog(v, s.label, onClose)
        }
    }

    /** The Rekap page with the sample for every period chip (no player actions, no navigation). */
    @Composable
    fun Page(s: RecapSamples.Sample) {
        val context = LocalContext.current
        val player = remember { PlayerConnection(context) }
        DisposableEffect(Unit) { onDispose { player.release() } }
        val scope =
            remember {
                ScreenScope(
                    context.graph,
                    player,
                    ItemActions({ _, _ -> }, {}, {}, {}),
                    emptyMap(),
                    {},
                    { (context as? Activity)?.finish() },
                    Entry(Route.Feature("recap")),
                    PaddingValues(bottom = 24.dp),
                )
            }
        val sample: (RecapPeriod) -> Triple<Rankings, RecapExtra, RecapGenreResult> = { _ -> Triple(s.r, s.extra, s.genres) }
        CompositionLocalProvider(LocalRecapIdentity provides who(s), LocalRecapSample provides sample) { RecapScreen(scope) }
    }

    /** The v6 recap of a sample: the cover's family, the sample's genres, the picked character (or [character]). */
    suspend fun v6(context: Context, s: RecapSamples.Sample, character: RecapCharacter?): RecapV6 {
        val family = RecapPoster.familyOf(context, s.r)
        val v = RecapV6.of(s.r, s.extra, s.period, who(s), family, s.genres)
        if (character == null || character == v.persona.character) return v
        return RecapV6(v.r, v.facts, v.period, v.who, v.palette, v.genres, forced(character, v.facts))
    }

    /** A character shown for the samples, with a plausible why line. */
    private fun forced(c: RecapCharacter, f: RecapFacts): RecapPersona =
        when (c) {
            RecapCharacter.OWL -> RecapPersona(c, PersonaWhy.NIGHT, percent = 72)
            RecapCharacter.ROOSTER -> RecapPersona(c, PersonaWhy.MORNING, percent = 44)
            RecapCharacter.BEE -> RecapPersona(c, PersonaWhy.DAYTIME, percent = 63)
            RecapCharacter.ELEPHANT -> RecapPersona(c, PersonaWhy.TOP_SONG, count = 48)
            RecapCharacter.BUTTERFLY -> RecapPersona(c, PersonaWhy.VARIETY, count = 312, count2 = 85)
            RecapCharacter.DOLPHIN -> RecapPersona(c, PersonaWhy.GENRES, count = 5)
            RecapCharacter.DRAGON -> RecapPersona(c, PersonaWhy.SESSION, ms = 192 * 60_000L)
            RecapCharacter.GARUDA -> RecapPersona(c, PersonaWhy.STREAK, count = 23)
            RecapCharacter.TURTLE -> RecapPersona(c, PersonaWhy.DAYS, count = 41, count2 = 60)
            RecapCharacter.LION -> RecapPersona(c, PersonaWhy.UPBEAT, percent = 61)
            RecapCharacter.DEER -> RecapPersona(c, PersonaWhy.CALM, percent = 58)
            RecapCharacter.CAT -> RecapPersona(c, PersonaWhy.HOUR, count = if (f.peakHour >= 0) f.peakHour else 21)
        }

    /** Every character's emblem cut into a disc of the palette's brights, at 92 dp and at 48 dp, with its name (b58 characters sheet). */
    @Composable
    fun Emblems() {
        val context = LocalContext.current
        val pal = RecapPalette.Default
        val black = Color(pal.black)
        val white = Color(pal.white)
        Column(Modifier.fillMaxSize().background(black).windowInsetsPadding(WindowInsets.systemBars).padding(horizontal = 8.dp, vertical = 12.dp)) {
            RecapCharacter.entries.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    row.forEach { c ->
                        val bright = pal.bright(c.ordinal)
                        val colors = EmblemColors(Color(bright), Color(pal.on(bright)), Color(pal.on(bright)), Color(bright))
                        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Canvas(Modifier.size(92.dp)) { with(RecapEmblem) { drawEmblem(c, colors, Offset.Zero, size.minDimension) } }
                                Spacer(Modifier.width(10.dp))
                                Canvas(Modifier.size(48.dp)) { with(RecapEmblem) { drawEmblem(c, colors, Offset.Zero, size.minDimension) } }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(RecapPersonaText.name(context, c), style = RecapDisplay.style(17), color = white, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
