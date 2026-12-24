package com.auvalys.music.feature.poster.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/**
 * "My stickers" (FEATURES.md 22.8): the user's own stickers as private PNG files (long side at most 1024 px), at most 60
 * (the oldest is dropped), newest first, kept across posters. The original picture and the last mask are kept too, so
 * a sticker can be edited again.
 */
object StickerLibrary {
    const val MAX = 60
    const val MAX_SIDE = 1024

    class Entry(val id: String, val createdAt: Long)

    private fun dir(context: Context) = File(context.filesDir, "poster_stickers").apply { mkdirs() }

    private fun index(context: Context) = File(dir(context), "index.json")

    private val lock = Any()

    fun list(context: Context): List<Entry> =
        synchronized(lock) {
            runCatching {
                val arr = JSONArray(index(context).readText())
                List(arr.length()) { i -> arr.getJSONObject(i).let { Entry(it.getString("id"), it.optLong("at")) } }
            }.getOrDefault(emptyList()).filter { File(dir(context), "${it.id}.png").isFile }
        }

    private fun writeIndex(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(JSONObject().put("id", it.id).put("at", it.createdAt)) }
        val tmp = File(dir(context), "index.json.part")
        tmp.writeText(arr.toString())
        val target = index(context)
        target.delete()
        tmp.renameTo(target)
    }

    fun load(context: Context, id: String): Bitmap? = runCatching { BitmapFactory.decodeFile(File(dir(context), "$id.png").absolutePath) }.getOrNull()

    /** A small copy for the grid (160 px). */
    fun thumbnail(context: Context, id: String): Bitmap? =
        runCatching {
            val f = File(dir(context), "$id.png")
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, b)
            var s = 1
            while (maxOf(b.outWidth, b.outHeight) / (s * 2) >= 160) s *= 2
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
        }.getOrNull()

    fun original(context: Context, id: String): Bitmap? {
        val d = dir(context)
        val f = File(d, "$id.orig.png").takeIf { it.isFile } ?: File(d, "$id.orig.jpg").takeIf { it.isFile } ?: return null
        return runCatching { BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inMutable = false }) }.getOrNull()
    }

    fun mask(context: Context, id: String): StickerMask? = readMask(File(dir(context), "$id.mask"))

    /**
     * Saves a finished sticker (a new one, or replaces [replaceId]). Returns its id, or null when it could not be saved.
     */
    fun save(context: Context, sticker: Bitmap, original: Bitmap, mask: StickerMask, originalHasAlpha: Boolean, replaceId: String?): String? =
        synchronized(lock) {
            runCatching {
                val id = replaceId ?: UUID.randomUUID().toString().take(12)
                val d = dir(context)
                val scaled = fit(sticker, MAX_SIDE)
                writeAtomic(File(d, "$id.png")) { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                File(d, "$id.orig.png").delete()
                File(d, "$id.orig.jpg").delete()
                if (originalHasAlpha) writeAtomic(File(d, "$id.orig.png")) { original.compress(Bitmap.CompressFormat.PNG, 100, it) }
                else writeAtomic(File(d, "$id.orig.jpg")) { original.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                writeMask(File(d, "$id.mask"), mask)
                val now = System.currentTimeMillis()
                val entries = list(context).filter { it.id != id }.toMutableList()
                entries.add(0, Entry(id, if (replaceId != null) list(context).firstOrNull { it.id == id }?.createdAt ?: now else now))
                while (entries.size > MAX) {
                    val old = entries.removeAt(entries.lastIndex)
                    deleteFiles(context, old.id)
                }
                writeIndex(context, entries)
                if (scaled !== sticker) scaled.recycle()
                id
            }.getOrNull()
        }

    fun remove(context: Context, id: String) {
        synchronized(lock) {
            deleteFiles(context, id)
            writeIndex(context, list(context).filter { it.id != id })
        }
    }

    private fun deleteFiles(context: Context, id: String) {
        val d = dir(context)
        listOf("$id.png", "$id.orig.png", "$id.orig.jpg", "$id.mask").forEach { File(d, it).delete() }
    }

    private fun fit(b: Bitmap, side: Int): Bitmap {
        val m = maxOf(b.width, b.height)
        if (m <= side) return b
        val k = side.toFloat() / m
        return Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true)
    }

    private inline fun writeAtomic(target: File, write: (FileOutputStream) -> Unit) {
        val tmp = File(target.parentFile, target.name + ".part")
        FileOutputStream(tmp).use { write(it) }
        target.delete()
        if (!tmp.renameTo(target)) throw IllegalStateException("rename failed")
    }

    fun writeMask(file: File, mask: StickerMask) {
        val tmp = File(file.parentFile, file.name + ".part")
        DataOutputStream(DeflaterOutputStream(FileOutputStream(tmp))).use {
            it.writeInt(mask.w)
            it.writeInt(mask.h)
            it.write(mask.alpha)
        }
        file.delete()
        tmp.renameTo(file)
    }

    fun readMask(file: File): StickerMask? =
        runCatching {
            DataInputStream(InflaterInputStream(FileInputStream(file))).use {
                val w = it.readInt()
                val h = it.readInt()
                require(w in 1..8192 && h in 1..8192)
                val a = ByteArray(w * h)
                it.readFully(a)
                StickerMask(w, h, a)
            }
        }.getOrNull()
}

/** A sticker's alpha mask, one byte per pixel. */
class StickerMask(val w: Int, val h: Int, val alpha: ByteArray) {
    fun copy() = StickerMask(w, h, alpha.copyOf())
}
