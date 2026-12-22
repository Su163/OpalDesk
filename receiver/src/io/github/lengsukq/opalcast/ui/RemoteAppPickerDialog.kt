package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.compat.AndroidApiCompat
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.net.UsbTetherDiscovery
import io.github.lengsukq.opalcast.policy.ReceiverPolicy
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs

/**
 * Pure-View modal dialog that fetches the remote OpalDesk host's installed launcher app catalog
 * and launches any chosen app into a standalone [FloatingCastService] window.
 */
internal class RemoteAppPickerDialog(
    private val activity: Activity,
    private val host: String,
    private val port: Int,
    private val peerLabel: String,
    private val preloadedApps: List<OpalCastClient.RemoteAppEntry>? = null,
    private val onLaunched: () -> Unit = {},
    private val quickLaunchAppKey: String? = null,
    private val onFavoritesChanged: () -> Unit = {},
    private val externalCatalog: Boolean = false,
    private val fullscreenRoute: CastSingleAppRoute? = null,
    private val onFullscreenApp: ((OpalCastClient.RemoteAppEntry, String) -> Boolean)? = null,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null
    private val catalog = PickerCatalogSubscription(
        ::createCatalogClient, OpalCastClient::start, OpalCastClient::stop,
    )
    private var allApps: List<OpalCastClient.RemoteAppEntry> = preloadedApps.orEmpty()
    private var query: String = ""
    private var statusTextView: TextView? = null
    private var appList: ListView? = null
    private var rows: CastAppCatalogAdapter? = null
    private var emptyLabel: TextView? = null
    private var hasCatalog = preloadedApps != null
    private var handoverToken: String = ""
    private var pendingQuickLaunch = quickLaunchAppKey

    fun show(onDismissed: () -> Unit = {}) {
        val pal = OpalCastTheme.resolve(activity)
        val dlg = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(true)
            setOnDismissListener {
                cleanup()
                onDismissed()
            }
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = OpalCastTheme.floatingBarSurface(activity, pal, 28)
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }

        // Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(activity).apply {
            text = activity.packString(if (onFullscreenApp == null) R.string.picker_title else R.string.cast_single_app_fullscreen)
            setTextColor(pal.inkPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        titleCol.addView(TextView(activity).apply {
            text = activity.packString(R.string.picker_subtitle_fmt, peerLabel)
            setTextColor(pal.inkSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(
            OpalCastTheme.buildPillButton(activity, activity.packString(R.string.common_close), pal.chipBg, pal.inkSecondary, pal.border, bold = false) {
                dlg.dismiss()
            },
        )
        root.addView(header)

        // Search input
        val searchBox = EditText(activity).apply {
            hint = activity.packString(R.string.picker_search_hint)
            setHintTextColor(pal.inkMuted)
            setTextColor(pal.inkPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isSingleLine = true
            background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 16, pal.border, 1f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    query = s?.toString().orEmpty().trim()
                    renderApps()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        root.addView(searchBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
            bottomMargin = dp(10)
        })

        // Status hint
        val statusTv = TextView(activity).apply {
            text = if (allApps.isEmpty()) {
                activity.packString(R.string.picker_loading_list)
            } else {
                activity.packString(R.string.picker_count_fmt, allApps.size)
            }
            setTextColor(pal.inkSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        statusTextView = statusTv
        root.addView(statusTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        // Scrollable app list
        val adapter = CastAppCatalogAdapter(activity, ::launchApp) { entry ->
            ReceiverPrefs.toggleWorkspaceFavorite(activity, host, port, entry.appKey)
            ReceiverPrefs.rememberWorkspaceApp(activity, host, port, entry.appKey, entry.label, false)
            onFavoritesChanged()
            renderApps(keepAnchor = true)
        }
        rows = adapter
        val list = object : ListView(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val ceiling = (resources.displayMetrics.heightPixels * 0.52f).toInt()
                val available = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED) ceiling
                    else minOf(ceiling, View.MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            divider = null
            itemsCanFocus = true
            setAdapter(adapter)
            setOnItemClickListener { _, _, position, _ -> adapter.rowAt(position)?.let { launchApp(it.entry) } }
        }
        appList = list
        root.addView(list, LinearLayout.LayoutParams(-1, -2))
        emptyLabel = TextView(activity).apply {
            setTextColor(pal.inkMuted)
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(18))
            root.addView(this, LinearLayout.LayoutParams(-1,-2))
        }

        dlg.setContentView(root)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val dlgW = (activity.resources.displayMetrics.widthPixels * 0.90f).toInt().coerceAtMost(dp(460))
            setLayout(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog = dlg
        dlg.show()

        renderApps()
        if (allApps.isNotEmpty()) maybeQuickLaunch()
        resumeCatalog()
    }

    /** Caller is the existing viewer session on the main thread. */
    fun updateApps(apps: List<OpalCastClient.RemoteAppEntry>) {
        if (dialog?.isShowing != true) return
        hasCatalog = true
        allApps = apps
        statusTextView?.text = activity.packString(R.string.picker_remote_count_fmt, apps.size)
        renderApps()
        maybeQuickLaunch()
    }

    fun dismiss() {
        cleanup()
        dialog?.dismiss()
    }

    // Only a stand-alone subscription belongs to this dialog. Never stop the viewer.
    fun resumeCatalog() {
        if (externalCatalog || dialog?.isShowing != true) return
        catalog.resume()
    }

    fun pauseCatalog() {
        if (externalCatalog) return
        catalog.pause()
        handoverToken = ""
        allApps = emptyList()
        hasCatalog = false
        renderApps()
        statusTextView?.text = activity.packString(R.string.picker_loading_list)
    }

    private fun createCatalogClient(): OpalCastClient {
        val boundNet = if (fullscreenRoute != null) {
            fullscreenRoute.network
        } else if (ReceiverPrefs.isUsbTetherEnabled(activity)) {
            UsbTetherDiscovery.resolveBoundNetworkForHost(host)
        } else {
            null
        }
        lateinit var client: OpalCastClient
        fun postIfCurrent(action: () -> Unit) {
            mainHandler.post {
                if (catalog.owns(client) && dialog?.isShowing == true) action()
            }
        }
        client = OpalCastClient(
            host = host,
            port = port,
            savedAuthToken = "",
            pinContext = activity.applicationContext,
            clientId = ReceiverPrefs.getOrCreateClientId(activity),
            reqWidth = 720,
            reqHeight = 1280,
            reqDpi = 240,
            reqFps = 60,
            sessionRole = OpalCastClient.SESSION_ROLE_APP_CATALOG,
            audioEnabled = false,
            targetNetwork = boundNet,
            expectedDeviceFingerprint = fullscreenRoute?.fingerprint.orEmpty(),
            defaultDisconnectReason = activity.packString(R.string.client_disconnected),
            defaultRejectedMessage = activity.packString(R.string.client_rejected),
            listener = object : OpalCastClient.Listener {
                override fun onWaitingForApproval() {
                    postIfCurrent { statusTextView?.text = activity.packString(R.string.viewer_waiting_approval) }
                }

                override fun onAuthenticated(peerName: String, authToken: String, permanent: Boolean, certFingerprint: String) {
                    postIfCurrent {
                        handoverToken = if (permanent) "" else authToken
                        statusTextView?.text = activity.packString(R.string.picker_connected_loading_fmt, peerName)
                        client.requestAppList()
                    }
                }

                override fun onAppListReceived(apps: List<OpalCastClient.RemoteAppEntry>) {
                    postIfCurrent { updateApps(apps) }
                }

                override fun onVideoSizeChanged(width: Int, height: Int, fps: Int) = Unit

                override fun onError(message: String) {
                    postIfCurrent { statusTextView?.text = activity.packString(R.string.picker_load_failed_fmt, message) }
                }

                override fun onDisconnected(reason: String) {
                    postIfCurrent {
                        pauseCatalog()
                        statusTextView?.text = activity.packString(R.string.picker_load_failed_fmt, reason)
                    }
                }
            },
        )
        return client
    }

    private fun maybeQuickLaunch() {
        val key = pendingQuickLaunch ?: return
        if (dialog?.isShowing != true) return
        pendingQuickLaunch = null
        val entry = allApps.firstOrNull { it.appKey == key }
        if (entry != null) launchApp(entry)
        else statusTextView?.text = activity.packString(R.string.picker_no_match)
    }

    private fun renderApps(keepAnchor: Boolean = false) {
        val adapter = rows ?: return
        val list = appList ?: return
        val anchor = if (keepAnchor) adapter.rowAt(list.firstVisiblePosition)?.id else null
        val top = list.getChildAt(0)?.top ?: 0
        val focus = if (list.hasFocus() && !list.isInTouchMode) list.findFocus()?.tag as? String else null
        val duplicateNames = allApps.groupingBy { it.label.lowercase() }.eachCount()
        val result = allApps.asSequence().filter { entry ->
            query.isEmpty() || entry.label.contains(query, true) || entry.pkg.contains(query, true) ||
                (entry.isSecondaryProfile && (formatProfileBadge(entry.userId,entry.profileType).contains(query,true) ||
                    ReceiverPolicy.profileSearchKeywords(entry.userId,entry.profileType).any { it.contains(query,true) }))
        }.map { entry -> CastCatalogRow(
            entry, ReceiverPrefs.isWorkspaceFavorite(activity,host,port,entry.appKey),
            ReceiverPrefs.getWorkspaceAppLaunchCount(activity,host,port,entry.appKey) * 3 + entry.openCount,
            if(entry.isSecondaryProfile) formatProfileBadge(entry.userId,entry.profileType) else "",
            duplicateNames.getValue(entry.label.lowercase()) > 1 || (query.isNotBlank() && entry.pkg.contains(query,true)),
        ) }.sortedWith(compareByDescending<CastCatalogRow>{it.favorite}.thenByDescending{it.rank}
            .thenBy{it.entry.label.lowercase()}.thenBy{it.entry.userId}).toList()
        val changed = adapter.submit(result)
        val empty = result.isEmpty()
        list.visibility = if(empty) View.GONE else View.VISIBLE
        emptyLabel?.apply {
            visibility = if(empty) View.VISIBLE else View.GONE
            text = activity.packString(when { !hasCatalog -> R.string.picker_waiting_catalog
                allApps.isEmpty() -> R.string.cast_catalog_empty
                else -> R.string.picker_no_match })
        }
        if (changed && !empty) {
            val focusIndex = if (focus == null) -1 else result.indexOfFirst { focus == "launch:" + it.id || focus == "favorite:" + it.id }
            val anchorIndex = if (anchor == null) -1 else result.indexOfFirst { it.id == anchor }
            if (focusIndex >= 0) {
                list.setSelectionFromTop(focusIndex, top)
                list.post { if (!list.isInTouchMode && list.hasFocus()) list.findViewWithTag<View>(focus)?.requestFocus() }
            } else if(anchorIndex >= 0) list.setSelectionFromTop(anchorIndex,top)
            else list.setSelection(0)
        }
    }

    private fun launchApp(entry: OpalCastClient.RemoteAppEntry) {
        val fullscreen = onFullscreenApp
        if (fullscreen != null) {
            if (allApps.any { it === entry } && fullscreen(entry, handoverToken)) dialog?.dismiss()
            return
        }
        if (!AndroidApiCompat.canDrawOverlays(activity)) {
            Toast.makeText(activity, activity.packString(R.string.perm_overlay_required), Toast.LENGTH_LONG).show()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching {
                    activity.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")),
                    )
                }
            }
            return
        }
        val launchLabel = if (entry.isSecondaryProfile) {
            val badge = formatProfileBadge(entry.userId, entry.profileType)
            if (entry.label.contains(badge)) entry.label else "${entry.label} ($badge)"
        } else {
            entry.label
        }
        val started = FloatingCastService.startApp(
            ctx = activity,
            host = host,
            port = port,
            peerLabel = peerLabel,
            appPackage = entry.pkg,
            appActivity = entry.cls,
            appLabel = launchLabel,
            appUserId = entry.userId,
            handoverToken = handoverToken,
        )
        if (started) {
            ReceiverPrefs.recordWorkspaceAppLaunch(activity, host, port, entry.appKey)
            ReceiverPrefs.rememberWorkspaceApp(activity, host, port, entry.appKey, launchLabel, true)
            onLaunched()
            dialog?.dismiss()
        } else {
            Toast.makeText(activity, activity.packString(R.string.picker_launch_failed), Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatProfileBadge(userId: Int, profileType: String): String =
        when (ReceiverPolicy.normalizeProfileType(profileType, userId)) {
            ReceiverPolicy.PROFILE_CLONE -> activity.packString(R.string.profile_badge_clone)
            ReceiverPolicy.PROFILE_WORK -> activity.packString(R.string.profile_badge_work)
            ReceiverPolicy.PROFILE_PRIVATE -> activity.packString(R.string.profile_badge_private)
            else -> activity.packString(R.string.profile_badge_secondary_fmt, userId)
        }

    private fun cleanup() {
        rows?.close()
        rows = null
        appList = null
        emptyLabel = null
        pendingQuickLaunch = null
        catalog.pause()
        handoverToken = ""
    }

    private fun dp(v: Int): Int = OpalCastTheme.dp(activity, v)
}

/** Main-thread owner. A client is single-use; invalidate it before any stop callbacks. */
internal class PickerCatalogSubscription<T : Any>(
    private val create: () -> T,
    private val start: (T) -> Unit,
    private val stop: (T) -> Unit,
) {
    private var current: T? = null

    fun owns(client: T): Boolean = current === client

    fun resume() {
        if (current != null) return
        val client = create()
        current = client
        start(client)
    }

    fun pause() {
        val client = current ?: return
        current = null
        stop(client)
    }
}
