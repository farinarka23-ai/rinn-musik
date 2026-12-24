package com.auvalys.music.feature.appearance

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.auvalys.music.R

/**
 * The owner's 20 launcher icons, each an activity-alias of the main screen (see AndroidManifest.xml), plus the hidden
 * solid-colour Default used when "Dynamic icon colors" is off. Switching enables the new alias before disabling the
 * others, so the app never disappears from the launcher.
 */
object LauncherIcons {
    class Icon(val id: String, val alias: String, val label: Int, val mipmap: Int)

    val all: List<Icon> =
        listOf(
            Icon("default", "LauncherDefault", R.string.look_icon_default, R.mipmap.ic_launcher),
            Icon("night", "LauncherNight", R.string.look_icon_night, R.mipmap.ic_launcher_night),
            Icon("glass", "LauncherGlass", R.string.look_icon_glass, R.mipmap.ic_launcher_glass),
            Icon("gold", "LauncherGold", R.string.look_icon_gold, R.mipmap.ic_launcher_gold),
            Icon("forest", "LauncherForest", R.string.look_icon_forest, R.mipmap.ic_launcher_forest),
            Icon("ocean", "LauncherOcean", R.string.look_icon_ocean, R.mipmap.ic_launcher_ocean),
            Icon("senja", "LauncherSenja", R.string.look_icon_senja, R.mipmap.ic_launcher_senja),
            Icon("piringan", "LauncherPiringan", R.string.look_icon_piringan, R.mipmap.ic_launcher_piringan),
            Icon("neon", "LauncherNeon", R.string.look_icon_neon, R.mipmap.ic_launcher_neon),
            Icon("gema", "LauncherGema", R.string.look_icon_gema, R.mipmap.ic_launcher_gema),
            Icon("bintang", "LauncherBintang", R.string.look_icon_bintang, R.mipmap.ic_launcher_bintang),
            Icon("aurora", "LauncherAurora", R.string.look_icon_aurora, R.mipmap.ic_launcher_aurora),
            Icon("sakura", "LauncherSakura", R.string.look_icon_sakura, R.mipmap.ic_launcher_sakura),
            Icon("mono", "LauncherMono", R.string.look_icon_mono, R.mipmap.ic_launcher_mono),
            Icon("kopi", "LauncherKopi", R.string.look_icon_kopi, R.mipmap.ic_launcher_kopi),
            Icon("ruby", "LauncherRuby", R.string.look_icon_ruby, R.mipmap.ic_launcher_ruby),
            Icon("matcha", "LauncherMatcha", R.string.look_icon_matcha, R.mipmap.ic_launcher_matcha),
            Icon("lavender", "LauncherLavender", R.string.look_icon_lavender, R.mipmap.ic_launcher_lavender),
            Icon("mewah", "LauncherMewah", R.string.look_icon_mewah, R.mipmap.ic_launcher_mewah),
            Icon("cair", "LauncherCair", R.string.look_icon_cair, R.mipmap.ic_launcher_cair),
        )

    /** The solid-colour Default (no themed version). */
    private const val STATIC_ALIAS = "LauncherDefaultStatic"

    private fun component(context: Context, alias: String) = ComponentName(context.packageName, "com.auvalys.music.$alias")

    /** Which alias should be the launcher entry for [id] and the dynamic-colour switch. */
    /** Name of the launcher icon [id] ("Bawaan" when unknown). */
    fun labelOf(id: String): Int = (all.firstOrNull { it.id == id } ?: all.first()).label

    fun aliasFor(id: String, dynamicColors: Boolean): String {
        val icon = all.firstOrNull { it.id == id } ?: all.first()
        return if (icon.id == "default" && !dynamicColors) STATIC_ALIAS else icon.alias
    }

    /** Switches the launcher entry. Safe to call repeatedly; failures are swallowed (the old icon stays). */
    fun apply(context: Context, id: String, dynamicColors: Boolean) {
        val pm = context.packageManager
        val target = aliasFor(id, dynamicColors)
        fun enabled(alias: String): Boolean {
            val state = pm.getComponentEnabledSetting(component(context, alias))
            return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && alias == "LauncherDefault")
        }
        runCatching {
            // the new entry first, so the app is never missing from the launcher
            if (!enabled(target)) {
                pm.setComponentEnabledSetting(component(context, target), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
            for (alias in all.map { it.alias } + STATIC_ALIAS) {
                if (alias != target && enabled(alias)) {
                    pm.setComponentEnabledSetting(component(context, alias), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                }
            }
        }
    }
}
