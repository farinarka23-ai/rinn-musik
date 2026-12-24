package com.auvalys.music.playback

import com.auvalys.music.playback.ControllerPolicy.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who gets the custom commands of the playback service (security audit SEC-02). */
class ControllerPolicyTest {
    private fun role(sameUid: Boolean = false, notification: Boolean = false, automotive: Boolean = false, companion: Boolean = false) = ControllerPolicy.roleOf(sameUid, notification, automotive, companion)

    @Test
    fun theAppItsNotificationAndTheCarGetTheCustomCommands() {
        assertEquals(Role.OWN_APP, role(sameUid = true))
        assertEquals(Role.MEDIA_NOTIFICATION, role(notification = true))
        assertEquals(Role.CAR, role(automotive = true))
        assertEquals(Role.CAR, role(companion = true))
        for (r in listOf(Role.OWN_APP, Role.MEDIA_NOTIFICATION, Role.CAR)) assertTrue(r.name, ControllerPolicy.allowsCustomCommands(r))
    }

    @Test
    fun everyOtherControllerKeepsOnlyThePlayerCommands() {
        // a Bluetooth headset, another app's controls, a stranger: none of the facts is true
        assertEquals(Role.OTHER, role())
        assertFalse(ControllerPolicy.allowsCustomCommands(Role.OTHER))
    }

    @Test
    fun theOwnUidWinsAndTheOthersOrderIsStable() {
        assertEquals(Role.OWN_APP, role(sameUid = true, notification = true, automotive = true, companion = true))
        assertEquals(Role.MEDIA_NOTIFICATION, role(notification = true, automotive = true))
        assertEquals(Role.CAR, role(automotive = true, companion = true))
    }
}
