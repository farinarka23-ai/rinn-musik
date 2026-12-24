package com.auvalys.music.feature.account.auvalys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** The browser sign-in's state, PKCE pair, start link and answer link (AKUN-AUVALYS.md section 2). */
class AuthCodesTest {
    @Test
    fun challengeIsTheS256OfTheVerifier() {
        // the example of RFC 7636, appendix B
        assertEquals("RFC 7636 example", "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", AuthCodes.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test
    fun verifierAndStateAreRandomUrlSafeAndLongEnough() {
        val v = AuthCodes.newVerifier()
        val s = AuthCodes.newState()
        assertEquals("verifier of 32 bytes is 43 characters", 43, v.length)
        assertEquals("state of 16 bytes is 22 characters", 22, s.length)
        val urlSafe = Regex("^[A-Za-z0-9_-]+$")
        assertTrue("verifier url-safe", urlSafe.matches(v))
        assertTrue("state url-safe", urlSafe.matches(s))
        assertNotEquals("a new verifier each time", v, AuthCodes.newVerifier())
        assertNotEquals("a new state each time", s, AuthCodes.newState())
    }

    @Test
    fun startLinkCarriesStateAndChallenge() {
        val url = AuthCodes.startUrl("https://srv.auvalys.id", "st_ate", "ch-al")
        assertEquals("start link", "https://srv.auvalys.id/v1/auth/google/start?state=st_ate&challenge=ch-al", url)
    }

    @Test
    fun theAnswerLinkIsRead() {
        assertEquals(
            "code and state",
            AuthCodes.Redirect.Code("h_0123abc", "S7ate"),
            AuthCodes.parseRedirect("auvalys://auth/done?code=h_0123abc&state=S7ate"),
        )
        assertEquals("order and a fragment do not matter", AuthCodes.Redirect.Code("abc", "xyz"), AuthCodes.parseRedirect("auvalys://auth/done?state=xyz&code=abc#frag"))
        assertEquals("encoded values", AuthCodes.Redirect.Code("a-b.c~d", "x y"), AuthCodes.parseRedirect("auvalys://auth/done?code=a-b.c%7Ed&state=x%20y"))
        assertEquals("an error", AuthCodes.Redirect.Failed("access_denied", "xyz"), AuthCodes.parseRedirect("auvalys://auth/done?error=access_denied&state=xyz"))
        assertEquals("the server failed", AuthCodes.Redirect.Failed("failed", "xyz"), AuthCodes.parseRedirect("auvalys://auth/done?error=failed&state=xyz"))
    }

    @Test
    fun otherLinksAreNotOurs() {
        val notOurs = AuthCodes.Redirect.NotOurs
        assertEquals("null", notOurs, AuthCodes.parseRedirect(null))
        assertEquals("another host", notOurs, AuthCodes.parseRedirect("auvalys://temu/K7P2QX9M"))
        assertEquals("another path", notOurs, AuthCodes.parseRedirect("auvalys://auth/donex?code=a&state=b"))
        assertEquals("https look-alike", notOurs, AuthCodes.parseRedirect("https://auth/done?code=a&state=b"))
        assertEquals("no state", notOurs, AuthCodes.parseRedirect("auvalys://auth/done?code=abc"))
        assertEquals("no code", notOurs, AuthCodes.parseRedirect("auvalys://auth/done?state=abc"))
        assertEquals("a repeated key", notOurs, AuthCodes.parseRedirect("auvalys://auth/done?code=a&code=b&state=s"))
        assertEquals("a code with odd characters", notOurs, AuthCodes.parseRedirect("auvalys://auth/done?code=a%22%3Cb&state=s"))
        assertEquals("a code too long", notOurs, AuthCodes.parseRedirect("auvalys://auth/done?code=" + "a".repeat(600) + "&state=s"))
    }

    @Test
    fun stateIsComparedExactly() {
        assertTrue("same", AuthCodes.stateMatches("abc", "abc"))
        assertFalse("other", AuthCodes.stateMatches("abc", "abd"))
        assertFalse("prefix", AuthCodes.stateMatches("abc", "ab"))
        assertFalse("none expected", AuthCodes.stateMatches(null, "abc"))
        assertFalse("none given", AuthCodes.stateMatches("abc", ""))
    }

    @Test
    fun aStartedSignInExpires() {
        val t = 1_800_000_000_000L
        assertTrue("just started", AuthCodes.fresh(t, t + 1000))
        assertTrue("ten minutes", AuthCodes.fresh(t, t + 10 * 60_000))
        assertFalse("too old", AuthCodes.fresh(t, t + AuthCodes.MAX_AGE_MS + 1))
        assertFalse("from the future", AuthCodes.fresh(t + 5 * 60_000, t))
    }

    @Test
    fun deviceLabelNamesTheMakerOnce() {
        assertEquals("maker added", "itel A70", AuthCodes.deviceLabel("itel", "A70"))
        assertEquals("maker in front of a model code", "samsung SM-A346E", AuthCodes.deviceLabel("samsung", "SM-A346E"))
        assertEquals("model with the maker", "Xiaomi 13T", AuthCodes.deviceLabel("Xiaomi", "Xiaomi 13T"))
        assertEquals("nothing known", "Android", AuthCodes.deviceLabel(null, " "))
        assertTrue("never too long", AuthCodes.deviceLabel("Maker", "M".repeat(80)).length <= AuthCodes.MAX_LABEL)
        assertEquals("control characters and spaces cleaned", "itel A 70", AuthCodes.deviceLabel("itel\n", " A   70\u0007"))
    }

    @Test
    fun emailComesFromTheIdTokenClaims() {
        fun part(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        val jwt = part("{\"alg\":\"RS256\"}") + "." + part("{\"sub\":\"123\",\"email\":\"rizal@example.com\",\"email_verified\":true}") + ".sig"
        assertEquals("email claim", "rizal@example.com", AuthCodes.emailFromIdToken(jwt))
        assertNull("no email claim", AuthCodes.emailFromIdToken(part("{}") + "." + part("{\"sub\":\"1\"}") + ".s"))
        assertNull("not a token", AuthCodes.emailFromIdToken("abc"))
        assertNull("broken payload", AuthCodes.emailFromIdToken("a.%%%.c"))
        assertNull("odd address", AuthCodes.cleanEmail("two@@example.com"))
        assertNull("spaces", AuthCodes.cleanEmail("a b@example.com"))
        assertEquals("trimmed", "a@b.co", AuthCodes.cleanEmail("  a@b.co "))
    }

    @Test
    fun onlyGooglePicturesAreKept() {
        val pic = "https://lh3.googleusercontent.com/a/ACg8ocK=s96-c"
        assertEquals("Google picture", pic, AuthCodes.cleanPicture(pic))
        assertNull("other host", AuthCodes.cleanPicture("https://evil.example.com/googleusercontent.com/x.png"))
        assertNull("look-alike host", AuthCodes.cleanPicture("https://googleusercontent.com.evil.example/x.png"))
        assertNull("plain http", AuthCodes.cleanPicture("http://lh3.googleusercontent.com/a/x"))
        assertNull("nothing", AuthCodes.cleanPicture(null))
    }

    @Test
    fun theSignInAnswerCarriesThePicture() {
        val a = AccountJson.auth("""{"user":{"id":"u_1","name":"Budi Aja","google":true},"token":"t","email":"a@b.co","googleName":"Budi Aja","picture":"https://lh3.googleusercontent.com/a/x=s96-c"}""")!!
        assertEquals("picture", "https://lh3.googleusercontent.com/a/x=s96-c", a.picture)
        assertEquals("name from the server", "Budi Aja", a.user.name)
        assertNull("no picture from an old server", AccountJson.auth("""{"user":{"id":"u_1"},"token":"t"}""")!!.picture)
    }
}
