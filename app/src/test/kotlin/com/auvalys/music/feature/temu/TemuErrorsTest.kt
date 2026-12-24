package com.auvalys.music.feature.temu

import com.auvalys.music.R
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialIdentity
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.social.SocialUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Server errors to problems and short messages, the name rules and the identity file. */
class TemuErrorsTest {
    @Test
    fun theErrorCodeOfTheBodyWins() {
        assertEquals("full", SocialProblem.FULL, SocialErrors.of(409, """{"error":"full","message":"10 members"}"""))
        assertEquals("too_many", SocialProblem.TOO_MANY, SocialErrors.of(409, """{"error":"too_many","message":"20"}"""))
        assertEquals("not_found", SocialProblem.NOT_FOUND, SocialErrors.of(404, """{"error":"not_found"}"""))
        assertEquals("rate_limited", SocialProblem.RATE_LIMITED, SocialErrors.of(429, """{"error":"rate_limited"}"""))
        assertEquals("unauthorized", SocialProblem.UNAUTHORIZED, SocialErrors.of(401, """{"error":"unauthorized"}"""))
        assertEquals("too_large", SocialProblem.TOO_LARGE, SocialErrors.of(413, """{"error":"too_large"}"""))
        assertEquals("bad_request", SocialProblem.BAD_REQUEST, SocialErrors.of(400, """{"error":"bad_request"}"""))
        assertEquals("forbidden", SocialProblem.FORBIDDEN, SocialErrors.of(403, """{"error":"forbidden"}"""))
        assertEquals("server", SocialProblem.SERVER, SocialErrors.of(500, """{"error":"server"}"""))
    }

    @Test
    fun withoutACodeTheStatusDecides() {
        assertEquals("nginx 502 page", SocialProblem.SERVER, SocialErrors.of(502, "<html>Bad Gateway</html>"))
        assertEquals("404", SocialProblem.NOT_FOUND, SocialErrors.of(404, ""))
        assertEquals("429", SocialProblem.RATE_LIMITED, SocialErrors.of(429, null))
        assertEquals("nginx flood guard 429 page", SocialProblem.RATE_LIMITED, SocialErrors.of(429, "<html><body>429 Too Many Requests</body></html>"))
        assertEquals("any 429, whatever the body says", SocialProblem.RATE_LIMITED, SocialErrors.of(429, """{"error":"server"}"""))
        assertEquals("401", SocialProblem.UNAUTHORIZED, SocialErrors.of(401, "{}"))
        assertEquals("unknown code, 409", SocialProblem.FULL, SocialErrors.of(409, """{"error":"something_new"}"""))
        assertEquals("413", SocialProblem.TOO_LARGE, SocialErrors.of(413, null))
    }

    @Test
    fun networkFailuresSayWhetherThePhoneIsOnline() {
        assertEquals("no connection", SocialProblem.OFFLINE, SocialErrors.ofIo(online = false))
        assertEquals("server not reachable", SocialProblem.UNREACHABLE, SocialErrors.ofIo(online = true))
    }

    @Test
    fun after429NothingIsSentUntilRetryAfter() {
        assertEquals("the server's time", 1_000L + 90_000L, SocialErrors.quietUntil(1_000L, 90L))
        assertEquals("no time given: 30 s", 1_000L + 30_000L, SocialErrors.quietUntil(1_000L, null))
        assertEquals("at most an hour", 1_000L + 3_600_000L, SocialErrors.quietUntil(1_000L, 86_400L))
        assertEquals("at least a second", 1_000L + 1_000L, SocialErrors.quietUntil(1_000L, 0L))
    }

