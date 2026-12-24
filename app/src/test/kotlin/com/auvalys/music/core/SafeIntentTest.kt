package com.auvalys.music.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading the extras of an outside intent never throws (security audit SEC-12). The Bundle itself needs a device; the guard is pure. */
class SafeIntentTest {
    @Test
    fun aNormalReadComesBackAsItIs() {
        assertEquals(42, SafeIntent.attempt(-1) { 42 })
        assertEquals("text", SafeIntent.attempt<String?>(null) { "text" })
    }

    @Test
    fun everyKindOfRuntimeFailureGivesTheDefault() {
        // what a hostile Bundle makes: BadParcelableException (a RuntimeException), a bad length, a wrong class
        for (e in listOf<Exception>(RuntimeException("Parcelable encountered ClassNotFoundException"), ArrayIndexOutOfBoundsException(), NegativeArraySizeException(), ClassCastException(), IllegalStateException(), NullPointerException(), SecurityException())) {
            assertEquals(e.javaClass.simpleName, 7, SafeIntent.attempt(7) { throw e })
            assertEquals(e.javaClass.simpleName, false, SafeIntent.attempt(false) { throw e })
            assertEquals(e.javaClass.simpleName, null, SafeIntent.attempt<String?>(null) { throw e })
        }
    }

    @Test
    fun theExtrasAreDroppedOnceAfterAFailure() {
        var dropped = 0
        assertEquals(1, SafeIntent.attempt(1, onFail = { dropped++ }) { throw RuntimeException("bad bundle") })
        assertEquals(1, dropped)
        // a good read drops nothing
        assertEquals(2, SafeIntent.attempt(1, onFail = { dropped++ }) { 2 })
        assertEquals(1, dropped)
    }

    @Test
    fun aFailureWhileDroppingStillGivesTheDefault() {
        assertEquals("d", SafeIntent.attempt("d", onFail = { throw IllegalStateException("the intent is broken") }) { throw RuntimeException("bad bundle") })
    }

    @Test
    fun errorsAreNotSwallowed() {
        // an out-of-memory error is not a hostile-extras case: it must not be hidden
        var thrown = false
        try {
            SafeIntent.attempt(0) { throw OutOfMemoryError() }
        } catch (_: OutOfMemoryError) {
            thrown = true
        }
        assertTrue(thrown)
        assertFalse(SafeIntent.attempt(false) { throw RuntimeException() })
    }
}
