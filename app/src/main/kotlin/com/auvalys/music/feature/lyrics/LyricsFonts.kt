package com.auvalys.music.feature.lyrics

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily

/**
 * Fonts bundled by the app's theme (res/font/<name>.ttf, added by the look feature), found by name at run time so
 * lyrics screens never ship a second copy. Missing fonts give null (the caller falls back to the default font).
 * Names used: inter, nunito, playfair_display, newsreader, space_grotesk, rubik, dm_sans, caveat.
 */
object LyricsFonts {
    private val cache = HashMap<String, FontFamily?>()

    @SuppressLint("DiscouragedApi")
    fun byName(context: Context, name: String): FontFamily? =
        synchronized(cache) {
            cache.getOrPut(name) {
                val id = context.resources.getIdentifier(name, "font", context.packageName)
                if (id == 0) null else runCatching { FontFamily(Font(id)) }.getOrNull()
            }
        }
}