    @Test
    fun retryAfterIsReadInSeconds() {
        assertEquals("seconds", 30L, SocialErrors.retryAfter(" 30 "))
        assertNull("http date form is ignored", SocialErrors.retryAfter("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertNull("none", SocialErrors.retryAfter(null))
    }

    @Test
    fun messagesAreShortAndFitThePlace() {
        assertEquals("offline", R.string.social_err_offline, TemuMessages.of(SocialProblem.OFFLINE, TemuPlace.OTHER))
        assertEquals("unknown code", R.string.temu_err_code, TemuMessages.of(SocialProblem.NOT_FOUND, TemuPlace.CODE))
        assertEquals("not a member any more", R.string.temu_err_gone, TemuMessages.of(SocialProblem.NOT_FOUND, TemuPlace.PAGE))
        assertEquals("forbidden page", R.string.temu_err_gone, TemuMessages.of(SocialProblem.FORBIDDEN, TemuPlace.PAGE))
        assertEquals("full", R.string.temu_err_full, TemuMessages.of(SocialProblem.FULL, TemuPlace.CODE))
        assertEquals("too many", R.string.temu_err_too_many, TemuMessages.of(SocialProblem.TOO_MANY, TemuPlace.OTHER))
        assertEquals("rate limited says try later", R.string.social_err_later, TemuMessages.of(SocialProblem.RATE_LIMITED, TemuPlace.CODE))
        assertEquals("server", R.string.social_err_later, TemuMessages.of(SocialProblem.SERVER, TemuPlace.PAGE))
        assertEquals("unreachable", R.string.social_err_later, TemuMessages.of(SocialProblem.UNREACHABLE, TemuPlace.OTHER))
        assertEquals("identity gone", R.string.social_err_identity, TemuMessages.of(SocialProblem.UNAUTHORIZED, TemuPlace.OTHER))
        assertEquals("bad name", R.string.social_err_name, SocialAccount.nameMessage(SocialProblem.BAD_REQUEST))
        assertEquals("rename offline", R.string.social_err_offline, SocialAccount.nameMessage(SocialProblem.OFFLINE))
    }

    @Test
    fun namesFollowTheServerRules() {
        assertEquals("trimmed", "Rizal", SocialAccount.cleanName("  Rizal "))
        assertNull("empty", SocialAccount.cleanName("   "))
        assertNull("31 characters", SocialAccount.cleanName("a".repeat(31)))
        assertEquals("30 characters", "a".repeat(30), SocialAccount.cleanName("a".repeat(30)))
        assertNull("control character", SocialAccount.cleanName("Ri\u0007zal"))
        assertNull("new line", SocialAccount.cleanName("Ri\nzal"))
        assertNull("right-to-left override", SocialAccount.cleanName("Ri\u202Ezal"))
        assertNull("direction mark", SocialAccount.cleanName("Rizal\u200F"))
        assertNull("invisible only", SocialAccount.cleanName("\u200B\u2060"))
        assertNull("spaces of other kinds only", SocialAccount.cleanName("\u3000\u00A0"))
        assertEquals("a joiner inside an emoji is fine", "\uD83D\uDC68\u200D\uD83C\uDFA4", SocialAccount.cleanName("\uD83D\uDC68\u200D\uD83C\uDFA4"))
        // 30 emoji are 60 UTF-16 units but 30 characters
        assertNotNull("emoji count as one each", SocialAccount.cleanName("🎵".repeat(30)))
        assertEquals("a long YouTube name is cut", 30, SocialAccount.suggest("x".repeat(40)).length)
        assertEquals("suggestion keeps a short name", "Rizal Dapz", SocialAccount.suggest(" Rizal Dapz "))
    }

    @Test
    fun theIdentityFileRoundTripsAndNeverPrintsTheToken() {
        val u = SocialUser("u_8Fq", "Rizal", "secret-token-43-chars", 1764400000000L)
        val back = SocialIdentity.decode(SocialIdentity.encode(u))
        assertNotNull("read back", back)
        assertEquals("id", "u_8Fq", back!!.id)
        assertEquals("name", "Rizal", back.name)
        assertEquals("token", "secret-token-43-chars", back.token)
        assertFalse("toString has no token", u.toString().contains("secret"))
        assertNull("broken file", SocialIdentity.decode("{oops"))
        assertNull("no token", SocialIdentity.decode("""{"id":"u_1","name":"A","token":""}"""))
        assertNull("missing file", SocialIdentity.decode(null))
    }
}
