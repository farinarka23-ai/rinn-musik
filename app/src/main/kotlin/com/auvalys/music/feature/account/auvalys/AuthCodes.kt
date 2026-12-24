package com.auvalys.music.feature.account.auvalys

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * The pure parts of the Google sign-in through the browser (AKUN-AUVALYS.md section 2, "Browser fallback"): the
 * random state and the PKCE pair the app sends, the start link, the check of the link the server sends back
 * (`auvalys://auth/done?code=..&state=..`), the device label of the sessions list and the e-mail of an ID token.
 * No Android here, so all of it is tested on the JVM.
 */
internal object AuthCodes {
    const val START_PATH = "/v1/auth/google/start"
    const val SCHEME = "auvalys"
    const val HOST = "auth"
    const val PATH = "/done"

    /** A started sign-in is forgotten after this long (the server's handoff lives 60 s after the Google page). */
    const val MAX_AGE_MS = 15 * 60_000L

    /** The longest handoff code accepted (the server's are short; a longer one is not ours). */
    private const val MAX_CODE = 512

    /** The label the sessions list shows for this device, at most this long. */
    const val MAX_LABEL = 40

    private val urlB64 = Base64.getUrlEncoder().withoutPadding()

    /** [bytes] random bytes as base64url without padding. */
    fun random(bytes: Int, rng: SecureRandom = SecureRandom()): String {
        val b = ByteArray(bytes)
        rng.nextBytes(b)
        return urlB64.encodeToString(b)
    }

    /** The PKCE verifier: 32 random bytes, 43 characters (RFC 7636 allows 43..128). */
    fun newVerifier(rng: SecureRandom = SecureRandom()): String = random(32, rng)

    /** The state that ties the answer to this sign-in: 16 random bytes, 22 characters. */
    fun newState(rng: SecureRandom = SecureRandom()): String = random(16, rng)

    /** base64url (no padding) of the SHA-256 of the verifier's ASCII bytes (PKCE "S256"). */
    fun challenge(verifier: String): String = urlB64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** The page the Custom Tab opens: the server sends it on to Google. */
    fun startUrl(base: String, state: String, challenge: String): String = base + START_PATH + "?state=" + enc(state) + "&challenge=" + enc(challenge)

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** What came back from the browser. */
    sealed interface Redirect {
        /** The handoff code and the state it was sent with. */
        data class Code(val code: String, val state: String) : Redirect

        /** The sign-in was stopped or refused (Google's or the server's `error`); [state] when it was given. */
        data class Failed(val error: String, val state: String?) : Redirect

        /** Not a sign-in link at all, or a broken one. */
        data object NotOurs : Redirect
    }

