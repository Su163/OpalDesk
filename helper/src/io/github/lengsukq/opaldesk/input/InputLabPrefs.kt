package io.github.lengsukq.opaldesk.input

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.lengsukq.opaldesk.BuildConfig
import io.github.lengsukq.opaldesk.daemon.plugin.InputLabPack
import io.github.lengsukq.opaldesk.daemon.plugin.InputLabCatalog
import io.github.lengsukq.opaldesk.plugins.PluginBrowseSession
import io.github.lengsukq.opaldesk.plugins.PluginChannels
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import io.github.lengsukq.opaldesk.update.AppUpdateManager
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal enum class InputLabFeature(val bit: Int) {
    PHYSICAL_GAMEPAD(InputLabPack.PHYSICAL_GAMEPAD), ADVANCED_MAPPING(InputLabPack.ADVANCED_MAPPING),
    BLUETOOTH_REMOTE(InputLabPack.BLUETOOTH_REMOTE), VIRTUAL_GAMEPAD(InputLabPack.VIRTUAL_GAMEPAD)
}

internal data class InputLabStatus(val installed: Boolean, val betaSelected: Boolean,
    val features: Set<InputLabFeature>, val supported: Set<InputLabFeature>,
    val hasPackage: Boolean = installed, val installedVersion: Int? = null, val versionFloor: Int = 1) {
    fun active(feature: InputLabFeature): Boolean = installed && betaSelected && feature in features && feature in supported
}

internal object InputLabPrefs {
    private const val PACK = "input_lab_verified_policy"
    private const val VERSION_FLOOR = "input_lab_version_floor"
    private const val VERSION_DIGEST = "input_lab_version_digest"
    private const val ENABLED = "input_lab_enabled_features"
    private val revision = MutableStateFlow(0)
    val changes: StateFlow<Int> = revision
    private val observers = linkedSetOf<() -> Unit>()
    private var observed: SharedPreferences? = null
    @Volatile private var advanced = false
    private var cachedSignature: String? = null
    private var cachedFeatures = 0
    private var cachedVersion = 0
    private var packageEpoch = 0L
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun initialize(context: Context) {
        val app = context.applicationContext
        val refresh = {
            if (PluginChannels.current(app).feed.track != UpdateChannel.BETA) {
                val current = prefs(app)
                if ((current?.getInt(ENABLED, 0) ?: 0) != 0) current?.edit()?.putInt(ENABLED, 0)?.apply()
            }
            advanced = active(app, InputLabFeature.ADVANCED_MAPPING)
        }
        watch(app, refresh)
        refresh()
    }

