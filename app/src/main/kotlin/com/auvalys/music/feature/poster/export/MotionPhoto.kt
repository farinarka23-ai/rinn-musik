package com.auvalys.music.feature.poster.export

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * "Foto bergerak": a motion photo in Google's public Motion Photo format 1.0 (developer.android.com, "Motion Photo
 * format 1.0"), written by the app (FEATURES.md 22.12). Plain bytes, no Android parts (unit-tested):
 * - the primary image is a JPEG (the still poster);
 * - its XMP (an APP1 segment with the "http://ns.adobe.com/xap/1.0/" header, placed after SOI and any APP0/APP1 Exif
 *   segments at the start) holds the Camera metadata (Camera:MotionPhoto = 1, Camera:MotionPhotoVersion = 1,
 *   Camera:MotionPhotoPresentationTimestampUs = the video frame that matches the still) and the Container directory:
 *   item 1 the primary image (Item:Mime image/jpeg, Item:Semantic Primary, Item:Length 0), item 2 the video
 *   (Item:Mime video/mp4, Item:Semantic MotionPhoto, Item:Length = its size in bytes);
 * - the MP4 follows the JPEG directly (no padding) and is the last thing in the file, so a reader finds it by going
 *   back Item:Length bytes from the end;
 * - the file name ends in "MP.jpg" (the name pattern the format asks writers to use; see [fileName]).
 * The old "MicroVideo" fields are not written (the format says they are deleted and must be ignored). Galleries that
 * do not know the format show the JPEG.
 */
object MotionPhoto {
    const val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000"

    /** Largest payload of one JPEG segment (the 2 length bytes count, so 65535 - 2). */
    private const val MAX_SEGMENT = 65533

    /** The file name for [baseName]: "<baseName>.MP.jpg". */
    fun fileName(baseName: String): String = "$baseName.MP.jpg"

