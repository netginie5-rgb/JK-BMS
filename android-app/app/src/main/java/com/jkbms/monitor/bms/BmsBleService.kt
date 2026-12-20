package com.jkbms.monitor.bms

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import androidx.core.app.NotificationCompat
import com.jkbms.monitor.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.min

/**
 * Persistent native Android Foreground Service for JK BMS Bluetooth LE.
 * Stays connected in the background (screen off / app switched) without browser refresh drops.
 * Strictly read-only: only sends 0x97 (info) and 0x96 (telemetry) query frames.
 */
@SuppressLint("MissingPermission")
class BmsBleService : Service() {

    companion object {
        const val CH_STATUS = "jk_bms_status"
        const val CH_ALERTS = "jk_bms_alerts"
        const val NOTIF_STATUS_ID = 1001
        const val NOTIF_ALERT_ID = 2001

        private val SERVICE_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val CHAR_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private const val PREFS = "jk_bms_native_prefs"
        private const val KEY_LAST_ADDR = "last_addr"
        private const val KEY_LAST_NAME = "last_name"
        private const val KEY_CELLS = "cells"
        private const val KEY_CAP = "cap"
        private const val KEY_OVP = "ovp"
        private const val KEY_UVP = "uvp"
        private const val KEY_TEMP = "temp"
        private const val KEY_SOC = "soc"
    }

    inner class LocalBinder : Binder() {
        fun getService(): BmsBleService = this@BmsBleService
    }

    private val binder = LocalBinder()
    private val handler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(BmsUiState())
    val state: StateFlow<BmsUiState> = _state.asStateFlow()

