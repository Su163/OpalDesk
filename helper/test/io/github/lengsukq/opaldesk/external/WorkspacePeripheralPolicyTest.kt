package io.github.lengsukq.opaldesk.external

import android.view.InputDevice
import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.PendingExternalMouseTarget
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import org.junit.Assert.*
import org.junit.Test

class WorkspacePeripheralPolicyTest {
    private val native = RemoteStreamStatus(connected = true, desktopDisplayId = 7, nativeDesktopSessionToken = 13L)
    private val plugin = RemoteStreamStatus(desktopDisplayId = 7, projectionTrackpadToken = 13L)
    private val monitor = ExternalTrackpadBridge.OwnershipSnapshot(Any(),
        ExternalDesktopSession(ExternalDesktopMode.DIRECT_EXTENDED, 7), 5)

    @Test fun nativeAndPluginAtSameDisplayHaveDifferentOwners() {
        assertEquals(WorkspaceScene(7, -13L), WorkspaceScene.from(native))
        assertEquals(WorkspaceScene(7, 13L), WorkspaceScene.from(plugin))
        assertNotEquals(WorkspaceScene.from(native), WorkspaceScene.from(native.copy(nativeDesktopSessionToken = 14L)))
        assertNotEquals(WorkspaceScene.from(plugin), WorkspaceScene.from(plugin.copy(desktopDisplayId = 8)))
    }

    @Test fun missingAmbiguousDetachedAndStandaloneOutputsAreNotClaimed() {
        assertNull(WorkspaceScene.from(native.copy(projectionTrackpadToken = 1L)))
        assertNull(WorkspaceScene.from(native.copy(connected = false)))
        assertNull(WorkspaceScene.from(native.copy(nativeDesktopSessionToken = 0)))
        assertNull(WorkspaceScene.from(native.copy(desktopDisplayId = 0)))
        assertNull(WorkspaceScene.from(RemoteStreamStatus(connected = true, activeStandalonePackages = setOf("sample"))))
    }

    @Test fun manualRoutesAndIncompatibleDaemonTakePrecedence() {
        fun usable(enabled: Boolean = true, target: Int = AppPrefs.MOUSE_TARGET_EXTERNAL,
                   daemon: Boolean = true, rescue: Boolean = false, crossing: Boolean = false,
                   explicit: Boolean = false) =
            WorkspacePeripheralAccess.canFollow(enabled, target, daemon, rescue, crossing, explicit)
        assertTrue(usable())
        assertFalse(usable(enabled = false))
        assertFalse(usable(target = AppPrefs.MOUSE_TARGET_LOCAL))
        assertFalse(usable(daemon = false))
        assertFalse(usable(rescue = true))
        assertFalse(usable(crossing = true))
        assertFalse(usable(explicit = true))
    }

    @Test fun acceptsOnlyEligiblePhysicalEndpointsIncludingCompositeHid() {
        val combo = InputDevice.SOURCE_MOUSE or InputDevice.SOURCE_KEYBOARD
        fun usable(id: Int = 7, virtual: Boolean = false, external: Boolean = true,
                   name: String = "USB HID", sources: Int = combo) =
            WorkspacePeripheralAccess.externalSource(id, virtual, external, name, sources)
        assertTrue(usable())
        assertFalse(usable(id = -1))
        assertFalse(usable(virtual = true))
        assertFalse(usable(external = false))
        assertFalse(usable(name = "OpalDesk remote"))
        assertFalse(usable(sources = combo or InputDevice.SOURCE_GAMEPAD))
        assertFalse(usable(sources = combo or InputDevice.SOURCE_JOYSTICK))
    }

    @Test fun fullPadReachesAllFourOutputEdgesWithoutEscaping() {
        val out = PhoneOutputSize(1920, 1080)
        fun pos(x: Float, y: Float) = WorkspaceMousePosition.map(x, y, 101, 51, out)
        assertEquals(Offset.Zero, pos(0f, 0f))
        assertEquals(Offset(1919f, 1079f), pos(100f, 50f))
        assertEquals(Offset(959.5f, 539.5f), pos(50f, 25f))
        assertNull(pos(-1f, 0f)); assertNull(pos(1f, 51f)); assertNull(pos(Float.NaN, 1f))
        assertNull(WorkspaceMousePosition.map(0f, 0f, 1, 55, out))
        assertNull(WorkspaceMousePosition.map(0f, 0f, 10, 10, PhoneOutputSize(0, 0)))
    }

    @Test fun pendingWiredTargetCannotReplayOntoReusedIdOrVirtualRenderer() {
        val pending = PendingExternalMouseTarget.capture(AppPrefs.MOUSE_TARGET_EXTERNAL, 7, monitor)!!
        assertTrue(pending.stillOwns(monitor))
        assertFalse(pending.stillOwns(monitor.copy(epoch = 6)))
        assertFalse(pending.stillOwns(monitor.copy(owner = null)))
        val remote = monitor.copy(session = monitor.session.copy(isRemoteCastDisplay = true))
        assertFalse(pending.stillOwns(remote))
        assertNull(PendingExternalMouseTarget.capture(AppPrefs.MOUSE_TARGET_LOCAL, 7, remote))
        assertNull(PendingExternalMouseTarget.capture(AppPrefs.MOUSE_TARGET_LOCAL, 8, monitor))
    }
}
