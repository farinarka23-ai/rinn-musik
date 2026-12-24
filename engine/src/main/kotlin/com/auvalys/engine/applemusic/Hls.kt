package com.auvalys.engine.applemusic

import java.net.URI

/** Just enough of HLS to turn Apple's motion artwork playlists into one plain MP4 file. */
object Hls {
    data class Variant(val uri: String, val bandwidth: Long, val width: Int, val height: Int, val codecs: String) {
        val isH264: Boolean get() = codecs.split(',').any { it.trim().startsWith("avc1") || it.trim().startsWith("avc3") }
    }

    /** Variants of a master playlist with absolute addresses. */
    fun variants(master: String, masterUrl: String): List<Variant> {
        val lines = master.lines().map { it.trim() }
        val out = ArrayList<Variant>()
        for (i in lines.indices) {
            val l = lines[i]
            if (!l.startsWith("#EXT-X-STREAM-INF:")) continue
            val attrs = attributes(l.substringAfter(':'))
            val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val res = attrs["RESOLUTION"].orEmpty()
            val w = res.substringBefore('x').toIntOrNull() ?: 0
            val h = res.substringAfter('x', "").toIntOrNull() ?: 0
            val bw = attrs["AVERAGE-BANDWIDTH"]?.toLongOrNull() ?: attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L
            out += Variant(resolve(masterUrl, uri) ?: continue, bw, w, h, attrs["CODECS"].orEmpty())
        }
        return out
    }

    /**
     * The highest-bitrate H.264 variant at least 480 px wide and at most 1.6 Mbit/s, else the lowest-bitrate variant
     * at least 480 px wide, else the widest.
     */
    fun choose(variants: List<Variant>): Variant? {
        variants.filter { it.isH264 && it.width >= 480 && it.bandwidth in 1..1_600_000 }.maxByOrNull { it.bandwidth }?.let { return it }
        variants.filter { it.width >= 480 }.minByOrNull { it.bandwidth }?.let { return it }
        return variants.maxByOrNull { it.width }
    }

    /**
     * The single MP4 file a media playlist reads from with byte ranges, or null when it uses several files (then it
     * cannot be saved as one clip).
     */
    fun singleFile(media: String, mediaUrl: String): String? {
        val files = LinkedHashSet<String>()
        for (raw in media.lines()) {
            val l = raw.trim()
            when {
                l.startsWith("#EXT-X-MAP:") -> attributes(l.substringAfter(':'))["URI"]?.let { files += it }
                l.isEmpty() || l.startsWith("#") -> {}
                else -> files += l
            }
        }
        if (files.size != 1) return null
        val f = files.first()
        if (!f.substringBefore('?').lowercase().endsWith(".mp4")) return null
        return resolve(mediaUrl, f)
    }

    /** KEY=VALUE,KEY="quoted, value" lists. */
    internal fun attributes(s: String): Map<String, String> {
        val out = HashMap<String, String>()
        var i = 0
        while (i < s.length) {
            val eq = s.indexOf('=', i)
            if (eq < 0) break
            val key = s.substring(i, eq).trim().trimStart(',').trim()
            var j = eq + 1
            val value: String
            if (j < s.length && s[j] == '"') {
                val end = s.indexOf('"', j + 1).let { if (it < 0) s.length else it }
                value = s.substring(j + 1, end)
                j = end + 1
            } else {
                val end = s.indexOf(',', j).let { if (it < 0) s.length else it }
                value = s.substring(j, end)
                j = end
            }
            out[key] = value
            i = j + 1
        }
        return out
    }

    private fun resolve(base: String, ref: String): String? =
        runCatching { URI(base).resolve(ref.trim()).toString() }.getOrNull()?.takeIf { it.startsWith("https://") }
}
