package io.github.lengsukq.opaldesk.plugins

import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.hardware.usb.UsbManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.Closeable

/** On-demand Android adapter. No scans, socket, automatic pairing, or screen / audio access. */
internal class HiCarSystem(private val context: Context) {
    private val pm get() = context.packageManager

    @Suppress("DEPRECATION")
    private fun client(): HiCarClient = try {
        val info = pm.getApplicationInfo(HICAR_PACKAGE, PackageManager.MATCH_DISABLED_COMPONENTS)
        when {
            !info.systemPackage() -> HiCarClient.NOT_SYSTEM
            !info.enabled -> HiCarClient.DISABLED
            else -> HiCarClient.AVAILABLE
        }
    } catch (_: PackageManager.NameNotFoundException) {
        HiCarClient.NOT_FOUND
    } catch (_: RuntimeException) {
        HiCarClient.NOT_FOUND
    }

    private fun ApplicationInfo.systemPackage() =
        flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

    @Suppress("DEPRECATION")
    private fun protectedEvents() = runCatching {
        val p = pm.getPermissionInfo(HICAR_PERMISSION, 0)
        p.packageName == HICAR_PACKAGE && p.protection == PermissionInfo.PROTECTION_SIGNATURE &&
            p.protectionFlags == 0
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun launcher(): Intent? = pm.getLaunchIntentForPackage(HICAR_PACKAGE)?.takeIf {
        val component = it.component ?: return@takeIf false
        if (component.packageName != HICAR_PACKAGE) return@takeIf false
        val activity = pm.getActivityInfo(component, 0)
        activity.enabled && activity.exported && activity.applicationInfo.systemPackage()
    }

    /** Unknown or restricted state is not evidence of disabled hardware. */
    fun inspect(wired: Boolean): HiCarEnvironment {
        val status = client()
        val available = status == HiCarClient.AVAILABLE
        val app = context.applicationContext
        return HiCarEnvironment(
            client = status,
            launcher = available && runCatching { launcher() != null }.getOrDefault(false),
            protectedEvents = available && protectedEvents(),
            bluetooth = if (wired) null else runCatching {
                app.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled
            }.getOrNull(),
            wifi = if (wired) null else runCatching {
                app.getSystemService(WifiManager::class.java)?.isWifiEnabled
            }.getOrNull(),
            usbAccessory = if (!wired) null else runCatching {
                app.getSystemService(UsbManager::class.java)?.let { !it.accessoryList.isNullOrEmpty() }
            }.getOrNull(),
        )
    }

    /** Resolve only a system-owned settings screen, never a third-party intent handler. */
    @Suppress("DEPRECATION")
    private fun settings(action: String, data: Uri? = null): Intent? {
        val intent = Intent(action, data)
        val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY
        val info = pm.queryIntentActivities(intent, flags).firstOrNull {
            val a = it.activityInfo
            a != null && a.enabled && a.exported && a.applicationInfo.systemPackage()
        }?.activityInfo ?: return null
        return intent.setClassName(info.packageName, info.name)
    }

    // Only called from a primary-display tap. Never forward settings, extras or a pairing code.
    fun open(target: HiCarTarget): Boolean = runCatching {
        val intent = when (target) {
            HiCarTarget.SYSTEM_CLIENT -> if (client() == HiCarClient.AVAILABLE) launcher() else null
            HiCarTarget.CLIENT_SETTINGS -> if (client() == HiCarClient.DISABLED)
                settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", HICAR_PACKAGE, null))
            else null
            HiCarTarget.PHONE_SETTINGS -> settings(Settings.ACTION_SETTINGS) ?: settings(Settings.ACTION_WIRELESS_SETTINGS)
            HiCarTarget.WIFI -> settings(Settings.ACTION_WIFI_SETTINGS)
            HiCarTarget.BLUETOOTH -> settings(Settings.ACTION_BLUETOOTH_SETTINGS)
        } ?: return false
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /**
     * Codelab: developer.huawei.com/consumer/cn/codelab/HUAWEIHiCar/.
     * Require an actual signature-only permission belonging to the preinstalled system client.
     * Some versions don't expose this. Do not register unprotected as a fallback.
     */
    fun observe(report: (HiCarEvent) -> Unit): Closeable? {
        if (client() != HiCarClient.AVAILABLE || !protectedEvents()) return null
        val app = context.applicationContext
        var closed = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (closed || client() != HiCarClient.AVAILABLE || !protectedEvents()) return
                val sender = if (Build.VERSION.SDK_INT >= 34)
                    runCatching { sentFromPackage }.getOrElse { return }
                else null
                hiCarEvent(intent?.action, sender, isInitialStickyBroadcast)?.let(report)
            }
        }
        val filter = IntentFilter(HICAR_STARTED).apply { addAction(HICAR_STOPPED) }
        return try {
            ContextCompat.registerReceiver(app, receiver, filter, HICAR_PERMISSION, null, ContextCompat.RECEIVER_EXPORTED)
            Closeable {
                if (!closed) {
                    closed = true
                    runCatching { app.unregisterReceiver(receiver) }
                }
            }
        } catch (_: RuntimeException) {
            null
        }
    }
}
