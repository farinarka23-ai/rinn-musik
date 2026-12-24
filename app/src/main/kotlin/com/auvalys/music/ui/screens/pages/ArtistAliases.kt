package com.auvalys.music.ui.screens.pages

import com.auvalys.music.core.settings.Pref
import com.auvalys.music.core.settings.Prefs
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Artist name aliases (6.3): a map from an artist (id, channel id or original name) to the name the user wants to see.
 * Stored as JSON in the settings file under [Map] ("artist_aliases"), so backups that copy the settings carry it and
 * a restore replaces the whole map. Chains (A -> B -> C) are followed with loop protection.
 */
object ArtistAliases {
    val Map = Pref.string("artist_aliases", "{}")

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), String.serializer())

    fun read(prefs: Prefs): kotlin.collections.Map<String, String> =
        runCatching { json.decodeFromString(serializer, prefs.now(Map)) }.getOrDefault(emptyMap())

    fun write(prefs: Prefs, map: kotlin.collections.Map<String, String>) = prefs.put(Map, json.encodeToString(serializer, map))

    /** The name to show for an artist: its alias by id or by original name, following chains; else [original]. */
    fun nameOf(map: kotlin.collections.Map<String, String>, id: String?, original: String): String {
        if (map.isEmpty()) return original
        var key: String? = id?.takeIf { it in map } ?: original.takeIf { it in map } ?: return original
        val seen = HashSet<String>()
        var name = original
        while (key != null && seen.add(key)) {
            name = map[key] ?: break
            key = name.takeIf { it in map }
        }
        return name
    }

    fun nameOf(prefs: Prefs, id: String?, original: String): String = nameOf(read(prefs), id, original)
}

/** The alias store the PC sync uses (connect's [com.auvalys.music.feature.sync.SyncHooks.aliases]). */
internal class AliasStoreImpl(private val prefs: Prefs) : com.auvalys.music.feature.sync.AliasStore {
    override suspend fun load(): kotlin.collections.Map<String, String> = ArtistAliases.read(prefs)

    override suspend fun save(aliases: kotlin.collections.Map<String, String>) = ArtistAliases.write(prefs, aliases)
}
