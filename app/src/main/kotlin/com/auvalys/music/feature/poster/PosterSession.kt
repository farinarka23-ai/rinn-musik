package com.auvalys.music.feature.poster

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * The open poster's working folder in the cache (FEATURES.md 22.11): the source song ids (up to 600), the document,
 * the photo and its matte (a video's cut-out too), and an unfinished sticker. It lets the editor come back after the app was killed; leaving
 * the poster deletes it. There is no list of saved posters.
 */
class PosterSession private constructor(val dir: File) {
    val id: String get() = dir.name

    val photoFile: File get() = File(dir, "photo.jpg")
    val maskFile: File get() = File(dir, "mask.bin")

    /** A video's cut-out: the mattes and preview frames of its part (FEATURES.md 22.12). */
    val videoCutDir: File get() = File(dir, "videocut")
    val stickerDraftDir: File get() = File(dir, "sticker").apply { mkdirs() }

    fun saveSources(ids: List<String>) = write("sources.txt", ids.take(MAX_SOURCES).joinToString("\n"))

    fun loadSources(): List<String> = read("sources.txt")?.lines()?.filter { it.isNotBlank() }.orEmpty()

    fun saveDoc(doc: PosterDoc) = write("doc.json", json.encodeToString(PosterDoc.serializer(), doc))

    fun loadDoc(): PosterDoc? = read("doc.json")?.let { runCatching { json.decodeFromString(PosterDoc.serializer(), it) }.getOrNull() }

    fun clearPhoto() {
        photoFile.delete()
        maskFile.delete()
        runCatching { videoCutDir.deleteRecursively() }
    }

    fun delete() {
        runCatching { dir.deleteRecursively() }
    }

    private fun write(name: String, text: String) {
        runCatching {
            val tmp = File(dir, "$name.part")
            tmp.writeText(text)
            val target = File(dir, name)
            target.delete()
            tmp.renameTo(target)
        }
    }

    private fun read(name: String): String? = runCatching { File(dir, name).takeIf { it.isFile }?.readText() }.getOrNull()

    companion object {
        const val MAX_SOURCES = 600
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        private fun root(context: Context) = File(context.cacheDir, "poster").apply { mkdirs() }

        fun create(context: Context, songIds: List<String>): PosterSession {
            val s = PosterSession(File(root(context), UUID.randomUUID().toString().take(16)).apply { mkdirs() })
            s.saveSources(songIds.distinct())
            return s
        }

        fun open(context: Context, id: String): PosterSession? = File(root(context), id).takeIf { it.isDirectory }?.let { PosterSession(it) }

        /** Removes sessions left behind (older than two days), e.g. when the phone killed the app and nobody came back. */
        fun cleanup(context: Context, keep: String? = null) {
            val cutoff = System.currentTimeMillis() - 2 * 24 * 60 * 60 * 1000L
            root(context).listFiles()?.forEach { f -> if (f.name != keep && f.lastModified() < cutoff) f.deleteRecursively() }
        }
    }
}
