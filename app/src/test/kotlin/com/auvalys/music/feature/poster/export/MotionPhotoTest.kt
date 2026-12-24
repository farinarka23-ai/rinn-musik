package com.auvalys.music.feature.poster.export

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The motion photo file: JPEG first with the XMP after its header segments, the MP4 last, the offsets in the XMP. */
class MotionPhotoTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    /** A small JPEG-like stream: SOI, APP0 (JFIF), maybe Exif, a quantisation table, SOS with data, EOI. */
    private fun jpeg(exif: Boolean = false): ByteArray {
        val app0 = b(0xFF, 0xE0, 0x00, 0x10) + ascii("JFIF") + b(0) + ByteArray(9)
        val exifSeg = b(0xFF, 0xE1, 0x00, 0x0A) + ascii("Exif") + b(0, 0) + ByteArray(2)
        val dqt = b(0xFF, 0xDB, 0x00, 0x04, 0x00, 0x01)
        val sos = b(0xFF, 0xDA, 0x00, 0x03, 0x01) + ByteArray(40) { (it * 7).toByte() }
        return b(0xFF, 0xD8) + app0 + (if (exif) exifSeg else ByteArray(0)) + dqt + sos + b(0xFF, 0xD9)
    }

    private val mp4 = b(0, 0, 0, 0x18) + ascii("ftypisom") + ByteArray(500) { it.toByte() }

    @Test
    fun theVideoIsLastAndFoundFromTheEnd() {
        val file = MotionPhoto.bytes(jpeg(), mp4, 0)
        assertEquals(0xFF, file[0].toInt() and 0xFF)
        assertEquals(0xD8, file[1].toInt() and 0xFF)
        val offset = MotionPhoto.videoOffset(file)
        assertNotNull(offset)
        assertArrayEquals(mp4, file.copyOfRange(offset!!, file.size))
        assertEquals("ftyp", String(file, offset + 4, 4, Charsets.ISO_8859_1))
        // the JPEG ends right before the video (no padding)
        assertEquals(0xFF, file[offset - 2].toInt() and 0xFF)
        assertEquals(0xD9, file[offset - 1].toInt() and 0xFF)
        assertEquals(file.size, jpeg().size + MotionPhoto.xmpSegment(MotionPhoto.xmp(mp4.size.toLong(), 0)).size + mp4.size)
    }

    @Test
    fun theXmpFollowsTheFormat() {
        val xmp = MotionPhoto.readXmp(MotionPhoto.bytes(jpeg(), mp4, 123_456))!!
        assertEquals("1", MotionPhoto.attribute(xmp, "Camera:MotionPhoto"))
        assertEquals("1", MotionPhoto.attribute(xmp, "Camera:MotionPhotoVersion"))
        assertEquals("123456", MotionPhoto.attribute(xmp, "Camera:MotionPhotoPresentationTimestampUs"))
        assertTrue(xmp.contains("xmlns:Camera=\"http://ns.google.com/photos/1.0/camera/\""))
        assertTrue(xmp.contains("xmlns:Container=\"http://ns.google.com/photos/1.0/container/\""))
        assertTrue(xmp.contains("xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\""))
        // the primary image first, then the video
        assertEquals("image/jpeg", MotionPhoto.attribute(xmp, "Item:Mime", 0))
        assertEquals("Primary", MotionPhoto.attribute(xmp, "Item:Semantic", 0))
        assertEquals("0", MotionPhoto.attribute(xmp, "Item:Length", 0))
        assertEquals("video/mp4", MotionPhoto.attribute(xmp, "Item:Mime", 1))
        assertEquals("MotionPhoto", MotionPhoto.attribute(xmp, "Item:Semantic", 1))
        assertEquals(mp4.size.toString(), MotionPhoto.attribute(xmp, "Item:Length", 1))
        assertTrue(xmp.contains("<rdf:Seq>"))
        // the deleted MicroVideo fields are not written
        assertFalse(xmp.contains("MicroVideo"))
        assertTrue(xmp.startsWith("<?xpacket begin=\"﻿\""))
        assertTrue(xmp.endsWith("<?xpacket end=\"w\"?>"))
    }

    @Test
    fun theXmpGoesAfterTheHeaderSegments() {
        val plain = jpeg()
        // SOI (2) + APP0 (2 + 16)
        assertEquals(20, MotionPhoto.insertAt(plain))
        val withExif = jpeg(exif = true)
        assertEquals(20 + 12, MotionPhoto.insertAt(withExif))
        val file = MotionPhoto.bytes(withExif, mp4)
        assertEquals(0xE1, file[32 + 1].toInt() and 0xFF)
        assertEquals(MotionPhoto.XMP_HEADER, String(file, 36, MotionPhoto.XMP_HEADER.length, Charsets.ISO_8859_1))
    }

    @Test
    fun theSegmentLengthCountsItself() {
        val seg = MotionPhoto.xmpSegment(MotionPhoto.xmp(999, 0))
        val len = ((seg[2].toInt() and 0xFF) shl 8) or (seg[3].toInt() and 0xFF)
        assertEquals(seg.size - 2, len)
    }

    @Test(expected = IllegalArgumentException::class)
    fun notAJpegIsRefused() {
        MotionPhoto.insertAt(b(1, 2, 3, 4, 5))
    }

    @Test(expected = IllegalStateException::class)
    fun aJpegWithXmpIsRefused() {
        val once = MotionPhoto.bytes(jpeg(), mp4)
        MotionPhoto.insertAt(once)
    }

    @Test
    fun theNameEndsInMp() {
        val name = MotionPhoto.fileName("Auvalys-Poster-20261127-101010")
        assertEquals("Auvalys-Poster-20261127-101010.MP.jpg", name)
        // the writer's name pattern of the format
        val pattern = Regex("""^([^\s/\\][^/\\]*MP)\.(JPG|jpg|JPEG|jpeg|HEIC|heic|AVIF|avif)""")
        assertTrue(pattern.matches(name))
    }
}
