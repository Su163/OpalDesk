package io.github.lengsukq.opaldesk.extensions.iccoa

import java.security.MessageDigest

internal const val RESOLUTION_MODE = "resolution_mode"
internal const val RESOLUTION_WIDTH = "resolution_width"
internal const val RESOLUTION_HEIGHT = "resolution_height"
internal const val RESOLUTION_DPI = "resolution_dpi"

internal enum class IccoaResolutionNotice { NEGOTIATED, RECEIVER_LIMIT }

internal data class IccoaDisplayPlan(
    val width: Int, val height: Int, val dpi: Int, val fps: Int,
    val bitrate: Int, val notice: IccoaResolutionNotice
) {
    /**
     * Car commands use the receiver's negotiated coordinate basis; the daemon expects the actual
     * encoder/desktop pixels. Both dimensions always have the same aspect, no crop or stretch.
     */
    fun touch(event: CarTouch, basis: IccoaVideoConfig): CarTouch =
        if (basis.width == width && basis.height == height) event
        else IccoaInputEvent.toStream(event, basis, width, height)

    companion object {
        fun bitrate(settings: Map<String, String>): Int =
            minOf((settings["bitrate"]?.toIntOrNull() ?: 8).coerceIn(2,30),
                if (settings[RESOLUTION_MODE] == "smooth") 6 else 30)

        fun select(video: IccoaVideoConfig, settings: Map<String, String>): IccoaDisplayPlan {
            require(video.width in 320..4096 && video.height in 240..2160 && video.fps in 1..60)
            val mode = settings[RESOLUTION_MODE] ?: "auto"
            // This ICCOA handshake does not expose a verified method to select a different receiver
            // mode. Never silently change the geometry advertised in M3 or stretch the stream.
            val custom = settings[RESOLUTION_WIDTH]?.toIntOrNull() to settings[RESOLUTION_HEIGHT]?.toIntOrNull()
            val notice = if ((mode == "custom" && custom != (video.width to video.height)) ||
                (mode == "smooth" && maxOf(video.width, video.height) > 1920)) IccoaResolutionNotice.RECEIVER_LIMIT
                else IccoaResolutionNotice.NEGOTIATED
            val maxFps = (settings["fps"]?.toIntOrNull() ?: 30).coerceIn(1,60)
            val fps = minOf(video.fps, maxFps, if (mode == "smooth") 30 else 60)
            val override = settings[RESOLUTION_DPI]?.toIntOrNull()?.takeIf { it in 80..640 }
            return IccoaDisplayPlan(video.width, video.height, override ?: video.dpi.takeIf { it in 80..640 } ?: 0, fps, bitrate(settings), notice)
        }
    }
}

/** Opaque local profile key after successful ICCOA authentication. Never export it or the public key. */
internal fun calibrationIdentity(verified: ByteArray?, localProfile: String): String {
    if (verified == null || verified.size != 64 || localProfile.isBlank()) return ""
    val digest = MessageDigest.getInstance("SHA-256").apply {
        update("opaldesk/iccoa/calibration/v1".toByteArray(Charsets.UTF_8))
        update(0)
        update(localProfile.toByteArray(Charsets.UTF_8))
        update(0)
    }.digest(verified)
    return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
