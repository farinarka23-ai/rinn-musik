package com.auvalys.music.feature.explore

import android.content.Context
import com.auvalys.music.AppGraph
import com.auvalys.music.core.feature.Feature
import com.auvalys.music.core.feature.FeatureScreen
import com.auvalys.music.core.feature.SettingsPage
import com.auvalys.engine.net.YtLocale
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

/** Moods, browse pages, charts, new releases, search results page and the "Language and content" settings. */
object ExploreFeature : Feature {
    override val id = "explore"

    override fun screens(): Map<String, FeatureScreen> = ExploreScreens.all

    override fun settingsPages(): List<SettingsPage> = listOf(GeneralSettingsPage)

    override fun onAppStart(context: Context, graph: AppGraph) {
        val prefs = graph.prefs
        // the very first requests (Home is fetched while the splash plays) already go out in the right language
        runCatching { graph.youtube.innerTube.locale = localeFor(prefs.now(ContentPrefs.Language), prefs.now(ContentPrefs.Country)) }
        graph.scope.launch {
            combine(prefs.flow(ContentPrefs.Language), prefs.flow(ContentPrefs.Country)) { l, c -> l to c }.collect { (l, c) ->
                graph.youtube.innerTube.locale = localeFor(l, c)
            }
        }
        graph.scope.launch {
            // there is no proxy setting any more and every request goes out directly; what an older version stored for
            // it (a password too) is deleted, also when an older backup brought it back
            val stored = prefs.snapshot.filterNotNull().first().asMap().keys.map { it.name }.toSet()
            for (key in RETIRED_PROXY_KEYS) if (key in stored) prefs.set(com.auvalys.music.core.settings.Pref.optString(key), null)
        }
    }

    /**
     * YouTube's language and country: the settings, else the phone's, else English / US. The phone's language comes
     * from its BCP 47 tag, so Android's old codes ("in" for Indonesian, "iw", "ji") become the ones YouTube knows;
     * Chinese keeps its script or region ("zh-TW").
     */
    fun localeFor(language: String, country: String): YtLocale {
        val sys = Locale.getDefault()
        val tag = sys.toLanguageTag()
        val phone = if (tag.startsWith("zh")) tag else tag.substringBefore('-')
        val hl = language.ifEmpty { phone.takeIf { it.isNotBlank() && it != "und" } ?: "en" }.let { LEGACY[it] ?: it }
        val gl = country.ifEmpty { sys.country.takeIf { it.length == 2 } ?: "US" }.uppercase()
        return YtLocale(hl, gl)
    }

    private val LEGACY = mapOf("in" to "id", "iw" to "he", "ji" to "yi")

    /** Keys of the removed proxy setting. */
    private val RETIRED_PROXY_KEYS =
        listOf("content_proxy_enabled", "content_proxy_type", "content_proxy_address", "content_proxy_auth", "content_proxy_user", "content_proxy_password")
}
