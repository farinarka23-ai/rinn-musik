package com.auvalys.music.feature.ambient

import android.content.Context
import android.content.Intent
import com.auvalys.music.R
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.PlayerAction
import com.auvalys.music.feature.spotify.ConnectIcons

/** Seams the Look feature sets; the default is the Glass display style (the app's default). */
object AmbientHooks {
    @Volatile var glass: () -> Boolean = { true }
}

/**
 * Ambient mode (FEATURES.md section 21): a calm full-screen view of what is playing, opened from the player. The
 * player menu (Look feature) can call [open]; until then a player action opens it.
 */
object AmbientFeature : Feature {
    override val id: String = "ambient"

    fun open(context: Context) {
        runCatching {
            context.startActivity(Intent(context, AmbientActivity::class.java).addFlags(if (context is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun playerActions(): List<PlayerAction> =
        listOf(PlayerAction(id = "ambient", icon = ConnectIcons.Ambient, label = R.string.ambient_open) { ctx -> open(ctx.context) })
}
