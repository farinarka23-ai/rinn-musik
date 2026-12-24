package com.auvalys.music.feature.account.auvalys

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the app does with an answer link while a sign-in waits (security audit SEC-06): the state is compared first. */
class AuthJudgeTest {
    private val t = 1_800_000_000_000L
    private val mine = "S7ate-of-this-signin"

    private fun judge(uri: String, state: String? = mine, at: Long? = t, now: Long = t + 5_000) = AuthCodes.judge(AuthCodes.parseRedirect(uri), state, at, now)

    @Test
    fun theAnswerOfTheStartedSignInProceeds() {
        assertEquals(AuthCodes.Verdict.Proceed("h_0123abc"), judge("auvalys://auth/done?code=h_0123abc&state=$mine"))
    }

    @Test
    fun aCodeWithAnotherStateChangesNothing() {
        // before SEC-06 this used the waiting sign-in up and the real answer then said "expired"
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?code=x&state=y"))
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?code=x&state=${mine}x"))
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?code=x&state=${mine.dropLast(1)}"))
    }

    @Test
    fun anErrorLinkNeedsTheStateToo() {
        // a stateless error link cannot stop the sign-in or switch the Google buttons off
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?error=not_configured"))
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?error=access_denied"))
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?error=not_configured&state=other"))
        // with the right state it is the real answer
        assertEquals(AuthCodes.Verdict.Stopped("access_denied"), judge("auvalys://auth/done?error=access_denied&state=$mine"))
        assertEquals(AuthCodes.Verdict.Stopped("not_configured"), judge("auvalys://auth/done?error=not_configured&state=$mine"))
        assertEquals(AuthCodes.Verdict.Stopped("failed"), judge("auvalys://auth/done?error=failed&state=$mine"))
    }

    @Test
    fun withoutAStartedSignInEveryLinkIsIgnored() {
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?code=x&state=$mine", state = null, at = null))
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?error=failed&state=$mine", state = null, at = null))
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?code=x&state=$mine", state = mine, at = null))
    }

    @Test
    fun anOldSignInExpiresOnlyForItsOwnAnswer() {
        val late = t + AuthCodes.MAX_AGE_MS + 1
        assertEquals(AuthCodes.Verdict.Expired, judge("auvalys://auth/done?code=x&state=$mine", now = late))
        // a link with another state does not even tell it
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?code=x&state=nope", now = late))
        // an error of the old sign-in is still its own error
        assertEquals(AuthCodes.Verdict.Stopped("access_denied"), judge("auvalys://auth/done?error=access_denied&state=$mine", now = late))
    }

    @Test
    fun otherLinksAreIgnored() {
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://temu/K7P2QX9M"))
        assertEquals(AuthCodes.Verdict.Ignore, judge("auvalys://auth/done?code=x"))
        assertEquals(AuthCodes.Verdict.Ignore, judge("https://evil.example/auth/done?code=x&state=$mine"))
    }
}
