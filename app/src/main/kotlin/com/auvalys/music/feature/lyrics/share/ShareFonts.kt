package com.auvalys.music.feature.lyrics.share

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import com.auvalys.music.feature.appearance.LookPrefs
import com.auvalys.music.feature.lyrics.LyricsFonts
import com.auvalys.music.graph
import com.auvalys.music.ui.theme.AppFont
import com.auvalys.music.ui.theme.fontFamilyOf

/**
 * The fonts of the share editors. A share font is a bundled font's resource name ("inter", "plus_jakarta_sans"), or null
 * for the phone's font. The default is the font of the app's lyrics view (Tema & Warna > Font), so a share looks like
 * the app; the pull-down lists it first when it is not one of [FONTS]. Names in the pull-down are drawn in their own
 * font with the same variable-font instances the export uses ([ShareCardRenderer.applyFont]).
 */
internal object ShareFonts {
    private val names = HashMap<AppFont, String?>()

    /** The resource name of [font]'s file (null for the phone's font). */
    fun nameOf(context: Context, font: AppFont): String? =
        synchronized(names) { names.getOrPut(font) { font.res?.let { runCatching { context.resources.getResourceEntryName(it) }.getOrNull() } } }

    /** The font of the app's lyrics view, as a share font. */
    fun appDefault(context: Context): String? = nameOf(context, AppFont.of(runCatching { context.graph.prefs.now(LookPrefs.Font) }.getOrDefault("default")))

    /** The app's font entry of a share font (null when it is not one of them). */
    fun appFontOf(context: Context, name: String?): AppFont? = if (name == null) AppFont.SYSTEM else AppFont.entries.firstOrNull { it.res != null && nameOf(context, it) == name }

    /** The pull-down's fonts: the app's font first when the list does not have it. */
    fun choices(appDefault: String?): List<String?> {
        val listed = FONTS.map { it.second }
        return if (appDefault in listed) listed else listOf(appDefault) + listed
    }

    /** [name] as a Compose font family (the same file and weights as the export). */
    @Composable
    fun family(name: String?): FontFamily {
        val context = LocalContext.current
        return remember(name) { appFontOf(context, name)?.let { fontFamilyOf(it) } ?: name?.let { LyricsFonts.byName(context, it) } ?: FontFamily.Default }
    }

    /** The label of a font that is not in [FONTS]: its real name. */
    fun plainLabel(context: Context, name: String?): String = appFontOf(context, name)?.label?.takeIf { it.isNotEmpty() } ?: name.orEmpty()
}
