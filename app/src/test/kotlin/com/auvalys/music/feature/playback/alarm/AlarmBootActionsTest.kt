package com.auvalys.music.feature.playback.alarm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which broadcasts plan the alarms again (security audit SEC-10). */
class AlarmBootActionsTest {
    @Test
    fun theSystemBroadcastsOfTheManifestAreAccepted() {
        for (a in listOf(
            "android.intent.action.BOOT_COMPLETED",
            "android.intent.action.TIME_SET",
            "android.intent.action.TIMEZONE_CHANGED",
            "android.intent.action.MY_PACKAGE_REPLACED",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
            "android.intent.action.LOCKED_BOOT_COMPLETED",
        )) {
            assertTrue(a, AlarmBootActions.accepts(a))
        }
    }

    @Test
    fun anythingElseIsIgnored() {
        for (a in listOf(null, "", "android.intent.action.MAIN", "android.intent.action.USER_PRESENT", "com.auvalys.music.action.FIRE", "boot_completed", "android.intent.action.BOOT_COMPLETED ")) {
            assertFalse("'$a'", AlarmBootActions.accepts(a))
        }
    }
}
