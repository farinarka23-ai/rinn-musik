package com.auvalys.music.feature.temu

import android.content.Context
import com.auvalys.music.playback.AtomicFiles
import kotlinx.serialization.Serializable
import java.io.File

/**
 * The feature's files under `files/temu/` (never in the Room database, whose schema must not change): the last list
 * (`list.json`), each Titik Temu as last downloaded with its ETag (`t_<id>.json`, `t_<id>.etag`), the cards' match
 * summaries (`summary.json`) and the upload state (`upload.json`). The folder is excluded from Android backup and
 * device transfer (res/xml/data_extraction_rules.xml) and is not part of the app's own backup file. Call off the main
 * thread.
 */
internal object TemuStore {
    const val DIR = "temu"
    private const val LIST = "list.json"
    private const val SUMMARY = "summary.json"
    private const val UPLOAD = "upload.json"

    @Serializable
    class UploadState(val at: Long = 0L, val hash: String = "")

    private fun dir(context: Context) = File(context.filesDir, DIR)

    fun readList(context: Context): List<TemuInfo>? = TemuJson.list(AtomicFiles.read(File(dir(context), LIST)))

    fun writeList(context: Context, items: List<TemuInfo>) = AtomicFiles.write(File(dir(context), LIST), TemuJson.writeList(items))

    /** The last downloaded body of a Titik Temu and its ETag. */
    fun readFull(context: Context, id: String): Pair<String, String?>? {
        if (!TemuJson.safeId(id)) return null
        val body = AtomicFiles.read(File(dir(context), "t_$id.json")) ?: return null
        val etag = AtomicFiles.read(File(dir(context), "t_$id.etag"))?.trim()?.takeIf { it.isNotEmpty() }
        return body to etag
    }

    fun writeFull(context: Context, id: String, body: String, etag: String?) {
        if (!TemuJson.safeId(id)) return
        AtomicFiles.write(File(dir(context), "t_$id.json"), body)
        val tag = File(dir(context), "t_$id.etag")
        if (etag.isNullOrBlank()) tag.delete() else AtomicFiles.write(tag, etag)
    }

    fun deleteFull(context: Context, id: String) {
        if (!TemuJson.safeId(id)) return
        File(dir(context), "t_$id.json").delete()
        File(dir(context), "t_$id.etag").delete()
    }

    fun readSummaries(context: Context): Map<String, TemuSummary> = TemuJson.summaries(AtomicFiles.read(File(dir(context), SUMMARY)))

    fun writeSummaries(context: Context, map: Map<String, TemuSummary>) = AtomicFiles.write(File(dir(context), SUMMARY), TemuJson.writeSummaries(map))

    fun readUpload(context: Context): UploadState? =
        AtomicFiles.read(File(dir(context), UPLOAD))?.let { runCatching { TemuJson.json.decodeFromString(UploadState.serializer(), it) }.getOrNull() }

    fun writeUpload(context: Context, state: UploadState) = AtomicFiles.write(File(dir(context), UPLOAD), TemuJson.json.encodeToString(UploadState.serializer(), state))

    /** Removes the cached Titik Temu that are no longer in [keep] (left elsewhere, or deleted). */
    fun prune(context: Context, keep: Set<String>) {
        dir(context).listFiles()?.forEach { f ->
            val n = f.name
            if (n.startsWith("t_") && (n.endsWith(".json") || n.endsWith(".etag"))) {
                val id = n.removePrefix("t_").substringBeforeLast('.')
                if (id !in keep) f.delete()
            }
        }
        AtomicFiles.sweep(dir(context))
    }

    /** Everything of the feature on this phone. */
    fun wipe(context: Context) {
        runCatching { dir(context).deleteRecursively() }
    }
}
