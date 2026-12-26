package io.github.lengsukq.opaldesk.update

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import io.github.lengsukq.opaldesk.update.TrustedApkTransfer.TransferFailure
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * State and network orchestration for read-only release history. This is deliberately separate
 * from [AppUpdateManager] so browsing, downloading, or cancelling a historical APK cannot modify
 * the automatic update channel, reminder, or [AppUpdateManager.UpdateState].
 */
object AppUpdateHistoryManager {
    private const val TAG = "OpalHistoryUpdate"
    private const val RELEASES_ACCEPT = "application/vnd.github+json"
    private const val MAX_METADATA_CHARS = 4 * 1024 * 1024
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    data class SavedApk(
        val identity: String,
        val channel: UpdateChannel,
        val tagName: String,
        val versionName: String,
        val displayName: String,
        val contentUri: String,
    )

    sealed interface Transfer {
        data object Idle : Transfer
        data class Downloading(
            val identity: String,
            val channel: UpdateChannel,
            val tagName: String,
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : Transfer
        data class Verifying(
            val identity: String,
            val channel: UpdateChannel,
            val tagName: String,
        ) : Transfer
        data class Failed(
            val identity: String,
            val channel: UpdateChannel,
            val tagName: String,
            val message: String,
        ) : Transfer
    }

    data class Feed(
        val entries: List<UpdateHistoryLogic.HistoryEntry> = emptyList(),
        val nextPage: Int = 1,
        val hasMore: Boolean = true,
        val loading: Boolean = false,
        val loadingMore: Boolean = false,
        val loaded: Boolean = false,
        val error: String? = null,
    )

    data class UiState(
        val channel: UpdateChannel = UpdateChannel.STABLE,
        val feeds: Map<UpdateChannel, Feed> = emptyMap(),
        val transfer: Transfer = Transfer.Idle,
        val saved: Map<String, SavedApk> = emptyMap(),
    ) {
        fun feed(channel: UpdateChannel): Feed = feeds[channel] ?: Feed()
    }

    private class FetchFailure(message: String) : Exception(message)

    private val _state = MutableStateFlow(UiState())
    val stateFlow: StateFlow<UiState> = _state.asStateFlow()
    private val loadTokens = ConcurrentHashMap<UpdateChannel, AtomicInteger>()
    private val activeDownload = AtomicReference<UpdateDownloadCancellation?>(null)
    private val initialized = AtomicInteger(0)

    /** Called on dialog entry; only the first call picks the default browsing channel. */
    fun open(ctx: Context, initialChannel: UpdateChannel) {
        if (initialized.compareAndSet(0, 1)) {
            _state.update { it.copy(channel = initialChannel) }
        }
        loadIfNeeded(ctx.applicationContext, _state.value.channel)
    }

    fun selectChannel(ctx: Context, channel: UpdateChannel) {
        if (_state.value.channel == channel) return
        _state.update { it.copy(channel = channel) }
        loadIfNeeded(ctx.applicationContext, channel)
    }

    fun refresh(ctx: Context) {
        val channel = _state.value.channel
        loadPage(ctx.applicationContext, channel, page = 1, reset = true)
    }

    fun retry(ctx: Context) {
        val channel = _state.value.channel
        val feed = _state.value.feed(channel)
        if (feed.loading || feed.loadingMore) return
        val page = if (feed.entries.isEmpty()) 1 else feed.nextPage
        loadPage(ctx.applicationContext, channel, page, reset = feed.entries.isEmpty())
    }

    fun loadOlder(ctx: Context) {
        val channel = _state.value.channel
        val feed = _state.value.feed(channel)
        if (feed.loading || feed.loadingMore || !feed.hasMore) return
        loadPage(ctx.applicationContext, channel, feed.nextPage, reset = false)
    }

    private fun loadIfNeeded(ctx: Context, channel: UpdateChannel) {
        val feed = _state.value.feed(channel)
        if (feed.loaded || feed.loading || feed.loadingMore || feed.error != null) return
        loadPage(ctx, channel, page = 1, reset = true)
    }

