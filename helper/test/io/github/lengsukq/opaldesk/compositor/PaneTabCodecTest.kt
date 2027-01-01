package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.MiniJson
import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneTabCodecTest {
    private val a = tabEntry("app.a")
    private val b = tabEntry("app.b")
    private val c = tabEntry("app.c")
    private val d = tabEntry("app.d")
    private val e = tabEntry("app.e")

    private fun payload(text: String): Map<*, *> =
        requireNotNull(MiniJson.parseObject(text)?.get("paneTabs") as? Map<*, *>) { "missing paneTabs in $text" }

    private fun tabs(group: Any?): List<*> = ((group as Map<*, *>)["tabs"] as List<*>)

    @Test
    fun roundTripKeepsGroupsOrderRailSelectionAndEveryIdentityField() {
        val rich = tabEntry(
            pkg = "com.example.report",
            userId = 10,
            profileType = "work",
            shortcutId = "pin-\"1\"\\x",
            geometryInstanceSlot = 3,
            activityClass = "com.example.report.Main\$Inner",
        )
        val state = PaneTabState(
            primary = PaneTabGroup(listOf(rich, b), selectedKey = b.key),
            secondary = PaneTabGroup(listOf(c, d), selectedKey = c.key),
            previewRail = listOf(e),
        )
        val encoded = PaneTabCodec.encode(state)
        val decoded = requireNotNull(PaneTabCodec.decode(encoded))
        assertEquals(state, decoded)
        assertTrue(decoded.isValid)
        assertEquals(rich, decoded.entry(rich.key))
        assertEquals(rich.shortcutId, decoded.entry(rich.key)?.shortcutId)
        assertEquals(rich.activityClass, decoded.entry(rich.key)?.activityClass)
        assertEquals(listOf(rich.key, b.key, c.key, d.key, e.key), decoded.allEntries.map { it.key })
        assertEquals(listOf(b.key, c.key), decoded.selectedEntries.map { it.key })
    }

    @Test
    fun encodedShapeIsPaneTabsWithGroupsRailAndSelectionOnly() {
        val state = PaneTabState(
            primary = PaneTabGroup(listOf(a), selectedKey = a.key),
            secondary = PaneTabGroup(),
            previewRail = listOf(c),
        )
        val root = requireNotNull(MiniJson.parseObject(PaneTabCodec.encode(state)))
        assertEquals(setOf("paneTabs"), root.keys)
        val paneTabs = payload(PaneTabCodec.encode(state))
        assertEquals(setOf("groups", "rail", "selection"), paneTabs.keys)
        val groups = paneTabs["groups"] as List<*>
        assertEquals(2, groups.size)
        assertEquals(setOf("tabs"), (groups[0] as Map<*, *>).keys)
        assertEquals(setOf("tabs"), (groups[1] as Map<*, *>).keys)
        assertEquals(listOf("app.a"), tabs(groups[0]).map { (it as Map<*, *>)["pkg"] })
        assertTrue("empty secondary group must still be encoded", tabs(groups[1]).isEmpty())
        assertEquals(listOf(a.key, null), paneTabs["selection"])
        assertEquals(listOf("app.c"), (paneTabs["rail"] as List<*>).map { (it as Map<*, *>)["pkg"] })

        val encoded = PaneTabCodec.encode(state)
        assertFalse(encoded.contains("pendingSwitch"))
        assertFalse(encoded.contains("requestId"))
        assertFalse(encoded.contains("nextSwitchId"))
        assertFalse(encoded.contains("windowId"))
    }

    @Test
    fun encodedEntriesCarryAllFieldsAndOmitDefaults() {
        val rich = tabEntry(
            pkg = "app.work", userId = 10, profileType = "work", shortcutId = "pin",
            geometryInstanceSlot = 2, activityClass = "app.work.Main",
        )
        val richState = PaneTabState(primary = PaneTabGroup(listOf(rich), selectedKey = rich.key))
        val rawRich = tabs((payload(PaneTabCodec.encode(richState))["groups"] as List<*>)[0]).single() as Map<*, *>
        assertEquals("app.work", rawRich["pkg"])
        assertEquals(10L, rawRich["userId"])
        assertEquals("work", rawRich["profileType"])
        assertEquals("pin", rawRich["shortcutId"])
        assertEquals(2L, rawRich["geometryInstanceSlot"])
        assertEquals("app.work.Main", rawRich["activityClass"])

        val rawMinimal = tabs((payload(PaneTabCodec.encode(PaneTabState(primary = PaneTabGroup(listOf(a)))))["groups"] as List<*>)[0])
            .single() as Map<*, *>
        assertEquals(setOf("pkg"), rawMinimal.keys)
        assertEquals("app.a", rawMinimal["pkg"])
    }

    @Test
    fun emptyStateEmptyGroupsAndRailOnlyStatesRoundTrip() {
        val empty = PaneTabState()
        assertEquals(empty, PaneTabCodec.decode(PaneTabCodec.encode(empty)))
        val emptyPayload = payload(PaneTabCodec.encode(empty))
        assertEquals(2, (emptyPayload["groups"] as List<*>).size)
        assertTrue(tabs((emptyPayload["groups"] as List<*>)[0]).isEmpty())
        assertTrue(tabs((emptyPayload["groups"] as List<*>)[1]).isEmpty())
        assertEquals(listOf(null, null), emptyPayload["selection"])

        val onlySecondary = PaneTabState(secondary = PaneTabGroup(listOf(b), selectedKey = b.key))
        val encodedSecondary = PaneTabCodec.encode(onlySecondary)
        assertEquals(onlySecondary, PaneTabCodec.decode(encodedSecondary))
        val secondaryGroups = payload(encodedSecondary)["groups"] as List<*>
        assertTrue(tabs(secondaryGroups[0]).isEmpty())
        assertEquals(listOf("app.b"), tabs(secondaryGroups[1]).map { (it as Map<*, *>)["pkg"] })

        val onlyRail = PaneTabState(previewRail = listOf(a, b))
        assertEquals(onlyRail, PaneTabCodec.decode(PaneTabCodec.encode(onlyRail)))
    }

    @Test
    fun encodeValueCanBeEmbeddedAsAPaneTabsFieldInASnapshot() {
        val state = PaneTabState(
            primary = PaneTabGroup(listOf(a, b), selectedKey = b.key),
            secondary = PaneTabGroup(listOf(c), selectedKey = c.key),
            previewRail = listOf(d),
        )
        assertEquals(PaneTabCodec.encode(state), "{\"paneTabs\":${PaneTabCodec.encodeValue(state)}}")
        assertEquals(state, PaneTabCodec.decode(PaneTabCodec.encodeValue(state)))

        val snapshot = "{\"mode\":\"MULTITASK\",\"windows\":[],\"paneTabs\":${PaneTabCodec.encodeValue(state)},\"page\":0}"
        assertEquals(state, PaneTabCodec.decode(snapshot))
        assertNull(PaneTabCodec.decode("{\"mode\":\"MULTITASK\",\"windows\":[]}"))
    }

    @Test
    fun decodeAcceptsGroupLevelSelectionAndMissingFields() {
        val groupSelected = """
            {"paneTabs":{"groups":[
              {"tabs":[{"pkg":"app.a"}],"selected":"app.a"},
              {"selected":"app.b"}
            ],"rail":[{"pkg":"app.b"}]}}
        """.trimIndent()
        val decoded = requireNotNull(PaneTabCodec.decode(groupSelected))
        assertEquals(listOf(a), decoded.primary.tabs)
        assertEquals(a.key, decoded.primary.selectedKey)
        assertTrue(decoded.secondary.isEmpty)
        assertNull(decoded.secondary.selectedKey)
        assertEquals(listOf(b), decoded.previewRail)
        assertTrue(decoded.isValid)

        val noSelection = """{"paneTabs":{"groups":[{"tabs":[{"pkg":"app.a"}]},{}]}}"""
        val withoutSelection = requireNotNull(PaneTabCodec.decode(noSelection))
        assertEquals(listOf(a), withoutSelection.primary.tabs)
        assertNull(withoutSelection.primary.selectedKey)
        assertTrue(withoutSelection.secondary.isEmpty)
        assertTrue(withoutSelection.previewRail.isEmpty())
        assertTrue(withoutSelection.isValid)

        val shortSelection = """
            {"paneTabs":{"groups":[{"tabs":[{"pkg":"app.a"}]},{"tabs":[{"pkg":"app.b"}]}],
            "selection":["app.a"]}}
        """.trimIndent()
        val partial = requireNotNull(PaneTabCodec.decode(shortSelection))
        assertEquals(a.key, partial.primary.selectedKey)
        assertNull(partial.secondary.selectedKey)
        assertEquals(listOf(b), partial.secondary.tabs)
    }

    @Test
    fun decodeRespectsExplicitNullAndIgnoresUnknownSelectionKeys() {
        val text = """
            {"paneTabs":{"groups":[{"tabs":[{"pkg":"app.a"}]},{"tabs":[{"pkg":"app.b"}]}],
            "selection":[null,"missing-key"]}}
        """.trimIndent()
        val decoded = requireNotNull(PaneTabCodec.decode(text))
        assertNull(decoded.primary.selectedKey)
        assertNull(decoded.secondary.selectedKey)
        assertEquals(listOf(a), decoded.primary.tabs)
        assertEquals(listOf(b), decoded.secondary.tabs)
        assertTrue(decoded.isValid)

        val missingGroups = """{"paneTabs":{}}"""
        val empty = requireNotNull(PaneTabCodec.decode(missingGroups))
        assertEquals(PaneTabState(), empty)
        val singleGroup = requireNotNull(PaneTabCodec.decode("""{"paneTabs":{"groups":[{}]}}"""))
        assertTrue(singleGroup.primary.isEmpty)
        assertTrue(singleGroup.secondary.isEmpty)
        assertTrue(singleGroup.isValid)
    }

    @Test
    fun decodeBuildsFullEntryFromJsonFields() {
        val text = """
            {"paneTabs":{"groups":[{"tabs":[{
              "pkg":"app.work","userId":10,"profileType":"work","shortcutId":"pin",
              "geometryInstanceSlot":2,"activityClass":"app.work.Main"
            }]}]}}
        """.trimIndent()
        val decoded = requireNotNull(PaneTabCodec.decode(text))
        val expected = tabEntry(
            "app.work", userId = 10, profileType = "work", shortcutId = "pin",
            geometryInstanceSlot = 2, activityClass = "app.work.Main",
        )
        assertEquals(listOf(expected), decoded.primary.tabs)
        assertEquals(expected, decoded.primary.tabs.single())
    }

    @Test
    fun decodeDropsDuplicateInstancesFirstWinsAcrossGroupsAndRail() {
        val text = """
            {"paneTabs":{"groups":[
              {"tabs":[{"pkg":"app.a"},{"pkg":"app.a","geometryInstanceSlot":1}]},
              {"tabs":[{"pkg":"app.a"},{"pkg":"app.b"}]}
            ],"rail":[{"pkg":"app.a","geometryInstanceSlot":1},{"pkg":"app.c"}],
            "selection":["app.a#w1","app.a#w1"]}}
        """.trimIndent()
        val decoded = requireNotNull(PaneTabCodec.decode(text))
        val aSlot = tabEntry("app.a", geometryInstanceSlot = 1)
        assertEquals(listOf(a, aSlot), decoded.primary.tabs)
        assertEquals(listOf(b), decoded.secondary.tabs)
        assertEquals(listOf(c), decoded.previewRail)
        assertEquals(aSlot.key, decoded.primary.selectedKey)
        assertNull(decoded.secondary.selectedKey)
        assertTrue(decoded.isValid)
        assertEquals(4, decoded.allEntries.size)
        assertEquals(4, decoded.allEntries.map { it.key }.toSet().size)

        val sameGroup = """
            {"paneTabs":{"groups":[{"tabs":[{"pkg":"app.a"},{"pkg":"app.a"},{"pkg":"app.a","userId":10}]},{}]}}
        """.trimIndent()
        val deduped = requireNotNull(PaneTabCodec.decode(sameGroup))
        assertEquals(listOf(a, tabEntry("app.a", userId = 10)), deduped.primary.tabs)
    }

    @Test
    fun samePackageWithDifferentUserShortcutOrInstanceSlotStaysDistinct() {
        val pinnedKey = AppProfileKey.format("app.a", 0, "pin")
        val text = """
            {"paneTabs":{"groups":[
              {"tabs":[{"pkg":"app.a","userId":10},{"pkg":"app.a","shortcutId":"pin"},{"pkg":"app.a","geometryInstanceSlot":2}]},
              {"tabs":[{"pkg":"app.a","userId":10,"geometryInstanceSlot":2}]}
            ]}}
        """.trimIndent()
        val decoded = requireNotNull(PaneTabCodec.decode(text))
        assertEquals(
            listOf("app.a#u10", pinnedKey, "app.a#w2", "app.a#u10#w2"),
            decoded.allEntries.map { it.key },
        )
        assertEquals(4, decoded.allEntries.map { it.key }.toSet().size)
        assertEquals(3, decoded.primary.tabs.size)
        assertEquals(1, decoded.secondary.tabs.size)
    }

    @Test
    fun decodeDropsInvalidEntriesAndMalformedFieldTypes() {
        val text = """
            {"paneTabs":{"groups":[{"tabs":[
              {"pkg":"app.a"},
              {"pkg":"bad pkg"},
              {"pkg":"app.b","geometryInstanceSlot":-1},
              {"pkg":"app.c","shortcutId":"bad\nid"},
              {"pkg":"app.d","activityClass":"bad class"},
              {"pkg":"app.e","userId":"not-a-number"},
              {"pkg":"app.f","geometryInstanceSlot":1.5},
              {"userId":5},
              "not-a-map"
            ]},{"tabs":[{"pkg":"app.g","userId":7}]}],
            "selection":["app.f","app.g#u7"]}}
        """.trimIndent()
        val decoded = requireNotNull(PaneTabCodec.decode(text))
        assertEquals(listOf(a), decoded.primary.tabs)
        assertNull(decoded.primary.selectedKey)
        assertEquals(listOf(tabEntry("app.g", userId = 7)), decoded.secondary.tabs)
        assertEquals("app.g#u7", decoded.secondary.selectedKey)
        assertTrue(decoded.previewRail.isEmpty())
        assertEquals(2, decoded.allEntries.size)
        assertTrue(decoded.violations().toString(), decoded.isValid)
    }

    @Test
    fun absentLegacyMalformedOrOversizedPayloadsReturnNullAndDecodeOrEmptyIsSafe() {
        assertNull(PaneTabCodec.decode(null))
        assertNull(PaneTabCodec.decode(""))
        assertNull(PaneTabCodec.decode("   "))
        assertNull(PaneTabCodec.decode("not json"))
        assertNull(PaneTabCodec.decode("{}"))
        assertNull(PaneTabCodec.decode("{\"version\":1}"))
        assertNull(PaneTabCodec.decode("{\"paneTabs\":null}"))
        assertNull(PaneTabCodec.decode("{\"paneTabs\":[]}"))
        assertNull(PaneTabCodec.decode("{\"mode\":\"MULTITASK\",\"windows\":[]}"))
        assertNull(PaneTabCodec.decode("{\"paneTabs\":{}}" + " ".repeat(PaneTabCodec.MAX_BYTES)))

        assertEquals(PaneTabState(), PaneTabCodec.decodeOrEmpty(null))
        assertEquals(PaneTabState(), PaneTabCodec.decodeOrEmpty("garbage"))
        val valid = PaneTabState(primary = PaneTabGroup(listOf(a), selectedKey = a.key))
        assertEquals(valid, PaneTabCodec.decodeOrEmpty(PaneTabCodec.encode(valid)))
        assertNull(PaneTabCodec.decode("[1,2,3]"))
        assertNull(PaneTabCodec.decode("\"paneTabs\""))
    }

    @Test
    fun pendingSwitchIsNeverPersistedOrReplayedAfterRestore() {
        val base = PaneTabState(primary = PaneTabGroup(listOf(a, b), selectedKey = a.key))
        val pending = base.requestSwitch(PaneTabSlot.PRIMARY, b.key).state
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key), pending.pendingSwitch)

        val encoded = PaneTabCodec.encode(pending)
        assertEquals(PaneTabCodec.encode(base), encoded)
        assertFalse(encoded.contains("pendingSwitch"))
        assertFalse(encoded.contains("requestId"))
        assertFalse(encoded.contains("nextSwitchId"))

        val restored = requireNotNull(PaneTabCodec.decode(encoded))
        assertNull(restored.pendingSwitch)
        assertEquals(1L, restored.nextSwitchId)
        assertEquals(a.key, restored.primary.selectedKey)
        assertEquals(PaneTabRefusal.NO_PENDING_SWITCH, restored.commitSwitch(1L).refusal)
        assertEquals(PaneTabRefusal.NO_PENDING_SWITCH, restored.cancelSwitch(1L).refusal)
    }

    @Test
    fun unloadedTabsSurviveEncodeDecodeAndRehydratedWindows() {
        val names = listOf("app.a", "app.b", "app.c", "app.d", "app.e", "app.f")
        val entries = names.map { tabEntry(it) }
        val state = PaneTabState(
            primary = PaneTabGroup(entries.take(3), selectedKey = entries[0].key),
            secondary = PaneTabGroup(entries.drop(3), selectedKey = entries[3].key),
            previewRail = listOf(tabEntry("app.g")),
        )
        val rehydratedWindows = listOf(
            testWindow(901, "app.a", taskId = 4001, displayId = 4002),
            testWindow(902, "app.d", taskId = 5001, displayId = 5002),
        )
        assertEquals(setOf(entries[0].key, entries[3].key), state.loadedKeys(rehydratedWindows))
        assertEquals(7, state.allEntries.size)

        val restored = requireNotNull(PaneTabCodec.decode(PaneTabCodec.encode(state)))
        assertEquals(state, restored)
        assertEquals(listOf(entries[0], entries[3]), restored.selectedEntries)
        assertEquals(setOf(entries[0].key, entries[3].key), restored.loadedKeys(rehydratedWindows))
        assertEquals(5, restored.unloadedKeys(rehydratedWindows).size)
        assertEquals(7, restored.allEntries.size)
        assertEquals(restored, PaneTabCodec.decode(PaneTabCodec.encode(restored)))
        assertNotNull(restored.entry(entries[2].key))
        assertNotNull(restored.entry("app.g"))
    }
}
