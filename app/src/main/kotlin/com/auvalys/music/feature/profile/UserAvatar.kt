package com.auvalys.music.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.auvalys.music.feature.social.Avatars
import com.auvalys.music.feature.temu.TemuLook

/** The letter and the colour of a person without a photo (pure, tested). */
internal object AvatarLetters {
    /** The first letter or digit of [name], upper case; "?" when it has none. */
    fun initial(name: String): String {
        val t = name.trim().removePrefix("@")
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp)).uppercase(java.util.Locale.ROOT)
            i += Character.charCount(cp)
        }
        return "?"
    }

    /** The palette index of [seed] among [count] colours: the same person gets the same colour everywhere. */
    fun colorIndex(seed: String, count: Int): Int = if (count <= 0) 0 else (seed.hashCode() and 0x7fffffff) % count

    /** Request sizes in px, so the same photo at nearby sizes shares one decoded copy. */
    fun requestPx(px: Int): Int =
        when {
            px <= 96 -> 96
            px <= 192 -> 192
            px <= 320 -> 320
            else -> 512
        }
}

/**
 * Debug samples only (the profile sample screen of the debug build): maps a cleaned photo link to a local picture, so
 * sample profiles show photos without a server. Null everywhere else (the app never provides it).
 */
internal val LocalAvatarSample: ProvidableCompositionLocal<((String) -> Any?)?> = staticCompositionLocalOf { null }

/**
 * A person's round photo (DENGAR-BERSAMA-2.md 3.1): the photo from [url] when there is one (Coil, a request sized to
 * the circle, a short crossfade; only links of the app's server are loaded, see [Avatars]), else the first letter of
 * [name] on a flat colour. The letter stays under the photo, so a photo that cannot load shows the letter. [seed]
 * picks the colour (the user's id where it is known; else the name); [color] sets it instead (a Titik Temu member's
 * colour). Shared by the account, the chats, the rooms and Titik Temu.
 */
@Composable
internal fun UserAvatar(name: String, url: String?, size: Dp, modifier: Modifier = Modifier, seed: String? = null, color: Color? = null) {
    val clean = remember(url) { Avatars.clean(url) }
    val own = remember(seed, name) { TemuLook.colorAt(AvatarLetters.colorIndex(seed ?: name, TemuLook.palette.size)) }
    val fill = color ?: own
    val letter = remember(name) { AvatarLetters.initial(name) }
    val density = LocalDensity.current
    Box(modifier.size(size).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
        // the letter keeps to its circle whatever the system font size is
        val scale = density.fontScale
        Text(
            letter,
            style = TextStyle(fontSize = (size.value * 0.42f / scale).sp, lineHeight = (size.value * 0.5f / scale).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            color = TemuLook.ink(fill),
            maxLines = 1,
        )
        if (clean != null) {
            val context = LocalContext.current
            val px = AvatarLetters.requestPx(with(density) { size.roundToPx() })
            val sample = LocalAvatarSample.current
            val request = remember(clean, px, sample) { ImageRequest.Builder(context).data(sample?.invoke(clean) ?: clean).size(px).crossfade(180).build() }
            AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}
