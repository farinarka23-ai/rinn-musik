package com.auvalys.music.feature.account.auvalys

import com.auvalys.music.R
import com.auvalys.music.feature.account.auvalys.SatuAkun.WelcomeStep
import com.auvalys.music.feature.live.LiveGate
import com.auvalys.music.feature.live.LiveGates
import com.auvalys.music.feature.live.LiveMessages
import com.auvalys.music.feature.social.SocialAccount
import com.auvalys.music.feature.social.SocialErrors
import com.auvalys.music.feature.social.SocialProblem
import com.auvalys.music.feature.social.Usernames
import com.auvalys.music.feature.temu.TemuMessages
import com.auvalys.music.feature.temu.TemuPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Satu akun" (docs/spec/SATU-AKUN.md): the username proposal, the gates, the onboarding's steps, the 30-day rule. */
class SatuAkunTest {
    @Test
    fun usernamesAreCleanedToTheRules() {
        assertEquals("lower case", "rizal", Usernames.clean("Rizal"))
        assertEquals("only a-z 0-9 _ .", "rizal_p.99music", Usernames.clean("Rizal_P.99+music"))
        assertEquals("spaces and dashes dropped", "rizaldapz", Usernames.clean("Rizal Dapz-"))
        assertEquals("two dots become one", "ri.zal", Usernames.clean("ri..zal"))
        assertEquals("a dropped sign between dots", "ri.zal", Usernames.clean("ri.+.zal"))
        assertEquals("dots off both ends", "rizal", Usernames.clean(".rizal."))
        assertEquals("a leading _ goes too", "rizal_", Usernames.clean("__rizal_"))
        assertEquals("accents folded", "jose", Usernames.clean("José"))
        assertEquals("at most 20", 20, Usernames.clean("a".repeat(30)).length)
        assertEquals("no dot left at the end after cutting", "a".repeat(19), Usernames.clean("a".repeat(19) + ".bcd"))
        assertEquals("nothing usable", "", Usernames.clean("🎵 —"))
        assertEquals("null", "", Usernames.clean(null))
        // whatever comes out has no character the rules refuse
        for (raw in listOf("Ánh Nguyễn", "x.y..z.", "...", "a_b.c", "R!Z@L")) {
            val c = Usernames.clean(raw)
            assertTrue("only allowed characters: $raw", c.all { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '.' })
            assertFalse("no ..: $raw", c.contains(".."))
            assertFalse("no . at the end: $raw", c.endsWith('.'))
        }
    }

    @Test
    fun theFieldStartsFromTheGmailName() {
        assertEquals("the local part", "rizal.dapz", Usernames.seed("Rizal.Dapz@example.com", "Rizal Dapz"))
        assertEquals("plus part dropped as a sign", "rizalmusic", Usernames.seed("rizal+music@example.com", null))
        assertEquals("too short -> the Google name", "rizaldapz", Usernames.seed("rd@x.id", "Rizal Dapz"))
        assertEquals("reserved -> the Google name", "rizal", Usernames.seed("admin@x.id", "Rizal"))
        assertEquals("both unusable but long enough: the e-mail's form, the check says why", "admin", Usernames.seed("admin@x.id", "R"))
        assertEquals("still too short -> empty", "", Usernames.seed("rd@x.id", "R"))
        assertEquals("no e-mail", "rizal", Usernames.seed(null, "Rizal"))
        assertEquals("nothing", "", Usernames.seed(null, null))
        assertNull("a usable proposal passes the rules", Usernames.problem(Usernames.seed("Rizal.Dapz@example.com", null)))
    }

    @Test
    fun theServersSuggestionsAreRead() {
        val taken = SocialAccount.parseAvailability("""{"name":"rizal","available":false,"reason":"taken","suggestions":["rizal07","Rizal.ok","rizal","bad..name","admin","rizal07"]}""", "rizal")!!
        assertEquals("taken", SocialAccount.NameCheck.TAKEN, taken.check)
        assertEquals("valid, new, not the asked one, no repeats", listOf("rizal07", "rizal.ok"), taken.suggestions)
        val old = SocialAccount.parseAvailability("""{"name":"rizal","available":false,"reason":"reserved"}""", "rizal")!!
        assertEquals("server 0.3.2: no suggestions", SocialAccount.NameCheck.RESERVED, old.check)
        assertTrue("none", old.suggestions.isEmpty())
        val free = SocialAccount.parseAvailability("""{"name":"rizal","available":true,"suggestions":["x99"]}""", "rizal")!!
        assertEquals("available", SocialAccount.NameCheck.AVAILABLE, free.check)
        assertTrue("no chips when it is free", free.suggestions.isEmpty())
        val many = SocialAccount.parseAvailability("""{"available":false,"reason":"taken","suggestions":["aaa1","aaa2","aaa3","aaa4"]}""", "aaa")!!
        assertEquals("at most 3", 3, many.suggestions.size)
        assertEquals("invalid", SocialAccount.NameCheck.INVALID, SocialAccount.parseAvailability("""{"available":false,"reason":"invalid"}""", "x")!!.check)
        assertNull("not an answer", SocialAccount.parseAvailability("<html>", "x"))
    }

