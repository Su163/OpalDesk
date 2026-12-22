package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.ui.CastFileDirectory
import io.github.lengsukq.opalcast.ui.CastFileLocations
import io.github.lengsukq.opalcast.ui.CastFilePreview
import org.junit.Assert.*
import org.junit.Test

class CastFilePresentationTest {
    @Test fun pathAndRowsRemainTogetherWhenRequestLosesItsDevice() {
        val view = CastFileDirectory<String>()
        assertTrue(view.commit("/sdcard/DCIM", listOf("a.jpg"), true))
        assertFalse(view.commit("/sdcard/DCIM/Camera", listOf("b.jpg"), false))
        assertFalse(view.commit("/data", listOf("invalid"), true))
        assertEquals("/sdcard/DCIM", view.path)
        assertEquals(listOf("a.jpg"), view.entries)
        assertTrue(view.commit("/sdcard", emptyList(), true))
        assertEquals(emptyList<String>(), view.entries)
    }

    @Test fun crumbsStopAtTheStorageRootAndRejectTraversal() {
        for (root in listOf("/sdcard", "/storage/emulated/0")) {
            assertEquals(listOf(root, "$root/DCIM", "$root/DCIM/Camera"), CastFileLocations.crumbs("$root/DCIM/Camera"))
            assertNull(CastFileLocations.parent(root))
        }
        for (path in listOf("/sdcard2/x", "/sdcard//x", "/sdcard/../data", "/")) {
            assertTrue(CastFileLocations.crumbs(path).isEmpty())
            assertEquals("/sdcard", CastFileDirectory<String>(path).path)
        }
    }

    @Test fun onlySmallInertTypesOfferAPreview() {
        assertEquals(CastFilePreview.Kind.TEXT, CastFilePreview.kind("notes.TxT", 96 * 1024))
        assertEquals(CastFilePreview.Kind.IMAGE, CastFilePreview.kind("photo.PNG", 4 * 1024 * 1024))
        assertNull(CastFilePreview.kind("huge.jpg", 4 * 1024 * 1024 + 1))
        assertNull(CastFilePreview.kind("negative.txt", -1))
        for (name in listOf("installer.apk", "page.html", "vector.svg", "file")) {
            assertNull(CastFilePreview.kind(name, 123))
        }
    }
}
