package io.github.lengsukq.opaldesk.plugins

internal const val HICAR_PACKAGE = "com.huawei.hicar"
internal const val HICAR_PERMISSION = "$HICAR_PACKAGE.HICAR_PERMISSION"
internal const val HICAR_STARTED = "$HICAR_PACKAGE.ACTION_HICAR_STARTED"
internal const val HICAR_STOPPED = "$HICAR_PACKAGE.ACTION_HICAR_STOPPED"

internal enum class HiCarClient { NOT_FOUND, NOT_SYSTEM, DISABLED, AVAILABLE }
internal enum class HiCarTarget { PHONE_SETTINGS, CLIENT_SETTINGS, BLUETOOTH, WIFI, SYSTEM_CLIENT }
internal enum class HiCarEvent { STARTED, STOPPED }

internal data class HiCarEnvironment(
    val client: HiCarClient,
    val launcher: Boolean = false,
    val protectedEvents: Boolean = false,
    val bluetooth: Boolean? = null,
    val wifi: Boolean? = null,
    val usbAccessory: Boolean? = null,
) {
    // The presence of the client, a radio or any USB accessory never proves a session.
    fun next(wired: Boolean): HiCarTarget = when {
        client == HiCarClient.DISABLED -> HiCarTarget.CLIENT_SETTINGS
        client != HiCarClient.AVAILABLE -> HiCarTarget.PHONE_SETTINGS
        !wired && bluetooth == false -> HiCarTarget.BLUETOOTH
        !wired && wifi == false -> HiCarTarget.WIFI
        launcher -> HiCarTarget.SYSTEM_CLIENT
        else -> HiCarTarget.PHONE_SETTINGS
    }
}

internal fun hiCarEvent(action: String?, sender: String?, initialSticky: Boolean): HiCarEvent? {
    // Sender identity is optional before Android 14 or when the sender does not opt in.
    // The signature permission enforced at Android registration is always mandatory.
    if (initialSticky || (sender != null && sender != HICAR_PACKAGE)) return null
    return when (action) {
        HICAR_STARTED -> HiCarEvent.STARTED
        HICAR_STOPPED -> HiCarEvent.STOPPED
        else -> null
    }
}
