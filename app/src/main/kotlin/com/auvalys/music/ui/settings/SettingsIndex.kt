package com.auvalys.music.ui.settings

import android.content.Context
import com.auvalys.music.core.feature.SettingsPage
import java.text.Normalizer

/**
 * The settings search (spec settings.md 2.2): the hub rows (name + caption) and every
 * searchable setting (title, subtitle, group title, category). Texts and query are lower-cased, accents removed,
 * punctuation turned into spaces; every query word must match. Per word: title starts with it 120, a title word starts
 * with it 100, title contains it 80, group title 40, category 35, subtitle 30; +50 when the whole query is the title.
 * Best first, equal scores keep page order, at most 40.
 */
class SettingsIndex private constructor(private val entries: List<Entry>) {
    class Entry(
        /** The page to open. */
        val pageId: String,
        val title: String,
        /** The grey line of the result: the caption of a category, "<Category>  ›  <Group>" for a setting. */
        val line: String?,
        val normTitle: String,
        val normSubtitle: String,
        val normGroup: String,
        val normCategory: String,
        val order: Int,
    ) {
        val key: String get() = "$pageId:$order"
    }

    fun search(query: String): List<Entry> {
        val q = normalize(query)
        val words = q.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<Entry, Int>>()
        for (e in entries) {
            var total = 0
            var all = true
            for (w in words) {
                val s =
                    when {
                        e.normTitle.startsWith(w) -> 120
                        e.normTitle.split(' ').any { it.startsWith(w) } -> 100
                        e.normTitle.contains(w) -> 80
                        e.normGroup.contains(w) -> 40
                        e.normCategory.contains(w) -> 35
                        e.normSubtitle.contains(w) -> 30
                        else -> 0
                    }
                if (s == 0) {
                    all = false
                    break
                }
                total += s
            }
            if (!all) continue
            if (e.normTitle == q) total += 50
            scored += e to total
        }
        return scored.sortedWith(compareByDescending<Pair<Entry, Int>> { it.second }.thenBy { it.first.order }).take(40).map { it.first }
    }

    companion object {
        private val marks = Regex("\\p{Mn}+")
        private val nonWord = Regex("[^\\p{L}\\p{N}]+")

        /** Accents removed, lower case, punctuation turned into spaces. */
        fun normalize(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase().replace(nonWord, " ").trim()

        fun build(context: Context, pages: List<SettingsPage>): SettingsIndex {
            val out = ArrayList<Entry>()
            var order = 0
            fun str(id: Int?): String? = id?.let { runCatching { context.getString(it) }.getOrNull() }
            // the hub rows first, in hub order, with their captions: the PC sync row of "Akun & sinkron", then the parts
            pages.firstOrNull { it.id == HubRules.PC_SYNC }?.let { p ->
                val name = str(p.title)
                if (name != null) {
                    val caption = str(HubRules.captionRes(p.id))
                    val account = str(HubRules.nameRes(HubRules.ACCOUNT)).orEmpty()
                    out += Entry(p.id, name, caption, normalize(name), normalize(caption.orEmpty()), "", normalize(account), order++)
                }
            }
            for (id in HubRules.lists.flatten()) {
                if (pages.none { it.id == id }) continue
                val name = str(HubRules.nameRes(id)) ?: continue
                val caption = str(HubRules.captionRes(id))
                out += Entry(id, name, caption, normalize(name), normalize(caption.orEmpty()), "", normalize(name), order++)
            }
            // then every setting, page by page in hub order
            val ordered = pages.sortedBy { HubRules.searchOrder(it.id) }
            for (p in ordered) {
                val category = str(HubRules.nameRes(HubRules.categoryOf(p.id))) ?: str(p.title) ?: continue
                val normCategory = normalize(category)
                for (e in p.searchEntries) {
                    val t = str(e.title) ?: continue
                    val sub = str(e.subtitle)
                    val group = str(e.group)
                    val line = if (group == null || group == category) category else "$category  ›  $group"
                    out += Entry(p.id, t, line, normalize(t), normalize(sub.orEmpty()), normalize(group.orEmpty()), normCategory, order++)
                }
            }
            return SettingsIndex(out)
        }
    }
}
