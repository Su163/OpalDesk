package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.net.OpalCastWireCodec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CastCatalogIconWireTest {
    private fun parse(apps: JSONArray): List<OpalCastClient.RemoteAppEntry> {
        var entries = emptyList<OpalCastClient.RemoteAppEntry>()
        val listener = object : OpalCastClient.Listener {
            override fun onAppListReceived(apps: List<OpalCastClient.RemoteAppEntry>) { entries = apps }
            override fun onAuthenticated(peerName: String, authToken: String, permanent: Boolean, certFingerprint: String) = Unit
            override fun onVideoSizeChanged(width: Int, height: Int, fps: Int) = Unit
            override fun onError(message: String) = Unit
            override fun onDisconnected(reason: String) = Unit
        }
        OpalCastWireCodec.routeAppList(JSONObject().put("apps", apps).toString().toByteArray(), listener)
        return entries
    }

    @Test fun optionalArtworkIsRetainedWithoutConflatingProfiles() {
        val entries = parse(JSONArray()
            .put(JSONObject().put("pkg","example.app").put("icon","test-image"))
            .put(JSONObject().put("pkg","example.app").put("userId",10)))
        assertEquals("test-image", entries[0].iconPng)
        assertEquals("", entries[1].iconPng)
        assertNotEquals(entries[0].appKey, entries[1].appKey)
    }

    @Test fun oversizedOrExcessArtworkFallsBackWithoutLosingApplications() {
        val apps = JSONArray().put(JSONObject().put("pkg","too.big").put("icon","a".repeat(88_001)))
        repeat(26) { apps.put(JSONObject().put("pkg","app.$it").put("icon","b".repeat(88_000))) }
        val parsed = parse(apps)
        assertEquals(27, parsed.size)
        assertTrue(parsed.first().iconPng.isEmpty())
        assertTrue(parsed[1].iconPng.isNotEmpty())
        assertTrue(parsed.last().iconPng.isEmpty())
    }
}
