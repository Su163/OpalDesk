package io.github.lengsukq.opaldesk.l10n

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.text.TextUtils
import android.view.View
import io.github.lengsukq.opaldesk.resourcepacks.AndroidResourcePacks
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackState
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject

data class AndroidLanguageSnapshot(
    val priority: LanguagePriority,
    val systemTags: List<String>,
    val dictionaries: List<LanguageDictionary>,
) {
    val lookup = LanguageLookup(priority.requested(systemTags), dictionaries.associateBy { it.tag })
    val isRightToLeft: Boolean get() = TextUtils.getLayoutDirectionFromLocale(Locale.forLanguageTag(lookup.primaryTag)) ==
        View.LAYOUT_DIRECTION_RTL
}

/** Runtime string catalog. Reading never fetches or opens a pack file during a render. */
class AndroidPackLocale private constructor(
    private val context: Context,
    val target: String,
    legacy: String,
) {
    private val preferences = context.getSharedPreferences("opaldesk_language_priority_v1", Context.MODE_PRIVATE)
    private val priority = MutableStateFlow(LanguagePriority.migrate(preferences.getString("tags", null), legacy))
    private val system = MutableStateFlow(systemTags())
    private val resourceState = MutableStateFlow(ResourcePackState(emptyList(), null))
    val packs = resourceState.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val snapshot = MutableStateFlow(AndroidLanguageSnapshot(priority.value, system.value, emptyList()))
    val state = snapshot.asStateFlow()
    private val trustedResources by lazy {
        listOf("en", "zh-CN").associateWith { tag ->
            val config = Configuration(context.resources.configuration)
            val locale = Locale.forLanguageTag(tag)
            if (Build.VERSION.SDK_INT >= 24) config.setLocales(LocaleList(locale))
            else config.setLocale(locale)
            context.createConfigurationContext(config).resources
        }
    }

    init {
        scope.launch {
            val store = try {
                withContext(Dispatchers.IO) {
                    AndroidResourcePacks.get(context, target).also { store ->
                        try { store.load() }
                        catch (failure: Exception) {
                            // Even if this read failed, a later explicit catalog Retry can recover
                            // the same store. The UI and resolver must keep observing its flow.
                            android.util.Log.w("ResourcePacks", "Initial resource state unavailable", failure)
                        }
                    }
                }
            } catch (canceled: CancellationException) { throw canceled }
            catch (failure: Exception) {
                android.util.Log.w("ResourcePacks", "Could not load data packs; using compiled strings", failure)
                null
            }
            val loaded = store?.state?.onEach { resourceState.value = it } ?: resourceState
            combine(priority, system, loaded, ::resolveSnapshot).collect { snapshot.value = it }
        }
    }

    fun setPriority(selection: LanguagePriority) {
        preferences.edit().putString("tags", selection.tags.joinToString(",")).apply()
        priority.value = selection
        snapshot.value = snapshot.value.copy(priority = selection)
        // An empty string is the explicit follow-system choice, not "unmigrated".
    }

    fun refreshSystem() { system.value = systemTags() }

    fun text(
        key: String,
        english: String,
        chinese: String,
        values: Map<String, Any> = emptyMap(),
        trustedOnly: Boolean = false,
        snapshot: AndroidLanguageSnapshot = state.value,
    ): String = lookup(snapshot, key, english, chinese, values,
        trustedOnly || !AndroidPackStrings.permittedSemantic(key)) {
        if (it == "zh-CN") chinese.ifBlank { null } else english
    } ?: polish(english, values, "en") ?: english

    fun resource(
        id: Int,
        currentResources: Resources,
        args: Array<out Any?>,
        snapshot: AndroidLanguageSnapshot = state.value,
        quantity: Int? = null,
    ): String {
        // With zero arguments, the vararg overload would parse literal percents as format
        // directives (e.g. "40% less"). Use the raw Android lookup, including for trusted text.
        fun Resources.raw() = if (quantity == null) getString(id) else getQuantityString(id, quantity)
        fun Resources.formatted() = when {
            args.isEmpty() -> raw()
            quantity == null -> getString(id, *args)
            else -> getQuantityString(id, quantity, *args)
        }

        val name = currentResources.getResourceEntryName(id)
        // Respect the chosen compiled fallback immediately, not the activity locale from
        // before the user changed the priority. Sensitive keys never consult a pack.
        val trustedOnly = !AndroidPackStrings.permittedResource(name)
        val en = trustedResources.getValue("en")
        val zh = trustedResources.getValue("zh-CN")
        val english = en.raw()
        val chinese = zh.raw()
        val named = AndroidPackStrings.arguments(english, args) ?: return currentResources.formatted()
        return lookup(snapshot, "res.$name", named.template, "", named.values,
            trustedOnly = trustedOnly) { tag ->
            // If Android fell through to the default text for this *particular* key, allow the
            // next explicit language a chance. Identical strings get the same final result.
            when (tag) {
                "zh-CN" -> zh.takeUnless { chinese == english }?.formatted()
                else -> en.formatted()
            }
        } ?: currentResources.formatted()
    }

    private fun lookup(
        snapshot: AndroidLanguageSnapshot,
        key: String,
        english: String,
        chinese: String,
        values: Map<String, Any>,
        trustedOnly: Boolean,
        builtin: (String) -> String?,
    ): String? {
        val expected = NamedMessages.names(english)
        if (expected != values.keys) return null
        return snapshot.lookup.text("$target.$key", trustedOnly, { tag ->
            builtin(tag)?.let { pattern ->
                if (pattern == english || pattern == chinese) polish(pattern, values, tag)
                else AndroidPackStrings.isolate(pattern, tag, snapshot.isRightToLeft)
            }
        }, { candidate, tag ->
            NamedMessages.render(candidate, expected, values, tag, AndroidPackStrings::plural, AndroidPackStrings::displayValue)
                ?.let { AndroidPackStrings.isolate(it, tag, snapshot.isRightToLeft) }
        })
    }

    private fun polish(pattern: String, values: Map<String, Any>, tag: String): String? =
        NamedMessages.render(NamedMessage.Plain(pattern), values.keys, values, tag,
            AndroidPackStrings::plural, AndroidPackStrings::displayValue)

    private fun resolveSnapshot(
        configured: LanguagePriority,
        system: List<String>,
        packs: ResourcePackState,
    ): AndroidLanguageSnapshot = AndroidLanguageSnapshot(configured, system, packs.installed.asSequence()
        .filter { it.enabled && it.pack.metadata.type == "language" }
        .mapNotNull { installed ->
            val meta = installed.pack.metadata
            val body = installed.pack.content
            val tag = LanguagePriority.canonical(body.optString("locale")) ?: return@mapNotNull null
            val dictionary = body.optJSONObject("messages") ?: return@mapNotNull null
            LanguageDictionary(tag, body.optString("nativeName"), meta.id, parseDictionary(dictionary))
        }
        .sortedBy { it.packId }.distinctBy { it.tag }.toList())

    private fun parseDictionary(dictionary: JSONObject): Map<String, NamedMessage> = buildMap {
        for (key in dictionary.keys()) {
            if (!key.startsWith("$target.")) continue
            val value: Any? = dictionary.opt(key)
            val message = when (value) {
                is String -> NamedMessage.Plain(value)
                is JSONObject -> {
                    val forms = value.optJSONObject("forms") ?: continue
                    NamedMessage.Plural(value.optString("arg"), forms.keys().asSequence().associateWith(forms::getString))
                }
                else -> continue
            }
            put(key, message)
        }
    }

    companion object {
        private var appLanguage: AndroidPackLocale? = null

        @Synchronized
        fun initialize(context: Context, target: String, legacy: String): AndroidPackLocale =
            appLanguage ?: AndroidPackLocale(context.applicationContext, target, legacy).also { appLanguage = it }

        @Synchronized
        fun current(): AndroidPackLocale? = appLanguage

        /** Allows unconverted native activities to use trusted resources after the next recreation. */
        fun savedBuiltin(context: Context): String? {
            val prefs = context.getSharedPreferences("opaldesk_language_priority_v1", Context.MODE_PRIVATE)
            val saved = prefs.getString("tags", null) ?: return null
            val ordered = LanguagePriority.migrate(saved, null).requested(systemTags())
            return ordered.asSequence().flatMap { LanguagePriority.variants(it).asSequence() }
                .mapNotNull(LanguagePriority::builtin).firstOrNull()
                ?: LanguagePriority.fallback(ordered).first()
        }

        private fun systemTags(): List<String> {
            val configuration = Resources.getSystem().configuration
            return if (Build.VERSION.SDK_INT >= 24) (0 until configuration.locales.size())
                .map { configuration.locales[it].toLanguageTag() }
            else @Suppress("DEPRECATION") listOf(configuration.locale.toLanguageTag())
        }
    }
}
