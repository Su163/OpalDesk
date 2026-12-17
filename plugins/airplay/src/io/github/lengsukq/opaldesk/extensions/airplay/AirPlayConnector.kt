package io.github.lengsukq.opaldesk.extensions.airplay

import android.content.Context
import android.hardware.usb.UsbAccessory
import android.os.Build
import android.os.ParcelFileDescriptor
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.Host
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionPairStore
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Arrays
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Helper-side ProjectionConnector entry for OpalDesk AirPlay wireless display (Host API 3).
 * Owns LAN mDNS discovery, multi-port /info probing, HAP Ed25519 / transient pairing,
 * RTSP SETUP/RECORD/feedback, NTP timing, H.264 mirroring stream, and optional PCM audio.
 */
class AirPlayConnector : ProjectionConnector {
    private val closed = AtomicBoolean(false)
    private val selectedOnce = AtomicBoolean(false)
    private val receivers = ConcurrentHashMap<String, AirPlayReceiver>()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "airplay-connector").apply { isDaemon = true }
    }
    private val feedbackExec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "airplay-feedback").apply { isDaemon = true }
    }

    private lateinit var context: Context
    private lateinit var host: Host
    private lateinit var settings: Map<String, String>
    private lateinit var pairStore: ProjectionPairStore

    @Volatile private var discovery: AirPlayDiscovery? = null
    @Volatile private var pinFuture: CompletableFuture<CharArray>? = null
    @Volatile private var rtspClient: AirPlayRtspClient? = null
    @Volatile private var timingServer: AirPlayTimingServer? = null
    @Volatile private var mirrorSender: AirPlayMirrorSender? = null
    @Volatile private var audioSender: AirPlayAudioSender? = null
    @Volatile private var desktop: AirPlayRemoteDesktop? = null
    @Volatile private var sessionKeys: AirPlayPairVerify.SessionKeys? = null
    @Volatile private var activeStreamUri: String? = null

    override fun apiVersion(): Int = 3

    override fun initialize(context: Context, host: Host, settings: Map<String, String>) {
        this.context = context.applicationContext
        this.host = host
        this.settings = settings.toMap()
        this.pairStore = ProjectionPairStore(this.context, "airplay")
    }

    override fun scan() {
        if (closed.get()) return
        host.state(State.SCANNING, "")
        parseManualReceiver(settings["manual_host"])?.let { manual ->
            receivers[manual.id] = manual
            host.device(manual.id, manual.label)
        }
        val engine = AirPlayDiscovery(context) { receiver ->
            if (!closed.get() && !selectedOnce.get()) {
                receivers[receiver.id] = receiver
                host.device(receiver.id, receiver.label)
            }
        }
        discovery = engine
        if (!engine.start() && receivers.isEmpty()) {
            fail("airplay_discovery_failed")
        }
    }

    override fun select(id: String) {
        if (closed.get() || !selectedOnce.compareAndSet(false, true)) return
        val receiver = receivers[id] ?: run {
            fail("airplay_unreachable")
            return
        }
        runCatching { discovery?.close() }
        discovery = null
        executor.execute { connectAndStream(receiver) }
    }

    override fun pair(pin: String) {
        val cleaned = pin.filter { it in '0'..'9' }
        pinFuture?.complete(cleaned.toCharArray())
    }

    override fun remembered(id: String): Boolean =
        if (::pairStore.isInitialized) pairStore.has(id) else false

    override fun forget(id: String) {
        if (::pairStore.isInitialized) pairStore.forget(id)
    }

    override fun accepts(accessory: UsbAccessory): Boolean = false

    override fun connectUsb(accessory: UsbAccessory, device: ParcelFileDescriptor) {
        runCatching { device.close() }
        fail("airplay_unreachable")
    }

    private fun connectAndStream(receiver: AirPlayReceiver) {
        try {
            host.state(State.JOINING, receiver.name)
            val probe = AirPlayInfoProbe.probe(receiver)
            val controlPort = probe?.controlPort ?: receiver.port.takeIf { it in 1..65535 } ?: 7000
            val videoProfile = AirPlayVideoProfile.resolve(probe?.display, settings)
            val peerAddr = InetAddress.getByName(receiver.host)

            val socket = Socket()
            socket.connect(InetSocketAddress(peerAddr, controlPort), 5_000)
            val sessionId = UUID.randomUUID().toString().uppercase(Locale.US)
            val clientInstance = randomHex(8)
            val rtsp = AirPlayRtspClient(socket, sessionId, clientInstance, 8_000)
            rtspClient = rtsp

            val keys = authenticate(rtsp, receiver, probe)
            sessionKeys = keys
            if (keys != null) {
                rtsp.enableEncryption(keys.controlWriteKey(), keys.controlReadKey())
            }
            if (closed.get()) return

            host.state(State.NEGOTIATING, receiver.name)
            val timing = AirPlayTimingServer(allowedPeer = peerAddr)
            if (!timing.start()) {
                fail("airplay_setup_failed")
                return
            }
            timingServer = timing

            val streamUri = "rtsp://${socket.localAddress.hostAddress ?: "0.0.0.0"}/$sessionId"
            activeStreamUri = streamUri
            val streamConnectionId = (SecureRandom().nextLong() and 0x7FFF_FFFF_FFFF_FFFFL).coerceAtLeast(1L)

            val setupPhase1 = rtsp.setupPlist(
                streamUri,
                mapOf(
                    "deviceID" to localDeviceMac(),
                    "macAddress" to localDeviceMac(),
                    "model" to (Build.MODEL ?: "OpalDesk"),
                    "name" to "OpalDesk",
                    "osVersion" to Build.VERSION.RELEASE,
                    "sessionUUID" to sessionId,
                    "sourceVersion" to "550.10",
                    "timingPort" to timing.port,
                    "timingProtocol" to "NTP",
                ),
            )
            if (setupPhase1.statusCode !in 200..299) {
                fail("airplay_setup_failed")
                return
            }

            val streamList = ArrayList<Map<String, Any?>>()
            streamList.add(
                mapOf(
                    "type" to 110,
                    "streamConnectionID" to streamConnectionId,
                    "latencyMs" to 60,
                    "widthPixels" to videoProfile.width,
                    "heightPixels" to videoProfile.height,
                    "fps" to videoProfile.fps,
                ),
            )
            val wantAudio = settings["audio"] != "false"
            if (wantAudio) {
                streamList.add(
                    mapOf(
                        "type" to 100,
                        "audioFormat" to 0x40000, // 48 kHz 16-bit stereo PCM
                        "ct" to 1, // PCM
                        "spf" to 352,
                        "sr" to 48000,
                        "minLatency" to 11025,
                        "maxLatency" to 44100,
                    ),
                )
            }

            val setupPhase2 = rtsp.setupPlist(streamUri, mapOf("streams" to streamList))
            if (setupPhase2.statusCode !in 200..299) {
                fail("airplay_setup_failed")
                return
            }
            val parsedStreams = parseSetupStreams(setupPhase2.body)
            val videoPort = parsedStreams.videoPort
            if (videoPort !in 1..65535) {
                fail("airplay_setup_failed")
                return
            }

            val recordResp = rtsp.record(streamUri)
            if (recordResp.statusCode !in 200..299) {
                fail("airplay_stream_failed")
                return
            }

            val videoSocket = Socket()
            videoSocket.connect(InetSocketAddress(peerAddr, videoPort), 5_000)
            val cipherMode = if (keys != null) {
                AirPlayMirrorSender.CipherMode.ChaCha20(keys.streamKey(streamConnectionId))
            } else {
                AirPlayMirrorSender.CipherMode.Plain
            }
            val sender = AirPlayMirrorSender(
                socket = videoSocket,
                width = videoProfile.width,
                height = videoProfile.height,
                cipherMode = cipherMode,
                onFailure = { fail("airplay_stream_failed") },
            )
            mirrorSender = sender

            if (wantAudio && parsedStreams.audioPort in 1..65535) {
                val audioKey = keys?.streamKey(streamConnectionId + 1L)
                audioSender = AirPlayAudioSender(peerAddr, parsedStreams.audioPort, audioKey)
            }

            val remoteDesktop = AirPlayRemoteDesktop(host)
            desktop = remoteDesktop
            val ok = remoteDesktop.prepare(
                videoProfile,
                object : AirPlayMediaSink {
                    override fun onVideo(data: ByteArray, length: Int, keyFrame: Boolean, ptsUs: Long): Boolean =
                        sender.sendAnnexBFrame(data, length, keyFrame, ptsUs)

                    override fun onPcm(samples: ByteArray, length: Int): Boolean =
                        audioSender?.sendPcm(samples, length) ?: true

                    override fun onEnded() = fail("airplay_stream_failed")
                },
            )
            if (!ok || !remoteDesktop.activate()) {
                fail("airplay_stream_failed")
                return
            }
            if (audioSender != null) remoteDesktop.startAudio()

            feedbackExec.scheduleWithFixedDelay({
                if (!closed.get()) {
                    try {
                        rtsp.feedback()
                    } catch (_: IOException) {
                        fail("airplay_stream_failed")
                    }
                }
            }, 2, 2, TimeUnit.SECONDS)

            host.state(State.STREAMING, "${videoProfile.width}×${videoProfile.height}@${videoProfile.fps}")
        } catch (e: TimeoutException) {
            fail("airplay_pin_timeout")
        } catch (e: GeneralSecurityException) {
            fail("airplay_pair_failed")
        } catch (e: IOException) {
            fail("airplay_unreachable")
        } catch (_: Exception) {
            fail("airplay_stream_failed")
        }
    }

    private fun authenticate(
        rtsp: AirPlayRtspClient,
        receiver: AirPlayReceiver,
        probe: ReceiverProbeResult?,
    ): AirPlayPairVerify.SessionKeys? {
        val mode = settings["pairing_mode"] ?: "auto"
        val transport = AirPlayPairSetup.Transport { req ->
            val resp = rtsp.postTlv("/pair-setup", req)
            if (resp.statusCode !in 200..299) throw IOException("pair-setup HTTP ${resp.statusCode}")
            resp.body
        }
        val verifyTransport = AirPlayPairSetup.Transport { req ->
            val resp = rtsp.postTlv("/pair-verify", req)
            if (resp.statusCode !in 200..299) throw IOException("pair-verify HTTP ${resp.statusCode}")
            resp.body
        }

        // 1. Try saved Ed25519 credentials first
        if (mode != "transient") {
            val saved = loadSavedPairing(receiver.id)
            if (saved != null) {
                host.state(State.AUTHENTICATING, receiver.name)
                try {
                    return AirPlayPairVerify.verify(saved.first, saved.second, verifyTransport)
                } catch (_: Exception) {
                    pairStore.forget(receiver.id)
                }
            }
        }

        val features = probe?.features?.takeIf { it != 0L } ?: receiver.features
        val supportsTransient = (features and (1L shl 48)) != 0L || (features and (1L shl 51)) != 0L

        // 2. Try transient pairing if allowed and not forced to PIN
        if (mode != "pin" && (supportsTransient || mode == "transient" || receiver.isLegacyHappyCastEndpoint)) {
            host.state(State.AUTHENTICATING, receiver.name)
            try {
                val shared = AirPlayPairSetup.pairTransient(transport)
                return AirPlayPairVerify.SessionKeys.fromSharedSecret(shared)
            } catch (_: Exception) {
                if (mode == "transient" || receiver.isLegacyHappyCastEndpoint) {
                    // Legacy HappyCast / unencrypted receiver fallback
                    return null
                }
            }
        }

        // 3. Full HAP PIN pairing (M1-M6) -> persist Ed25519 peer -> /pair-verify
        runCatching { rtsp.request("POST", "/pair-pin-start") }
        val localId = UUID.randomUUID().toString().toByteArray(StandardCharsets.UTF_8)
        val localSeed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val localIdentity = AirPlayPairVerify.Identity(localId, localSeed)
        val peer = AirPlayPairSetup.pairWithPin(
            localId = localId,
            localSeed = localSeed,
            pinProvider = {
                val future = CompletableFuture<CharArray>()
                pinFuture = future
                host.state(State.PAIRING, receiver.name)
                try {
                    future.get(90, TimeUnit.SECONDS)
                } finally {
                    pinFuture = null
                }
            },
            transport = transport,
        )
        savePairing(receiver.id, localIdentity, peer)
        host.state(State.AUTHENTICATING, receiver.name)
        return AirPlayPairVerify.verify(localIdentity, peer, verifyTransport)
    }

    private fun savePairing(
        receiverId: String,
        local: AirPlayPairVerify.Identity,
        peer: AirPlayPairVerify.TrustedPeer,
    ) {
        val blob = AirPlayCrypto.encodeTlv(
            mapOf(
                1 to local.id,
                2 to local.seed,
                3 to peer.id,
                4 to peer.publicKey,
            ),
        )
        runCatching { pairStore.save(receiverId, blob) }
    }

    private fun loadSavedPairing(receiverId: String): Pair<AirPlayPairVerify.Identity, AirPlayPairVerify.TrustedPeer>? {
        return try {
            val raw = pairStore.read(receiverId) ?: return null
            val fields = AirPlayCrypto.decodeTlv(raw)
            val localId = fields[1] ?: return null
            val localSeed = fields[2] ?: return null
            val peerId = fields[3] ?: return null
            val peerPub = fields[4] ?: return null
            AirPlayPairVerify.Identity(localId, localSeed) to AirPlayPairVerify.TrustedPeer(peerId, peerPub)
        } catch (_: Exception) {
            null
        }
    }

    private fun fail(code: String) {
        if (!closed.compareAndSet(false, true)) return
        cleanup()
        host.state(State.FAILED, code)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        cleanup()
        host.state(State.CLOSED, "")
    }

    private fun cleanup() {
        pinFuture?.cancel(true)
        pinFuture = null
        runCatching { discovery?.close() }
        discovery = null
        feedbackExec.shutdownNow()
        runCatching { desktop?.close() }
        desktop = null
        runCatching { mirrorSender?.close() }
        mirrorSender = null
        runCatching { audioSender?.close() }
        audioSender = null
        runCatching { timingServer?.close() }
        timingServer = null
        val uri = activeStreamUri
        if (uri != null) {
            runCatching { rtspClient?.teardown(uri) }
        }
        runCatching { rtspClient?.close() }
        rtspClient = null
        runCatching { sessionKeys?.close() }
        sessionKeys = null
        executor.shutdownNow()
    }

    internal data class NegotiatedStreams(val videoPort: Int, val audioPort: Int)

    companion object {
        internal fun parseManualReceiver(raw: String?): AirPlayReceiver? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isBlank()) return null
            val colon = trimmed.lastIndexOf(':')
            val host = if (colon > 0) trimmed.substring(0, colon).trim() else trimmed
            val port = if (colon > 0) trimmed.substring(colon + 1).trim().toIntOrNull() ?: 7000 else 7000
            if (host.isBlank() || port !in 1..65535) return null
            return AirPlayReceiver(
                id = "manual:$host:$port",
                name = "Manual AirPlay ($host)",
                host = host,
                port = port,
            )
        }

        @Suppress("UNCHECKED_CAST")
        internal fun parseSetupStreams(body: ByteArray): NegotiatedStreams {
            if (body.isEmpty()) return NegotiatedStreams(-1, -1)
            val root = runCatching { BinaryPlist.decode(body) as? Map<String, Any?> }.getOrNull()
                ?: return NegotiatedStreams(-1, -1)
            val streams = root["streams"] as? List<*> ?: return NegotiatedStreams(-1, -1)
            var videoPort = -1
            var audioPort = -1
            for (item in streams) {
                val dict = item as? Map<String, Any?> ?: continue
                val type = (dict["type"] as? Number)?.toInt() ?: continue
                val dataPort = (dict["dataPort"] as? Number)?.toInt() ?: continue
                if (type == 110 && dataPort in 1..65535) videoPort = dataPort
                if (type == 100 && dataPort in 1..65535) audioPort = dataPort
            }
            return NegotiatedStreams(videoPort, audioPort)
        }

        private fun localDeviceMac(): String = "AA:BB:CC:DD:EE:FF"

        private fun randomHex(bytes: Int): String {
            val buf = ByteArray(bytes)
            SecureRandom().nextBytes(buf)
            return buf.joinToString("") { "%02X".format(it) }
        }
    }
}
