package com.auvalys.music.core

import android.content.Intent
import android.os.Bundle

/**
 * Reads the extras of an intent that another app may have sent (security audit SEC-12). Reading any extra unparcels the
 * whole Bundle, and a hostile Bundle (an unknown Parcelable, a broken length) throws a `BadParcelableException` or another
 * runtime exception in our own process. Every read here catches it, returns the default and drops the extras of that
 * intent, so no later read of the same intent throws either. The extras of the intents of this app's own components
 * (not exported) can use the plain getters.
 */
object SafeIntent {
    /**
     * Runs [block]; when it throws an exception (not an error such as out of memory), [onFail] runs and [default] comes
     * back. The pure part of this file: the unit tests give it the exceptions a hostile Bundle makes.
     */
    internal inline fun <T> attempt(default: T, onFail: () -> Unit = {}, block: () -> T): T =
        try {
            block()
        } catch (e: Exception) {
            try {
                onFail()
            } catch (_: Exception) {
            }
            default
        }

    private inline fun <T> read(intent: Intent?, default: T, block: (Intent) -> T): T {
        if (intent == null) return default
        return attempt(default, onFail = { drop(intent) }) { block(intent) }
    }

    /** Takes the extras off [intent] (its action and data stay). */
    fun drop(intent: Intent) {
        try {
            intent.replaceExtras(null as Bundle?)
        } catch (_: Exception) {
        }
    }

    fun string(intent: Intent?, name: String): String? = read(intent, null) { it.getStringExtra(name) }

    /** A text extra that may be a String or another CharSequence (shared text often is a SpannableString). */
    fun text(intent: Intent?, name: String): String? = read(intent, null) { it.getCharSequenceExtra(name)?.toString() }

    fun bool(intent: Intent?, name: String, default: Boolean = false): Boolean = read(intent, default) { it.getBooleanExtra(name, default) }

    fun int(intent: Intent?, name: String, default: Int): Int = read(intent, default) { it.getIntExtra(name, default) }

    fun long(intent: Intent?, name: String, default: Long): Long = read(intent, default) { it.getLongExtra(name, default) }

    fun stringList(intent: Intent?, name: String): List<String> = read(intent, emptyList()) { it.getStringArrayListExtra(name)?.filterNotNull().orEmpty() }

    /** Marks [intent] (writing an extra unparcels the Bundle too). */
    fun mark(intent: Intent?, name: String) {
        if (intent == null) return
        attempt(Unit, onFail = { drop(intent) }) { intent.putExtra(name, true) }
    }
}
