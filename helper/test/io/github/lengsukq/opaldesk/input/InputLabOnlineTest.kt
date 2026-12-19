package io.github.lengsukq.opaldesk.input

import io.github.lengsukq.opaldesk.daemon.plugin.InputLabCatalog
import io.github.lengsukq.opaldesk.daemon.plugin.InputLabPack
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.plugins.PluginReleaseCache
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class InputLabOnlineTest {
    private val signer = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val key = Base64.getEncoder().encodeToString(signer.public.encoded)

    @Test fun fetchesExactBetaAssetAndRejectsOversizedMismatchedOrTamperedDownloads() = runBlocking {
        val pack = pack(7)
        val catalog = catalog(pack)
        val offer = InputLabOnline.lookup(key) { url, _ ->
            assertEquals(InputLabOnline.MANIFEST_URL, url)
            catalog
        }
        val fetches = mutableListOf<String>()
        assertArrayEquals(pack, InputLabOnline.download(offer, key) { url, limit ->
            fetches.add(url)
            when (url) {
                InputLabOnline.MANIFEST_URL -> catalog
                InputLabOnline.assetUrl(7) -> pack.also { assertEquals(it.size, limit) }
                else -> fail("unexpected URL").let { pack }
            }
        })
        assertEquals(listOf(InputLabOnline.MANIFEST_URL, InputLabOnline.assetUrl(7), InputLabOnline.MANIFEST_URL), fetches)
        val invalid = pack.clone().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertFalse(InputLabCatalog.matches(offer, invalid, key))
        for (bytes in listOf(pack.copyOf(pack.size + 1), pack.copyOf(pack.size - 1), invalid)) {
            assertTrue(runCatching {
                InputLabOnline.download(offer, key) { url, _ -> if (url == InputLabOnline.MANIFEST_URL) catalog else bytes }
            }.exceptionOrNull() is InputLabOnline.Invalid)
        }
    }

    @Test fun metadataMustBeValidBetaAndBindMatchingSignedRevision() {
        val pack = pack(7)
        assertEquals(7, InputLabCatalog.verify(catalog(pack), key)?.revision)
        val mysterySigner = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        assertNull(InputLabCatalog.verify(catalog(pack, signing = mysterySigner), key))
        assertNull(InputLabCatalog.verify(catalog(pack, track = 0), key))
        assertNull(InputLabCatalog.verify(catalog(pack, api = 2), key))
        assertNull(InputLabCatalog.verify(catalog(pack).also { it[12] = (it[12].toInt() xor 1).toByte() }, key))
        assertFalse(InputLabCatalog.matches(InputLabCatalog.verify(catalog(pack, revision = 8), key), pack, key))
        val invalidPack = sign("OPIL".toByteArray() + byteArrayOf(1, 1, 2, 15, 1, 7))
        assertFalse(InputLabCatalog.matches(InputLabCatalog.verify(catalog(invalidPack), key), invalidPack, key))
    }

    @Test fun movingCatalogMissingMetadataAndNetworkErrorNeverInstallAndCanRetry() = runBlocking {
        val old = pack(1)
        val next = pack(2)
        val selected = InputLabOnline.lookup(key) { _, _ -> catalog(old) }
        for (moveAt in listOf(1, 2)) {
            var manifestHits = 0
            val failed = runCatching {
                InputLabOnline.download(selected, key) { url, _ ->
                    if (url == InputLabOnline.MANIFEST_URL) catalog(if (++manifestHits >= moveAt) next else old)
                    else old
                }
            }
            assertTrue(failed.exceptionOrNull() is InputLabOnline.Stale)
        }
        assertTrue(runCatching { InputLabOnline.lookup(key) { _, _ -> throw InputLabOnline.NotPublished() } }
            .exceptionOrNull() is InputLabOnline.NotPublished)
        assertTrue(runCatching { InputLabOnline.lookup(key) { _, _ -> throw IOException("flaky") } }.isFailure)
        assertEquals(2, InputLabOnline.lookup(key) { _, _ -> catalog(next) }.revision)
    }

    @Test fun exactAllowlistAndPersistedRevisionFloor() = runBlocking {
        val raw = InputLabOnline.assetUrl(1)
        assertEquals(raw, GitHubDownloadRoutes.inputLabUrl(raw, GitHubDownloadRoutes.Route.DIRECT).toString())
        assertEquals("https://gh-proxy.com/$raw", GitHubDownloadRoutes.inputLabUrl(raw, GitHubDownloadRoutes.Route.PROXY_1).toString())
        for (bad in listOf(raw + "?untrusted=x", raw.replace("plugin-beta", "main"),
            raw.replace("Su163", "not-Su163"), raw.replace(".opinput", ".oplugin"),
            raw.replace("/plugins/", "/plugins/../"))) {
            assertTrue(runCatching { GitHubDownloadRoutes.inputLabUrl(bad, GitHubDownloadRoutes.Route.DIRECT) }.isFailure)
        }
        assertFalse(inputLabAcceptsRevision(6, "digest", 7, "digest"))
        assertFalse(inputLabAcceptsRevision(7, "other", 7, "digest"))
        assertTrue(inputLabAcceptsRevision(7, "digest", 7, "digest"))
        assertTrue(inputLabAcceptsRevision(8, "newer", 7, "digest"))
        assertArrayEquals(byteArrayOf(1, 2), InputLabOnline.boundedRead(ByteArrayInputStream(byteArrayOf(1, 2)), -1, 2))
        assertTrue(runCatching { InputLabOnline.boundedRead(ByteArrayInputStream(byteArrayOf(1, 2, 3)), -1, 2) }.isFailure)
        assertTrue(runCatching { InputLabOnline.boundedRead(ByteArrayInputStream(byteArrayOf(1)), 2, 2) }.isFailure)
    }

    @Test fun stableOrNewBetaOwnerCannotFinishAnEarlierSelection() {
        val cache = PluginReleaseCache()
        val direct = GitHubDownloadRoutes.Route.DIRECT
        val first = cache.select(UpdateChannel.BETA, null, direct)
        assertTrue(InputLabOnline.canUse(first, first))
        val stable = cache.select(UpdateChannel.BETA, UpdateChannel.STABLE.name, direct)
        assertFalse(InputLabOnline.canUse(first, stable))
        assertFalse(InputLabOnline.canUse(stable, stable))
        val again = cache.select(UpdateChannel.BETA, UpdateChannel.BETA.name, direct)
        assertFalse(InputLabOnline.canUse(first, again))
        assertTrue(InputLabOnline.canUse(again, again))
        val mirror = cache.select(UpdateChannel.BETA, null, GitHubDownloadRoutes.Route.PROXY_1)
        assertFalse(InputLabOnline.canUse(again, mirror))
    }

    private fun pack(revision: Int) = sign("OPIL".toByteArray() + byteArrayOf(
        1, 1, InputLabPack.HOST_API.toByte(), 15, 1, revision.toByte()))
    private fun catalog(pack: ByteArray, revision: Int = InputLabPack.version(pack), track: Int = 1,
        api: Int = InputLabPack.HOST_API, signing: KeyPair = signer) = sign(
        "OPIM".toByteArray() + byteArrayOf(1, track.toByte(), api.toByte(), revision.toByte(), pack.size.toByte())
            + MessageDigest.getInstance("SHA-256").digest(pack), signing,
    )
    private fun sign(data: ByteArray, signing: KeyPair = signer): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(signing.private)
            update(data)
            data + sign()
        }
}