    private var btAdapter: BluetoothAdapter? = null
    private var gatt: BluetoothGatt? = null
    private var txChar: BluetoothGattCharacteristic? = null
    private val rxBuf = mutableListOf<Byte>()
    private var lastRxMs = 0L
    private var lastAlertMs = 0L
    private var lastAlertSig = ""
    private var prevReading: BmsReading? = null
    private var reconnectAddr: String? = null
    private var userDisconnected = false

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (gatt != null && txChar != null && now - lastRxMs > 15_000L) {
                sendReadOnly(0x96.toByte())
            }
            handler.postDelayed(this, 5_000L)
        }
    }

    private val reconnectRunnable = Runnable {
        val addr = reconnectAddr
        if (!userDisconnected && addr != null && gatt == null) {
            connectAddress(addr, _state.value.deviceName.ifBlank { "JK BMS" })
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        val mgr = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        btAdapter = mgr.adapter
        loadSettings()

        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedAddr = prefs.getString(KEY_LAST_ADDR, null)
        val savedName = prefs.getString(KEY_LAST_NAME, "") ?: ""
        if (savedAddr != null) {
            reconnectAddr = savedAddr
            _state.update {
                it.copy(
                    deviceAddress = savedAddr,
                    deviceName = savedName,
                    statusNote = "Previously paired with $savedName",
                )
            }
        }
        handler.postDelayed(watchdogRunnable, 5_000L)
    }

    fun promoteToForeground() {
        try {
            val notif = buildStatusNotification("Monitoring JK BMS (read-only)")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_STATUS_ID,
                    notif,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIF_STATUS_ID, notif)
            }
        } catch (_: Throwable) {
            // Permission missing or background start restricted; service remains bound while app is open
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopScan()
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Throwable) {
        }
        gatt = null
        super.onDestroy()
    }

    private fun loadSettings() {
        val p = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _state.update {
            it.copy(
                settings = BmsSettings(
                    cellCount = p.getInt(KEY_CELLS, 16),
                    capacityAh = p.getFloat(KEY_CAP, 300f).toDouble(),
                    ovp = p.getFloat(KEY_OVP, 3.45f).toDouble(),
                    uvp = p.getFloat(KEY_UVP, 3.19f).toDouble(),
                    highTempC = p.getFloat(KEY_TEMP, 45f).toDouble(),
                    lowSocPct = p.getInt(KEY_SOC, 15),
                ),
            )
        }
    }

    fun updateSettings(next: BmsSettings) {
        _state.update { it.copy(settings = next) }
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_CELLS, next.cellCount)
            .putFloat(KEY_CAP, next.capacityAh.toFloat())
            .putFloat(KEY_OVP, next.ovp.toFloat())
            .putFloat(KEY_UVP, next.uvp.toFloat())
            .putFloat(KEY_TEMP, next.highTempC.toFloat())
            .putInt(KEY_SOC, next.lowSocPct)
            .apply()
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val dev = result.device ?: return
            val advName = result.scanRecord?.deviceName ?: dev.name ?: ""
            val hasSvc = result.scanRecord?.serviceUuids?.any { it == ParcelUuid(SERVICE_UUID) } == true
            if (!hasSvc && !advName.contains("JK", ignoreCase = true) && !advName.contains("BMS", ignoreCase = true)) {
                return
            }
            val display = advName.ifBlank { dev.address }
            _state.update { s ->
                val list = s.scannedDevices.toMutableList()
                val idx = list.indexOfFirst { it.address == dev.address }
                val entry = ScannedBms(display, dev.address, result.rssi)
                if (idx >= 0) list[idx] = entry else list.add(entry)
                s.copy(scannedDevices = list.sortedByDescending { it.rssi })
            }
        }
    }

    fun startScan() {
        val scanner = btAdapter?.bluetoothLeScanner ?: run {
            _state.update { it.copy(statusNote = "Bluetooth is turned off or unavailable.") }
            return
        }
        _state.update {
            it.copy(
                isScanning = true,
                scannedDevices = emptyList(),
                statusNote = "Scanning nearby JK BMS devices…",
            )
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        try {
            scanner.startScan(null, settings, scanCallback)
            handler.postDelayed({ stopScan() }, 12_000L)
        } catch (e: Throwable) {
            _state.update { it.copy(isScanning = false, statusNote = "Scan failed: ${e.message}") }
        }
    }

    fun stopScan() {
        try {
            btAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Throwable) {
        }
        _state.update { it.copy(isScanning = false) }
    }

    fun connectAddress(address: String, name: String) {
        stopScan()
        val adapter = btAdapter ?: return
        userDisconnected = false
        reconnectAddr = address
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_ADDR, address)
            .putString(KEY_LAST_NAME, name)
            .apply()

        _state.update {
            it.copy(
                connState = "Connecting",
                deviceName = name,
                deviceAddress = address,
                statusNote = "Connecting to $name…",
            )
        }
        updateStatusNotification("Connecting to $name…")
        promoteToForeground()

        try {
            gatt?.close()
            val dev: BluetoothDevice = adapter.getRemoteDevice(address)
            gatt = dev.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Throwable) {
            _state.update { it.copy(connState = "Failed", statusNote = "Connect error: ${e.message}") }
            scheduleReconnect()
        }
    }

    fun disconnectUser() {
        userDisconnected = true
        handler.removeCallbacks(reconnectRunnable)
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Throwable) {
        }
        gatt = null
        txChar = null
        _state.update {
            it.copy(connState = "Disconnected", statusNote = "Disconnected.")
        }
        updateStatusNotification("Disconnected")
    }

    private fun scheduleReconnect() {
        if (userDisconnected || reconnectAddr == null) return
        handler.removeCallbacks(reconnectRunnable)
        handler.postDelayed(reconnectRunnable, 6_000L)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                _state.update {
                    it.copy(connState = "Discovering", statusNote = "Discovering JK BMS BLE services…")
                }
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                txChar = null
                try {
                    g.close()
                } catch (_: Throwable) {
                }
                if (gatt === g) gatt = null
                val note = if (userDisconnected) "Disconnected" else "Link lost — auto-reconnecting…"
                _state.update {
                    it.copy(
                        connState = if (userDisconnected) "Disconnected" else "Retrying",
                        statusNote = note,
                    )
                }
                updateStatusNotification(note)
                if (!userDisconnected) {
                    pushAlertNotification("JK BMS Disconnected", "Bluetooth dropped. Retrying automatically.", Severity.WARN)
                    scheduleReconnect()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SERVICE_UUID) ?: run {
                _state.update { it.copy(connState = "Failed", statusNote = "0xFFE0 BLE service not found.") }
                g.disconnect()
                return
            }
            val ch = svc.getCharacteristic(CHAR_UUID) ?: run {
                _state.update { it.copy(connState = "Failed", statusNote = "0xFFE1 BLE characteristic not found.") }
                g.disconnect()
                return
            }
            txChar = ch
            g.setCharacteristicNotification(ch, true)
            val cccd = ch.getDescriptor(CCCD_UUID)
            if (cccd != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
            }
            lastRxMs = System.currentTimeMillis()
            _state.update {
                it.copy(
                    connState = "Connected",
                    statusNote = "Live read-only stream active (${it.deviceName})",
                )
            }
            handler.postDelayed({ sendReadOnly(0x97.toByte()) }, 400L)
            handler.postDelayed({ sendReadOnly(0x96.toByte()) }, 900L)
        }

        @Deprecated("Deprecated on API 33+")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = ch.value ?: return
            onBytesReceived(value)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            ch: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            onBytesReceived(value)
        }
    }

    private fun sendReadOnly(cmd: Byte) {
        val g = gatt ?: return
        val ch = txChar ?: return
        val packet = JkProtocol.buildReadCommand(cmd)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(ch, packet, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
            } else {
                @Suppress("DEPRECATION")
                ch.value = packet
                @Suppress("DEPRECATION")
                g.writeCharacteristic(ch)
            }
        } catch (_: Throwable) {
        }
    }

    private fun onBytesReceived(bytes: ByteArray) {
        if (bytes.size >= 4 &&
            (bytes[0].toInt() and 0xFF) == 0x55 &&
            (bytes[1].toInt() and 0xFF) == 0xAA &&
            (bytes[2].toInt() and 0xFF) == 0xEB &&
            (bytes[3].toInt() and 0xFF) == 0x90
        ) {
            rxBuf.clear()
        }
        rxBuf.addAll(bytes.toList())
        if (rxBuf.size < 300) return

        val frame = rxBuf.take(300).toByteArray()
        rxBuf.clear()
        lastRxMs = System.currentTimeMillis()
        val type = frame[4].toInt() and 0xFF
        val hex = JkProtocol.toHex(frame)

        if (type == 3) {
            val info = JkProtocol.parseDeviceInfo(frame)
            _state.update { it.copy(deviceInfo = info, rawHex = hex) }
        } else if (type == 2) {
            val settings = _state.value.settings
            val r = JkProtocol.decodeTelemetry(frame, settings)
            val cells = JkProtocol.evaluateCells(r, settings)
            val (warnings, sev) = JkProtocol.evaluateWarnings(r, settings, cells)

            var ahIn = _state.value.sessionAhIn
            var ahOut = _state.value.sessionAhOut
            prevReading?.let { prev ->
                val dtHr = min((r.timestampMs - prev.timestampMs) / 3_600_000.0, 0.01)
                if (r.currentA >= 0) ahIn += r.currentA * dtHr else ahOut += -r.currentA * dtHr
            }
            prevReading = r

            val nextPowerHist = (_state.value.powerHistory + r.powerW).takeLast(90)
            _state.update {
                it.copy(
                    connState = "Connected",
                    reading = r,
                    cells = cells,
                    warnings = warnings,
                    severity = sev,
                    sessionAhIn = ahIn,
                    sessionAhOut = ahOut,
                    powerHistory = nextPowerHist,
                    rawHex = hex,
                )
            }

            updateStatusNotification(
                "SOC ${r.socPct}% · ${"%.2f".format(r.packV)} V · ${"%.1f".format(r.currentA)} A · Δ${"%.0f".format(r.spreadMv)} mV",
            )

            val now = System.currentTimeMillis()
            val sig = warnings.joinToString("|") { it.title }
            val hasCrit = sev == Severity.CRITICAL
            if (hasCrit && (sig != lastAlertSig || now - lastAlertMs > 900_000L)) {
                lastAlertSig = sig
                lastAlertMs = now
                val summary = warnings.joinToString(" · ") { it.title }
                _state.update { s ->
                    s.copy(
                        alertHistory = (listOf(AlertRecord(now, Severity.CRITICAL, "Protection alert", summary)) + s.alertHistory).take(80),
                    )
                }
                pushAlertNotification("JK BMS Protection Alert", summary, Severity.CRITICAL)
            } else if (!hasCrit && lastAlertSig.isNotEmpty()) {
                lastAlertSig = ""
                _state.update { s ->
                    s.copy(
                        alertHistory = (listOf(AlertRecord(now, Severity.OK, "Status cleared", "All battery readings returned to safe limits.")) + s.alertHistory).take(80),
                    )
                }
                pushAlertNotification("JK BMS Normal", "All battery readings are back within safe bounds.", Severity.OK)
            }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CH_STATUS, "BMS Connection Status", NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_ALERTS, "Battery Protection Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    enableVibration(true)
                },
            )
        }
    }

    private fun contentPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildStatusNotification(text: String): Notification =
        NotificationCompat.Builder(this, CH_STATUS)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("JK BMS Monitor (Read-Only)")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(contentPendingIntent())
            .build()

    private fun updateStatusNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_STATUS_ID, buildStatusNotification(text))
    }

    fun pushAlertNotification(title: String, body: String, severity: Severity) {
        val nm = getSystemService(NotificationManager::class.java)
        val n = NotificationCompat.Builder(this, CH_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(if (severity == Severity.CRITICAL) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent())
            .build()
        nm.notify(NOTIF_ALERT_ID, n)
    }
}