    private fun loadPage(ctx: Context, channel: UpdateChannel, page: Int, reset: Boolean) {
        if (page !in 1..UpdateHistoryLogic.MAX_PAGES) return
        val token = loadTokens.getOrPut(channel) { AtomicInteger() }.incrementAndGet()
        _state.update { current ->
            val feed = current.feed(channel)
            val updated = if (reset) {
                Feed(loading = true)
            } else {
                feed.copy(loadingMore = true, error = null)
            }
            current.copy(feeds = current.feeds + (channel to updated))
        }

        Thread({
            var conn: HttpURLConnection? = null
            try {
                conn = TrustedApkTransfer.openValidatedHttpsGet(
                    urlStr = UpdateHistoryLogic.listApiUrl(channel, page),
                    accept = RELEASES_ACCEPT,
                    userAgent = "OpalDesk/${AppUpdateManager.getCurrentVersionName(ctx)}",
                )
                val code = conn.responseCode
                if (code == 403 || code == 429) {
                    throw FetchFailure(ctx.getString(R.string.update_history_error_rate_limited, code))
                }
                if (code !in 200..299) {
                    throw FetchFailure(ctx.getString(R.string.update_history_error_http, code))
                }
                val body = readBoundedText(ctx, conn)
                val parsed = UpdateHistoryLogic.parseHistoryPage(body, channel)
                    ?: throw FetchFailure(ctx.getString(R.string.update_history_error_bad_response))
                applyLoadedPage(channel, page, reset, parsed, token)
            } catch (t: Throwable) {
                if (loadTokens[channel]?.get() == token) {
                    Log.w(TAG, "History page fetch failed: ${t.message}")
                    val message = fetchErrorMessage(ctx, t)
                    _state.update { current ->
                        val feed = current.feed(channel)
                        current.copy(
                            feeds = current.feeds + (channel to feed.copy(
                                loading = false,
                                loadingMore = false,
                                error = message,
                            )),
                        )
                    }
                }
            } finally {
                runCatching { conn?.disconnect() }
            }
        }, "OpalHistoryFetch").start()
    }

    private fun applyLoadedPage(
        channel: UpdateChannel,
        page: Int,
        reset: Boolean,
        parsed: UpdateHistoryLogic.HistoryPage,
        token: Int,
    ) {
        if (loadTokens[channel]?.get() != token) return
        _state.update { current ->
            val feed = current.feed(channel)
            val entries = if (reset) parsed.entries else UpdateHistoryLogic.mergePage(feed.entries, parsed.entries)
            current.copy(
                feeds = current.feeds + (channel to feed.copy(
                    entries = entries,
                    nextPage = page + 1,
                    hasMore = parsed.hasMore && page < UpdateHistoryLogic.MAX_PAGES,
                    loading = false,
                    loadingMore = false,
                    loaded = true,
                    error = null,
                )),
            )
        }
    }