    /** Reads `auvalys://auth/done?code=..&state=..` (or `?error=..&state=..`); anything else is [Redirect.NotOurs]. */
    fun parseRedirect(uri: String?): Redirect {
        val u = uri?.trim() ?: return Redirect.NotOurs
        if (u.length > 4096) return Redirect.NotOurs
        val head = "$SCHEME://$HOST$PATH"
        if (!u.startsWith(head, ignoreCase = true)) return Redirect.NotOurs
        val rest = u.substring(head.length).substringBefore('#')
        if (rest.isNotEmpty() && !rest.startsWith("?") && rest != "/" && !rest.startsWith("/?")) return Redirect.NotOurs
        val query = rest.substringAfter('?', "")
        val params = HashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val k = dec(part.substringBefore('=')) ?: return Redirect.NotOurs
            val v = dec(part.substringAfter('=', "")) ?: return Redirect.NotOurs
            // a repeated key is suspicious: refuse rather than guess which one counts
            if (params.put(k, v) != null) return Redirect.NotOurs
        }
        val state = params["state"]?.takeIf { it.isNotEmpty() }
        params["error"]?.let { return Redirect.Failed(it.take(64), state) }
        val code = params["code"] ?: return Redirect.NotOurs
        if (state == null || !validCode(code)) return Redirect.NotOurs
        return Redirect.Code(code, state)
    }

    private fun dec(s: String): String? = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrNull()

    /** What the app does with an answer link (SEC-06). */
    sealed interface Verdict {
        /** Not for the started sign-in (none started, or another state, or no state): nothing changes, the sign-in goes on. */
        data object Ignore : Verdict

        /** The link is this sign-in's own but the sign-in is too old: it ends with "expired". */
        data object Expired : Verdict

        /** Google or the server stopped this sign-in ([error] is their word for it, e.g. `access_denied`). */
        data class Stopped(val error: String) : Verdict

        /** The answer of this sign-in: the code is exchanged. */
        data class Proceed(val code: String) : Verdict
    }

    /**
     * Decides what an answer link means for the sign-in that is waiting ([pendingState] and [pendingAt] = its state and
     * start time, null when none was started). The state is compared FIRST: only a link that carries the waiting sign-in's
     * own state may end it, so a link from a web page or another app (`auvalys://auth/done?code=x&state=y`, or an
     * `error` link with no state) cannot abort a sign-in or switch the Google buttons off.
     */
    fun judge(r: Redirect, pendingState: String?, pendingAt: Long?, now: Long): Verdict {
        if (r == Redirect.NotOurs || pendingState == null || pendingAt == null) return Verdict.Ignore
        val got =
            when (r) {
                is Redirect.Code -> r.state
                is Redirect.Failed -> r.state
                Redirect.NotOurs -> null
            }
        if (!stateMatches(pendingState, got)) return Verdict.Ignore
        return when {
            r is Redirect.Failed -> Verdict.Stopped(r.error)
            !fresh(pendingAt, now) -> Verdict.Expired
            r is Redirect.Code -> Verdict.Proceed(r.code)
            else -> Verdict.Ignore
        }
    }

    /** A handoff code as the server makes them: 1..512 characters of the base64url / URL-safe set. */
    fun validCode(code: String): Boolean = code.length in 1..MAX_CODE && code.all { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_' || it == '.' || it == '~' }

    /** The state of the answer is the one the app sent (compared in constant time). */
    fun stateMatches(expected: String?, got: String?): Boolean {
        if (expected.isNullOrEmpty() || got.isNullOrEmpty()) return false
        return MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), got.toByteArray(Charsets.UTF_8))
    }

    /** A started sign-in that is still valid at [now]. */
    fun fresh(startedAt: Long, now: Long): Boolean = startedAt in (now - MAX_AGE_MS)..(now + 60_000L)

    /**
     * "itel A70": the model, with the maker in front when the model does not already name it; printable characters
     * only, at most [MAX_LABEL]. Empty parts give "Android".
     */
    fun deviceLabel(manufacturer: String?, model: String?): String {
        fun clean(s: String?): String = s.orEmpty().filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ")
        val maker = clean(manufacturer)
        val m = clean(model)
        val label =
            when {
                m.isEmpty() && maker.isEmpty() -> "Android"
                m.isEmpty() -> maker
                maker.isEmpty() || m.startsWith(maker, ignoreCase = true) -> m
                else -> "$maker $m"
            }
        return label.take(MAX_LABEL).trim()
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The `email` claim of a Google ID token (the middle part of the JWT), only to show it on the phone; the token is
     * not checked here (the server checks it). Null when there is none.
     */
    fun emailFromIdToken(jwt: String?): String? {
        val parts = jwt?.split('.') ?: return null
        if (parts.size != 3 || parts[1].length > 8192) return null
        val payload = runCatching { String(Base64.getUrlDecoder().decode(parts[1].trimEnd('=')), Charsets.UTF_8) }.getOrNull() ?: return null
        val o = runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return null
        return cleanEmail((o["email"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
    }

    /** An e-mail address fit to show: one "@", no spaces or control characters, at most 254 characters. */
    /** A Google profile picture link: https on googleusercontent.com only, else null. */
    fun cleanPicture(raw: String?): String? {
        val p = raw?.trim()?.takeIf { it.length in 12..1000 } ?: return null
        val uri = runCatching { java.net.URI(p) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (uri.scheme != "https" || !(host == "googleusercontent.com" || host.endsWith(".googleusercontent.com"))) return null
        return p
    }

    fun cleanEmail(raw: String?): String? {
        val e = raw?.trim() ?: return null
        if (e.length !in 3..254 || e.count { it == '@' } != 1) return null
        if (e.startsWith("@") || e.endsWith("@") || e.any { it.isWhitespace() || it.isISOControl() }) return null
        return e
    }
}