    /** The XMP packet of a motion photo whose video is [videoLength] bytes; the still matches [presentationTimestampUs]. */
    fun xmp(videoLength: Long, presentationTimestampUs: Long): String =
        buildString {
            append("<?xpacket begin=\"﻿\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n")
            append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"Auvalys\">\n")
            append(" <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
            append("  <rdf:Description rdf:about=\"\"\n")
            append("    xmlns:Camera=\"http://ns.google.com/photos/1.0/camera/\"\n")
            append("    xmlns:Container=\"http://ns.google.com/photos/1.0/container/\"\n")
            append("    xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"\n")
            append("   Camera:MotionPhoto=\"1\"\n")
            append("   Camera:MotionPhotoVersion=\"1\"\n")
            append("   Camera:MotionPhotoPresentationTimestampUs=\"").append(presentationTimestampUs).append("\">\n")
            append("   <Container:Directory>\n")
            append("    <rdf:Seq>\n")
            append("     <rdf:li rdf:parseType=\"Resource\">\n")
            append("      <Container:Item\n")
            append("       Item:Mime=\"image/jpeg\"\n")
            append("       Item:Semantic=\"Primary\"\n")
            append("       Item:Length=\"0\"/>\n")
            append("     </rdf:li>\n")
            append("     <rdf:li rdf:parseType=\"Resource\">\n")
            append("      <Container:Item\n")
            append("       Item:Mime=\"video/mp4\"\n")
            append("       Item:Semantic=\"MotionPhoto\"\n")
            append("       Item:Length=\"").append(videoLength).append("\"/>\n")
            append("     </rdf:li>\n")
            append("    </rdf:Seq>\n")
            append("   </Container:Directory>\n")
            append("  </rdf:Description>\n")
            append(" </rdf:RDF>\n")
            append("</x:xmpmeta>\n")
            append("<?xpacket end=\"w\"?>")
        }

    /** The APP1 segment carrying [xmp] (marker, length, header, packet). */
    fun xmpSegment(xmp: String): ByteArray {
        val payload = XMP_HEADER.toByteArray(Charsets.ISO_8859_1) + xmp.toByteArray(Charsets.UTF_8)
        require(payload.size <= MAX_SEGMENT) { "XMP too large" }
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len ushr 8).toByte(), (len and 0xFF).toByte()) + payload
    }

    /**
     * Where the XMP segment goes in [jpeg]: after SOI and the APP0 (JFIF) and Exif APP1 segments at the start. Fails
     * when [jpeg] is not a JPEG or already has XMP (the app's encoder never writes one).
     */
    fun insertAt(jpeg: ByteArray): Int {
        require(jpeg.size >= 4 && u8(jpeg, 0) == 0xFF && u8(jpeg, 1) == 0xD8) { "not a JPEG" }
        var at = 2
        while (at + 4 <= jpeg.size && u8(jpeg, at) == 0xFF) {
            val marker = u8(jpeg, at + 1)
            if (marker != 0xE0 && marker != 0xE1) break
            val len = (u8(jpeg, at + 2) shl 8) or u8(jpeg, at + 3)
            if (marker == 0xE1 && startsWith(jpeg, at + 4, XMP_HEADER.toByteArray(Charsets.ISO_8859_1))) error("already has XMP")
            at += 2 + len
        }
        return at
    }

    /** Writes the motion photo: [jpeg] with the XMP segment, then the [video] ([videoLength] bytes) to [out]. */
    fun write(jpeg: ByteArray, video: InputStream, videoLength: Long, out: OutputStream, presentationTimestampUs: Long = 0) {
        val at = insertAt(jpeg)
        out.write(jpeg, 0, at)
        out.write(xmpSegment(xmp(videoLength, presentationTimestampUs)))
        out.write(jpeg, at, jpeg.size - at)
        val copied = video.copyTo(out)
        check(copied == videoLength) { "video length changed" }
        out.flush()
    }

    /** [write] into [target] from the files at hand. */
    fun write(jpeg: ByteArray, video: File, target: File, presentationTimestampUs: Long = 0) {
        target.outputStream().buffered().use { o -> video.inputStream().use { write(jpeg, it, video.length(), o, presentationTimestampUs) } }
    }

    /** [write] into bytes (tests). */
    fun bytes(jpeg: ByteArray, video: ByteArray, presentationTimestampUs: Long = 0): ByteArray =
        ByteArrayOutputStream().also { write(jpeg, video.inputStream(), video.size.toLong(), it, presentationTimestampUs) }.toByteArray()

    // ---- reading (checks and tests) -----------------------------------------------------------------------------

    /** The XMP text of a JPEG, or null. */
    fun readXmp(file: ByteArray): String? {
        if (file.size < 4 || u8(file, 0) != 0xFF || u8(file, 1) != 0xD8) return null
        var at = 2
        val header = XMP_HEADER.toByteArray(Charsets.ISO_8859_1)
        while (at + 4 <= file.size && u8(file, at) == 0xFF) {
            val marker = u8(file, at + 1)
            if (marker == 0xDA || marker == 0xD9) break
            val len = (u8(file, at + 2) shl 8) or u8(file, at + 3)
            if (marker == 0xE1 && startsWith(file, at + 4, header)) {
                return String(file, at + 4 + header.size, len - 2 - header.size, Charsets.UTF_8)
            }
            at += 2 + len
        }
        return null
    }

    /** The value of the XMP attribute [name] (e.g. "Camera:MotionPhoto"), the [nth] time it appears. */
    fun attribute(xmp: String, name: String, nth: Int = 0): String? =
        Regex(Regex.escape(name) + "=\"([^\"]*)\"").findAll(xmp).elementAtOrNull(nth)?.groupValues?.get(1)

    /** Where the video starts in a motion photo: the file size minus the last item's Item:Length. */
    fun videoOffset(file: ByteArray): Int? {
        val xmp = readXmp(file) ?: return null
        val len = attribute(xmp, "Item:Length", 1)?.toLongOrNull() ?: return null
        if (len <= 0 || len > file.size) return null
        return (file.size - len).toInt()
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF

    private fun startsWith(b: ByteArray, at: Int, prefix: ByteArray): Boolean {
        if (at + prefix.size > b.size) return false
        for (i in prefix.indices) if (b[at + i] != prefix[i]) return false
        return true
    }
}
