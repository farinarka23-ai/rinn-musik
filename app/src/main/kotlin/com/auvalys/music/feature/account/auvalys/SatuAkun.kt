package com.auvalys.music.feature.account.auvalys

/**
 * The decisions of "Satu akun" (docs/spec/SATU-AKUN.md): Dengar Bersama and Titik Temu need Akun Auvalys, the username
 * is asked right after a Google sign-in, and the welcome goes on as a short onboarding after it. Pure, tested
 * (SatuAkunTest); the screens only follow what these say.
 */
internal object SatuAkun {
    /** The welcome's screens: the first one, then (after a sign-in) the username and YouTube Music. */
    enum class WelcomeStep { INTRO, USERNAME, YOUTUBE }

    /**
     * The steps after a sign-in on the welcome (the restore runs first, by itself): "Pilih username" only when the
     * account has none, "Hubungkan YouTube Music?" only when it is not connected. Empty = the welcome is done.
     */
    fun plan(hasUsername: Boolean, youtubeConnected: Boolean): List<WelcomeStep> =
        buildList {
            if (!hasUsername) add(WelcomeStep.USERNAME)
            if (!youtubeConnected) add(WelcomeStep.YOUTUBE)
        }

    /** The step after [at] ([plan] from [plan]); null = the welcome is done. */
    fun next(plan: List<WelcomeStep>, at: WelcomeStep): WelcomeStep? =
        if (at == WelcomeStep.INTRO) plan.firstOrNull() else plan.indexOf(at).takeIf { it >= 0 }?.let { plan.getOrNull(it + 1) }

    /** Back goes one step back: to the step before [at], the first screen before the plan's first step; null on the first screen. */
    fun back(plan: List<WelcomeStep>, at: WelcomeStep): WelcomeStep? {
        if (at == WelcomeStep.INTRO) return null
        val i = plan.indexOf(at)
        return if (i > 0) plan[i - 1] else WelcomeStep.INTRO
    }

    /** Signed in for these features: an account is stored and the phone's identity is that account's user. */
    fun signedIn(accountUserId: String?, identityId: String?): Boolean = accountUserId != null && accountUserId.isNotBlank() && accountUserId == identityId

    /**
     * After a sign-in outside the welcome (Pengaturan, the gate): the username is asked once, skippable, when the
     * account has none, except when the user is on the way to Dengar Bersama, which asks for it itself (and needs it).
     */
    fun askUsernameAfterSignIn(hasUsername: Boolean, toLive: Boolean): Boolean = !hasUsername && !toLive

    /** The server allows one username change in 30 days (the first one starts the time too). */
    const val USERNAME_COOLDOWN_MS = 30L * 24 * 60 * 60 * 1000

    /**
     * When the username can be changed again after [old] became [new] at [now] (0 = nothing changed, nothing known):
     * setting the same name changes nothing on the server.
     */
    fun nextChangeAfterSet(now: Long, old: String?, new: String): Long = if (old == new) 0L else now + USERNAME_COOLDOWN_MS

    /** When the username can be changed again after a "too soon" answer at [now] (its Retry-After; else the full 30 days). */
    fun nextChangeFromTooSoon(now: Long, retryAfterSec: Long?): Long = now + (retryAfterSec?.takeIf { it > 0 }?.times(1000L) ?: USERNAME_COOLDOWN_MS)

    /** The username cannot be changed yet ([nextAt] from the two above, kept with the account). */
    fun changeBlocked(nextAt: Long, now: Long, hasUsername: Boolean): Boolean = hasUsername && nextAt > now
}
