package io.github.lengsukq.opaldesk.external

import org.junit.Assert.*
import org.junit.Test

class PhonePreviewGeometryTest {
    @Test fun threeByTwoRemainsThreeByTwoOnPhoneAndTv() {
        val output = PhoneOutputSize(1920,1280)
        val portrait = PhonePreviewGeometry.fit(1080,2400,output)!!
        assertEquals(840f,portrait.top,0.001f)
        assertEquals(1560f,portrait.bottom,0.001f)
        val wide = PhonePreviewGeometry.fit(1920,1080,output)!!
        assertEquals(150f,wide.left,0.001f)
        assertEquals(1770f,wide.right,0.001f)
        assertEquals(960f,(960f-wide.left)*wide.scaleX,0.001f)
        assertEquals(640f,(540f-wide.top)*wide.scaleY,0.001f)
    }

    @Test fun fitAndInverseAgreeAcrossRotatedAndUltrawideScreens() {
        for (output in listOf(PhoneOutputSize(1080,1920),PhoneOutputSize(3440,1440),PhoneOutputSize(1600,1200))) {
            for ((vw,vh) in listOf(1280 to 720, 720 to 1280, 1920 to 1080)) {
                val m = PhonePreviewGeometry.fit(vw,vh,output)!!
                assertEquals(m.scaleX,m.scaleY,0.001f)
                assertTrue(m.contains(m.left,m.top))
                assertTrue(m.contains(Math.nextDown(m.right),Math.nextDown(m.bottom)))
                assertEquals(output.width.toFloat(),(m.right-m.left)*m.scaleX,0.002f)
                assertEquals(output.height.toFloat(),(m.bottom-m.top)*m.scaleY,0.002f)
                assertFalse(m.contains(m.right,m.top))
                assertFalse(m.contains(m.left,m.bottom))
            }
        }
    }

    @Test fun blackBarsNeverClampToAnAppEdge() {
        val g = PhonePreviewGeometry.fit(1080,2400,PhoneOutputSize(1920,1080))!!
        assertFalse(g.contains(10f,g.top-0.01f))
        assertFalse(g.contains(400f,g.bottom+1f))
        assertFalse(g.contains(Float.NaN,1200f))
        assertFalse(g.contains(400f,Float.POSITIVE_INFINITY))
    }

    @Test fun localBuffersFollowRealRotationAndAspectWithoutScalingTouchCoordinates() {
        for ((source, expected) in listOf(
            PhoneOutputSize(3840,2160) to PhoneOutputSize(1920,1080),
            PhoneOutputSize(2160,3840) to PhoneOutputSize(1080,1920),
            PhoneOutputSize(3440,1440) to PhoneOutputSize(1920,804),
            PhoneOutputSize(1280,768) to PhoneOutputSize(1280,768))) {
            assertEquals(expected,source.localBuffer())
            val fit = PhonePreviewGeometry.fit(expected.width,expected.height,source)!!
            assertEquals(source.width * .5f,(fit.right-fit.left) * .5f * fit.scaleX, .005f)
        }
    }

    @Test fun missingVerifiedSizesNeverAssumeADefault() {
        assertNull(PhonePreviewGeometry.fit(100,100,null))
        assertNull(PhonePreviewGeometry.fit(100,100,PhoneOutputSize(0,1080)))
        assertNull(PhonePreviewGeometry.fit(0,100,PhoneOutputSize(1920,1080)))
    }
}
