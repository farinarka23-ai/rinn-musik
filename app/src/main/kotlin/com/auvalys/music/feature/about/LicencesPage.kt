package com.auvalys.music.feature.about

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.auvalys.music.R
import com.auvalys.music.core.feature.ScreenScope
import com.auvalys.music.core.feature.SettingsScope
import com.auvalys.music.ui.nav.Route
import com.auvalys.music.ui.settings.SettingsPageScaffold
import com.auvalys.music.ui.settings.SettingsRow
import com.auvalys.music.ui.settings.SettingsSection
import com.auvalys.music.ui.settings.rowSubStyle
import com.auvalys.music.ui.theme.Au
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * "Lisensi sumber terbuka" (docs/LICENCES-AUDIT.md): every third-party component of the APK with its licence, and the
 * full notices of one component on its own page. Both read the notices file the build writes from app/licenses
 * (assets/licenses/NOTICES.txt and its index.json), so the page always shows what is really in the APK.
 */
internal object LicencesPage {
    const val SCREEN = "about_licence"
    private const val ARG_ID = "id"

    class Item(val id: String, val name: String, val group: String, val licence: String, val libraries: Int, val start: Int, val end: Int, val shared: List<String>)

    class Notices(val text: String, val items: List<Item>, val texts: Map<String, IntRange>)

    /** The groups of the list, in the order shown, with their titles. */
    private val groups =
        listOf(
            "library" to R.string.look_licences_libraries,
            "icons" to R.string.look_licences_icons,
            "font" to R.string.look_licences_fonts,
            "data" to R.string.look_licences_data,
        )

    @Volatile private var cache: Notices? = null

    private fun load(context: Context): Notices? =
        cache ?: runCatching {
            val text = context.assets.open("licenses/NOTICES.txt").bufferedReader().use { it.readText() }
            val index = JSONObject(context.assets.open("licenses/index.json").bufferedReader().use { it.readText() })
            val comps = index.getJSONArray("components")
            val items =
                (0 until comps.length()).map { i ->
                    val o = comps.getJSONObject(i)
                    val shared = o.getJSONArray("shared")
                    Item(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        group = o.getString("group"),
                        licence = o.getString("licence"),
                        libraries = o.optInt("libraries"),
                        start = o.getInt("start"),
                        end = o.getInt("end"),
                        shared = (0 until shared.length()).map { shared.getString(it) },
                    )
                }
            val texts = index.getJSONObject("texts")
            val ranges = texts.keys().asSequence().associateWith { k -> texts.getJSONObject(k).let { it.getInt("start") until it.getInt("end") } }
            Notices(text, items, ranges)
        }.getOrNull()?.also { cache = it }

    /** The list, opened from the last row of "Tentang". */
    @Composable
    fun Content(scope: SettingsScope) {
        val context = LocalContext.current
        val c = Au.colors
        val notices by produceState(cache) { if (value == null) value = withContext(Dispatchers.IO) { load(context) } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = scope.screen.bottomPadding.calculateBottomPadding())) {
            com.auvalys.music.ui.settings.SettingsHeaderFirst()
            Text(stringResource(R.string.look_licences_intro), style = rowSubStyle(), color = c.muted, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp))
            val n = notices
            if (n != null) {
                for ((group, title) in groups) {
                    val items = n.items.filter { it.group == group }
                    if (items.isEmpty()) continue
                    SettingsSection(title) {
                        for (item in items) {
                            val sub = if (item.libraries > 1) stringResource(R.string.look_licences_count, item.licence, item.libraries) else item.licence
                            SettingsRow(item.name, subtitle = sub, onClick = { scope.screen.open(Route.Feature(SCREEN, mapOf(ARG_ID to item.id))) })
                        }
                    }
                }
                Text(stringResource(R.string.look_licences_trademarks), style = Au.type.caption, color = c.faint, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 20.dp))
            }
            Spacer(Modifier.height(48.dp))
        }
    }

    /** One component: its section of the notices file, then the full licence texts it refers to. */
    @Composable
    fun TextScreen(scope: ScreenScope) {
        val context = LocalContext.current
        val c = Au.colors
        val id = scope.args[ARG_ID]
        val notices by produceState(cache) { if (value == null) value = withContext(Dispatchers.IO) { load(context) } }
        val n = notices
        val item = n?.items?.firstOrNull { it.id == id }
        SettingsPageScaffold(item?.name ?: stringResource(R.string.look_licences), onBack = scope.back, onBackLong = null) {
            if (n != null && item != null) {
                // split into paragraphs so a long notice (ONNX Runtime's is about 340 kB) is laid out only where it is shown
                val paragraphs =
                    remember(n, item) {
                        (listOf(n.text.substring(item.start, item.end)) + item.shared.mapNotNull { n.texts[it] }.map { n.text.substring(it.first, it.last + 1) })
                            .flatMap { it.split("\n\n") }
                            .map { it.trimEnd() }
                            .filter { it.isNotBlank() }
                    }
                val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = scope.bottomPadding.calculateBottomPadding() + 32.dp),
                ) {
                    items(paragraphs) { p -> Text(p, style = mono, color = c.text, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) }
                }
            }
        }
    }
}
