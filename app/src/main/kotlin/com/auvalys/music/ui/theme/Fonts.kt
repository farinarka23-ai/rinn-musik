package com.auvalys.music.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.auvalys.music.R

/**
 * The bundled fonts (fresh copies of the variable fonts from the Google Fonts repository, SIL OFL 1.1). Chips are named
 * after the real font. The default is Inter, the SF Pro look-alike the old Auralys screens show, in heavy weights.
 */
/**
 * The fonts of Tema & Warna > Font, in the old chip order with the old chip names (look-alike names of the iOS fonts);
 * [note] is the grey line under the chips naming the real font. "Default" is Plus Jakarta Sans, the font of Auvalys.
 * Ids are stored in the settings and never change.
 */
enum class AppFont(val id: String, val label: String, val res: Int?, val chip: String, val note: String) {
    DEFAULT("default", "Plus Jakarta Sans", R.font.plus_jakarta_sans, "Default", "Plus Jakarta Sans, the font of Auvalys"),
    INTER("inter", "Inter", R.font.inter, "iOS (SF Pro)", "Inter, the closest open font to San Francisco"),
    NUNITO("nunito", "Nunito", R.font.nunito, "iOS Rounded", "Nunito, a rounded font like SF Pro Rounded"),
    ARIMO("arimo", "Arimo", R.font.arimo, "Helvetica", "Arimo, metric-compatible with Helvetica"),
    ALBERT_SANS("albert_sans", "Albert Sans", R.font.albert_sans, "Helvetica Neue", "Albert Sans, close to Helvetica Neue"),
    NUNITO_SANS("nunito_sans", "Nunito Sans", R.font.nunito_sans, "Avenir Next", "Nunito Sans, close to Avenir Next"),
    JOST("jost", "Jost", R.font.jost, "Futura", "Jost, a geometric font like Futura"),
    FIGTREE("figtree", "Figtree", R.font.figtree, "SF Compact", "Figtree, close to SF Compact"),
    NEWSREADER("newsreader", "Newsreader", R.font.newsreader, "New York", "Newsreader, a serif like New York"),
    GELASIO("gelasio", "Gelasio", R.font.gelasio, "Georgia", "Gelasio, metric-compatible with Georgia"),
    PLAYFAIR("playfair", "Playfair Display", R.font.playfair_display, "Playfair", "Playfair Display"),
    SPACE_GROTESK("space_grotesk", "Space Grotesk", R.font.space_grotesk, "Space Grotesk", "Space Grotesk"),
    RUBIK("rubik", "Rubik", R.font.rubik, "Rubik", "Rubik"),
    DM_SANS("dm_sans", "DM Sans", R.font.dm_sans, "DM Sans", "DM Sans"),
    JETBRAINS_MONO("jetbrains_mono", "JetBrains Mono", R.font.jetbrains_mono, "Menlo (SF Mono)", "JetBrains Mono, a monospaced font like SF Mono"),
    CAVEAT("caveat", "Caveat", R.font.caveat, "Noteworthy", "Caveat, a handwritten font like Noteworthy"),
    SYSTEM("system", "", null, "System", "Your phone's own font"),
    ;

    companion object {
        /** "plus_jakarta_sans" was the id of the Plus Jakarta Sans chip while Inter was the default. */
        fun of(id: String): AppFont = if (id == "plus_jakarta_sans") DEFAULT else entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

private val families = HashMap<AppFont, FontFamily>()

/** A font family covering weights 100-900 of one variable font file. A broken font falls back to the default. */
@OptIn(ExperimentalTextApi::class)
fun fontFamilyOf(font: AppFont): FontFamily {
    val res = font.res ?: return FontFamily.Default
    return families.getOrPut(font) {
        runCatching {
            FontFamily(
                (1..9).map { step ->
                    val w = step * 100
                    Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
                },
            )
        }.getOrElse { if (font == AppFont.DEFAULT) FontFamily.Default else fontFamilyOf(AppFont.DEFAULT) }
    }
}
