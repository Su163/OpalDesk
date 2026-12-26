package io.github.lengsukq.opaldesk.external

import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class PhysicalWorkspaceMouseTest {
    private val owner = Any()
    private val pres = ExternalTrackpadBridge.OwnershipSnapshot(owner,
        ExternalDesktopSession(ExternalDesktopMode.PRESENTATION, 7), 4L)

    @Test fun presentationRequiresTheOriginalPhysicalSession() {
        assertTrue(PhysicalWorkspaceMousePolicy.matches(pres, pres))
        assertFalse(PhysicalWorkspaceMousePolicy.matches(pres, pres.copy(epoch = 5L)))
        assertFalse(PhysicalWorkspaceMousePolicy.matches(pres, pres.copy(owner = Any())))
        assertFalse(PhysicalWorkspaceMousePolicy.matches(pres, pres.copy(session = pres.session.copy(displayId = 8))))
        val wireless = pres.copy(session = pres.session.copy(isWirelessDisplay = true))
        assertFalse(PhysicalWorkspaceMousePolicy.matches(wireless, wireless))
        val remote = pres.copy(session = pres.session.copy(isRemoteCastDisplay = true))
        assertFalse(PhysicalWorkspaceMousePolicy.matches(remote, remote))
    }

    @Test fun directExtendedRequiresTheOriginalSinkNotOnlyItsDisplayId() {
        val direct = pres.copy(session = pres.session.copy(mode = ExternalDesktopMode.DIRECT_EXTENDED),
            sink = sink(7))
        assertTrue(PhysicalWorkspaceMousePolicy.matches(direct, direct))
        assertFalse(PhysicalWorkspaceMousePolicy.matches(direct, direct.copy(sink = sink(7))))
        assertFalse(PhysicalWorkspaceMousePolicy.matches(direct, direct.copy(sink = null)))
        val wrong = direct.copy(sink = sink(8))
        assertFalse(PhysicalWorkspaceMousePolicy.matches(wrong, wrong))
    }

    @Test fun verifiedNativeBindingAndScreenOffDisableThePhoneMouseFallback() {
        val idle = DaemonStatus(connected = true)
        assertTrue(PhysicalWorkspaceMousePolicy.needsFallback(idle))
        assertFalse(PhysicalWorkspaceMousePolicy.needsFallback(idle.copy(connected = false)))
        assertFalse(PhysicalWorkspaceMousePolicy.needsFallback(idle.copy(boundMouseCount = 1)))
        assertFalse(PhysicalWorkspaceMousePolicy.needsFallback(idle.copy(hostScreenOff = true)))
    }

    private fun sink(displayId: Int) =
        Proxy.newProxyInstance(DirectExternalTrackpadSink::class.java.classLoader,
            arrayOf(DirectExternalTrackpadSink::class.java)) { _, method, _ ->
            if (method.name == "getDisplayId") displayId else error("Unexpected sink call: ${method.name}")
        } as DirectExternalTrackpadSink
}
