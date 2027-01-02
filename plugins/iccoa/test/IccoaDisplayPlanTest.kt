package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class IccoaDisplayPlanTest {
    private val video = IccoaVideoConfig("127.0.0.1", 2560, 1184, 60, dpi=219)

    @Test fun autoPreservesNegotiatedGeometryAndDensity() {
        val plan = IccoaDisplayPlan.select(video, emptyMap())
        assertEquals(2560,plan.width)
        assertEquals(1184,plan.height)
        assertEquals(219,plan.dpi)
        assertEquals(30,plan.fps)
        assertEquals(IccoaResolutionNotice.NEGOTIATED, plan.notice)
        val event = CarTouch(5,640,296,1280,592,1)
        assertEquals(event, plan.touch(event,video))
    }

    @Test fun qualityAndSmoothOnlyChangeProvenEncoderOptions() {
        val quality = IccoaDisplayPlan.select(video,mapOf(RESOLUTION_MODE to "quality", "fps" to "60", "bitrate" to "15"))
        val smooth = IccoaDisplayPlan.select(video,mapOf(RESOLUTION_MODE to "smooth", "fps" to "60", "bitrate" to "15"))
        assertEquals(60,quality.fps); assertEquals(15,quality.bitrate)
        assertEquals(30,smooth.fps); assertEquals(6,smooth.bitrate)
        assertEquals(quality.width,smooth.width); assertEquals(quality.height,smooth.height)
        assertEquals(IccoaResolutionNotice.RECEIVER_LIMIT,smooth.notice)
    }

    @Test fun customNeverAssumesASecondSameAspectResolutionIsSupported() {
        val settings = mapOf(RESOLUTION_MODE to "custom",RESOLUTION_WIDTH to "1280",RESOLUTION_HEIGHT to "592",RESOLUTION_DPI to "180")
        val plan = IccoaDisplayPlan.select(video,settings)
        assertEquals(2560,plan.width); assertEquals(1184,plan.height)
        assertEquals(180,plan.dpi); assertEquals(IccoaResolutionNotice.RECEIVER_LIMIT,plan.notice)
        val exact = IccoaDisplayPlan.select(video,settings + mapOf(RESOLUTION_WIDTH to "2560",RESOLUTION_HEIGHT to "1184"))
        assertEquals(IccoaResolutionNotice.NEGOTIATED,exact.notice)
        assertEquals(219,IccoaDisplayPlan.select(video,settings + (RESOLUTION_DPI to "79")).dpi)
        assertEquals(80,IccoaDisplayPlan.select(video,settings + (RESOLUTION_DPI to "80")).dpi)
        assertEquals(30,IccoaDisplayPlan.select(video.copy(fps=30),mapOf("fps" to "60")).fps)
    }

    @Test fun capturesM3DensityWithoutTrustingUnspecifiedAlternates() {
        val info = IccoaRtsp.capabilities(video,"wfd_car_display_mode: display=2560:1184;dpi=219;fps=30,display=1280:592;dpi=144;fps=60")
        assertEquals(2560,info.width); assertEquals(1184,info.height)
        assertEquals(219,info.dpi); assertEquals(30,info.fps)
        assertEquals(0,IccoaRtsp.capabilities(video,"display=2560:1184;dpi=999999;fps=30").dpi)
    }

    @Test fun calibrationKeyOnlyUsesVerifiedReceiverAndLocalProfile() {
        val key = ByteArray(64) { it.toByte() }
        val identity = calibrationIdentity(key,"profile-1")
        assertTrue(identity.matches(Regex("[a-f0-9]{64}")))
        assertEquals(identity,calibrationIdentity(key.copyOf(),"profile-1"))
        assertNotEquals(identity,calibrationIdentity(key,"profile-2"))
        assertNotEquals(identity,calibrationIdentity(key.copyOf().apply { this[1]=42 },"profile-1"))
        assertEquals("",calibrationIdentity(null,"profile-1"))
        assertEquals("",calibrationIdentity(byteArrayOf(1),"profile-1"))
        assertEquals("",calibrationIdentity(key,""))
    }
}
