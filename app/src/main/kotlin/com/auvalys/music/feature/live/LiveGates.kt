package com.auvalys.music.feature.live

/**
 * What must be done before the Dengar Bersama screen can be used (SATU-AKUN.md 3.2): Akun Auvalys first, then a
 * username, then the chat rules (once). [CHECK] while the phone still reads what it knows.
 */
internal enum class LiveGate { CHECK, ACCOUNT, NAME, RULES, READY }

/** The gate of the Dengar Bersama screen. Pure, tested. */
internal object LiveGates {
    fun of(signedIn: Boolean, username: String?, rulesAccepted: Boolean): LiveGate =
        when {
            !signedIn -> LiveGate.ACCOUNT
            username.isNullOrBlank() -> LiveGate.NAME
            !rulesAccepted -> LiveGate.RULES
            else -> LiveGate.READY
        }
}
