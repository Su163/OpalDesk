package io.github.lengsukq.opaldesk.prefs

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalDesktopOrientationTest {
    private val system = LocalDesktopOrientation.SYSTEM
    private val landscape = LocalDesktopOrientation.LANDSCAPE
    private val portrait = LocalDesktopOrientation.PORTRAIT

    @Test fun newOrUnknownPreferenceUsesAndroidUserPolicyNotASensorLock() {
        for (raw in listOf(null, "", "future", "system")) {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, LocalDesktopOrientation.fromStorage(raw).requested())
        }
    }

    @Test fun everyModeRoundTripsAndQuickControlOffersAllThreeIncludingSystem() {
        for (mode in LocalDesktopOrientation.entries) assertEquals(mode, LocalDesktopOrientation.fromStorage(mode.stored))
        assertEquals(landscape, system.next())
        assertEquals(portrait, landscape.next())
        assertEquals(system, portrait.next())
    }

    @Test fun fixedModesRemainFixedWhileAppsRequestTheOppositeDirection() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, landscape.requested(1, true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, portrait.requested(2, true))
    }

    @Test fun systemLockWinsEvenWhenFullscreenPlaybackRequestsRotation() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, system.requested(2, false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, system.requested(1, false))
    }

    @Test fun unlockedPlaybackChangesAreTemporaryAndUnsupportedRequestsAreIgnored() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, system.requested(1, true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, system.requested(2, true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, system.requested(0, true))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, system.requested(99, true))
    }
}
