package io.github.lengsukq.opaldesk.update

import java.io.File

/**
 * The automatic-update cache has its own directory. History transfers use a separate cache
 * directory and its finished APKs live in public Downloads, so this cleanup never sees them.
 */
object UpdateCachePolicy {
    const val AUTO_UPDATES_DIR = "updates"
    const val HISTORY_WORK_DIR = "update-history"
    private val cachedVersion = Regex("v(\\d+\\.\\d+(?:\\.\\d+)?)")

    fun autoUpdateDirectory(cacheDir: File): File = File(cacheDir, AUTO_UPDATES_DIR)

    fun historyWorkDirectory(cacheDir: File): File = File(cacheDir, HISTORY_WORK_DIR)

    fun shouldDeleteAutoUpdateFile(file: File, cacheDir: File, currentVersion: String): Boolean {
        if (!isInsideAutoUpdateDirectory(file, cacheDir)) return false
        if (file.name.endsWith(".part")) return true
        if (!file.name.endsWith(".apk")) return false
        val version = cachedVersion.find(file.name)?.groupValues?.getOrNull(1) ?: return false
        return !AppUpdateLogic.isNewerVersion(currentVersion, version)
    }

    private fun isInsideAutoUpdateDirectory(file: File, cacheDir: File): Boolean =
        runCatching {
            file.canonicalFile.parentFile == autoUpdateDirectory(cacheDir).canonicalFile
        }.getOrDefault(false)
}
