package com.auvalys.music.core.feature

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

/** The part of the Settings hub a page belongs to, top to bottom (the hub has eight parts). */
enum class SettingsGroup {
    ACCOUNT,
    GENERAL,
    PLAYBACK,
    LOOK,
    LYRICS,
    ISLAND,
    DATA,
    ABOUT,
}

/**
 * One searchable setting of a page: its title, its subtitle when it has one, and the group title it sits under (the
 * settings search shows "<Category>  ›  <Group>" under a found row).
 */
class SettingsEntry(val title: Int, val subtitle: Int? = null, val group: Int? = null)

/**
 * One page of Settings. [title] is the page's own top-bar title. [rows] lists the searchable options on the page
 * (title string resources); [entries] does the same with subtitles and group titles and wins when both are given.
 */
class SettingsPage(
    val id: String,
    val group: SettingsGroup,
    val title: Int,
    val icon: ImageVector,
    val order: Int = 100,
    val rows: List<Int> = emptyList(),
    val entries: List<SettingsEntry> = emptyList(),
    val content: @Composable (SettingsScope) -> Unit,
) {
    val searchEntries: List<SettingsEntry> get() = entries.ifEmpty { rows.map { SettingsEntry(it) } }
}

class SettingsScope(
    val screen: ScreenScope,
    /** Title resource of the row the user searched for (the old app did not mark it; kept for the callers). */
    val highlight: Int?,
)

/** Builds a page's search entries group by group: `settingsEntries { group(R.string.g) { row(R.string.a) } }`. */
class SettingsEntriesBuilder {
    private val out = ArrayList<SettingsEntry>()
    private var group: Int? = null

    fun group(title: Int?, block: SettingsEntriesBuilder.() -> Unit) {
        val before = group
        group = title
        block()
        group = before
    }

    fun row(title: Int, subtitle: Int? = null) {
        out += SettingsEntry(title, subtitle, group)
    }

    fun build(): List<SettingsEntry> = out
}

fun settingsEntries(block: SettingsEntriesBuilder.() -> Unit): List<SettingsEntry> = SettingsEntriesBuilder().apply(block).build()
