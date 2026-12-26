package io.github.lengsukq.opaldesk.update

import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import java.util.Locale

/**
 * Pure-JVM release-history rules. Browsing is read-only: nothing here reads or writes the
 * automatic-update channel or its reminder state.
 */
object UpdateHistoryLogic {
    const val PAGE_SIZE = 30
    const val MAX_PAGES = 100

    enum class VersionRelation { CURRENT, NEWER, OLDER }

    data class HistoryEntry(
        val channel: UpdateChannel,
        val release: AppUpdateLogic.ReleaseInfo,
    ) {
        val identity: String get() = "${channel.name}:${release.tagName}"
        val tagName: String get() = release.tagName
        val versionName: String get() = release.versionName
    }

    data class HistoryPage(
        val entries: List<HistoryEntry>,
        val rawItemCount: Int,
    ) {
        val hasMore: Boolean get() = rawItemCount >= PAGE_SIZE
    }

    fun listApiUrl(channel: UpdateChannel, page: Int): String {
        require(page in 1..MAX_PAGES) { "Invalid history page" }
        val repository = when (channel) {
            UpdateChannel.STABLE -> "${AppUpdateLogic.REPO_OWNER}/${AppUpdateLogic.REPO_NAME}"
            UpdateChannel.BETA -> "Su163/OpalDesk"
        }
        return "https://api.github.com/repos/$repository/releases?per_page=$PAGE_SIZE&page=$page"
    }

    fun isAllowedListApiUrl(url: String): Boolean {
        if (url.length !in 1..8192) return false
        return UpdateChannel.entries.any { channel ->
            (1..MAX_PAGES).any { page -> url == listApiUrl(channel, page) }
        }
    }

    /** A null result means the payload was not a GitHub release array, not simply "no releases". */
    fun parseHistoryPage(json: String, channel: UpdateChannel): HistoryPage? {
        val root = AppUpdateLogic.JsonLite.parse(json) as? List<*> ?: return null
        val entries = root.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val release = AppUpdateLogic.parseRelease(map, channel) ?: return@mapNotNull null
            if (release.apkAssetName.isBlank() || release.apkDownloadUrl.isBlank()) return@mapNotNull null
            HistoryEntry(channel, release)
        }
        return HistoryPage(sortNewestFirst(entries), root.size)
    }

    fun sortNewestFirst(entries: List<HistoryEntry>): List<HistoryEntry> =
        entries.sortedWith { first, second ->
            val byVersion = AppUpdateLogic.compareVersions(second.versionName, first.versionName)
            if (byVersion != 0) byVersion else second.tagName.compareTo(first.tagName)
        }

    /** Appending an older page replaces duplicates by channel+tag and keeps semantic ordering. */
    fun mergePage(
        existing: List<HistoryEntry>,
        incoming: List<HistoryEntry>,
    ): List<HistoryEntry> {
        val byIdentity = LinkedHashMap<String, HistoryEntry>()
        existing.forEach { byIdentity[it.identity] = it }
        incoming.forEach { byIdentity[it.identity] = it }
        return sortNewestFirst(byIdentity.values.toList())
    }

    fun relationToInstalled(currentVersion: String, entryVersion: String): VersionRelation {
        val comparison = AppUpdateLogic.compareVersions(entryVersion, currentVersion)
        return when {
            comparison == 0 -> VersionRelation.CURRENT
            comparison > 0 -> VersionRelation.NEWER
            else -> VersionRelation.OLDER
        }
    }

    /** Download-integrity preconditions checked again immediately before every transfer. */
    fun isTrustedDownload(entry: HistoryEntry): Boolean {
        val release = entry.release
        if (release.apkAssetName.isBlank()) return false
        if (!AppUpdateLogic.isHostApkAssetName(entry.channel, release.tagName, release.apkAssetName)) return false
        val expectedUrl = "${entry.channel.releasesUrl}/download/${release.tagName}/${release.apkAssetName}"
        return release.apkDownloadUrl == expectedUrl && GitHubDownloadRoutes.isApkSource(release.apkDownloadUrl)
    }

    fun hasTrustedDigest(entry: HistoryEntry): Boolean = !entry.release.apkSha256.isNullOrBlank()

    fun downloadsDisplayName(entry: HistoryEntry): String {
        val channel = entry.channel.name.lowercase(Locale.US)
        return safeName("OpalDesk_${channel}_v${entry.versionName}.apk")
    }

    fun cachePartName(entry: HistoryEntry): String {
        val channel = entry.channel.name.lowercase(Locale.US)
        return safeName("history_${channel}_${entry.tagName}.apk.part")
    }

    private fun safeName(raw: String): String = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
}
