package com.auvalys.engine

import com.auvalys.engine.net.UploadUrls
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The address of the second request of a music upload must be a Google address (security audit SEC-18). */
class UploadUrlsTest {
    @Test
    fun youtubeAndGoogleHostsPass() {
        assertEquals("https://upload.youtube.com/upload/usermusic/http?upload_id=AbC&upload_protocol=resumable", UploadUrls.trusted("https://upload.youtube.com/upload/usermusic/http?upload_id=AbC&upload_protocol=resumable"))
        assertEquals("https://youtube.com/upload", UploadUrls.trusted(" https://youtube.com/upload "))
        assertEquals("https://upload.video.google.com/x", UploadUrls.trusted("https://upload.video.google.com/x"))
        assertEquals("https://content-youtube.googleapis.com/upload", UploadUrls.trusted("https://content-youtube.googleapis.com/upload"))
        assertEquals("https://upload.youtube.com/a", UploadUrls.trusted("HTTPS://UPLOAD.YOUTUBE.COM:443/a"))
    }

    @Test
    fun otherHostsSchemesAndPortsAreRefused() {
        assertNull(UploadUrls.trusted(null))
        assertNull(UploadUrls.trusted(""))
        assertNull(UploadUrls.trusted("http://upload.youtube.com/upload"))
        assertNull(UploadUrls.trusted("https://evil.example.com/upload"))
        assertNull(UploadUrls.trusted("https://youtube.com.evil.example/upload"))
        assertNull(UploadUrls.trusted("https://evilyoutube.com/upload"))
        assertNull(UploadUrls.trusted("https://notgoogle.com/upload"))
        assertNull(UploadUrls.trusted("https://upload.youtube.com@evil.example/upload"))
        assertNull(UploadUrls.trusted("https://evil.example@upload.youtube.com/upload"))
        assertNull(UploadUrls.trusted("https://upload.youtube.com:8443/upload"))
        assertNull(UploadUrls.trusted("https://203.0.113.9/upload"))
        assertNull(UploadUrls.trusted("//upload.youtube.com/upload"))
        assertNull(UploadUrls.trusted("javascript:alert(1)"))
        assertNull(UploadUrls.trusted("https://upload.youtube.com/" + "a".repeat(5000)))
    }
}
