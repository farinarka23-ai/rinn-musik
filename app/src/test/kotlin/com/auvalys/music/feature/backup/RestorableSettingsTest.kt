package com.auvalys.music.feature.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What a restore may write (security audit SEC-08). */
class RestorableSettingsTest {
    private val prefCall = Regex("Pref\\.(?:bool|int|long|float|string|stringSet|optString|enum|enumOf)(?:<\\w+>)?\\(\\s*\"([^\"]+)\"")

    /** Every key the sources declare with `Pref.*("key", ...)`. */
    private fun declaredKeys(): Set<String> {
        val root = listOf(File("src/main/kotlin"), File("app/src/main/kotlin")).first { it.isDirectory }
        val keys = HashSet<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            prefCall.findAll(f.readText()).forEach { keys += it.groupValues[1] }
        }
        return keys
    }

    @Test
    fun everySettingOfTheAppIsClassifiedOnPurpose() {
        val declared = declaredKeys()
        assertTrue("the scan found the settings: ${declared.size}", declared.size > 150)
        val unclassified = declared.filter { !Secrets.isSecret(it) && it !in RestorableSettings.ALLOWED && it !in RestorableSettings.NEVER }.sorted()
        assertTrue("These settings are in neither RestorableSettings.ALLOWED nor NEVER (a restore would skip them): $unclassified", unclassified.isEmpty())
    }

    @Test
    fun theListsHoldNoStaleOrDoubleEntry() {
        val declared = declaredKeys()
        assertEquals("a key in both lists", emptySet<String>(), RestorableSettings.ALLOWED intersect RestorableSettings.NEVER)
        assertEquals("allowed keys that no source declares", emptySet<String>(), RestorableSettings.ALLOWED - declared)
        assertEquals("never keys that no source declares", emptySet<String>(), RestorableSettings.NEVER - declared)
        assertEquals("a secret in the allowed list", emptyList<String>(), RestorableSettings.ALLOWED.filter(Secrets::isSecret))
    }

    @Test
    fun theTranslationEndpointAndItsProviderAreNeverRestored() {
        for (key in listOf("lyrics_tr_base_url", "lyrics_tr_provider", "lyrics_tr_models", "lyrics_tr_prompt")) {
            assertFalse(key, RestorableSettings.allows(key))
        }
        // the harmless ones of the same page are restored
        for (key in listOf("lyrics_tr_language", "lyrics_tr_mode", "lyrics_tr_deepl_formality")) assertTrue(key, RestorableSettings.allows(key))
    }

    @Test
    fun theUsualPreferencesAreStillRestored() {
        for (key in listOf("look_theme_mode", "look_color_mode", "crossfade_seconds", "playback_crossfade", "sound_eq_enabled", "library_songs_sort", "content_language", "lyrics_text_size", "island_style", "downloads_cache_max_mb", "update_notify")) {
            assertTrue(key, RestorableSettings.allows(key))
        }
    }

    @Test
    fun secretsUnknownKeysAndOddNamesAreNeverRestored() {
        for (key in listOf("account_welcome_done", "yt_cookie", "sp_dc", "api_key", "lyrics_secrets", "update_notified_code", "profile_share_stats", "look_launcher_icon")) {
            assertFalse(key, RestorableSettings.allows(key))
        }
        for (key in listOf("", "no_such_setting", "LOOK_THEME_MODE", "look_theme_mode ", "../look_theme_mode", "translate_url", "custom_server_host")) {
            assertFalse("'$key'", RestorableSettings.allows(key))
        }
    }
}