    private fun readBoundedText(ctx: Context, conn: HttpURLConnection): String {
        val builder = StringBuilder()
        conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(8 * 1024)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                if (builder.length + count > MAX_METADATA_CHARS) {
                    throw FetchFailure(ctx.getString(R.string.update_history_error_bad_response))
                }
                builder.append(buffer, 0, count)
            }
        }
        return builder.toString()
    }

    private fun fetchErrorMessage(ctx: Context, t: Throwable): String = when (t) {
        is FetchFailure -> t.message.orEmpty()
        is UnknownHostException -> ctx.getString(R.string.update_history_error_offline)
        is SocketTimeoutException -> ctx.getString(R.string.update_history_error_timeout)
        is SecurityException -> ctx.getString(R.string.update_history_error_insecure)
        else -> ctx.getString(R.string.update_history_error_network, t.message.orEmpty().take(80))
    }

    fun cancelDownload() {
        activeDownload.get()?.cancel()
    }

    fun startDownload(ctx: Context, entry: UpdateHistoryLogic.HistoryEntry) {
        val appCtx = ctx.applicationContext
        val currentTransfer = _state.value.transfer
        if (currentTransfer is Transfer.Downloading || currentTransfer is Transfer.Verifying) return
        if (!UpdateHistoryLogic.isTrustedDownload(entry)) {
            failTransfer(appCtx, entry, R.string.update_history_error_invalid_url)
            return
        }
        if (!UpdateHistoryLogic.hasTrustedDigest(entry)) {
            failTransfer(appCtx, entry, R.string.update_history_error_missing_digest)
            return
        }
        val cancellation = UpdateDownloadCancellation()
        if (!activeDownload.compareAndSet(null, cancellation)) return
        val partFile = File(
            UpdateCachePolicy.historyWorkDirectory(appCtx.cacheDir).apply { mkdirs() },
            UpdateHistoryLogic.cachePartName(entry),
        )
        val identity = entry.identity
        _state.update {
            it.copy(
                transfer = Transfer.Downloading(
                    identity = identity,
                    channel = entry.channel,
                    tagName = entry.tagName,
                    downloadedBytes = 0L,
                    totalBytes = entry.release.apkSizeBytes,
                ),
            )
        }

        Thread({
            try {
                TrustedApkTransfer.downloadVerifiedApk(
                    ctx = appCtx,
                    release = entry.release,
                    partFile = partFile,
                    route = DownloadRoute.fromIndex(AppPrefs.getUpdateDownloadRoute(appCtx)),
                    userAgent = "OpalDesk/${AppUpdateManager.getCurrentVersionName(appCtx)}",
                    cancellation = cancellation,
                    onProgress = { downloaded, total ->
                        _state.update { state ->
                            val transfer = state.transfer
                            if (transfer is Transfer.Downloading && transfer.identity == identity) {
                                state.copy(transfer = transfer.copy(downloadedBytes = downloaded, totalBytes = total))
                            } else {
                                state
                            }
                        }
                    },
                    requireDigest = true,
                )
                _state.update { state ->
                    val transfer = state.transfer
                    if (transfer is Transfer.Downloading && transfer.identity == identity) {
                        state.copy(transfer = Transfer.Verifying(identity, entry.channel, entry.tagName))
                    } else {
                        state
                    }
                }
                val displayName = UpdateHistoryLogic.downloadsDisplayName(entry)
                val savedUri = saveToDownloads(appCtx, partFile, displayName)
                val saved = SavedApk(
                    identity = identity,
                    channel = entry.channel,
                    tagName = entry.tagName,
                    versionName = entry.versionName,
                    displayName = displayName,
                    contentUri = savedUri.toString(),
                )
                _state.update { state ->
                    val transfer = state.transfer
                    state.copy(
                        transfer = if (transfer is Transfer.Verifying && transfer.identity == identity) {
                            Transfer.Idle
                        } else {
                            transfer
                        },
                        saved = state.saved + (identity to saved),
                    )
                }
            } catch (_: InterruptedException) {
                clearOwnedTransfer(identity)
            } catch (t: Throwable) {
                Log.w(TAG, "History APK download failed: ${t.message}")
                if (cancellation.isCancelled) {
                    clearOwnedTransfer(identity)
                } else {
                    _state.update { state ->
                        if (state.transfer.identityOrNull() == identity) {
                            state.copy(
                                transfer = Transfer.Failed(
                                    identity = identity,
                                    channel = entry.channel,
                                    tagName = entry.tagName,
                                    message = downloadErrorMessage(appCtx, t),
                                ),
                            )
                        } else {
                            state
                        }
                    }
                }
            } finally {
                partFile.delete()
                activeDownload.compareAndSet(cancellation, null)
            }
        }, "OpalHistoryDownload").start()
    }

    private fun failTransfer(ctx: Context, entry: UpdateHistoryLogic.HistoryEntry, messageRes: Int) {
        _state.update {
            it.copy(
                transfer = Transfer.Failed(
                    identity = entry.identity,
                    channel = entry.channel,
                    tagName = entry.tagName,
                    message = ctx.getString(messageRes),
                ),
            )
        }
    }

    private fun clearOwnedTransfer(identity: String) {
        _state.update { state ->
            if (state.transfer.identityOrNull() == identity) {
                state.copy(transfer = Transfer.Idle)
            } else {
                state
            }
        }
    }

    private fun Transfer.identityOrNull(): String? = when (this) {
        is Transfer.Downloading -> identity
        is Transfer.Verifying -> identity
        is Transfer.Failed -> identity
        Transfer.Idle -> null
    }

    private fun downloadErrorMessage(ctx: Context, t: Throwable): String {
        if (t is TransferFailure) {
            return when (t.kind) {
                TransferFailure.Kind.MISSING_DIGEST -> ctx.getString(R.string.update_history_error_missing_digest)
                TransferFailure.Kind.DIGEST_MISMATCH -> ctx.getString(R.string.update_history_error_digest_mismatch)
                TransferFailure.Kind.DOWNLOAD_TOO_LARGE -> ctx.getString(R.string.update_history_error_too_large)
                TransferFailure.Kind.FILE_INCOMPLETE -> ctx.getString(R.string.update_history_error_incomplete)
                TransferFailure.Kind.SIZE_MISMATCH -> ctx.getString(R.string.update_history_error_size)
                TransferFailure.Kind.PACKAGE_MISMATCH -> ctx.getString(R.string.update_history_error_package)
                TransferFailure.Kind.PACKAGE_UNPARSEABLE -> ctx.getString(R.string.update_history_error_unparseable)
                TransferFailure.Kind.HTTP_ERROR -> ctx.getString(R.string.update_history_error_download_http, t.httpCode)
                TransferFailure.Kind.INVALID_URL -> ctx.getString(R.string.update_history_error_invalid_url)
                TransferFailure.Kind.EMPTY_REDIRECT,
                TransferFailure.Kind.INSECURE_REDIRECT,
                TransferFailure.Kind.TOO_MANY_REDIRECTS,
                -> ctx.getString(R.string.update_history_error_insecure)
            }
        }
        return when (t) {
            is UnknownHostException -> ctx.getString(R.string.update_history_error_offline)
            is SocketTimeoutException -> ctx.getString(R.string.update_history_error_timeout)
            is SecurityException -> ctx.getString(R.string.update_history_error_insecure)
            else -> ctx.getString(R.string.update_history_error_download_other, t.message.orEmpty().take(80))
        }
    }

    private fun saveToDownloads(ctx: Context, source: File, displayName: String): Uri {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, APK_MIME_TYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/OpalDesk")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("MediaStore insert failed")
        try {
            val copied = resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }.also { output.flush() }
            } ?: throw IllegalStateException("MediaStore openOutputStream failed")
            if (copied != source.length()) throw IllegalStateException("Short MediaStore copy")
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            if (resolver.update(uri, done, null, null) <= 0) {
                throw IllegalStateException("MediaStore publish failed")
            }
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    /** Only this user-requested call launches the installer; never auto-install or uninstall. */
    fun openSystemInstaller(ctx: Context, saved: SavedApk): Boolean {
        val appCtx = ctx.applicationContext
        if (!appCtx.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(appCtx, R.string.update_history_install_permission, Toast.LENGTH_LONG).show()
            try {
                appCtx.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${appCtx.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: Throwable) {
            }
            return false
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(saved.contentUri), APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appCtx.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to launch PackageInstaller", t)
            Toast.makeText(
                appCtx,
                appCtx.getString(R.string.update_history_install_failed, t.message.orEmpty()),
                Toast.LENGTH_LONG,
            ).show()
            false
        }
    }
}
