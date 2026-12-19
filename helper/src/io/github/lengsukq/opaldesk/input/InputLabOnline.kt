package io.github.lengsukq.opaldesk.input

import android.content.Context
import io.github.lengsukq.opaldesk.BuildConfig
import io.github.lengsukq.opaldesk.daemon.plugin.InputLabCatalog
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.plugins.PluginBrowseSession
import io.github.lengsukq.opaldesk.plugins.PluginChannels
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** OPIL data-pack feed. Independent from official executable packages and never falls back to Stable. */
internal object InputLabOnline {
    private const val ROOT = "https://raw.githubusercontent.com/Su163/OpalDesk/plugin-beta/plugins/input-lab-beta"
    internal const val MANIFEST_URL = "$ROOT/catalog.opim"

    class NotPublished : IOException("No beta Input Lab catalog")
    class Invalid : IOException("Unverifiable or incompatible Input Lab data")
    class Stale : IOException("Input Lab channel or selected release changed")

    internal fun assetUrl(revision: Int): String {
        require(revision in 1..255)
        return "$ROOT/opaldesk-input-lab-v$revision.opinput"
    }

    internal suspend fun lookup(key: String, fetch: suspend (String, Int) -> ByteArray): InputLabCatalog.Offer =
        InputLabCatalog.verify(fetch(MANIFEST_URL, InputLabCatalog.MAX_MANIFEST_BYTES), key) ?: throw Invalid()

    internal suspend fun download(expected: InputLabCatalog.Offer, key: String,
        fetch: suspend (String, Int) -> ByteArray): ByteArray {
        val current = lookup(key, fetch)
        if (!same(current, expected)) throw Stale()
        val bytes = fetch(assetUrl(expected.revision), expected.size)
        if (!InputLabCatalog.matches(expected, bytes, key)) throw Invalid()
        if (!same(lookup(key, fetch), expected)) throw Stale()
        return bytes
    }

    private fun same(a: InputLabCatalog.Offer, b: InputLabCatalog.Offer) =
        a.revision == b.revision && a.size == b.size && a.sha256 == b.sha256

    internal fun canUse(session: PluginBrowseSession, current: PluginBrowseSession) =
        session.allowBeta && session.feed.track == UpdateChannel.BETA && session === current

    fun isCurrent(context: Context, session: PluginBrowseSession) =
        canUse(session, PluginChannels.current(context))

    suspend fun offer(context: Context, session: PluginBrowseSession): InputLabCatalog.Offer =
        remote(context, session) { lookup(BuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY, it) }

    suspend fun download(context: Context, session: PluginBrowseSession, expected: InputLabCatalog.Offer): ByteArray =
        remote(context, session) { download(expected, BuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY, it) }

    private suspend fun <T> remote(context: Context, session: PluginBrowseSession,
        action: suspend (suspend (String, Int) -> ByteArray) -> T): T = withContext(Dispatchers.IO) {
        if (!isCurrent(context, session)) throw Stale()
        action { source, limit ->
            if (!isCurrent(context, session)) throw Stale()
            boundedFetch(source, session.feed.route, limit).also {
                currentCoroutineContext().ensureActive()
                if (!isCurrent(context, session)) throw Stale()
            }
        }
    }

    private suspend fun boundedFetch(url: String, route: GitHubDownloadRoutes.Route, limit: Int): ByteArray {
        val uri = GitHubDownloadRoutes.inputLabUrl(url, route)
        val connection = GitHubDownloadRoutes.openPublic(uri.toString())
        // For this raw catalog, neither direct nor proxy endpoints may redirect.
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Cache-Control", "no-cache")
            when (connection.responseCode) {
                404 -> throw NotPublished()
                200 -> Unit
                else -> throw IOException("Input Lab download HTTP ${connection.responseCode}")
            }
            val length = connection.contentLengthLong
            if (length == 0L || length > limit) throw Invalid()
            return connection.inputStream.use { boundedRead(it, length, limit) }
        } finally {
            connection.disconnect()
        }
    }

    internal suspend fun boundedRead(input: InputStream, length: Long, limit: Int): ByteArray {
        if (length == 0L || length > limit) throw Invalid()
        val bytes = ByteArray(limit + 1)
        var count = 0
        while (count < bytes.size) {
            currentCoroutineContext().ensureActive()
            val n = input.read(bytes, count, bytes.size - count)
            if (n < 0) break
            if (n == 0) throw Invalid()
            count += n
        }
        if (count == 0 || count > limit || (length > 0 && length != count.toLong())) throw Invalid()
        return bytes.copyOf(count)
    }
}
