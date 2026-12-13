package io.github.lengsukq.opaldesk.plugins

import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class OfficialPluginDownloadsTest {
    @Test fun allRegisteredPluginsShareTheSameRepositoryChannel() {
        for (id in listOf("moonlight", "ipv6", "carplay", "iccoa")) {
            val url = OfficialPluginDownloads.assetUrl(id, OfficialPluginDownloads.Channel.REPOSITORY)
            assertEquals("https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/$id/opaldesk-$id.oplugin", url)
            assertTrue(OfficialPluginDownloads.allowed(URI(url)))
            assertTrue(OfficialPluginDownloads.allowed(URI(url + ".manifest")))
        }
    }
    @Test fun packagePathIsBoundToSelectedManifestChannel() {
        assertEquals(OfficialPluginDownloads.MOONLIGHT_URL,
            OfficialPluginDownloads.assetUrl("moonlight", OfficialPluginDownloads.Channel.REPOSITORY))
        assertEquals("https://github.com/lengsukq/OpalDesk/releases/download/plugins-moonlight/opaldesk-moonlight.oplugin",
            OfficialPluginDownloads.assetUrl("moonlight", OfficialPluginDownloads.Channel.LEGACY))
        assertThrows(java.io.IOException::class.java) {
            OfficialPluginDownloads.assetUrl("unknown", OfficialPluginDownloads.Channel.REPOSITORY)
        }
    }
    @Test fun allowsOnlyHttpsOfficialDownloadHosts() {
        assertTrue(OfficialPluginDownloads.allowed(URI(OfficialPluginDownloads.MOONLIGHT_URL)))
        assertTrue(OfficialPluginDownloads.allowed(URI(OfficialPluginDownloads.IPV6_URL + ".manifest")))
        assertTrue(OfficialPluginDownloads.allowed(URI("https://release-assets.githubusercontent.com/file?token=a")))
        listOf("http://github.com/file", "https://github.com.evil.test/file",
            "https://github.com@evil.test/file", "https://user@github.com/file",
            "https://github.com:8080/file", "https://raw.githubusercontent.com/file",
            OfficialPluginDownloads.MOONLIGHT_URL + "?ref=other",
            OfficialPluginDownloads.MOONLIGHT_URL.replace("lengsukq", "other"),
            OfficialPluginDownloads.MOONLIGHT_URL.replace("/main/", "/other/"),
            "https://github.com/file#fragment").forEach {
            assertFalse(it, OfficialPluginDownloads.allowed(URI(it)))
        }
    }
}
