package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry
import io.github.lengsukq.opaldesk.compositor.PhysicalSingleAppSession
import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchTracker
import io.github.lengsukq.opaldesk.external.ExternalDisplayPolicy
import io.github.lengsukq.opaldesk.external.ExternalDisplayTransport
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class PhysicalSingleAppPolicyTest {
    private val app = InstalledAppEntry("example.editor", "example.editor.Launch", "Editor", userId = 11)
    private val display = 7
    private val window = CompositorWindow(
        22, app.pkg, app.activityClass, app.label, BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, WindowRect(0, 0, 1920, 1080),
        1920, 1080, 160, 8, 88, 0, true, 0, false,
        userId = app.userId, independentTask = true,
    )

    @Test fun selectedAppIsScopedToExactDisplayAndLaunchGeneration() {
        val tracker = ExternalAutoLaunchTracker()
        val token = tracker.beginLaunch(display, true, singleApp = app)
        assertEquals(app, tracker.singleAppForLaunch(display, token))
        assertNull(tracker.singleAppForLaunch(display + 1, token))
        assertNull(tracker.singleAppForLaunch(display, token + 1))
        val fallback = tracker.beginFallback(display, token)
        assertEquals(app, tracker.singleAppForLaunch(display, fallback))
        assertNull(tracker.singleAppForLaunch(display, token))
        tracker.onDisplayRemoved(display)
        assertNull(tracker.singleAppForLaunch(display, fallback))
        assertTrue(tracker.beginLaunch(display, false, singleApp = app) < 0)
        assertNull(tracker.singleAppForLaunch(display, tracker.beginLaunch(display, true)))
    }

    @Test fun admissionRequiresPhysicalReservationAndExactSecondaryDisplay() {
        val session = PhysicalSingleAppSession(display, app)
        assertTrue(session.acceptsHost(12L, display, remote = false, wireless = false))
        assertTrue(session.acceptsHost(12L, 0, remote = false, wireless = false))
        assertFalse(session.acceptsHost(0L, display, remote = false, wireless = false))
        assertFalse(session.acceptsHost(12L, display + 1, remote = false, wireless = false))
        assertFalse(session.acceptsHost(12L, display, remote = true, wireless = false))
        assertFalse(session.acceptsHost(12L, display, remote = false, wireless = true))
        assertFalse(session.acceptsTarget(null))
    }

    @Test fun offersSingleAppOnDirectOnlyWiredDisplaysButNotWirelessOrUnknownOutputs() {
        val canShow = ExternalDisplayPolicy::canShowWiredSingleApp
        assertTrue(canShow(ExternalDisplayTransport.WIRED, ExternalDisplayPolicy.TYPE_UNKNOWN))
        assertTrue(canShow(ExternalDisplayTransport.OTHER_EXTERNAL, ExternalDisplayPolicy.TYPE_EXTERNAL))
        assertFalse(canShow(ExternalDisplayTransport.OTHER_EXTERNAL, ExternalDisplayPolicy.TYPE_UNKNOWN))
        assertFalse(canShow(ExternalDisplayTransport.WIRELESS_TV, ExternalDisplayPolicy.TYPE_WIFI))
    }

    @Test fun rendersOnlyItsIndependentInstanceOfTheChosenComponentAndProfile() {
        val session = PhysicalSingleAppSession(display, app)
        assertTrue(session.ownsWindow(window, window.windowId))
        assertFalse(session.ownsWindow(window, 0))
        assertFalse(session.ownsWindow(window.copy(windowId = 23), window.windowId))
        assertFalse(session.ownsWindow(window.copy(pkg = "example.other"), window.windowId))
        assertFalse(session.ownsWindow(window.copy(activityClass = "example.editor.Other"), window.windowId))
        assertFalse(session.ownsWindow(window.copy(userId = 0), window.windowId))
        assertFalse(session.ownsWindow(window.copy(independentTask = false), window.windowId))
        assertNull(session.displayFocus(window))
    }
}
