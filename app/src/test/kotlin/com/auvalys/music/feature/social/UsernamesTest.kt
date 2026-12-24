package com.auvalys.music.feature.social

import com.auvalys.music.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Usernames (DENGAR-BERSAMA.md section 1) and the new server answers about them. */
class UsernamesTest {
    @Test
    fun validNamesPass() {
        for (n in listOf("rizal", "dapz_99", "a.b.c", "007", "x" + "y".repeat(19))) assertNull("valid: $n", Usernames.problem(n))
    }

    @Test
    fun theRulesAreChecked() {
        assertEquals("short", Usernames.Problem.SHORT, Usernames.problem("ab"))
        assertEquals("long", Usernames.Problem.LONG, Usernames.problem("a".repeat(21)))
        assertEquals("capitals", Usernames.Problem.CHARS, Usernames.problem("Rizal"))
        assertEquals("space", Usernames.Problem.CHARS, Usernames.problem("ri zal"))
        assertEquals("dash", Usernames.Problem.CHARS, Usernames.problem("ri-zal"))
        assertEquals("starts with _", Usernames.Problem.START, Usernames.problem("_rizal"))
        assertEquals("starts with .", Usernames.Problem.START, Usernames.problem(".rizal"))
        assertEquals("two dots", Usernames.Problem.DOTS, Usernames.problem("ri..zal"))
        assertEquals("ends with .", Usernames.Problem.END, Usernames.problem("rizal."))
        assertEquals("reserved", Usernames.Problem.RESERVED, Usernames.problem("admin"))
        assertEquals("reserved prefix", Usernames.Problem.RESERVED, Usernames.problem("auvalys_id"))
        assertEquals("every reserved name", 21, Usernames.RESERVED.size)
        assertTrue("all reserved refused", Usernames.RESERVED.all { Usernames.problem(it) != null })
    }

    @Test
    fun typedTextIsCleaned() {
        assertEquals("@ and case", "rizal", Usernames.normalize(" @Rizal "))
        assertEquals("only allowed characters", "rizal.p_1", Usernames.typed("Rizal.P_1!"))
        assertEquals("cut to 20", 20, Usernames.typed("a".repeat(30)).length)
    }

    @Test
    fun aProposalComesFromTheDisplayName() {
        assertEquals("spaces become dots", "rizal.dapz", Usernames.suggest("Rizal Dapz"))
        assertEquals("accents dropped", "anh", Usernames.suggest("Ánh"))
        assertEquals("signs dropped", "dapz.dev", Usernames.suggest("  DAPZ - DEV!! "))
        assertEquals("no letters", "", Usernames.suggest("🎵"))
        assertNull("the proposal is valid", Usernames.problem(Usernames.suggest("Rizal Dapz")))
    }

    @Test
    fun theServersUsernameAnswersAreTold() {
        assertEquals("taken", SocialProblem.TAKEN, SocialErrors.of(409, """{"error":"taken"}"""))
        assertEquals("reserved", SocialProblem.RESERVED, SocialErrors.of(409, """{"error":"reserved"}"""))
        assertEquals("too soon", SocialProblem.TOO_SOON, SocialErrors.of(429, """{"error":"too_soon","message":"30 days"}"""))
        assertEquals("other 429 stays rate limited", SocialProblem.RATE_LIMITED, SocialErrors.of(429, """{"error":"rate_limited"}"""))
        assertEquals("Titik Temu's 409 unchanged", SocialProblem.FULL, SocialErrors.of(409, """{"error":"full"}"""))
        assertEquals("taken message", R.string.social_err_username_taken, SocialAccount.usernameMessage(SocialProblem.TAKEN))
        assertEquals("too soon message", R.string.social_err_username_too_soon, SocialAccount.usernameMessage(SocialProblem.TOO_SOON))
        assertEquals("invalid message", R.string.social_err_username_invalid, SocialAccount.usernameMessage(SocialProblem.BAD_REQUEST))
    }

    @Test
    fun theIdentityKeepsUsernameAndRole() {
        val u = SocialUser("u_1", "Rizal", "tok", 5L, username = "rizal", role = SocialUser.ROLE_ADMIN)
        val back = SocialIdentity.decode(SocialIdentity.encode(u))
        assertNotNull("read back", back)
        assertEquals("username", "rizal", back!!.username)
        assertTrue("admin", back.admin)
        val old = SocialIdentity.decode("""{"id":"u_2","name":"Dapz","token":"t","createdAt":1}""")
        assertNull("a file from Titik Temu has no username", old!!.username)
        assertEquals("role defaults to user", SocialUser.ROLE_USER, old.role)
        val info = SocialAccount.parseUser("""{"id":"u_1","name":"Rizal","username":"rizal","role":"user","createdAt":1,"extra":true}""")
        assertEquals("server user", "rizal", info?.username)
        assertNull("not a user", SocialAccount.parseUser("""{"name":"x"}"""))
    }
}
