package com.auvalys.music.feature.account.auvalys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** The server's answers of the account (AKUN-AUVALYS.md section 2): unknown fields ignored, broken ones refused. */
class AccountJsonTest {
    @Test
    fun theSignInAnswerIsRead() {
        val a =
            AccountJson.auth(
                """{"user":{"id":"u_8Fq","name":"Rizal","createdAt":1764400000000,"google":true,"username":"rizal","role":"user"},
                   "token":"tok_ABC-def_123","created":false,"merged":true,"future":{"x":1}}""",
            )
        assertNotNull("parsed", a)
        a!!
        assertEquals("user id", "u_8Fq", a.user.id)
        assertEquals("name", "Rizal", a.user.name)
        assertTrue("google flag", a.user.google)
        assertEquals("username", "rizal", a.user.username)
        assertEquals("token", "tok_ABC-def_123", a.token)
        assertTrue("merged", a.merged)
        assertFalse("not created", a.created)
        assertNull("no e-mail sent", a.email)
    }

    @Test
    fun aNewLinkedUserWithoutTheGoogleFlagReadsAsNotGoogle() {
        val a = AccountJson.auth("""{"user":{"id":"u_1","name":"Pengguna Auvalys"},"token":"t","created":true}""")!!
        assertTrue("created", a.created)
        assertFalse("merged defaults to false", a.merged)
        assertFalse("google defaults to false", a.user.google)
    }

    @Test
    fun theEmailComesFromTheAnswerOrItsIdToken() {
        assertEquals("email field", "a@b.co", AccountJson.auth("""{"user":{"id":"u_1","google":true},"token":"t","email":"a@b.co"}""")!!.email)
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"email":"c@d.co"}""".toByteArray())
        assertEquals("from the id token", "c@d.co", AccountJson.auth("""{"user":{"id":"u_1","google":true},"token":"t","idToken":"h.$payload.s"}""")!!.email)
        assertNull("a broken e-mail is not shown", AccountJson.auth("""{"user":{"id":"u_1"},"token":"t","email":"not an email"}""")!!.email)
    }

    @Test
    fun answersWithoutUserOrTokenAreRefused() {
        assertNull("no token", AccountJson.auth("""{"user":{"id":"u_1"}}"""))
        assertNull("empty token", AccountJson.auth("""{"user":{"id":"u_1"},"token":"  "}"""))
        assertNull("token with a space", AccountJson.auth("""{"user":{"id":"u_1"},"token":"a b"}"""))
        assertNull("no user", AccountJson.auth("""{"token":"t"}"""))
        assertNull("user without id", AccountJson.auth("""{"user":{"name":"x"},"token":"t"}"""))
        assertNull("not JSON", AccountJson.auth("<html>502</html>"))
        assertNull("empty", AccountJson.auth(""))
    }

    @Test
    fun sessionsAreReadFromAnArrayOrAnObject() {
        val arr = AccountJson.sessions("""[{"id":"s_2","label":"Redmi","createdAt":1,"lastSeen":50,"current":false},{"id":"s_1","label":"itel A70","lastSeen":10,"current":true},{"label":"no id"}]""")!!
        assertEquals("entries without id dropped", 2, arr.size)
        assertEquals("this device first", "s_1", arr[0].id)
        assertTrue("current", arr[0].current)
        val obj = AccountJson.sessions("""{"sessions":[{"id":"s_9","label":"Tab","lastSeen":5}]}""")!!
        assertEquals("wrapped list", listOf("s_9"), obj.map { it.id })
        assertNull("not a list", AccountJson.sessions("""{"x":1}"""))
    }

    @Test
    fun backupsAreNewestFirst() {
        val list = AccountJson.backups("""{"backups":[{"id":"b_1","at":100,"size":10,"sha256":"aa"},{"id":"b_2","at":300,"size":20},{"id":"","at":999}]}""")!!
        assertEquals("order and blank ids", listOf("b_2", "b_1"), list.map { it.id })
        assertNull("no hash given", list[0].sha256)
        assertEquals("empty list", 0, AccountJson.backups("""{"backups":[]}""")!!.size)
        assertNull("missing list", AccountJson.backups("""{}"""))
        val stored = AccountJson.stored("""{"id":"b_7","at":1764400000000,"size":12345}""")!!
        assertEquals("stored id", "b_7", stored.id)
        assertEquals("stored size", 12345L, stored.size)
    }

    @Test
    fun errorsMapToProblems() {
        assertEquals("need account", AccountProblem.NEED_ACCOUNT, AccountJson.problem(403, """{"error":"need_account","message":"x"}"""))
        assertEquals("plain 403", AccountProblem.FORBIDDEN, AccountJson.problem(403, ""))
        assertEquals("storage full by code", AccountProblem.STORAGE_FULL, AccountJson.problem(507, """{"error":"storage_full"}"""))
        assertEquals("storage full by status", AccountProblem.STORAGE_FULL, AccountJson.problem(507, "<html>"))
        assertEquals("nginx 429 page", AccountProblem.RATE_LIMITED, AccountJson.problem(429, "<html>Too Many Requests</html>"))
        assertEquals("too large", AccountProblem.TOO_LARGE, AccountJson.problem(413, "<html>"))
        assertEquals("unauthorized", AccountProblem.UNAUTHORIZED, AccountJson.problem(401, """{"error":"unauthorized"}"""))
        assertEquals("bad request", AccountProblem.BAD_REQUEST, AccountJson.problem(400, """{"error":"bad_request"}"""))
        assertEquals("server", AccountProblem.SERVER, AccountJson.problem(502, ""))
        assertEquals("Google unreachable", AccountProblem.SERVER, AccountJson.problem(503, """{"error":"server"}"""))
        assertEquals("no Google sign-in on the server yet", AccountProblem.NOT_CONFIGURED, AccountJson.problem(503, """{"error":"not_configured"}"""))
        assertEquals("a used or old handoff code", AccountProblem.NOT_FOUND, AccountJson.problem(404, """{"error":"not_found"}"""))
        assertEquals("a wrong verifier", AccountProblem.FORBIDDEN, AccountJson.problem(403, """{"error":"forbidden"}"""))
        assertEquals("retry after seconds", 30L, AccountJson.retryAfter(" 30 "))
        assertNull("retry after date form", AccountJson.retryAfter("Wed, 21 Oct 2026 07:28:00 GMT"))
    }
}
