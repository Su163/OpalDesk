package io.github.lengsukq.opaldesk.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest

/**
 * Shared trust boundary for automatic and historical APK transfers: HTTPS-only host/release
 * allowlists, redirect checks, bounded streaming, GitHub SHA-256 verification, and package-name
 * validation. Callers own their state machines; this object owns integrity rules.
 */
internal object TrustedApkTransfer {
    const val CONNECT_TIMEOUT_MS = 10_000
    const val READ_TIMEOUT_MS = 18_000
    const val MAX_REDIRECTS = 5
    const val MIN_VALID_APK_BYTES = 512L * 1024L
    const val MAX_APK_BYTES = 256L * 1024 * 1024
    private const val BUFFER_BYTES = 16 * 1024
    private const val PROGRESS_INTERVAL_MS = 120L

    class TransferFailure(
        val kind: Kind,
        val httpCode: Int = 0,
        val detail: String = "",
    ) : Exception(kind.name) {
        enum class Kind {
            INVALID_URL,
            MISSING_DIGEST,
            DIGEST_MISMATCH,
            DOWNLOAD_TOO_LARGE,
            FILE_INCOMPLETE,
            SIZE_MISMATCH,
            PACKAGE_MISMATCH,
            PACKAGE_UNPARSEABLE,
            HTTP_ERROR,
            EMPTY_REDIRECT,
            INSECURE_REDIRECT,
            TOO_MANY_REDIRECTS,
        }
    }

    fun openValidatedHttpsGet(
        urlStr: String,
        accept: String,
        userAgent: String,
        originalApk: String? = null,
        route: DownloadRoute = DownloadRoute.DIRECT,
        cancellation: UpdateDownloadCancellation? = null,
    ): HttpURLConnection {
        var current = urlStr
        for (hop in 0..MAX_REDIRECTS) {
            cancellation?.checkActive()
            val conn = if (originalApk != null) {
                if (!GitHubDownloadRoutes.isReleaseHop(current, originalApk, route)) {
                    throw SecurityException("Unexpected APK redirect")
                }
                GitHubDownloadRoutes.openPublic(current)
            } else {
                // Release metadata, including the trusted digest, never traverses a mirror.
                if (current != urlStr || !AppUpdateLogic.isAllowedReleaseMetadataUrl(current)) {
                    throw SecurityException("Unexpected release API redirect")
                }
                URL(current).openConnection() as HttpURLConnection
            }
            conn.apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", userAgent)
            }
            val code = try {
                cancellation?.attach(conn)
                conn.responseCode.also { cancellation?.checkActive() }
            } catch (t: Throwable) {
                runCatching { conn.disconnect() }
                throw t
            }
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                if (location.isBlank()) throw TransferFailure(TransferFailure.Kind.EMPTY_REDIRECT)
                current = URL(URL(current), location).toString()
                continue
            }
            return conn
        }
        throw TransferFailure(TransferFailure.Kind.TOO_MANY_REDIRECTS)
    }

    /**
     * Streams the APK into [partFile], enforces the published size and digest, verifies the APK
     * package, and leaves the verified file in [partFile]. Any failure deletes the partial file.
     */
    fun downloadVerifiedApk(
        ctx: Context,
        release: AppUpdateLogic.ReleaseInfo,
        partFile: File,
        route: DownloadRoute,
        userAgent: String,
        cancellation: UpdateDownloadCancellation,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        requireDigest: Boolean,
    ) {
        if (!GitHubDownloadRoutes.isApkSource(release.apkDownloadUrl)) {
            throw TransferFailure(TransferFailure.Kind.INVALID_URL)
        }
        if (requireDigest && release.apkSha256.isNullOrBlank()) {
            throw TransferFailure(TransferFailure.Kind.MISSING_DIGEST)
        }
        val effectiveUrl = try {
            AppUpdateLogic.buildDownloadUrl(release.apkDownloadUrl, route)
        } catch (_: IllegalArgumentException) {
            throw TransferFailure(TransferFailure.Kind.INVALID_URL)
        }
        partFile.parentFile?.mkdirs()
        if (partFile.exists()) partFile.delete()

        var conn: HttpURLConnection? = null
        try {
            conn = openValidatedHttpsGet(
                urlStr = effectiveUrl,
                accept = "application/octet-stream",
                userAgent = userAgent,
                originalApk = release.apkDownloadUrl,
                route = route,
                cancellation = cancellation,
            )
            val code = conn.responseCode
            if (code != 200) throw TransferFailure(TransferFailure.Kind.HTTP_ERROR, httpCode = code)
            val limit = release.apkSizeBytes.takeIf { it > 0 } ?: MAX_APK_BYTES
            if (conn.contentLengthLong > limit) {
                throw TransferFailure(TransferFailure.Kind.DOWNLOAD_TOO_LARGE)
            }
            val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastEmitMs = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        cancellation.checkActive()
                        val count = input.read(buffer)
                        cancellation.checkActive()
                        if (count < 0) break
                        if (count == 0) continue
                        if (count > limit - downloaded) {
                            throw TransferFailure(TransferFailure.Kind.DOWNLOAD_TOO_LARGE)
                        }
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        downloaded += count
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= PROGRESS_INTERVAL_MS ||
                            (contentLength > 0L && downloaded >= contentLength)
                        ) {
                            lastEmitMs = now
                            onProgress(downloaded, contentLength)
                        }
                    }
                    output.flush()
                }
            }

            cancellation.checkActive()
            val expectedDigest = release.apkSha256
            if (!expectedDigest.isNullOrBlank()) {
                if (!AppUpdateLogic.verifiedDigest(expectedDigest, digest.digest())) {
                    throw TransferFailure(TransferFailure.Kind.DIGEST_MISMATCH)
                }
            } else if (requireDigest) {
                throw TransferFailure(TransferFailure.Kind.MISSING_DIGEST)
            }
            verifyApkFile(ctx, partFile, release)?.let { throw it }
            cancellation.checkActive()
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            throw t
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun verifyApkFile(
        ctx: Context,
        file: File,
        release: AppUpdateLogic.ReleaseInfo,
    ): TransferFailure? {
        if (!file.isFile || file.length() < MIN_VALID_APK_BYTES) {
            return TransferFailure(TransferFailure.Kind.FILE_INCOMPLETE)
        }
        if (release.apkSizeBytes > 0L && file.length() != release.apkSizeBytes) {
            return TransferFailure(TransferFailure.Kind.SIZE_MISMATCH)
        }
        val expectedDigest = release.apkSha256
        if (!expectedDigest.isNullOrBlank()) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            if (!AppUpdateLogic.verifiedDigest(expectedDigest, digest.digest())) {
                return TransferFailure(TransferFailure.Kind.DIGEST_MISMATCH)
            }
        }
        val info = try {
            val pm = ctx.packageManager
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, 0)
            }
        } catch (_: Throwable) {
            null
        } ?: return TransferFailure(TransferFailure.Kind.PACKAGE_UNPARSEABLE)
        if (info.packageName != ctx.packageName) {
            return TransferFailure(
                TransferFailure.Kind.PACKAGE_MISMATCH,
                detail = info.packageName.orEmpty(),
            )
        }
        return null
    }

    fun friendlyNetworkError(t: Throwable): String {
        val raw = t.message.orEmpty()
        return when {
            t is UnknownHostException -> "无法解析服务器域名，可切换下方代理线路后重试"
            t is SocketTimeoutException -> "连接超时，可切换下载线路或用浏览器下载"
            t is SecurityException -> "下载链接安全校验未通过"
            raw.isNotBlank() -> raw.take(80)
            else -> "网络连接异常"
        }
    }
}
