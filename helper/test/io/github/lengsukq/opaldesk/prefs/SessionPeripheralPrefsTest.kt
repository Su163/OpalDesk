package io.github.lengsukq.opaldesk.prefs

import android.content.SharedPreferences
import io.github.lengsukq.opaldesk.settings.DexSettingsCategory
import io.github.lengsukq.opaldesk.settings.DexSettingsSearchIndex
import io.github.lengsukq.opaldesk.settings.SettingId
import java.lang.reflect.Proxy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPeripheralPrefsTest {
    @After fun resetFlow() = SessionPeripheralPrefs.hydrate(preferences(mutableMapOf()))

    @Test fun installAndUpgradeNeverSetOrChangeTheManualTarget() {
        for (legacyTarget in listOf(null, AppPrefs.MOUSE_TARGET_LOCAL, AppPrefs.MOUSE_TARGET_EXTERNAL)) {
            val original = mutableMapOf<String, Any>("mouse_precision" to true)
            legacyTarget?.let { original["physical_mouse_target"] = it }
            val values = original.toMutableMap()
            SessionPeripheralPrefs.hydrate(preferences(values))
            assertTrue(SessionPeripheralPrefs.enabled.value)
            assertEquals(original, values)
        }
    }

    @Test fun disablingTakesEffectImmediatelyPersistsAndCanBeReversedIndependently() {
        val original = mapOf<String, Any>("physical_mouse_target" to AppPrefs.MOUSE_TARGET_LOCAL, "mouse_precision" to true)
        val values = original.toMutableMap()
        val store = preferences(values)
        SessionPeripheralPrefs.setEnabled(store, false)
        assertFalse(SessionPeripheralPrefs.enabled.value)
        SessionPeripheralPrefs.hydrate(preferences(mutableMapOf()))
        assertTrue(SessionPeripheralPrefs.enabled.value)
        SessionPeripheralPrefs.hydrate(preferences(values.toMutableMap()))
        assertFalse(SessionPeripheralPrefs.enabled.value)
        SessionPeripheralPrefs.setEnabled(store, true)
        assertTrue(SessionPeripheralPrefs.enabled.value)
        assertEquals(original, values.filterKeys { it in original })
        assertEquals(1, values.keys.minus(original.keys).size)
    }

    @Test fun searchOpensTheActualInputSettingInEitherLanguageWithoutAnEngine() {
        val setting = SettingId.SESSION_PERIPHERALS
        assertEquals(DexSettingsCategory.INPUT_IME, setting.category)
        for (term in listOf("键鼠跟随当前工作区", "session binding", "自动解绑")) {
            assertEquals(listOf(setting), DexSettingsSearchIndex.destinations(term, connected = false))
        }
    }

    private fun preferences(values: MutableMap<String, Any>): SharedPreferences {
        val editor = proxy(SharedPreferences.Editor::class.java) { self, method, args ->
            when (method) {
                "putBoolean" -> self.also { values[args[0] as String] = args[1] as Boolean }
                "apply" -> null
                else -> error("Unexpected editor call: $method")
            }
        }
        return proxy(SharedPreferences::class.java) { _, method, args ->
            when (method) {
                "getBoolean" -> values[args[0]] as? Boolean ?: args[1]
                "edit" -> editor
                else -> error("Unexpected preference call: $method")
            }
        }
    }

    private fun <T : Any> proxy(type: Class<T>, call: (Any, String, Array<out Any?>) -> Any?): T =
        requireNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            call(self, method.name, args ?: emptyArray())
        }))
}
