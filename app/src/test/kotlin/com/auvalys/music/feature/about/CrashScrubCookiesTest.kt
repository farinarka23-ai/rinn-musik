package com.auvalys.music.feature.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cookie names of Google and YouTube, and the long runs with slashes (security audit SEC-03). */
class CrashScrubCookiesTest {
    private val mapId = "r8-map-id-464659489d35b83c0beff59d6423483b73075d6b4c43a7a0f80c8f555c09cdaa"

    @Test
    fun theCookiesOfGoogleAndYouTubeGoByName() {
        assertEquals("cookie jar SAPISID=[removed] end", CrashScrub.scrub("cookie jar SAPISID=Ab12Cd34Ef56Gh78/Ij90Kl12Mn34Op56Q end"))
        assertEquals("APISID=[removed]", CrashScrub.scrub("APISID=x9Yz/8AbCdEf1234567"))
        assertEquals("sid=[removed] hsid=[removed] ssid=[removed]", CrashScrub.scrub("sid=g.a000mAbCdEf hsid=A1b2C3d4E5 ssid=Aq1w2e3r4"))
        assertEquals("SIDCC=[removed]", CrashScrub.scrub("SIDCC=AKEyXzW_9-abcdefghij"))
        assertEquals("__Secure-3PSID=[removed]", CrashScrub.scrub("__Secure-3PSID=g.a000mAbCdEfGhIjKl"))
        assertEquals("__Secure-1PSIDTS=[removed] __Secure-3PAPISID=[removed] __Host-GAPS=[removed]", CrashScrub.scrub("__Secure-1PSIDTS=sidts-CjEB1234 __Secure-3PAPISID=Zk9LmN2pQrSt/UvWxYaBcDeFgHi __Host-GAPS=1:abcDEF123"))
        assertEquals("YSC=[removed]; VISITOR_INFO1_LIVE=[removed]; LOGIN_INFO=[removed]", CrashScrub.scrub("YSC=abcDEF123; VISITOR_INFO1_LIVE=xYz-123_abc; LOGIN_INFO=AFmmF2sw:QUQ3MjNm"))
        assertEquals("NID=[removed] AEC=[removed] SOCS=[removed]", CrashScrub.scrub("NID=511=abcDEF AEC=Ae3NU9Mx SOCS=CAESHAgB"))
    }

    @Test
    fun theSameNamesInJsonAndWithColons() {
        assertEquals(
            "{\"SID\":\"[removed]\",\"HSID\":\"[removed]\",\"SSID\":\"[removed]\",\"APISID\":\"[removed]\"}",
            CrashScrub.scrub("{\"SID\":\"g.a000mAbCdEf\",\"HSID\":\"A1b2C3d4E5\",\"SSID\":\"Aq1w2e3r4\",\"APISID\":\"x/y123abc\"}"),
        )
        assertEquals("visitorData: [removed]", CrashScrub.scrub("visitorData: CgtBYmNEZWY5MTIzKJ"))
        assertEquals("visitor_data=[removed]", CrashScrub.scrub("visitor_data=CgtBYmNEZWY5MTIzKJ"))
        assertEquals("datasync_id=[removed]", CrashScrub.scrub("datasync_id=1234567890||0987654321"))
    }

    @Test
    fun aValueWithAnySlashIsNoLongerLetThrough() {
        // 33 characters, a slash in the middle, two pieces of 16: before SEC-03 this passed as "a path of short words"
        val run = "AbCd1234EfGh5678/IjKl9012MnOp3456"
        assertEquals("secret value [b64] here", CrashScrub.scrub("secret value $run here"))
        assertEquals("[b64]", CrashScrub.scrub(run))
        // a long path without a digit is still a path
        val words = "kotlinx/coroutines/internal/ThreadContextKt/SomethingElse"
        assertEquals(words, CrashScrub.scrub(words))
        // an absolute path (it starts with a slash) is left to the path rules, which keep only its extension
        assertEquals("open <path>.mp3 now", CrashScrub.scrub("open /storage/emulated/0/Music/Artist-Name-X/song.mp3 now"))
        assertEquals("cannot read <path>.mp3 now", CrashScrub.scrub("cannot read file:///storage/emulated/0/Download/lagu.mp3 now"))
        // a value with a slash that follows a name is still a token
        assertEquals("[b64]", CrashScrub.scrub("x" + run))
        assertEquals("a [b64] b", CrashScrub.scrub("a x/$run b"))
    }

    @Test
    fun theBuildIdOfTheR8FramesIsStillIntact() {
        val frame = " at a89.b($mapId:55)"
        assertEquals(frame, CrashScrub.scrub(frame))
        // a hex run that is not a build id still goes
        assertEquals("id [hex]", CrashScrub.scrub("id 464659489d35b83c0beff59d6423483b73075d6b4c43a7a0f80c8f555c09cdaa"))
    }

    @Test
    fun ordinaryTextWithTheseWordsIsNotMangled() {
        for (text in listOf("Consider the side effects", "a sid is not here", "the nid card", "resident evil", "System.out", "Session closed", "visitors welcome", "ssid unknown")) {
            assertEquals(text, CrashScrub.scrub(text))
        }
        // a word that only ends in the name is not the name
        assertFalse(CrashScrub.scrub("consid=5").contains("[removed]"))
        assertTrue(CrashScrub.scrub("sid=5").contains("[removed]"))
    }

    @Test
    fun scrubbingTwiceStaysTheSame() {
        val text = "SAPISID=Ab12Cd34Ef56Gh78/Ij90Kl12Mn34Op56Q; __Secure-3PSID=g.a000mAbCdEf; YSC=abc; AbCd1234EfGh5678/IjKl9012MnOp3456"
        val once = CrashScrub.scrub(text)
        assertEquals(once, CrashScrub.scrub(once))
        assertFalse(once.contains("Ab12Cd34"))
        assertFalse(once.contains("g.a000"))
    }
}