    fun allowedActions(rules: List<InputBindingRule>): List<InputBindingRule> =
        if (advanced || rules.none { isAdvancedInputAction(it.actionId) }) rules else rules.filterNot { isAdvancedInputAction(it.actionId) }

    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in setOf(PACK, ENABLED, AppUpdateManager.CHANNEL_KEY, "official_plugin_channel")) {
            val notify = {
                revision.value++
                synchronized(this) { observers.toList() }.forEach { it() }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) notify() else main.post { notify() }
        }
    }

    @Synchronized private fun prefs(context: Context): SharedPreferences? {
        val current = AppPrefs.sharedPrefs(context.applicationContext)
        if (observed !== current) {
            observed?.unregisterOnSharedPreferenceChangeListener(preferenceListener)
            current?.registerOnSharedPreferenceChangeListener(preferenceListener)
            observed = current
            cachedSignature = null
            cachedFeatures = 0
            cachedVersion = 0
        }
        return current
    }

    @Synchronized private fun bits(value: String?): Int {
        if (cachedSignature != value) {
            val bytes = decode(value)
            cachedFeatures = InputLabPack.verify(bytes, BuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY)
            cachedVersion = if (bytes != null && cachedFeatures != 0) InputLabPack.version(bytes) else 0
            cachedSignature = value
        }
        return cachedFeatures
    }

    private fun decode(value: String?): ByteArray? = value?.takeIf { it.length <= 172 }?.let {
        runCatching { Base64.getDecoder().decode(it) }.getOrNull()
    }

    @Synchronized fun status(context: Context): InputLabStatus {
        val prefs = prefs(context)
        val encoded = prefs?.getString(PACK, null)
        val packageVersion = decode(encoded)?.takeIf { bits(encoded) != 0 }?.let(InputLabPack::version)
        val supported = if (packageVersion != null && meetsFloor(prefs, packageVersion)) bits(encoded) else 0
        val selected = prefs?.getInt(ENABLED, 0) ?: 0
        return InputLabStatus(supported != 0, PluginChannels.current(context).feed.track == UpdateChannel.BETA,
            InputLabFeature.entries.filterTo(linkedSetOf()) { selected and it.bit != 0 },
            InputLabFeature.entries.filterTo(linkedSetOf()) { supported and it.bit != 0 }, encoded != null, packageVersion, prefs?.getInt(VERSION_FLOOR, 1) ?: 1)
    }

    private fun meetsFloor(prefs: SharedPreferences?, version: Int): Boolean =
        version >= (prefs?.getInt(VERSION_FLOOR, 1) ?: 1)

    @Synchronized fun active(context: Context, feature: InputLabFeature): Boolean {
        val prefs = prefs(context)
        val encoded = prefs?.getString(PACK, null)
        return (prefs?.getInt(ENABLED, 0) ?: 0) and feature.bit != 0 &&
            bits(encoded) and feature.bit != 0 &&
            cachedVersion >= (prefs?.getInt(VERSION_FLOOR, 1) ?: 1) &&
            PluginChannels.current(context).feed.track == UpdateChannel.BETA
    }

    internal class InstallTicket(val session: PluginBrowseSession, val epoch: Long)

    @Synchronized fun ticket(context: Context, session: PluginBrowseSession): InstallTicket? =
        if (InputLabOnline.isCurrent(context, session)) InstallTicket(session, packageEpoch) else null

    @Synchronized fun install(context: Context, bytes: ByteArray, ticket: InstallTicket? = null): Boolean {
        if (ticket != null && (ticket.epoch != packageEpoch || !InputLabOnline.isCurrent(context, ticket.session))) return false
        if (!status(context).betaSelected) return false
        val features = InputLabPack.verify(bytes, BuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY)
        if (features == 0) return false
        val prefs = prefs(context) ?: return false
        val version = InputLabPack.version(bytes)
        val floor = prefs.getInt(VERSION_FLOOR, 1)
        val old = prefs.getString(PACK, null)
        val previous = decode(old)?.takeIf { bits(old) != 0 && cachedVersion == floor }
        val digest = InputLabCatalog.sha256(bytes)
        val floorHash = prefs.getString(VERSION_DIGEST, null) ?: previous?.let(InputLabCatalog::sha256)
        if (!inputLabAcceptsRevision(version, digest, floor, floorHash)) return false
        val selected = if (previous != null) prefs.getInt(ENABLED, 0) and features else 0
        val ok = prefs.edit().putString(PACK, Base64.getEncoder().encodeToString(bytes))
            .putInt(VERSION_FLOOR, version).putString(VERSION_DIGEST, digest).putInt(ENABLED, selected).commit()
        // Even an unconfirmed disk write may have changed SharedPreferences in memory.
        packageEpoch++
        return ok
    }

    @Synchronized fun setEnabled(context: Context, feature: InputLabFeature, enabled: Boolean): Boolean {
        val status = status(context)
        if (enabled && (!status.betaSelected || feature !in status.supported)) return false
        val prefs = prefs(context) ?: return false
        val old = prefs.getInt(ENABLED, 0)
        val next = if (enabled) old or feature.bit else old and feature.bit.inv()
        return prefs.edit().putInt(ENABLED, next).commit()
    }

    @Synchronized fun uninstall(context: Context) {
        val prefs = prefs(context) ?: return
        val encoded = prefs.getString(PACK, null)
        val current = decode(encoded)?.takeIf { bits(encoded) != 0 && cachedVersion == prefs.getInt(VERSION_FLOOR, 1) }
        val change = prefs.edit().remove(PACK).remove(ENABLED)
        // Seal an installed R4 pack before dropping it.
        if (current != null && !prefs.contains(VERSION_DIGEST)) {
            change.putString(VERSION_DIGEST, InputLabCatalog.sha256(current))
        }
        packageEpoch++
        change.apply()
    }

    fun classicLayout(context: Context): Boolean =
        activePolicy(context, InputLabFeature.VIRTUAL_GAMEPAD)?.let(InputLabPack::preferClassic) == true

    @Synchronized fun activePolicy(context: Context, feature: InputLabFeature): ByteArray? =
        if (active(context, feature)) decode(prefs(context)?.getString(PACK, null)) else null

    @Synchronized fun watch(context: Context, observer: () -> Unit) {
        prefs(context)
        observers.add(observer)
    }
    @Synchronized fun unwatch(observer: () -> Unit) { observers.remove(observer) }
}

internal fun isAdvancedInputAction(actionId: String): Boolean =
    actionId == InputBindingAction.MUTE_MEDIA.actionId || actionId == InputBindingAction.LAUNCH_APP.actionId

internal fun inputLabAcceptsRevision(version: Int, digest: String, floor: Int, floorDigest: String?): Boolean =
    version > floor || (version == floor && (floorDigest == null || digest == floorDigest))
