package com.auvalys.music.feature.sync

import java.io.File

/** The artist-name aliases (artist id, channel id or original name -> display name), kept by another feature. */
interface AliasStore {
    suspend fun load(): Map<String, String>

    /** Replaces the whole map. */
    suspend fun save(aliases: Map<String, String>)
}

/** Seams that other features fill in; the sync works without them (no aliases, its own backup ZIP). */
object SyncHooks {
    /** Null while no feature keeps aliases: the phone then sends an empty map and leaves the PC's aliases alone. */
    @Volatile var aliases: AliasStore? = null

    /**
     * Writes a full app backup (the same ZIP as Backup) into the given file. Null = the sync writes its own ZIP with the
     * settings store and the database.
     */
    @Volatile var writeBackup: (suspend (File) -> Unit)? = null
}
