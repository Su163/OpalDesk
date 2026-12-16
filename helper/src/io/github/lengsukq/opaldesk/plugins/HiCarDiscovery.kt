package io.github.lengsukq.opaldesk.plugins

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Match the FDEE discovery layout used by the CarLink / hicar-android-receiver experiments.
 * Only a proximity hint: neither this format nor an advertised device name authenticates a car.
 */
internal fun matchesHiCarHint(data: ByteArray?) =
    data != null && data.size == 11 &&
        data[0].toInt() == 1 && data[1].toInt() == 1 && data[2].toInt() == 1 &&
        data[3].toInt() == 3 && data[7].toInt() == 4 && data[9].toInt() == 16

internal enum class HiCarScan { FOUND, TIMED_OUT, PERMISSION, LOCATION_OFF, UNAVAILABLE, BUSY }

internal val hiCarScanPermission: String
    get() = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_SCAN
    else Manifest.permission.ACCESS_FINE_LOCATION

/** One user-initiated bounded check. No device identity, pairing code or raw data is retained. */
@SuppressLint("MissingPermission")
internal suspend fun inspectHiCarSignal(context: Context): HiCarScan = withContext(Dispatchers.IO) {
    if (context.checkSelfPermission(hiCarScanPermission) != PackageManager.PERMISSION_GRANTED)
        return@withContext HiCarScan.PERMISSION
    try {
        if (Build.VERSION.SDK_INT < 31 &&
            context.getSystemService(LocationManager::class.java)?.isLocationEnabled != true)
            return@withContext HiCarScan.LOCATION_OFF
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
            ?: return@withContext HiCarScan.UNAVAILABLE
        val service = ParcelUuid.fromString("0000fdee-0000-1000-8000-00805f9b34fb")
        val filter = ScanFilter.Builder().setServiceData(service, byteArrayOf(1, 1, 1, 3)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        withTimeoutOrNull(8_000L) {
            callbackFlow {
                val callback = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) {
                        if (matchesHiCarHint(result.scanRecord?.getServiceData(service))) trySend(HiCarScan.FOUND)
                    }
                    override fun onScanFailed(errorCode: Int) {
                        trySend(HiCarScan.BUSY)
                    }
                }
                scanner.startScan(listOf(filter), settings, callback)
                awaitClose { runCatching { scanner.stopScan(callback) } }
            }.first()
        } ?: HiCarScan.TIMED_OUT
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SecurityException) {
        HiCarScan.PERMISSION
    } catch (_: RuntimeException) {
        HiCarScan.UNAVAILABLE
    }
}
