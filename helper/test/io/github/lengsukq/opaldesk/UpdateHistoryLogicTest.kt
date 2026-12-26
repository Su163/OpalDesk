package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.update.AppUpdateLogic
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import io.github.lengsukq.opaldesk.update.UpdateCachePolicy
import io.github.lengsukq.opaldesk.update.UpdateHistoryLogic
import io.github.lengsukq.opaldesk.update.UpdateHistoryLogic.VersionRelation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class UpdateHistoryLogicTest {
    private val stableRepo = "lengsukq/OpalDesk"
    private val betaRepo = "Su163/OpalDesk"
    private val sha256 = "ab".repeat(32)

    private fun asset(
        name: String,
        tag: String,
        repo: String = stableRepo,
        digest: String? = sha256,
        size: Long = 5_000_000L,
    ): String {
        val url = "https://github.com/$repo/releases/download/$tag/$name"
        val digestField = if (digest == null) "" else "\"digest\":\"sha256:$digest\","
        return "{\"name\":\"$name\",\"size\":$size,$digestField\"browser_download_url\":\"$url\"}"
    }

    private fun release(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        assets: List<String> = emptyList(),
        body: String = "Release notes",
        publishedAt: String? = "2026-12-01T08:00:00Z",
    ): String {
        val publishedField = if (publishedAt == null) "" else "\"published_at\":\"$publishedAt\","
        return "{\"tag_name\":\"$tag\",\"draft\":$draft,\"prerelease\":$prerelease," +
            "$publishedField\"body\":\"$body\",\"assets\":[${assets.joinToString(",")}]}"
    }

    private fun json(vararg releases: String): String = releases.joinToString(",", "[", "]")

    @Test
    fun stableHistoryOnlyContainsNonPrereleaseHostBuilds() {
        val page = UpdateHistoryLogic.parseHistoryPage(
            json(
                release(
                    "v1.0.45",
                    assets = listOf(
                        asset("OpalCast_v1.0.45.apk", "v1.0.45"),
                        asset("OpalDesk_v1.0.45.apk", "v1.0.45"),
                    ),
                ),
                release("v1.0.44", draft = true, assets = listOf(asset("OpalDesk_v1.0.44.apk", "v1.0.44"))),
                release("v1.0.43", prerelease = true, assets = listOf(asset("OpalDesk_v1.0.43.apk", "v1.0.43"))),
                release("plugins-moonlight", assets = listOf(asset("OpalDesk_v1.0.43.apk", "plugins-moonlight"))),
                release("v1.0.42", assets = emptyList()),
                release(
                    "v1.0.41",
                    assets = listOf(
                        asset("OpalCast_v1.0.41.apk", "v1.0.41"),
                        asset("OpalDesk_v1.0.41-unsigned.apk", "v1.0.41"),
                        asset("OpalDesk_v1.0.41-debug.apk", "v1.0.41"),
                    ),
                ),
            ),
            UpdateChannel.STABLE,
        )!!

        assertEquals(6, page.rawItemCount)
        val entry = page.entries.single()
        assertEquals("v1.0.45", entry.tagName)
        assertEquals("1.0.45", entry.versionName)
        assertEquals(UpdateChannel.STABLE, entry.channel)
        assertEquals("STABLE:v1.0.45", entry.identity)
        assertEquals("OpalDesk_v1.0.45.apk", entry.release.apkAssetName)
        assertEquals("2026-12-01", entry.release.publishedDate)
        assertEquals(5_000_000L, entry.release.apkSizeBytes)
        assertEquals(sha256, entry.release.apkSha256)
        assertEquals("Release notes", entry.release.body)
    }

    @Test
    fun betaHistoryAcceptsCanonicalNameAndRejectsCastUnsignedDebugAndWrongUrls() {
        val good = release(
            "beta-v1.0.46-r7",
            prerelease = true,
            assets = listOf(
                asset("v1.0.46-r7-OpalCast-Receiver.apk", "beta-v1.0.46-r7", betaRepo),
                asset("v1.0.46-r7-OpalDesk.apk", "beta-v1.0.46-r7", betaRepo),
            ),
        )
        val legacyName = release(
            "beta-v1.0.45-r15",
            prerelease = true,
            assets = listOf(asset("OpalDesk_v1.0.45-r15.apk", "beta-v1.0.45-r15", betaRepo)),
        )
        val castOnly = release(
            "beta-v1.0.46-r6",
            prerelease = true,
            assets = listOf(asset("v1.0.46-r6-OpalCast-Receiver.apk", "beta-v1.0.46-r6", betaRepo)),
        )
        val unsigned = release(
            "beta-v1.0.46-r5",
            prerelease = true,
            assets = listOf(asset("v1.0.46-r5-OpalDesk-unsigned.apk", "beta-v1.0.46-r5", betaRepo)),
        )
        val debug = release(
            "beta-v1.0.46-r4",
            prerelease = true,
            assets = listOf(asset("v1.0.46-r4-OpalDesk-debug.apk", "beta-v1.0.46-r4", betaRepo)),
        )
        val wrongRepo = release(
            "beta-v1.0.46-r3",
            prerelease = true,
            assets = listOf(asset("v1.0.46-r3-OpalDesk.apk", "beta-v1.0.46-r3", stableRepo)),
        )
        val wrongTag = release(
            "beta-v1.0.46-r2",
            prerelease = true,
            assets = listOf(asset("v1.0.46-r2-OpalDesk.apk", "beta-v1.0.46-r1", betaRepo)),
        )
        val wrongVersion = release(
            "beta-v1.0.46-r1",
            prerelease = true,
            assets = listOf(asset("OpalDesk_v1.0.46.apk", "beta-v1.0.46-r1", betaRepo)),
        )

        val page = UpdateHistoryLogic.parseHistoryPage(
            json(good, legacyName, castOnly, unsigned, debug, wrongRepo, wrongTag, wrongVersion),
            UpdateChannel.BETA,
        )!!

        assertEquals(
            listOf("beta-v1.0.46-r7", "beta-v1.0.45-r15"),
            page.entries.map { it.tagName },
        )
        assertEquals("v1.0.46-r7-OpalDesk.apk", page.entries.first().release.apkAssetName)
        assertEquals(8, page.rawItemCount)

        assertTrue(AppUpdateLogic.isHostApkAssetName(UpdateChannel.BETA, "beta-v1.0.46-r7", "v1.0.46-r7-OpalDesk.apk"))
        assertTrue(AppUpdateLogic.isHostApkAssetName(UpdateChannel.STABLE, "v1.0.45", "OpalDesk_v1.0.45.apk"))
        assertFalse(AppUpdateLogic.isHostApkAssetName(UpdateChannel.BETA, "beta-v1.0.46-r7", "v1.0.46-r7-OpalCast-Receiver.apk"))
        assertFalse(AppUpdateLogic.isHostApkAssetName(UpdateChannel.BETA, "beta-v1.0.46-r7", "OpalDesk_v1.0.46.apk"))
        assertFalse(AppUpdateLogic.isHostApkAssetName(UpdateChannel.STABLE, "v1.0.45", "OpalDesk_v1.0.45-unsigned.apk"))
    }

    @Test
    fun betaVersionOrderUsesNumericRevision() {
        val page = UpdateHistoryLogic.parseHistoryPage(
            json(
                release(
                    "beta-v1.0.46-r2",
                    prerelease = true,
                    assets = listOf(asset("v1.0.46-r2-OpalDesk.apk", "beta-v1.0.46-r2", betaRepo)),
                ),
                release(
                    "beta-v1.0.46-r10",
                    prerelease = true,
                    assets = listOf(asset("v1.0.46-r10-OpalDesk.apk", "beta-v1.0.46-r10", betaRepo)),
                ),
                release(
                    "beta-v1.0.46-r7",
                    prerelease = true,
                    assets = listOf(asset("v1.0.46-r7-OpalDesk.apk", "beta-v1.0.46-r7", betaRepo)),
                ),
            ),
            UpdateChannel.BETA,
        )!!

        assertEquals(
            listOf("beta-v1.0.46-r10", "beta-v1.0.46-r7", "beta-v1.0.46-r2"),
            page.entries.map { it.tagName },
        )
        assertTrue(AppUpdateLogic.isNewerVersion("1.0.46-r2", "beta-v1.0.46-r10"))
        assertFalse(AppUpdateLogic.isNewerVersion("1.0.46-r10", "beta-v1.0.46-r2"))
    }

    @Test
    fun channelsAreIsolatedAndSameVersionEntriesHaveDifferentIdentities() {
        val stableJson = json(
            release("v1.0.46", assets = listOf(asset("OpalDesk_v1.0.46.apk", "v1.0.46"))),
        )
        val betaJson = json(
            release(
                "beta-v1.0.46-r7",
                prerelease = true,
                assets = listOf(asset("v1.0.46-r7-OpalDesk.apk", "beta-v1.0.46-r7", betaRepo)),
            ),
        )
        val stable = UpdateHistoryLogic.parseHistoryPage(stableJson, UpdateChannel.STABLE)!!.entries.single()
        val beta = UpdateHistoryLogic.parseHistoryPage(betaJson, UpdateChannel.BETA)!!.entries.single()

        assertTrue(UpdateHistoryLogic.parseHistoryPage(stableJson, UpdateChannel.BETA)!!.entries.isEmpty())
        assertTrue(UpdateHistoryLogic.parseHistoryPage(betaJson, UpdateChannel.STABLE)!!.entries.isEmpty())
        assertEquals("STABLE:v1.0.46", stable.identity)
        assertEquals("BETA:beta-v1.0.46-r7", beta.identity)
        assertNotEquals(stable.identity, beta.identity)

        assertEquals(VersionRelation.CURRENT, UpdateHistoryLogic.relationToInstalled("1.0.46", "1.0.46"))
        assertEquals(VersionRelation.CURRENT, UpdateHistoryLogic.relationToInstalled("1.0.46-r7", "1.0.46-r7"))
        assertEquals(VersionRelation.NEWER, UpdateHistoryLogic.relationToInstalled("1.0.46-r7", "1.0.46"))
        assertEquals(VersionRelation.OLDER, UpdateHistoryLogic.relationToInstalled("1.0.46", "1.0.46-r7"))
        assertEquals(VersionRelation.OLDER, UpdateHistoryLogic.relationToInstalled("1.0.46", "1.0.45"))
    }

    @Test
    fun missingDigestStaysVisibleButBlocksTrustedDownload() {
        val missingDigest = UpdateHistoryLogic.parseHistoryPage(
            json(release("v1.0.45", assets = listOf(asset("OpalDesk_v1.0.45.apk", "v1.0.45", digest = null)))),
            UpdateChannel.STABLE,
        )!!.entries.single()
        val malformedDigest = UpdateHistoryLogic.parseHistoryPage(
            json(release("v1.0.44", assets = listOf(asset("OpalDesk_v1.0.44.apk", "v1.0.44", digest = "abcd")))),
            UpdateChannel.STABLE,
        )!!.entries.single()

        assertNull(missingDigest.release.apkSha256)
        assertNull(malformedDigest.release.apkSha256)
        assertFalse(UpdateHistoryLogic.hasTrustedDigest(missingDigest))
        assertTrue(UpdateHistoryLogic.isTrustedDownload(missingDigest))
        assertFalse(
            UpdateHistoryLogic.isTrustedDownload(
                missingDigest.copy(
                    release = missingDigest.release.copy(
                        apkDownloadUrl = "https://evil.example/OpalDesk_v1.0.45.apk",
                    ),
                ),
            ),
        )
        assertFalse(
            UpdateHistoryLogic.isTrustedDownload(
                missingDigest.copy(release = missingDigest.release.copy(apkAssetName = "OpalCast_v1.0.45.apk")),
            ),
        )
        assertFalse(
            UpdateHistoryLogic.isTrustedDownload(
                missingDigest.copy(
                    release = missingDigest.release.copy(
                        apkDownloadUrl = missingDigest.release.apkDownloadUrl + "?download=1",
                    ),
                ),
            ),
        )
    }

    @Test
    fun digestVerificationRequiresAnExactSha256HexString() {
        val bytes = "verified-apk-bytes".toByteArray()
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = actual.joinToString("") { "%02x".format(it) }

        assertTrue(AppUpdateLogic.verifiedDigest(hex, actual))
        assertTrue(AppUpdateLogic.verifiedDigest(hex.uppercase(), actual))
        assertFalse(AppUpdateLogic.verifiedDigest("0".repeat(64), actual))
        assertFalse(AppUpdateLogic.verifiedDigest(hex.dropLast(1), actual))
        assertFalse(AppUpdateLogic.verifiedDigest(null, actual))
        assertFalse(AppUpdateLogic.verifiedDigest(hex, "other".toByteArray()))
    }

    @Test
    fun releaseListAllowlistOnlyAcceptsCanonicalPagedEndpoints() {
        assertEquals(
            "https://api.github.com/repos/lengsukq/OpalDesk/releases?per_page=30&page=2",
            UpdateHistoryLogic.listApiUrl(UpdateChannel.STABLE, 2),
        )
        assertEquals(
            "https://api.github.com/repos/Su163/OpalDesk/releases?per_page=30&page=2",
            UpdateHistoryLogic.listApiUrl(UpdateChannel.BETA, 2),
        )
        UpdateChannel.entries.forEach { channel ->
            listOf(1, 2, 100).forEach { page ->
                val url = UpdateHistoryLogic.listApiUrl(channel, page)
                assertTrue(url, AppUpdateLogic.isAllowedReleaseUrl(url))
                assertTrue(url, AppUpdateLogic.isAllowedReleaseMetadataUrl(url))
            }
        }

        val stableList = "https://api.github.com/repos/lengsukq/OpalDesk/releases"
        assertTrue(AppUpdateLogic.isAllowedReleaseUrl(AppUpdateLogic.LATEST_RELEASE_API_URL))
        assertTrue(AppUpdateLogic.isAllowedReleaseMetadataUrl(AppUpdateLogic.LATEST_RELEASE_API_URL))
        assertFalse(AppUpdateLogic.isAllowedReleaseMetadataUrl(AppUpdateLogic.ALL_RELEASES_WEB_URL))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("$stableList?per_page=30&page=0"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("$stableList?per_page=30&page=101"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("$stableList?per_page=30&page=1&sort=updated"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("$stableList?per_page=100&page=1"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("$stableList?per_page=30"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("$stableList?per_page=30&page=1&page=2"))
        assertFalse(
            AppUpdateLogic.isAllowedReleaseUrl(
                "https://api.github.com/repos/evil/OpalDesk/releases?per_page=30&page=1",
            ),
        )
        assertFalse(
            AppUpdateLogic.isAllowedReleaseUrl(
                "http://api.github.com/repos/lengsukq/OpalDesk/releases?per_page=30&page=1",
            ),
        )
        assertTrue(AppUpdateLogic.isAllowedReleaseMetadataUrl(UpdateChannel.BETA.apiUrl))
    }

    @Test
    fun paginatedPagesUseRawCountAndMergingDeduplicates() {
        val firstReleases = (1..30).map { index ->
            release("v1.0.$index", assets = listOf(asset("OpalDesk_v1.0.$index.apk", "v1.0.$index")))
        }
        val secondReleases = (1..28).map { index ->
            release("v1.1.$index", assets = listOf(asset("OpalDesk_v1.1.$index.apk", "v1.1.$index")))
        } + firstReleases.last()
        val firstPage = UpdateHistoryLogic.parseHistoryPage(json(*firstReleases.toTypedArray()), UpdateChannel.STABLE)!!
        val secondPage = UpdateHistoryLogic.parseHistoryPage(json(*secondReleases.toTypedArray()), UpdateChannel.STABLE)!!

        assertTrue(firstPage.hasMore)
        assertEquals(30, firstPage.entries.size)
        assertEquals(29, secondPage.rawItemCount)
        assertFalse(secondPage.hasMore)
        assertEquals(29, secondPage.entries.size)

        val merged = UpdateHistoryLogic.mergePage(firstPage.entries, secondPage.entries)
        assertEquals(58, merged.size)
        assertEquals(58, merged.map { it.identity }.toSet().size)
        for (index in 0 until merged.size - 1) {
            assertTrue(
                AppUpdateLogic.compareVersions(merged[index].versionName, merged[index + 1].versionName) >= 0,
            )
        }
        assertEquals(30, UpdateHistoryLogic.mergePage(firstPage.entries, firstPage.entries).size)
    }

    @Test
    fun emptyAndMalformedPagesAreDistinct() {
        val empty = UpdateHistoryLogic.parseHistoryPage("[]", UpdateChannel.STABLE)!!
        assertTrue(empty.entries.isEmpty())
        assertFalse(empty.hasMore)
        assertNull(UpdateHistoryLogic.parseHistoryPage("{}", UpdateChannel.STABLE))
        assertNull(UpdateHistoryLogic.parseHistoryPage("not-json", UpdateChannel.STABLE))
    }

    @Test
    fun staleCacheCleanupNeverTouchesHistoryTransferOrDownloadsFiles() {
        val cacheDir = Files.createTempDirectory("opal-history-cache").toFile()
        try {
            val auto = File(cacheDir, "updates").apply { mkdirs() }
            val history = File(cacheDir, "update-history").apply { mkdirs() }
            val downloads = File(cacheDir, "Downloads/OpalDesk").apply { mkdirs() }
            val cases = listOf(
                File(auto, "v1.0.44_OpalDesk_v1.0.44.apk") to true,
                File(auto, "v1.0.45_OpalDesk_v1.0.45.apk") to true,
                File(auto, "v1.0.46_OpalDesk_v1.0.46.apk") to false,
                File(auto, "v1.0.46_OpalDesk_v1.0.46.apk.part") to true,
                File(history, "history_stable_v1.0.44.apk.part") to false,
                File(history, "history_stable_v1.0.45.apk") to false,
                File(history, "v1.0.44_OpalDesk_v1.0.44.apk") to false,
                File(downloads, "OpalDesk_stable_v1.0.44.apk") to false,
            )
            cases.forEach { (file, shouldDelete) ->
                file.writeText("x")
                assertEquals(
                    file.name,
                    shouldDelete,
                    UpdateCachePolicy.shouldDeleteAutoUpdateFile(file, cacheDir, "1.0.45"),
                )
            }
            assertEquals(File(cacheDir, "updates"), UpdateCachePolicy.autoUpdateDirectory(cacheDir))
            assertEquals(File(cacheDir, "update-history"), UpdateCachePolicy.historyWorkDirectory(cacheDir))
            assertNotEquals(
                UpdateCachePolicy.autoUpdateDirectory(cacheDir),
                UpdateCachePolicy.historyWorkDirectory(cacheDir),
            )
            assertEquals(
                "OpalDesk_stable_v1.0.44.apk",
                UpdateHistoryLogic.downloadsDisplayName(
                    UpdateHistoryLogic.parseHistoryPage(
                        json(release("v1.0.44", assets = listOf(asset("OpalDesk_v1.0.44.apk", "v1.0.44")))),
                        UpdateChannel.STABLE,
                    )!!.entries.single(),
                ),
            )
            assertEquals(
                "OpalDesk_beta_v1.0.46-r7.apk",
                UpdateHistoryLogic.downloadsDisplayName(
                    UpdateHistoryLogic.parseHistoryPage(
                        json(
                            release(
                                "beta-v1.0.46-r7",
                                prerelease = true,
                                assets = listOf(
                                    asset("v1.0.46-r7-OpalDesk.apk", "beta-v1.0.46-r7", betaRepo),
                                ),
                            ),
                        ),
                        UpdateChannel.BETA,
                    )!!.entries.single(),
                ),
            )
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