    @Test
    fun needAccountIsItsOwnProblem() {
        assertEquals("need_account", SocialProblem.NEED_ACCOUNT, SocialErrors.of(403, """{"error":"need_account","message":"sign in with Google"}"""))
        assertEquals("a plain 403 stays forbidden", SocialProblem.FORBIDDEN, SocialErrors.of(403, """{"error":"forbidden"}"""))
        assertEquals("its message", R.string.social_err_need_account, SocialErrors.message(SocialProblem.NEED_ACCOUNT))
        assertEquals("Titik Temu says the same", R.string.social_err_need_account, TemuMessages.of(SocialProblem.NEED_ACCOUNT, TemuPlace.PAGE))
        assertEquals("the live code", R.string.social_err_need_account, LiveMessages.of("need_account"))
    }

    @Test
    fun aUsernameChangedTooSoonNamesItsDay() {
        val days30 = 30L * 24 * 3600
        assertEquals("a too_soon wait of 30 days is kept", days30, SocialErrors.waitOf(SocialProblem.TOO_SOON, days30.toString()))
        assertNull("other waits stay at most a day", SocialErrors.waitOf(SocialProblem.RATE_LIMITED, days30.toString()))
        assertEquals("a short wait", 30L, SocialErrors.waitOf(SocialProblem.RATE_LIMITED, "30"))
        assertNull("too long even for too_soon", SocialErrors.waitOf(SocialProblem.TOO_SOON, (40L * 24 * 3600).toString()))
        val now = 1_000_000L
        assertEquals("from Retry-After", now + 3_600_000L, SatuAkun.nextChangeFromTooSoon(now, 3_600L))
        assertEquals("no Retry-After: 30 days", now + SatuAkun.USERNAME_COOLDOWN_MS, SatuAkun.nextChangeFromTooSoon(now, null))
        assertEquals("a set starts the 30 days", now + SatuAkun.USERNAME_COOLDOWN_MS, SatuAkun.nextChangeAfterSet(now, null, "rizal"))
        assertEquals("the same name changes nothing", 0L, SatuAkun.nextChangeAfterSet(now, "rizal", "rizal"))
        assertTrue("blocked before", SatuAkun.changeBlocked(now + 1, now, hasUsername = true))
        assertFalse("free after", SatuAkun.changeBlocked(now - 1, now, hasUsername = true))
        assertFalse("never blocked without a username", SatuAkun.changeBlocked(now + 1, now, hasUsername = false))
    }

    @Test
    fun theWelcomeGoesOnStepByStep() {
        val full = SatuAkun.plan(hasUsername = false, youtubeConnected = false)
        assertEquals("username, then YouTube Music", listOf(WelcomeStep.USERNAME, WelcomeStep.YOUTUBE), full)
        assertEquals("a reinstall with a username: only YouTube Music", listOf(WelcomeStep.YOUTUBE), SatuAkun.plan(hasUsername = true, youtubeConnected = false))
        assertTrue("nothing left", SatuAkun.plan(hasUsername = true, youtubeConnected = true).isEmpty())
        assertEquals("first step", WelcomeStep.USERNAME, SatuAkun.next(full, WelcomeStep.INTRO))
        assertEquals("then", WelcomeStep.YOUTUBE, SatuAkun.next(full, WelcomeStep.USERNAME))
        assertNull("done", SatuAkun.next(full, WelcomeStep.YOUTUBE))
        assertNull("an empty plan is done at once", SatuAkun.next(emptyList(), WelcomeStep.INTRO))
        assertEquals("Back one step", WelcomeStep.USERNAME, SatuAkun.back(full, WelcomeStep.YOUTUBE))
        assertEquals("Back to the first screen", WelcomeStep.INTRO, SatuAkun.back(full, WelcomeStep.USERNAME))
        assertEquals("Back without the username step", WelcomeStep.INTRO, SatuAkun.back(listOf(WelcomeStep.YOUTUBE), WelcomeStep.YOUTUBE))
        assertNull("nothing before the first screen", SatuAkun.back(full, WelcomeStep.INTRO))
    }

    @Test
    fun theGatesNeedTheAccount() {
        assertTrue("the account's user", SatuAkun.signedIn("u_1", "u_1"))
        assertFalse("an old anonymous identity", SatuAkun.signedIn(null, "u_1"))
        assertFalse("another user", SatuAkun.signedIn("u_1", "u_2"))
        assertFalse("nothing", SatuAkun.signedIn(null, null))
        assertEquals("no account", LiveGate.ACCOUNT, LiveGates.of(signedIn = false, username = "rizal", rulesAccepted = true))
        assertEquals("no username", LiveGate.NAME, LiveGates.of(signedIn = true, username = null, rulesAccepted = true))
        assertEquals("rules once", LiveGate.RULES, LiveGates.of(signedIn = true, username = "rizal", rulesAccepted = false))
        assertEquals("ready", LiveGate.READY, LiveGates.of(signedIn = true, username = "rizal", rulesAccepted = true))
        assertTrue("after a sign-in the username is asked", SatuAkun.askUsernameAfterSignIn(hasUsername = false, toLive = false))
        assertFalse("not with one", SatuAkun.askUsernameAfterSignIn(hasUsername = true, toLive = false))
        assertFalse("Dengar Bersama asks it itself", SatuAkun.askUsernameAfterSignIn(hasUsername = false, toLive = true))
    }
}
