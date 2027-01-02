package io.github.lengsukq.opaldesk.diagnostics

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** BOOT_COUNT changing is evidence of a system boot, never evidence of its cause or of a crash. */
internal object BootSessionEvidence {
    internal data class Baseline(val bootCount: Int, val sawEarlierBoot: Boolean)
    internal data class Observation(val transition: String, val current: Baseline?)

    internal fun compare(previous: Baseline?, currentCount: Int): Observation = when {
        currentCount < 0 -> Observation("unavailable", null)
        previous == null -> Observation("no_baseline", Baseline(currentCount, false))
        previous.bootCount == currentCount -> Observation("same", previous)
        previous.bootCount < currentCount -> Observation("advanced", Baseline(currentCount, true))
        else -> Observation("counter_reset", Baseline(currentCount, false))
    }

    // Called once on the diagnostics disk worker; no permission request or polling.
    fun captureAtStartup(ctx: Context): String {
        val startupBootAgeMin = SystemClock.elapsedRealtime() / 60_000L
        return try {
            val counter = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
            val store = AtomicFile(File(ctx.noBackupFilesDir, "diagnostic-boot-session-v1"))
            val previous = readBaseline(store)
            val observation = compare(previous, counter)
            observation.current?.takeIf { it != previous }?.let { saveBaseline(store, it) }
            "sinceLastAppStart=${observation.transition} sawEarlierBoot=${observation.current?.sawEarlierBoot ?: "unknown"} " +
                "bootAgeAtAppStartMin=$startupBootAgeMin"
        } catch (_: IOException) {
            "sinceLastAppStart=unavailable bootAgeAtAppStartMin=$startupBootAgeMin"
        } catch (_: RuntimeException) {
            "sinceLastAppStart=unavailable bootAgeAtAppStartMin=$startupBootAgeMin"
        }
    }

    private fun readBaseline(store: AtomicFile): Baseline? = try {
        DataInputStream(store.openRead()).use { input ->
            Baseline(input.readInt(), input.readBoolean()).takeIf { it.bootCount >= 0 }
        }
    } catch (_: FileNotFoundException) {
        null
    } catch (_: java.io.EOFException) {
        null
    }

    private fun saveBaseline(store: AtomicFile, baseline: Baseline) {
        val stream = store.startWrite()
        try {
            val output = DataOutputStream(stream)
            output.writeInt(baseline.bootCount)
            output.writeBoolean(baseline.sawEarlierBoot)
            store.finishWrite(stream)
        } catch (failure: IOException) {
            store.failWrite(stream)
            throw failure
        }
    }
}
