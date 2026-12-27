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
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.jkbms.monitor.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Full-featured persistent native Android Foreground Service for JK BMS Bluetooth LE.
 * Strictly read-only: only sends 0x97 (device info) and 0x96 (cell telemetry) frames.
 */
@SuppressLint("MissingPermission")
class BmsBleService : Service() {

    companion object {
        const val CH_STATUS = "jk_bms_status"
        const val CH_ALERTS = "jk_bms_alerts"
        const val CH_HOURLY = "jk_bms_hourly"
        const val NOTIF_STATUS_ID = 1001
        const val NOTIF_ALERT_ID = 2001
        const val NOTIF_REMOTE_HOURLY_ID = 2002
        const val REMOTE_HOURLY_INTERVAL_MS = 3_600_000L

        private val SERVICE_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val CHAR_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    inner class LocalBinder : Binder() {
        fun getService(): BmsBleService = this@BmsBleService
    }

    private val binder = LocalBinder()
    private val handler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(BmsUiState())
    val state: StateFlow<BmsUiState> = _state.asStateFlow()

    private lateinit var storage: BmsStorage
    lateinit var epever: EpeverManager
        private set
    private var btAdapter: BluetoothAdapter? = null
    private var gatt: BluetoothGatt? = null
    private var txChar: BluetoothGattCharacteristic? = null

    private val rxBuf = mutableListOf<Byte>()
    private val hiCounts = mutableMapOf<Int, Int>()
    private val loCounts = mutableMapOf<Int, Int>()

    private var prevReading: BmsReading? = null
    private var prev2Reading: BmsReading? = null
    private var tcapHist = mutableListOf<TcapSample>()

    private var fullCycleDrawn: Double? = null
    private var fullCycleSamples = 0
    private var fullCycleTempSum = 0.0
    private var fullCycleCurSum = 0.0

    private var reconnectAddr: String? = null
    private var reconnectAttempt = 0
    private var userDisconnected = false
    private var lostAtMs = 0L
    private var lastRxMs = 0L
    private var framesOk = 0L
    private var framesBad = 0L
    private var frame01Count = 0L
    private var frame02Count = 0L
    private var frame03Count = 0L
    private var lastHourlySaveMs = 0L
    private var lastHourlyPrevReading: BmsReading? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var discoveryStarted = false
    private var lastLogMs = 0L
    private var lastSaveMs = 0L
    private var lastSnapSaveMs = 0L
    private var lastAlertMs = 0L
    private var lastAlertSig = ""
    private var lastSentMs = 0L
    private var remoteHostSeq = 0L
    private var epeverHostSeq = 0L
    private var lastRemotePushMs = 0L
    private var lastRemotePullMs = 0L
    private var lastEpeverPushMs = 0L
    private var lastEpeverPullMs = 0L
    private var lastPushedSig = ""
    private var lastRemoteSeenSeq = -1L
    private var lastRemoteChangeLocalMs = 0L
    private var emaCurrentA: Double? = null
    @Volatile
    private var remotePushInFlight = false
    @Volatile
    private var remotePullInFlight = false
    @Volatile
    private var epeverPullInFlight = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            val s = _state.value
            val now = System.currentTimeMillis()
            val n = s.notify

            // Update next report countdown
            val nextLbl = when {
                n.mode == "none" -> "Alerts off"
                lastSentMs == 0L -> "Next: –"
                else -> {
                    val left = max(0L, lastSentMs + n.intervalMin * 60_000L - now)
                    "Next: ${left / 60_000L}m ${(left % 60_000L) / 1000L}s"
                }
            }
            if (nextLbl != s.nextReportLabel) {
                _state.update { it.copy(nextReportLabel = nextLbl) }
            }

            // Live telemetry age ticker
            val ageSec = if (lastRxMs > 0L) (now - lastRxMs) / 1000L else -1L
            if (ageSec != s.lastRxAgeSec) {
                _state.update { it.copy(lastRxAgeSec = ageSec) }
            }

            // Read-only stall watchdog (>10s nudge 0x96; >32s reset frozen GATT link)
            if (gatt != null && txChar != null && lastRxMs > 0L) {
                val stalledMs = now - lastRxMs
                if (stalledMs > 32_000L && !userDisconnected) {
                    lastRxMs = now
                    try {
                        gatt?.disconnect()
                        gatt?.close()
                    } catch (_: Throwable) {
                    }
                    gatt = null
                    txChar = null
                    _state.update { it.copy(connState = "Retrying", statusNote = "Link stalled — reconnecting…") }
                    scheduleReconnect()
                } else if (stalledMs > 10_000L) {
                    sendReadOnly(0x96.toByte())
                }
            }

            // Periodic remote report dispatch
            val lastR = s.reading
            if (lastR != null && !s.isSavedSnapshot && n.mode != "none" &&
                lastSentMs > 0L && now - lastSentMs >= n.intervalMin * 60_000L
            ) {
                lastSentMs = now
                if (now - lastR.timestampMs < 60_000L) {
                    val report = JkProtocol.formatStatusReport(
                        lastR, s.cells, s.etaText, s.usage24h, s.dcirMohm, "${n.intervalMin}m", s.settings.ovp,
                    )
                    AlertRouter.sendExternalAsync(n, report, ::appendDiag)
                } else {
                    val mins = ((now - lastR.timestampMs) / 60_000L).coerceAtLeast(1L)
                    AlertRouter.sendExternalAsync(
                        n, "No data from JK BMS for $mins min. Check Bluetooth.", ::appendDiag,
                    )
                }
            }

            val intervalMs = (s.remoteIntervalSec.coerceIn(2, 300)) * 1_000L

            // Remote Host mode: heartbeat publish so saved/paused/live data is always reachable by viewers
            if (s.remoteMode == "host" && CloudSync.isValidStreamId(s.remoteHostId) &&
                lastR != null && !remotePushInFlight && now - lastRemotePushMs >= intervalMs
            ) {
                val sig = buildPushSig(lastR, s.severity, s.connState)
                val changed = sig != lastPushedSig
                if (changed || now - lastRemotePushMs >= 10_000L) {
                    lastRemotePushMs = now
                    pushRemoteNow(
                        s.remoteHostId, lastR, s.settings, s.warnings, s.severity, s.etaText,
                        s.deviceName.ifBlank { "JK BMS" }, s.connState, sig,
                    )
                }
            }

            // Remote Viewer mode: poll Firestore cloud snapshot at configured interval (default 2s)
            if (s.remoteMode == "viewer" && CloudSync.isValidStreamId(s.remoteWatchId) &&
                !remotePullInFlight && now - lastRemotePullMs >= intervalMs
            ) {
                pullRemoteNow(s.remoteWatchId)
            }

            // Remote Host mode: also publish live EPEVER inverter snapshot at configured interval
            if (s.remoteMode == "host" && CloudSync.isValidStreamId(s.remoteHostId) &&
                now - lastEpeverPushMs >= intervalMs
            ) {
                val epState = epever.state.value
                val epReading = epState.reading
                if (epState.connState == "Connected" && epReading != null) {
                    lastEpeverPushMs = now
                    epeverHostSeq = max(epeverHostSeq + 1L, now / 1_000L)
                    CloudSync.publishEpeverSnapshotAsync(
                        streamId = s.remoteHostId,
                        seq = epeverHostSeq,
                        r = epReading,
                    ) { _, _ -> }
                }
            }

            // Remote Viewer mode: also pull remote EPEVER inverter snapshot at configured interval
            if (s.remoteMode == "viewer" && CloudSync.isValidStreamId(s.remoteWatchId) &&
                !epeverPullInFlight && now - lastEpeverPullMs >= intervalMs
            ) {
                val epConn = epever.state.value.connState
                if (epConn != "Connected" && epConn != "Connecting" && epConn != "Scanning") {
                    lastEpeverPullMs = now
                    epeverPullInFlight = true
                    CloudSync.fetchEpeverSnapshotAsync(s.remoteWatchId) { epReading, updatedAtMs, _ ->
                        epeverPullInFlight = false
                        if (epReading != null) {
                            epever.applyRemoteReading(epReading, updatedAtMs)
                        }
                    }
                }
            }

            // Remote Viewer mode: push hourly summary notification with all readings every 1 hour
            if (s.remoteMode == "viewer" && lastR != null && s.remoteHourlyNotifEnabled) {
                if (s.remoteLastHourlyNotifMs == 0L) {
                    saveRemoteHourlyState(s.remoteHourlyNotifEnabled, now)
                } else if (now - s.remoteLastHourlyNotifMs >= REMOTE_HOURLY_INTERVAL_MS) {
                    dispatchRemoteHourlyNotification(s, now)
                }
            }

            handler.postDelayed(this, 1_000L)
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
        storage = BmsStorage(this)
        epever = EpeverManager(this)
        createNotificationChannels()
        val mgr = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        btAdapter = mgr.adapter

        val settings = storage.loadSettings()
        val notify = storage.loadNotify()
        val identity = storage.loadIdentity()
        val deviceInfo = storage.loadDeviceInfo()
        val liveSettings = storage.loadLiveSettings()
        val lifetime = storage.loadLifetime()
        val actual = storage.loadActual(settings.capacityAh)
        val days = storage.loadDays()
        val cellDrift = storage.loadCellDriftSec()
        val irDays = storage.loadIrDays()
        val capTests = storage.loadCapTests()
        val alerts = storage.loadAlerts()
        val logSamples = storage.loadLogSamples()
        val storedHourly = storage.loadHourlySamples()
        val hourlySamples = if (storedHourly.isNotEmpty()) storedHourly else JkProtocol.seedHourlyFromLog(logSamples)
        val storedActiveHr = storage.loadActiveHourRecord()
        val storedCompletedHrs = storage.loadCompletedHourRecords()
        val (activeHourRec, completedHourRecs) = if (storedActiveHr != null || storedCompletedHrs.isNotEmpty()) {
            // Keep partial in-progress hour intact across restarts; it completes ONLY after 60m of battery load.
            val reActive = storedActiveHr?.let { JkProtocol.recomputeRecordUsedPct(it, settings.capacityAh) }
            val reCompleted = storedCompletedHrs
                .filter { it.onBatterySec >= JkProtocol.TARGET_HOUR_LOAD_SEC - 1.0 }
                .map { JkProtocol.recomputeRecordUsedPct(it, settings.capacityAh) }
            if (reActive != null && reActive.onBatterySec >= JkProtocol.TARGET_HOUR_LOAD_SEC - 0.01) {
                val mergedCompleted = (listOf(reActive.copy(completed = true, onBatterySec = JkProtocol.TARGET_HOUR_LOAD_SEC)) + reCompleted)
                    .distinctBy { it.hourStartMs }
                    .sortedByDescending { it.hourStartMs }
                    .take(168)
                storage.saveActiveHourRecord(null)
                storage.saveCompletedHourRecords(mergedCompleted)
                null to mergedCompleted
            } else {
                // If upgraded from v3.27.0 clock-hour records that were incomplete (<60m), re-seed from samples
                if (reCompleted.isEmpty() && storedCompletedHrs.isNotEmpty() && hourlySamples.isNotEmpty()) {
                    val (seededActive, seededDone) = JkProtocol.seedHourlyRecordsFromSamples(hourlySamples, capacityAh = settings.capacityAh)
                    if (seededActive != null) storage.saveActiveHourRecord(seededActive)
                    storage.saveCompletedHourRecords(seededDone)
                    seededActive to seededDone
                } else {
                    reActive to reCompleted
                }
            }
        } else {
            val (seededActive, seededDone) = JkProtocol.seedHourlyRecordsFromSamples(hourlySamples, capacityAh = settings.capacityAh)
            if (seededActive != null) storage.saveActiveHourRecord(seededActive)
            if (seededDone.isNotEmpty()) storage.saveCompletedHourRecords(seededDone)
            seededActive to seededDone
        }
        tcapHist = storage.loadTcapHist().toMutableList()
        val lastDev = storage.loadLastDevice()
        val snap = storage.loadSnapshot()

        val initialReading = snap?.first
        val initialCells = initialReading?.let {
            JkProtocol.evaluateCells(it, settings, irDays, hiCounts, loCounts)
        }.orEmpty()
        val initialWarnPair = initialReading?.let {
            JkProtocol.evaluateWarnings(it, settings, initialCells)
        } ?: (emptyList<ProtectionWarning>() to Severity.OK)
        val initialUsage = JkProtocol.computeUsage24h(tcapHist, logSamples, initialReading)
        val initialEta = initialReading?.let { JkProtocol.computeEtaText(it, settings.capacityAh) } ?: "Standby"

        if (lastDev != null) reconnectAddr = lastDev.first

        val remoteCfg = storage.loadRemoteConfig()
        val hostId = if (CloudSync.isValidStreamId(remoteCfg.hostId)) remoteCfg.hostId else CloudSync.generateStreamId()
        val (savedPin, savedPinExp) = storage.loadRemotePin()
        val savedDevices = storage.loadSavedRemoteDevices()
        remoteHostSeq = remoteCfg.hostSeq
        if (remoteCfg.hostId != hostId) {
            storage.saveRemoteConfig(remoteCfg.copy(hostId = hostId))
        }
        val activePin = if (savedPin.isNotBlank() && savedPinExp > System.currentTimeMillis()) savedPin else ""
        val activePinExp = if (activePin.isNotBlank()) savedPinExp else 0L

        _state.value = BmsUiState(
            deviceAddress = lastDev?.first.orEmpty(),
            deviceName = lastDev?.second.orEmpty(),
            reading = initialReading,
            isSavedSnapshot = initialReading != null,
            powerHistory = snap?.second.orEmpty(),
            rawHex = snap?.third?.ifBlank { "No 300-byte BMS frame received yet" }
                ?: "No 300-byte BMS frame received yet",
            lastRxMs = initialReading?.timestampMs ?: 0L,
            deviceInfo = deviceInfo,
            liveSettings = liveSettings,
            cells = initialCells,
            cellDriftSec = cellDrift,
            warnings = initialWarnPair.first,
            severity = initialWarnPair.second,
            alertHistory = alerts,
            days = days,
            irDays = irDays,
            capTests = capTests,
            logSamples = logSamples,
            lifetime = lifetime,
            actual = actual,
            usage24h = initialUsage,
            activeHourRecord = activeHourRec,
            completedHourRecords = completedHourRecs,
            hourlySamples = hourlySamples,
            isLoadActiveNow = (initialReading?.currentA ?: 0.0) < -0.15,
            etaText = initialEta,
            remoteMode = remoteCfg.mode,
            remoteHostId = hostId,
            remoteWatchId = remoteCfg.watchId,
            remotePin = activePin,
            remotePinExpiresAtMs = activePinExp,
            remotePinStatus = if (activePin.isNotBlank()) "Ready" else "",
            savedRemoteDevices = savedDevices,
            remoteIntervalSec = remoteCfg.intervalSec,
            remoteSeq = remoteHostSeq,
            remoteHourlyNotifEnabled = remoteCfg.hourlyNotifEnabled,
            remoteLastHourlyNotifMs = remoteCfg.lastHourlyNotifMs,
            remoteStatus = when (remoteCfg.mode) {
                "host" -> if (initialReading != null) "Publishing…" else "Hosting ready"
                "viewer" -> "Connecting to stream…"
                else -> "Off"
            },
            settings = settings,
            notify = notify,
            identity = identity,
            nextReportLabel = if (notify.mode == "none") "Alerts off" else "Next: –",
            statusNote = if (remoteCfg.mode == "viewer" && remoteCfg.watchId.isNotBlank()) {
                "Remote watch active (${remoteCfg.watchId.take(10)}…)"
            } else if (lastDev != null) {
                "Previously paired with ${lastDev.second}. Tap Scan BMS or Reconnect."
            } else {
                "Close the official JK app first, then tap Scan BMS (read-only)."
            },
        )
        if (remoteCfg.mode == "viewer" && CloudSync.isValidStreamId(remoteCfg.watchId)) {
            promoteToForeground()
            pullRemoteNow(remoteCfg.watchId)
        } else if (remoteCfg.mode == "host" && initialReading != null && CloudSync.isValidStreamId(hostId)) {
            pushRemoteNow(
                hostId, initialReading, settings, initialWarnPair.first, initialWarnPair.second,
                initialEta, lastDev?.second?.ifBlank { "JK BMS" } ?: "JK BMS", "Snapshot",
                buildPushSig(initialReading, initialWarnPair.second, "Snapshot"),
            )
        }
        handler.postDelayed(tickRunnable, 1_000L)
    }

    fun promoteToForeground() {
        try {
            val notif = buildStatusNotification("Monitoring JK BMS (read-only)")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_STATUS_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIF_STATUS_ID, notif)
            }
        } catch (_: Throwable) {
            // Permission missing or background start restricted
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        persistAll()
        releaseWakeLock()
        handler.removeCallbacksAndMessages(null)
        stopScan()
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Throwable) {
        }
        gatt = null
        if (::epever.isInitialized) {
            epever.release()
        }
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JkBmsMonitor::BleLink")
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(12 * 60 * 60 * 1000L)
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {
        }
    }

    private fun persistAll() {
        val s = _state.value
        storage.saveDays(s.days)
        storage.saveCellDriftSec(s.cellDriftSec)
        storage.saveIrDays(s.irDays)
        storage.saveCapTests(s.capTests)
        storage.saveLifetime(s.lifetime)
        storage.saveActual(s.actual)
        storage.saveLogSamples(s.logSamples)
        storage.saveTcapHist(tcapHist)
        storage.saveAlerts(s.alertHistory)
        storage.saveHourlySamples(s.hourlySamples)
        storage.saveActiveHourRecord(s.activeHourRecord)
        storage.saveCompletedHourRecords(s.completedHourRecords)
        s.reading?.let { storage.saveSnapshot(it, s.powerHistory, s.rawHex) }
    }

    private fun appendDiag(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { it.copy(diagLines = (it.diagLines + "[$ts] $line").takeLast(12)) }
    }

    // ---- Settings & Actions ----

    fun updateSettings(next: BmsSettings) {
        val clean = next.copy(
            cellCount = next.cellCount.coerceIn(1, 32),
            irStepA = next.irStepA.coerceAtLeast(5.0),
            driftWarnMv = next.driftWarnMv.coerceAtLeast(5.0),
            driftCritMv = max(next.driftWarnMv + 5.0, next.driftCritMv),
            lowSocPct = next.lowSocPct.coerceIn(1, 50),
        )
        storage.saveSettings(clean)
        _state.update { s ->
            val r = s.reading
            val cells = r?.let { JkProtocol.evaluateCells(it, clean, s.irDays, hiCounts, loCounts) } ?: s.cells
            val warnPair = r?.let { JkProtocol.evaluateWarnings(it, clean, cells) } ?: (s.warnings to s.severity)
            val eta = r?.let { JkProtocol.computeEtaText(it, clean.capacityAh) } ?: s.etaText
            val nextActiveHr = s.activeHourRecord?.let { JkProtocol.recomputeRecordUsedPct(it, clean.capacityAh) }
            val nextCompletedHrs = s.completedHourRecords.map { JkProtocol.recomputeRecordUsedPct(it, clean.capacityAh) }
            storage.saveActiveHourRecord(nextActiveHr)
            storage.saveCompletedHourRecords(nextCompletedHrs)
            s.copy(
                settings = clean,
                cells = cells,
                warnings = warnPair.first,
                severity = warnPair.second,
                etaText = eta,
                activeHourRecord = nextActiveHr,
                completedHourRecords = nextCompletedHrs,
            )
        }
    }

    fun updateNotify(next: NotifySettings) {
        val prev = _state.value.notify
        val clean = next.copy(
            intervalMin = next.intervalMin.coerceAtLeast(1),
            tgProxyUrl = next.tgProxyUrl.trim().trimEnd('/'),
        )
        if (prev.proxyPreset != clean.proxyPreset || prev.tgProxyUrl != clean.tgProxyUrl) {
            AlertRouter.resetRouteMemory()
        }
        storage.saveNotify(clean)
        _state.update {
            it.copy(
                notify = clean,
                nextReportLabel = if (clean.mode == "none") "Alerts off" else it.nextReportLabel,
            )
        }
    }

    fun updateIdentity(next: BatteryIdentity) {
        val clean = next.copy(ratedCycles = next.ratedCycles.coerceAtLeast(500))
        storage.saveIdentity(clean)
        _state.update { it.copy(identity = clean) }
    }

    fun anchorActual(pct: Int) {
        val s = _state.value
        val cap = max(1.0, if (s.actual.capEstAh > 1.0) s.actual.capEstAh else s.settings.capacityAh)
        val next = s.actual.copy(
            init = true,
            capEstAh = cap,
            socPct = pct.toDouble(),
            remAh = if (pct == 100) cap else 0.0,
            lastCalLabel = "Manual $pct% anchor",
            driftVsBmsPct = s.reading?.let { pct.toDouble() - it.socPct },
        )
        storage.saveActual(next)
        _state.update { it.copy(actual = next) }
    }

    fun resetActual() {
        val next = ActualEngineState(
            capEstAh = _state.value.settings.capacityAh,
            lastCalLabel = "Reset",
        )
        storage.saveActual(next)
        _state.update { it.copy(actual = next) }
    }

    fun resetCellDriftTimers() {
        storage.saveCellDriftSec(emptyMap())
        _state.update { it.copy(cellDriftSec = emptyMap()) }
    }

    fun acknowledgeAlert(id: String) {
        _state.update { s ->
            val updated = s.alertHistory.map { if (it.id == id) it.copy(acknowledged = true) else it }
            storage.saveAlerts(updated)
            s.copy(alertHistory = updated)
        }
    }

    fun clearAlerts() {
        storage.saveAlerts(emptyList())
        _state.update { it.copy(alertHistory = emptyList()) }
    }

    fun clearDays() {
        storage.saveDays(emptyMap())
        _state.update { it.copy(days = emptyMap()) }
    }

    fun clearLog() {
        storage.saveLogSamples(emptyList())
        _state.update { it.copy(logSamples = emptyList()) }
    }

    fun clearHourlyUsage() {
        lastHourlyPrevReading = null
        lastHourlySaveMs = 0L
        storage.saveHourlySamples(emptyList())
        storage.saveActiveHourRecord(null)
        storage.saveCompletedHourRecords(emptyList())
        _state.update {
            it.copy(
                activeHourRecord = null,
                completedHourRecords = emptyList(),
                hourlySamples = emptyList(),
            )
        }
    }

    fun exportHourlyCsvString(): String {
        val s = _state.value
        return storage.exportHourlyRecordsCsv(s.activeHourRecord, s.completedHourRecords)
    }

    fun getRawFramesReport(): String {
        val s = _state.value
        val info = s.deviceInfo
        return buildString {
            appendLine("JK BMS Raw Firmware Frame Report")
            appendLine("Device: ${info?.name?.ifBlank { s.deviceName } ?: s.deviceName}")
            appendLine("Vendor: ${info?.vendor.orEmpty()} | HW: ${info?.hw.orEmpty()} | SW: ${info?.sw.orEmpty()}")
            appendLine("Layout: ${s.reading?.layoutUsed ?: s.settings.layout}S | Frame Size: ${s.reading?.rawFrameSize ?: 0} B")
            appendLine("Counts -> 0x01: ${s.frame01Count}, 0x02: ${s.frame02Count}, 0x03: ${s.frame03Count}, Bad: ${s.framesBad}")
            appendLine()
            appendLine("=== Frame 0x01 (Live Settings) ===")
            appendLine(s.rawHexFrame01.ifBlank { "(not received yet)" })
            appendLine()
            appendLine("=== Frame 0x02 (Cell Telemetry) ===")
            appendLine(s.rawHex.ifBlank { "(not received yet)" })
            appendLine()
            appendLine("=== Frame 0x03 (Device Info) ===")
            appendLine(s.rawHexFrame03.ifBlank { "(not received yet)" })
        }
    }

    private fun updateClockHourRecord(r: BmsReading, maxDtHr: Double = 0.05) {
        val prev = lastHourlyPrevReading
        lastHourlyPrevReading = r
        val nowMs = r.timestampMs
        val capAh = max(1.0, _state.value.settings.capacityAh)
        val onBatteryLoad = r.currentA < -0.15
        val isActiveDis = onBatteryLoad && r.powerW < -1.0
        val drawW = if (isActiveDis) -r.powerW else 0.0
        val drawA = if (isActiveDis) -r.currentA else 0.0
        val (drIdx, drMv) = JkProtocol.peakDriftCell(r.cells)
        val maxDtSec = maxDtHr * 3_600.0
        val targetSec = JkProtocol.TARGET_HOUR_LOAD_SEC

        val curState = _state.value
        var active = curState.activeHourRecord
        var completed = curState.completedHourRecords
        var hourCompletedNow = false

        // Do not start a new 1-hour record or tick idle time until load is actually drawn from battery
        if (active == null) {
            if (!onBatteryLoad) {
                _state.update { it.copy(isLoadActiveNow = false) }
                return
            }
            active = HourlyRecord(
                hourStartMs = nowMs,
                hourEndMs = nowMs,
                completed = false,
                firstSampleMs = nowMs,
                lastSampleMs = nowMs,
                ahUsed = 0.0,
                whUsed = 0.0,
                usedPct = 0.0,
                onBatterySec = 0.0,
                idleOrOffSec = 0.0,
                peakLoadW = drawW,
                minLoadW = if (isActiveDis) drawW else 0.0,
                peakLoadA = drawA,
                activeDisSamples = if (isActiveDis) 1 else 0,
                loadWSum = drawW,
                loadASum = drawA,
                startPackV = r.packV,
                endPackV = r.packV,
                minPackV = r.packV,
                startSocPct = r.socPct,
                endSocPct = r.socPct,
                maxSpreadMv = r.spreadMv,
                spreadHighCellIdx = r.highIndex,
                spreadLowCellIdx = r.lowIndex,
                spreadHighV = r.highV,
                spreadLowV = r.lowV,
                mostDriftedCellIdx = drIdx,
                maxDriftMv = drMv,
                endCells = r.cells,
                endHighCellIdx = r.highIndex,
                endLowCellIdx = r.lowIndex,
                endSpreadMv = r.spreadMv,
                sampleCount = 1,
            )
            _state.update {
                it.copy(
                    activeHourRecord = active,
                    isLoadActiveNow = true,
                )
            }
            storage.saveActiveHourRecord(active)
            lastHourlySaveMs = nowMs
            return
        }

        val dtSec = if (prev != null && nowMs > prev.timestampMs) {
            ((nowMs - prev.timestampMs) / 1000.0).coerceIn(0.0, maxDtSec)
        } else 0.0
        val dischargingStep = prev != null && prev.currentA < -0.15 && onBatteryLoad && dtSec > 0.0

        val nextActive: HourlyRecord
        if (!dischargingStep) {
            // Timer pauses strictly when load is 0 or charging; never completes on wall-clock time.
            // Keep cell position & packV tied strictly to actual battery discharge readings.
            nextActive = if (dtSec > 0.0 && active.sampleCount > 0) {
                active.copy(
                    idleOrOffSec = active.idleOrOffSec + dtSec,
                    lastSampleMs = nowMs,
                )
            } else {
                active
            }
        } else {
            val prevR = prev!!
            val dtHr = dtSec / 3_600.0
            val avgI = (prevR.currentA + r.currentA) / 2.0
            val avgV = (prevR.packV + r.packV) / 2.0
            val addDisAh = -avgI * dtHr
            val addDisWh = -avgI * avgV * dtHr

            val pickSpread = r.spreadMv >= active.maxSpreadMv
            val pickDrift = abs(drMv) >= abs(active.maxDriftMv)
            val nextMinPackV = when {
                active.minPackV <= 0.0 -> r.packV
                r.packV <= 0.0 -> active.minPackV
                else -> min(active.minPackV, r.packV)
            }
            val nextMinLoadW = when {
                !isActiveDis -> active.minLoadW
                active.activeDisSamples == 0 || active.minLoadW <= 0.0 -> drawW
                else -> min(active.minLoadW, drawW)
            }

            if (active.onBatterySec + dtSec >= targetSec) {
                // Split precisely at 3,600.0s (60m 00s) of actual battery load
                hourCompletedNow = true
                val needSec = (targetSec - active.onBatterySec).coerceIn(0.0, dtSec)
                val frac = if (dtSec > 0.0) (needSec / dtSec).coerceIn(0.0, 1.0) else 1.0
                val partAh = addDisAh * frac
                val partWh = addDisWh * frac
                val completionMs = if (frac >= 0.999) nowMs else prevR.timestampMs + (needSec * 1000.0).toLong()
                val finalAh = active.ahUsed + partAh

                val finalized = active.copy(
                    hourEndMs = completionMs,
                    lastSampleMs = completionMs,
                    completed = true,
                    ahUsed = finalAh,
                    whUsed = active.whUsed + partWh,
                    usedPct = (finalAh / capAh) * 100.0,
                    onBatterySec = targetSec,
                    peakLoadW = max(active.peakLoadW, drawW),
                    minLoadW = nextMinLoadW,
                    peakLoadA = max(active.peakLoadA, drawA),
                    activeDisSamples = active.activeDisSamples + (if (isActiveDis) 1 else 0),
                    loadWSum = active.loadWSum + drawW,
                    loadASum = active.loadASum + drawA,
                    startPackV = if (active.startPackV > 0.0) active.startPackV else r.packV,
                    endPackV = r.packV,
                    minPackV = nextMinPackV,
                    endSocPct = r.socPct,
                    maxSpreadMv = if (pickSpread) r.spreadMv else active.maxSpreadMv,
                    spreadHighCellIdx = if (pickSpread) r.highIndex else active.spreadHighCellIdx,
                    spreadLowCellIdx = if (pickSpread) r.lowIndex else active.spreadLowCellIdx,
                    spreadHighV = if (pickSpread) r.highV else active.spreadHighV,
                    spreadLowV = if (pickSpread) r.lowV else active.spreadLowV,
                    mostDriftedCellIdx = if (pickDrift) drIdx else active.mostDriftedCellIdx,
                    maxDriftMv = if (pickDrift) drMv else active.maxDriftMv,
                    endCells = if (r.cells.isNotEmpty()) r.cells else active.endCells,
                    endHighCellIdx = if (r.cells.isNotEmpty()) r.highIndex else active.endHighCellIdx,
                    endLowCellIdx = if (r.cells.isNotEmpty()) r.lowIndex else active.endLowCellIdx,
                    endSpreadMv = if (r.cells.isNotEmpty()) r.spreadMv else active.endSpreadMv,
                    sampleCount = active.sampleCount + 1,
                )
                completed = (listOf(finalized) + completed)
                    .distinctBy { it.hourStartMs }
                    .sortedByDescending { it.hourStartMs }
                    .take(168)

                // Carry exact leftover seconds/Ah/Wh into the next 1-hour-of-battery-load record
                val remSec = (dtSec - needSec).coerceAtLeast(0.0)
                val remAh = (addDisAh - partAh).coerceAtLeast(0.0)
                val remWh = (addDisWh - partWh).coerceAtLeast(0.0)
                nextActive = HourlyRecord(
                    hourStartMs = completionMs,
                    hourEndMs = nowMs,
                    completed = false,
                    firstSampleMs = completionMs,
                    lastSampleMs = nowMs,
                    ahUsed = remAh,
                    whUsed = remWh,
                    usedPct = (remAh / capAh) * 100.0,
                    onBatterySec = remSec,
                    idleOrOffSec = 0.0,
                    peakLoadW = drawW,
                    minLoadW = if (isActiveDis) drawW else 0.0,
                    peakLoadA = drawA,
                    activeDisSamples = if (isActiveDis) 1 else 0,
                    loadWSum = drawW,
                    loadASum = drawA,
                    startPackV = r.packV,
                    endPackV = r.packV,
                    minPackV = r.packV,
                    startSocPct = r.socPct,
                    endSocPct = r.socPct,
                    maxSpreadMv = r.spreadMv,
                    spreadHighCellIdx = r.highIndex,
                    spreadLowCellIdx = r.lowIndex,
                    spreadHighV = r.highV,
                    spreadLowV = r.lowV,
                    mostDriftedCellIdx = drIdx,
                    maxDriftMv = drMv,
                    endCells = r.cells,
                    endHighCellIdx = r.highIndex,
                    endLowCellIdx = r.lowIndex,
                    endSpreadMv = r.spreadMv,
                    sampleCount = 1,
                )
            } else {
                val totalAh = active.ahUsed + addDisAh
                nextActive = active.copy(
                    hourEndMs = nowMs,
                    lastSampleMs = nowMs,
                    ahUsed = totalAh,
                    whUsed = active.whUsed + addDisWh,
                    usedPct = (totalAh / capAh) * 100.0,
                    onBatterySec = active.onBatterySec + dtSec,
                    peakLoadW = max(active.peakLoadW, drawW),
                    minLoadW = nextMinLoadW,
                    peakLoadA = max(active.peakLoadA, drawA),
                    activeDisSamples = active.activeDisSamples + (if (isActiveDis) 1 else 0),
                    loadWSum = active.loadWSum + drawW,
                    loadASum = active.loadASum + drawA,
                    startPackV = if (active.startPackV > 0.0) active.startPackV else r.packV,
                    endPackV = r.packV,
                    minPackV = nextMinPackV,
                    endSocPct = r.socPct,
                    maxSpreadMv = if (pickSpread) r.spreadMv else active.maxSpreadMv,
                    spreadHighCellIdx = if (pickSpread) r.highIndex else active.spreadHighCellIdx,
                    spreadLowCellIdx = if (pickSpread) r.lowIndex else active.spreadLowCellIdx,
                    spreadHighV = if (pickSpread) r.highV else active.spreadHighV,
                    spreadLowV = if (pickSpread) r.lowV else active.spreadLowV,
                    mostDriftedCellIdx = if (pickDrift) drIdx else active.mostDriftedCellIdx,
                    maxDriftMv = if (pickDrift) drMv else active.maxDriftMv,
                    endCells = if (r.cells.isNotEmpty()) r.cells else active.endCells,
                    endHighCellIdx = if (r.cells.isNotEmpty()) r.highIndex else active.endHighCellIdx,
                    endLowCellIdx = if (r.cells.isNotEmpty()) r.lowIndex else active.endLowCellIdx,
                    endSpreadMv = if (r.cells.isNotEmpty()) r.spreadMv else active.endSpreadMv,
                    sampleCount = active.sampleCount + 1,
                )
            }
        }

        _state.update {
            it.copy(
                activeHourRecord = nextActive,
                completedHourRecords = completed,
                isLoadActiveNow = onBatteryLoad,
            )
        }

        if (hourCompletedNow) {
            storage.saveCompletedHourRecords(completed)
            storage.saveActiveHourRecord(nextActive)
            lastHourlySaveMs = nowMs
        } else if (nowMs - lastHourlySaveMs >= 60_000L) {
            lastHourlySaveMs = nowMs
            storage.saveActiveHourRecord(nextActive)
        }
    }

    private fun buildPushSig(r: BmsReading, sev: Severity, connState: String): String =
        "${r.socPct}|${JkProtocol.fmt(r.packV, 2)}|${JkProtocol.fmt(r.currentA, 1)}|${JkProtocol.fmt(r.spreadMv, 0)}|${sev.name}|$connState|${r.chargeOn}|${r.dischargeOn}|${r.balanceActive}"

    fun setRemoteIntervalSec(sec: Int) {
        val safe = if (sec in listOf(2, 5, 10, 15, 30, 60, 120, 300)) sec else 2
        val cur = _state.value
        storage.saveRemoteConfig(
            BmsStorage.RemoteConfig(
                cur.remoteMode, cur.remoteHostId, remoteHostSeq, cur.remoteWatchId, safe,
                cur.remoteHourlyNotifEnabled, cur.remoteLastHourlyNotifMs,
            ),
        )
        lastRemotePullMs = 0L
        lastRemotePushMs = 0L
        _state.update { it.copy(remoteIntervalSec = safe) }
    }

    private fun saveRemoteHourlyState(enabled: Boolean, lastMs: Long) {
        val cur = _state.value
        storage.saveRemoteConfig(
            BmsStorage.RemoteConfig(
                cur.remoteMode, cur.remoteHostId, remoteHostSeq, cur.remoteWatchId, cur.remoteIntervalSec,
                enabled, lastMs,
            ),
        )
        _state.update { it.copy(remoteHourlyNotifEnabled = enabled, remoteLastHourlyNotifMs = lastMs) }
    }

    fun setRemoteHourlyNotif(enabled: Boolean) {
        val cur = _state.value
        val nextLast = if (enabled && cur.remoteLastHourlyNotifMs == 0L) System.currentTimeMillis() else cur.remoteLastHourlyNotifMs
        saveRemoteHourlyState(enabled, nextLast)
    }

    fun sendRemoteHourlyReportNow(): Boolean {
        val s = _state.value
        if (s.reading == null) return false
        dispatchRemoteHourlyNotification(s, System.currentTimeMillis())
        return true
    }

    private fun dispatchRemoteHourlyNotification(s: BmsUiState, now: Long) {
        val r = s.reading ?: return
        val cfg = s.settings
        val (ringRem, ringCap) = JkProtocol.resolveRingAh(r, cfg.capacityAh)
        val nomV = JkProtocol.nominalPackVoltage(cfg.cellCount, cfg.ovp)
        val storedKwh = (ringRem * nomV) / 1000.0
        val vPctLow = JkProtocol.estimateSocPctFromCellV(r.lowV, cfg.uvp, cfg.ovp)
        val vEstAh = (vPctLow / 100.0) * cfg.capacityAh
        val eqCycles = s.lifetime.ahOut / max(1.0, cfg.capacityAh)
        val cycCount = max(r.cycles.toInt(), kotlin.math.floor(eqCycles).toInt())
        val ratedCycles = s.identity.ratedCycles.coerceAtLeast(500)
        val (sohVal, sohSrc) = JkProtocol.resolveSohPct(r, s.capTests, cfg.capacityAh, cycCount, ratedCycles)
        val maxDrift = s.cellDriftSec.maxByOrNull { it.value }
        val driftLine = if (maxDrift != null && maxDrift.value >= 1.0) {
            " · Max Drift C${maxDrift.key + 1}: ${JkProtocol.formatDriftTime(maxDrift.value)}"
        } else ""
        val irNow = when {
            s.remoteMode == "viewer" && s.remoteCellIr.any { it > 0.02 } ->
                s.remoteCellIr.filter { it > 0.02 }.average()
            else -> s.dcirMohm
        }
        val lines = mutableListOf(
            "SOC: ${r.socPct}% (${JkProtocol.fmt(ringRem, 0)}/${JkProtocol.fmt(ringCap, 0)} Ah · ${JkProtocol.fmt(storedKwh, 2)} kWh)",
            "Pack: ${JkProtocol.fmt(r.packV, 2)}V | ${if (r.currentA >= 0) "+" else ""}${JkProtocol.fmt(r.currentA, 1)}A | ${if (r.powerW >= 0) "+" else ""}${JkProtocol.fmt(r.powerW, 0)}W · ${s.etaText}",
            "SoH: ${sohVal}% ($sohSrc) · Cyc $cycCount/$ratedCycles · V Est: ${JkProtocol.fmt(vEstAh, 0)}Ah (${JkProtocol.fmt(vPctLow, 0)}%)",
            "Cells: ${JkProtocol.fmt(r.lowV, 3)}–${JkProtocol.fmt(r.highV, 3)}V (Δ${JkProtocol.fmt(r.spreadMv / 1000.0, 3)}V)$driftLine",
            "Temps: T1 ${JkProtocol.fmt(r.temp1C, 1)}° / T2 ${JkProtocol.fmt(r.temp2C, 1)}° / MOS ${JkProtocol.fmt(r.tempMosC, 1)}°C · BAL ${if (r.balanceActive) "${JkProtocol.fmt(abs(r.balanceA), 2)}A" else "Idle"}",
        )
        if (s.usage24h.pts > 0) {
            lines.add("24h: ${JkProtocol.fmt(s.usage24h.whOut24 / 1000.0, 2)} kWh out / ${JkProtocol.fmt(s.usage24h.whIn24 / 1000.0, 2)} kWh in")
        }
        if (irNow != null && irNow > 0.0) {
            lines.add("IR: ${JkProtocol.fmt(irNow, 2)} mΩ")
        }
        if (s.warnings.isNotEmpty()) {
            lines.add("Warnings: ${s.warnings.joinToString(" · ") { it.title }}")
        }
        val epR = epever.state.value.reading
        if (epR != null) {
            val pvTxt = epR.pvPower?.let { "${JkProtocol.fmt(it, 0)}W" } ?: "–"
            val pvKwh = epR.pvTodayKwh?.let { " (${JkProtocol.fmt(it, 2)}kWh)" } ?: ""
            val grTxt = epR.gridPower?.let { "${JkProtocol.fmt(it, 0)}W" } ?: "–"
            val ldTxt = epR.loadPower?.let { "${JkProtocol.fmt(it, 0)}W" } ?: "–"
            lines.add("Inverter: PV $pvTxt$pvKwh · Grid $grTxt · Load $ldTxt")
        }
        val title = "JK BMS Hourly · ${r.socPct}% · ${JkProtocol.fmt(r.packV, 2)}V"
        val body = lines.joinToString("\n")
        pushHourlyRemoteNotification(title, body)
        recordAlert(Severity.OK, title, body)
        saveRemoteHourlyState(s.remoteHourlyNotifEnabled, now)
    }

    fun testRemoteConnection() {
        val cur = _state.value
        val targetId = when (cur.remoteMode) {
            "viewer" -> cur.remoteWatchId.ifBlank { cur.remoteHostId }
            else -> cur.remoteHostId.ifBlank { cur.remoteWatchId }
        }
        _state.update { it.copy(remoteDiag = "Checking cloud…") }
        CloudSync.probeStreamAsync(targetId) { _, _, note ->
            _state.update { it.copy(remoteDiag = note) }
        }
    }

    private fun pullRemoteNow(rawWatchId: String) {
        val watchId = CloudSync.normalizeStreamId(rawWatchId)
        if (!CloudSync.isValidStreamId(watchId) || remotePullInFlight) return
        val nowReq = System.currentTimeMillis()
        lastRemotePullMs = nowReq
        remotePullInFlight = true
        CloudSync.fetchSnapshotAsync(watchId) { snap, msg ->
            remotePullInFlight = false
            val nowLocal = System.currentTimeMillis()
            if (snap != null) {
                val advanced = snap.seq > lastRemoteSeenSeq || lastRemoteSeenSeq < 0L
                if (advanced) {
                    val firstSight = lastRemoteSeenSeq < 0L
                    lastRemoteSeenSeq = snap.seq
                    lastRemoteChangeLocalMs = if (firstSight && snap.updatedAtMs > 0L && abs(nowLocal - snap.updatedAtMs) > 60_000L && nowLocal > snap.updatedAtMs) {
                        snap.updatedAtMs
                    } else {
                        nowLocal
                    }
                }
                val age = if (lastRemoteChangeLocalMs > 0L) max(0L, (nowLocal - lastRemoteChangeLocalMs) / 1000L) else 0L
                val staleLimit = max(20L, (_state.value.remoteIntervalSec.toLong()) * 6L)
                val isStale = age > staleLimit
                val mergedSettings = _state.value.settings.copy(
                    cellCount = snap.cellCount,
                    capacityAh = snap.capacityAh,
                    ovp = snap.ovp,
                    uvp = snap.uvp,
                )
                val cells = JkProtocol.evaluateCells(
                    snap.reading,
                    mergedSettings,
                    emptyMap(),
                    hiCounts,
                    loCounts,
                    remoteCellIr = snap.cellIr.takeIf { it.isNotEmpty() },
                )
                val warnPair = JkProtocol.evaluateWarnings(snap.reading, mergedSettings, cells)
                lastRxMs = lastRemoteChangeLocalMs.takeIf { it > 0L } ?: nowLocal
                val todayKey = JkProtocol.todayKey()
                _state.update { cur ->
                    if (cur.remoteMode != "viewer") cur
                    else cur.copy(
                        connState = if (isStale) "Remote (Stale)" else "Remote",
                        deviceName = snap.deviceName,
                        reading = snap.reading,
                        isSavedSnapshot = isStale,
                        settings = mergedSettings,
                        cells = cells,
                        cellDriftSec = if (snap.cellDriftSec.isNotEmpty()) snap.cellDriftSec else cur.cellDriftSec,
                        warnings = warnPair.first,
                        severity = if (snap.severity == Severity.CRITICAL) Severity.CRITICAL else warnPair.second,
                        etaText = snap.etaText,
                        powerHistory = (cur.powerHistory + snap.reading.powerW).takeLast(90),
                        lastRxMs = lastRxMs,
                        lastRxAgeSec = age,
                        remoteStatus = if (isStale) "STALE (${age}s)" else "LIVE (${age}s)",
                        remoteLastSyncMs = nowLocal,
                        remoteSeq = snap.seq,
                        remoteDiag = "OK · #${snap.seq} · ${cur.remoteIntervalSec}s poll",
                        remoteHostPlatform = snap.hostPlatform,
                        remoteWarningSummary = snap.warningSummary,
                        remoteIrSamples = snap.irSamples,
                        remoteCellIr = snap.cellIr,
                        days = snap.todayDay?.let { mapOf(todayKey to it) } ?: cur.days,
                        sessionAhIn = snap.sessionAhIn,
                        sessionAhOut = snap.sessionAhOut,
                        fullCycleDrawnAh = snap.fullCycleDrawnAh,
                        usage24h = snap.usage24h ?: cur.usage24h,
                        actual = snap.actual ?: cur.actual,
                        lifetime = snap.lifetime ?: cur.lifetime,
                        deviceInfo = snap.deviceInfo ?: cur.deviceInfo,
                        identity = snap.identity ?: cur.identity,
                        dcirMohm = snap.dcirMohm ?: cur.dcirMohm,
                        irEvents = if (snap.irEvents > 0) snap.irEvents else cur.irEvents,
                        statusNote = "Watching ${snap.deviceName} remotely (${snap.hostPlatform}).",
                    )
                }
                if (advanced && !isStale) {
                    updateClockHourRecord(snap.reading, maxDtHr = 0.25)
                }
                rememberSavedRemoteDevice(watchId, snap.deviceName.ifBlank { "JK BMS" })
            } else {
                _state.update { cur ->
                    if (cur.remoteMode != "viewer") cur
                    else cur.copy(remoteStatus = msg, remoteDiag = msg)
                }
            }
        }
    }

    private fun rememberSavedRemoteDevice(streamId: String, label: String) {
        val cleanId = CloudSync.normalizeStreamId(streamId)
        if (!CloudSync.isValidStreamId(cleanId)) return
        val cleanLabel = label.ifBlank { "JK BMS" }.take(48)
        val now = System.currentTimeMillis()
        val existingList = _state.value.savedRemoteDevices
        val head = existingList.firstOrNull()
        if (head != null && head.streamId == cleanId && head.label == cleanLabel && now - head.lastUsedMs < 300_000L) {
            return
        }
        val updated = (listOf(SavedRemoteDevice(cleanId, cleanLabel, now)) +
            existingList.filterNot { it.streamId == cleanId })
            .take(10)
        storage.saveSavedRemoteDevices(updated)
        _state.update { it.copy(savedRemoteDevices = updated) }
    }

    fun removeSavedRemoteDevice(streamId: String) {
        val updated = _state.value.savedRemoteDevices.filterNot { it.streamId == streamId }
        storage.saveSavedRemoteDevices(updated)
        _state.update { it.copy(savedRemoteDevices = updated) }
    }

    fun generateOrRefreshPairingPin(forceNew: Boolean = false, retriesLeft: Int = 2) {
        val cur = _state.value
        val hostId = if (CloudSync.isValidStreamId(cur.remoteHostId)) cur.remoteHostId else CloudSync.generateStreamId()
        val devName = cur.deviceName.ifBlank { "JK BMS" }
        val now = System.currentTimeMillis()
        val pin = if (!forceNew && cur.remotePin.length == 6 && cur.remotePinExpiresAtMs > now + 120_000L) {
            cur.remotePin
        } else {
            CloudSync.generatePin()
        }
        _state.update { it.copy(remotePinStatus = "Creating PIN…") }
        CloudSync.publishPairingPinAsync(pin, hostId, devName) { ok, publishedPin, expMs, msg ->
            if (ok) {
                storage.saveRemotePin(publishedPin, expMs)
                _state.update {
                    it.copy(
                        remotePin = publishedPin,
                        remotePinExpiresAtMs = expMs,
                        remotePinStatus = msg,
                    )
                }
            } else if (retriesLeft > 0 && msg.contains("403")) {
                generateOrRefreshPairingPin(forceNew = true, retriesLeft = retriesLeft - 1)
            } else {
                _state.update { it.copy(remotePinStatus = "PIN error: $msg") }
            }
        }
    }

    fun startRemoteHost() {
        val cur = _state.value
        val hostId = if (CloudSync.isValidStreamId(cur.remoteHostId)) cur.remoteHostId else CloudSync.generateStreamId()
        lastRemotePushMs = 0L
        lastPushedSig = ""
        storage.saveRemoteConfig(
            BmsStorage.RemoteConfig(
                "host", hostId, remoteHostSeq, cur.remoteWatchId, cur.remoteIntervalSec,
                cur.remoteHourlyNotifEnabled, cur.remoteLastHourlyNotifMs,
            ),
        )
        _state.update {
            it.copy(
                remoteMode = "host",
                remoteHostId = hostId,
                remoteStatus = if (it.reading != null) "Publishing…" else "Waiting for BMS",
                remoteDiag = if (it.reading != null) "Sending first snapshot…" else "Connect JK BMS over Bluetooth to publish",
            )
        }
        generateOrRefreshPairingPin(forceNew = false)
        cur.reading?.let { r ->
            pushRemoteNow(
                hostId, r, cur.settings, cur.warnings, cur.severity, cur.etaText,
                cur.deviceName, cur.connState, buildPushSig(r, cur.severity, cur.connState),
            )
        }
    }

    fun startRemoteWatch(rawInput: String, onResolved: ((Boolean, String) -> Unit)? = null): Boolean {
        val trimmed = rawInput.trim()
        if (CloudSync.isValidPin(trimmed)) {
            val pin = CloudSync.normalizePin(trimmed)
            _state.update {
                it.copy(
                    remoteStatus = "Looking up PIN…",
                    remoteDiag = "Resolving PIN ${CloudSync.formatPin(pin)}…",
                )
            }
            CloudSync.resolvePairingPinAsync(pin) { streamId, devName, msg ->
                if (streamId != null) {
                    rememberSavedRemoteDevice(streamId, devName.ifBlank { "JK BMS" })
                    startRemoteWatchStream(streamId)
                    onResolved?.invoke(true, "Connected to ${devName.ifBlank { "JK BMS" }}")
                } else {
                    _state.update {
                        it.copy(
                            remoteStatus = msg,
                            remoteDiag = msg,
                        )
                    }
                    onResolved?.invoke(false, msg)
                }
            }
            return true
        }
        val code = CloudSync.normalizeStreamId(trimmed)
        if (!CloudSync.isValidStreamId(code)) {
            val err = "Enter a 6-digit PIN, code (jk-...), or share link"
            _state.update { it.copy(remoteStatus = "Invalid code", remoteDiag = err) }
            onResolved?.invoke(false, err)
            return false
        }
        startRemoteWatchStream(code)
        onResolved?.invoke(true, "Watching remote BMS…")
        return true
    }

    private fun startRemoteWatchStream(code: String) {
        disconnectUser()
        lastRemotePullMs = 0L
        lastRemoteSeenSeq = -1L
        lastRemoteChangeLocalMs = 0L
        val cur = _state.value
        val hostId = cur.remoteHostId.ifBlank { CloudSync.generateStreamId() }
        val startHourlyMs = if (cur.remoteLastHourlyNotifMs > 0L) cur.remoteLastHourlyNotifMs else System.currentTimeMillis()
        storage.saveRemoteConfig(
            BmsStorage.RemoteConfig(
                "viewer", hostId, remoteHostSeq, code, cur.remoteIntervalSec,
                cur.remoteHourlyNotifEnabled, startHourlyMs,
            ),
        )
        _state.update {
            it.copy(
                connState = "Remote",
                remoteMode = "viewer",
                remoteHostId = hostId,
                remoteWatchId = code,
                remoteStatus = "Connecting…",
                remoteDiag = "Fetching ${code.take(9)}…",
                statusNote = "Connecting to remote battery stream…",
            )
        }
        promoteToForeground()
        pullRemoteNow(code)
    }

    fun stopRemote() {
        val cur = _state.value
        val hostId = cur.remoteHostId.ifBlank { CloudSync.generateStreamId() }
        lastRemoteSeenSeq = -1L
        lastRemoteChangeLocalMs = 0L
        lastPushedSig = ""
        storage.saveRemoteConfig(
            BmsStorage.RemoteConfig(
                "off", hostId, remoteHostSeq, cur.remoteWatchId, cur.remoteIntervalSec,
                cur.remoteHourlyNotifEnabled, cur.remoteLastHourlyNotifMs,
            ),
        )
        _state.update {
            it.copy(
                remoteMode = "off",
                remoteStatus = "Off",
                remoteDiag = "",
                connState = if (gatt != null) "Connected" else "Disconnected",
            )
        }
    }

    private fun pushRemoteNow(
        hostId: String,
        r: BmsReading,
        cfg: BmsSettings,
        warnings: List<ProtectionWarning>,
        sev: Severity,
        eta: String,
        devName: String,
        connState: String,
        sig: String = "",
        isRetry403: Boolean = false,
    ) {
        val nowSec = System.currentTimeMillis() / 1_000L
        remoteHostSeq = if (isRetry403) max(remoteHostSeq + 60L, nowSec + 60L) else max(remoteHostSeq + 1L, nowSec)
        val seq = remoteHostSeq
        val curInterval = _state.value.remoteIntervalSec
        val curState = _state.value
        storage.saveRemoteConfig(
            BmsStorage.RemoteConfig(
                "host", hostId, seq, curState.remoteWatchId, curInterval,
                curState.remoteHourlyNotifEnabled, curState.remoteLastHourlyNotifMs,
            ),
        )
        val extrasJson = CloudSync.buildExtrasJson(_state.value)
        remotePushInFlight = true
        CloudSync.publishSnapshotAsync(
            streamId = hostId,
            seq = seq,
            deviceName = devName.ifBlank { "JK BMS" },
            r = r,
            s = cfg,
            warnings = warnings,
            severity = sev,
            etaText = eta,
            connState = connState,
            extrasJson = extrasJson,
        ) { ok, msg ->
            remotePushInFlight = false
            if (!ok && !isRetry403 && msg.contains("403")) {
                pushRemoteNow(hostId, r, cfg, warnings, sev, eta, devName, connState, sig, isRetry403 = true)
                return@publishSnapshotAsync
            }
            if (ok && sig.isNotEmpty()) lastPushedSig = sig
            _state.update { cur ->
                if (cur.remoteMode != "host") cur
                else cur.copy(
                    remoteStatus = if (ok) "Live" else "Retry: $msg",
                    remoteLastSyncMs = if (ok) System.currentTimeMillis() else cur.remoteLastSyncMs,
                    remoteSeq = if (ok) seq else cur.remoteSeq,
                    remoteDiag = if (ok) "Published #$seq (${cur.remoteIntervalSec}s)" else msg,
                )
            }
        }
    }

    fun exportCsvString(): String =
        storage.exportCsv(_state.value.logSamples, _state.value.settings.cellCount)

    fun exportBackupJsonString(): String = storage.exportBackupJson(_state.value)

    fun sendTestAlert() {
        val s = _state.value
        if (s.notify.systemNotify) {
            pushAlertNotification("JK BMS Test Alert", "Native Android protection alert channel is working.", Severity.OK)
        }
        if (s.notify.soundAlert) playTone(critical = false)
        recordAlert(Severity.OK, "Test notification triggered", "Verified local notification and alert routing.")
        if (s.notify.mode != "none") {
            _state.update { it.copy(reportStatus = "Routing…") }
            AlertRouter.sendExternalAsync(s.notify, "JK BMS Monitor test alert.", ::appendDiag) { ok, msg ->
                _state.update { it.copy(reportStatus = if (ok) "Sent OK" else "Failed: $msg") }
            }
        } else {
            _state.update { it.copy(reportStatus = "Local alert fired") }
        }
    }

    fun sendReportNow() {
        val s = _state.value
        val r = s.reading ?: run {
            _state.update { it.copy(reportStatus = "Connect BMS first") }
            return
        }
        if (s.notify.mode == "none") {
            _state.update { it.copy(reportStatus = "Enable Telegram or WhatsApp first") }
            return
        }
        lastSentMs = System.currentTimeMillis()
        _state.update { it.copy(reportStatus = "Routing…") }
        val report = JkProtocol.formatStatusReport(r, s.cells, s.etaText, s.usage24h, s.dcirMohm, "now", s.settings.ovp)
        AlertRouter.sendExternalAsync(s.notify, report, ::appendDiag) { ok, msg ->
            _state.update { it.copy(reportStatus = if (ok) "Report Sent" else "Failed: $msg") }
        }
    }

    // ---- BLE Scanning & Connection ----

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
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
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
        storage.saveLastDevice(address, name)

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
        reconnectAttempt = 0
        releaseWakeLock()
        handler.removeCallbacks(reconnectRunnable)
        persistAll()
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Throwable) {
        }
        gatt = null
        txChar = null
        _state.update {
            it.copy(
                connState = "Disconnected",
                reconnectAttempt = 0,
                isSavedSnapshot = it.reading != null,
                statusNote = "Disconnected.",
            )
        }
        updateStatusNotification("Disconnected")
    }

    private fun scheduleReconnect() {
        if (userDisconnected || reconnectAddr == null) return
        reconnectAttempt++
        val delayMs = when {
            reconnectAttempt <= 1 -> 3_000L
            reconnectAttempt == 2 -> 6_000L
            reconnectAttempt == 3 -> 12_000L
            reconnectAttempt == 4 -> 20_000L
            else -> 30_000L
        }
        _state.update { it.copy(reconnectAttempt = reconnectAttempt) }
        handler.removeCallbacks(reconnectRunnable)
        handler.postDelayed(reconnectRunnable, delayMs)
    }

    @Synchronized
    private fun startDiscoveryOnce(g: BluetoothGatt) {
        if (discoveryStarted || gatt !== g) return
        discoveryStarted = true
        try {
            g.discoverServices()
        } catch (_: Throwable) {
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                reconnectAttempt = 0
                discoveryStarted = false
                acquireWakeLock()
                _state.update {
                    it.copy(
                        connState = "Discovering",
                        reconnectAttempt = 0,
                        statusNote = "Negotiating MTU & services…",
                    )
                }
                val mtuOk = try { g.requestMtu(512) } catch (_: Throwable) { false }
                if (!mtuOk) {
                    startDiscoveryOnce(g)
                } else {
                    handler.postDelayed({ if (gatt === g) startDiscoveryOnce(g) }, 1_500L)
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                discoveryStarted = false
                txChar = null
                try { g.close() } catch (_: Throwable) {}
                if (gatt === g) gatt = null
                persistAll()
                val note = if (userDisconnected) "Disconnected" else "Link lost — auto-reconnecting…"
                _state.update {
                    it.copy(
                        connState = if (userDisconnected) "Disconnected" else "Retrying",
                        isSavedSnapshot = it.reading != null,
                        statusNote = note,
                    )
                }
                updateStatusNotification(note)
                if (!userDisconnected) {
                    if (lostAtMs == 0L) {
                        lostAtMs = System.currentTimeMillis()
                        recordAlert(Severity.WARN, "BMS disconnected", "Bluetooth link lost. Retrying automatically.")
                        if (_state.value.notify.systemNotify) {
                            pushAlertNotification("JK BMS Disconnected", "Bluetooth dropped. Retrying automatically.", Severity.WARN)
                        }
                        if (_state.value.notify.soundAlert) playTone(critical = false)
                        if (_state.value.notify.mode != "none") {
                            AlertRouter.sendExternalAsync(_state.value.notify, "BMS disconnected. Retrying…", ::appendDiag)
                        }
                    }
                    scheduleReconnect()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SERVICE_UUID) ?: run {
                _state.update { it.copy(connState = "Failed", statusNote = "0xFFE0 BLE service not found.") }
                g.disconnect(); return
            }
            val ch = svc.getCharacteristic(CHAR_UUID) ?: run {
                _state.update { it.copy(connState = "Failed", statusNote = "0xFFE1 BLE characteristic not found.") }
                g.disconnect(); return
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
            if (lostAtMs > 0L) {
                lostAtMs = 0L
                recordAlert(Severity.OK, "BMS reconnected", "Resumed live read-only stream.")
                if (_state.value.notify.systemNotify) {
                    pushAlertNotification("JK BMS Reconnected", "Live battery telemetry resumed.", Severity.OK)
                }
                if (_state.value.notify.mode != "none") {
                    AlertRouter.sendExternalAsync(_state.value.notify, "BMS reconnected.", ::appendDiag)
                }
            }
            _state.update {
                it.copy(
                    connState = "Connected",
                    isSavedSnapshot = false,
                    statusNote = "Live read-only stream active (${it.deviceName})",
                )
            }
            handler.postDelayed({ sendReadOnly(0x97.toByte()) }, 400L)
            handler.postDelayed({ sendReadOnly(0x96.toByte()) }, 900L)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            _state.update { it.copy(negotiatedMtu = mtu) }
            startDiscoveryOnce(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            handler.postDelayed({ sendReadOnly(0x97.toByte()) }, 150L)
            handler.postDelayed({ sendReadOnly(0x96.toByte()) }, 500L)
        }

        @Deprecated("Deprecated on API 33+")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = ch.value ?: return
            onBytesReceived(value)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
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

    private fun findFrameHeader(buf: List<Byte>): Int {
        for (i in 0..buf.size - 4) {
            if ((buf[i].toInt() and 0xFF) == 0x55 &&
                (buf[i + 1].toInt() and 0xFF) == 0xAA &&
                (buf[i + 2].toInt() and 0xFF) == 0xEB &&
                (buf[i + 3].toInt() and 0xFF) == 0x90
            ) {
                return i
            }
        }
        return -1
    }

    private fun onBytesReceived(bytes: ByteArray) {
        rxBuf.addAll(bytes.toList())
        if (rxBuf.size > 1200) {
            rxBuf.subList(0, rxBuf.size - 600).clear()
        }
        while (rxBuf.size >= 300) {
            val start = findFrameHeader(rxBuf)
            if (start < 0) {
                if (rxBuf.size > 3) rxBuf.subList(0, rxBuf.size - 3).clear()
                return
            }
            if (start > 0) {
                rxBuf.subList(0, start).clear()
            }
            if (rxBuf.size < 300) return

            val frame = rxBuf.take(300).toByteArray()
            rxBuf.subList(0, 300).clear()

            if (!JkProtocol.verifyFrameChecksum(frame)) {
                framesBad++
                _state.update { it.copy(framesBad = framesBad) }
                continue
            }

            framesOk++
            val now = System.currentTimeMillis()
            lastRxMs = now
            val type = frame[4].toInt() and 0xFF
            val hex = JkProtocol.toHex(frame)

            when (type) {
                1 -> {
                    frame01Count++
                    val ls = JkProtocol.parseLiveSettings(frame, _state.value.settings.layout)
                    storage.saveLiveSettings(ls)
                    _state.update {
                        it.copy(
                            liveSettings = ls,
                            rawHexFrame01 = hex,
                            frame01Count = frame01Count,
                            lastRxMs = now,
                            lastRxAgeSec = 0L,
                            framesOk = framesOk,
                        )
                    }
                }
                2 -> {
                    frame02Count++
                    val r = JkProtocol.decodeTelemetry(frame, _state.value.settings)
                    _state.update {
                        it.copy(
                            framesOk = framesOk,
                            frame02Count = frame02Count,
                            lastRxAgeSec = 0L,
                        )
                    }
                    processReading(r, hex)
                }
                3 -> {
                    frame03Count++
                    val info = JkProtocol.parseDeviceInfo(frame)
                    storage.saveDeviceInfo(info)
                    _state.update {
                        it.copy(
                            deviceInfo = info,
                            rawHexFrame03 = hex,
                            frame03Count = frame03Count,
                            lastRxMs = now,
                            lastRxAgeSec = 0L,
                            framesOk = framesOk,
                        )
                    }
                }
            }
        }
    }

    private fun processReading(r: BmsReading, hex: String) {
        val s = _state.value
        val cfg = s.settings
        val n = s.notify
        val prev = prevReading
        val prev2 = prev2Reading
        val dk = JkProtocol.todayKey(r.timestampMs)

        // Daily record
        val daysMap = s.days.toMutableMap()
        val curDay = daysMap[dk] ?: DayRecord()
        var ai = curDay.ai; var ao = curDay.ao; var wi = curDay.wi; var wo = curDay.wo
        var jump = curDay.jump; var irMax = curDay.irMax
        var sessIn = s.sessionAhIn; var sessOut = s.sessionAhOut

        // IR step capture
        var irMap = s.irDays
        var nextDcir = s.dcirMohm
        var nextIrEvents = s.irEvents

        // Capacity test tracking
        var capList = s.capTests

        if (prev != null) {
            val dtHr = ((r.timestampMs - prev.timestampMs) / 3_600_000.0).coerceIn(0.0, 0.005)
            val avgI = (prev.currentA + r.currentA) / 2.0
            val avgV = (prev.packV + r.packV) / 2.0
            if (dtHr > 0.0) {
                if (avgI > 0.15) {
                    val ah = avgI * dtHr
                    ai += ah; wi += ah * avgV; sessIn += ah
                } else if (avgI < -0.15) {
                    val ah = -avgI * dtHr
                    ao += ah; wo += ah * avgV; sessOut += ah
                }
                fullCycleDrawn?.let { drawn ->
                    if (abs(avgI) > 0.15) {
                        fullCycleDrawn = drawn - avgI * dtHr
                    }
                    fullCycleSamples++
                    fullCycleTempSum += r.temp1C
                    fullCycleCurSum += avgI
                }
            }
            if (abs(r.socPct - prev.socPct) >= 5) jump++

            if (prev2 != null) {
                val stepThresh = max(20.0, cfg.irStepA)
                val dtAB = prev.timestampMs - prev2.timestampMs
                val dtBR = r.timestampMs - prev.timestampMs
                val dtAR = r.timestampMs - prev2.timestampMs
                val diAB = prev.currentA - prev2.currentA
                val diAR = r.currentA - prev2.currentA

                // Case 1: clean 1-frame step (prev2 -> prev) with steady plateau at r
                val steadyStep = dtAB in 1L..7999L &&
                    dtBR in 0L..7999L &&
                    abs(diAB) >= stepThresh &&
                    abs(r.currentA - prev.currentA) <= max(4.0, abs(diAB) * 0.15)

                // Case 2: 2-frame ramp step (prev2 -> prev -> r where prev is mid-transition)
                val rampStep = !steadyStep &&
                    dtAB > 0L && dtBR > 0L && dtAR < 10_000L &&
                    abs(diAR) >= stepThresh &&
                    (prev.currentA - prev2.currentA) * (r.currentA - prev.currentA) >= 0.0

                // Skip when balancer is active so sense-lead drop (I_bal * R_wire) does not corrupt cell IR
                val balancerQuiet = !prev2.balanceActive && !prev.balanceActive && !r.balanceActive

                if (balancerQuiet && (steadyStep || rampStep)) {
                    val endR = if (steadyStep) prev else r
                    val di = if (steadyStep) diAB else diAR
                    // Algebraically identical to discharge-positive R = (V1 - V2) / (I2 - I1)
                    val inst = (abs((endR.packV - prev2.packV) / di) / max(1, cfg.cellCount)) * 1000.0
                    if (inst.isFinite() && inst in 0.02..8.0) {
                        val tf = (1.0 + 0.02 * (25.0 - endR.temp1C)).coerceIn(0.75, 1.8)
                        var validCells = 0
                        val sample = endR.cells.mapIndexed { j, v ->
                            val aV = prev2.cells.getOrNull(j)
                            if (aV == null || abs(v - aV) < 0.0015) -1.0
                            else {
                                val rc = ((v - aV) / di) * 1000.0 / tf
                                if (rc.isFinite() && rc in 0.02..8.0) {
                                    validCells++
                                    rc
                                } else -1.0
                            }
                        }
                        val minReq = max(1, (endR.cells.size * 3 + 3) / 4) // >= 75% valid cells
                        if (validCells >= minReq) {
                            nextDcir = if (nextDcir != null) nextDcir * 0.85 + inst * 0.15 else inst
                            nextIrEvents++
                            irMax = max(irMax, inst)
                            val existing = irMap[dk] ?: IrDayRecord()
                            val updatedSamples = (existing.samples + listOf(sample)).takeLast(60)
                            val mutIr = irMap.toMutableMap()
                            mutIr[dk] = IrDayRecord(existing.n + 1, updatedSamples)
                            irMap = mutIr
                        }
                    }
                }
            }
        }

        daysMap[dk] = DayRecord(
            n = curDay.n + 1, ai = ai, ao = ao, wi = wi, wo = wo,
            sp = max(curDay.sp, r.spreadMv), hi = max(curDay.hi, r.highV),
            lo = min(curDay.lo, r.lowV), pk = max(curDay.pk, abs(r.powerW)),
            tm = max(curDay.tm, r.maxTempC), jump = jump, irMax = irMax,
        )

        hiCounts[r.highIndex] = (hiCounts[r.highIndex] ?: 0) + 1
        loCounts[r.lowIndex] = (loCounts[r.lowIndex] ?: 0) + 1

        // Per-cell cumulative drift duration tracking (seconds above driftWarnMv threshold)
        val cellDriftMap = s.cellDriftSec.toMutableMap()
        if (prev != null) {
            val dtSecDrift = ((r.timestampMs - prev.timestampMs) / 1000.0).coerceIn(0.0, 30.0)
            if (dtSecDrift > 0.0) {
                val avgV = r.avgCellV
                r.cells.forEachIndexed { idx, v ->
                    if (abs(v - avgV) * 1000.0 >= cfg.driftWarnMv) {
                        cellDriftMap[idx] = (cellDriftMap[idx] ?: 0.0) + dtSecDrift
                    }
                }
            }
        }

        if (r.highV >= cfg.ovp - 0.015 && abs(r.currentA) < 2.0) {
            fullCycleDrawn = 0.0; fullCycleSamples = 0; fullCycleTempSum = 0.0; fullCycleCurSum = 0.0
        } else if (fullCycleDrawn != null && r.currentA < -1.0 && r.lowV <= cfg.uvp + 0.03 &&
            (fullCycleDrawn ?: 0.0) in (cfg.capacityAh * 0.65)..(cfg.capacityAh * 1.12) && fullCycleSamples > 0
        ) {
            val rec = CapacityTestRecord(
                timestampMs = r.timestampMs,
                ah = fullCycleDrawn ?: 0.0,
                avgTempC = fullCycleTempSum / fullCycleSamples,
                avgCurrentA = fullCycleCurSum / fullCycleSamples,
            )
            capList = capList + rec
            storage.saveCapTests(capList)
            fullCycleDrawn = null
        }

        // Lifetime stats (trapezoidal integration with shunt noise deadband)
        var lf = s.lifetime
        if (prev != null) {
            val ds = ((r.timestampMs - prev.timestampMs) / 1000.0).coerceIn(0.0, 15.0)
            if (ds > 0.0) {
                val avgI = (prev.currentA + r.currentA) / 2.0
                val avgV = (prev.packV + r.packV) / 2.0
                val dHr = ds / 3600.0
                lf = lf.copy(
                    connSec = lf.connSec + ds,
                    firstMs = if (lf.firstMs == 0L) prev.timestampMs else lf.firstMs,
                    chgSec = lf.chgSec + if (avgI > 0.5) ds else 0.0,
                    disSec = lf.disSec + if (avgI < -0.5) ds else 0.0,
                    idleSec = lf.idleSec + if (abs(avgI) <= 0.5) ds else 0.0,
                    ahIn = lf.ahIn + if (avgI > 0.15) avgI * dHr else 0.0,
                    whIn = lf.whIn + if (avgI > 0.15) avgI * avgV * dHr else 0.0,
                    ahOut = lf.ahOut + if (avgI < -0.15) -avgI * dHr else 0.0,
                    whOut = lf.whOut + if (avgI < -0.15) -avgI * avgV * dHr else 0.0,
                )
            }
        }

        // BMS tcap history (every 5 min)
        if (r.totalCapAh > 0 && r.totalCapAh < 1e7) {
            val lastT = tcapHist.lastOrNull()?.timestampMs ?: 0L
            if (tcapHist.isEmpty() || r.timestampMs - lastT > 300_000L) {
                tcapHist.add(TcapSample(r.timestampMs, r.totalCapAh, r.packV))
                if (tcapHist.size > 600) {
                    val cut48 = r.timestampMs - 172_800_000L
                    tcapHist = tcapHist.filter { it.timestampMs >= cut48 }.toMutableList()
                }
            }
        }

        // Periodic 60s sample log (clean Excel-friendly history)
        var logs = s.logSamples
        if (r.timestampMs - lastLogMs > 60_000L) {
            lastLogMs = r.timestampMs
            val row = LogSample(r.timestampMs / 1000L, r.packV, r.currentA, r.socPct, r.remAh, r.temp1C, r.cells)
            logs = (logs + row).takeLast(4000)
        }

        // Independent Trapezoidal Charge/Discharge Engine
        val nomCap = max(1.0, cfg.capacityAh)
        val ocvSoc = JkProtocol.lfpCellOcvToSoc(r.avgCellV)
        var act = s.actual.copy(ocvSocPct = ocvSoc, capEstAh = max(1.0, s.actual.capEstAh.takeIf { it > 1.0 } ?: nomCap))
        if (!act.init) {
            val seed = if (r.socPct in 1..100) r.socPct.toDouble() else ocvSoc
            act = act.copy(
                init = true, socPct = seed, remAh = (seed / 100.0) * act.capEstAh,
                lastMs = r.timestampMs, lastI = r.currentA, lastV = r.packV,
                lastCalLabel = "Seeded once (awaiting OCV anchor)",
            )
        } else {
            val dtSec = ((r.timestampMs - act.lastMs) / 1000.0).coerceIn(0.0, 30.0)
            if (dtSec > 0.0) {
                val iAvg = (act.lastI + r.currentA) / 2.0
                val vAvg = (act.lastV + r.packV) / 2.0
                val dtHr = dtSec / 3600.0
                var rem = act.remAh ?: 0.0
                var rest = act.restSec
                var ahIn = act.ahIn; var whIn = act.whIn; var ahOut = act.ahOut; var whOut = act.whOut
                var netAh = act.netAh; var netWh = act.netWh
                var status = act.status
                var calLbl = act.lastCalLabel

                if (abs(iAvg) <= 0.15) {
                    rest += dtSec
                    status = "Resting (deadband)"
                } else if (iAvg > 0.15) {
                    val dAh = iAvg * dtHr; val dWh = vAvg * dAh
                    ahIn += dAh; whIn += dWh; netAh += dAh; netWh += dWh
                    rem += dAh * act.coulombEff
                    rest = 0.0; status = "Charging (∫I·dt)"
                } else {
                    val absI = abs(iAvg)
                    val pf = (max(absI, 0.1) / max(nomCap * 0.05, 1.0)).pow(act.peukert - 1.0).coerceIn(1.0, 1.25)
                    val dAh = absI * dtHr; val dWh = vAvg * dAh
                    ahOut += dAh; whOut += dWh; netAh -= dAh; netWh -= dWh
                    rem -= dAh * pf
                    rest = if (absI < 1.0) rest + dtSec else 0.0
                    status = if (absI < 1.0) "Resting / light load" else "Discharging (∫I·dt + Peukert)"
                }
                if (r.highV >= cfg.ovp - 0.01 && abs(r.currentA) < 6.0) {
                    rem = act.capEstAh; calLbl = "Anchored 100% @ OVP"
                } else if (r.lowV <= cfg.uvp + 0.01 && r.currentA <= 0.0) {
                    rem = 0.0; calLbl = "Anchored 0% @ UVP"
                } else if (rest >= 900.0 && abs(r.currentA) < 0.5) {
                    val target = (ocvSoc / 100.0) * act.capEstAh
                    rem = rem * 0.98 + target * 0.02
                    calLbl = "Soft OCV trim (15m rest)"
                }
                rem = rem.coerceIn(0.0, act.capEstAh)
                val socEst = (rem / act.capEstAh) * 100.0
                act = act.copy(
                    remAh = rem, socPct = socEst, ahIn = ahIn, whIn = whIn,
                    ahOut = ahOut, whOut = whOut, netAh = netAh, netWh = netWh,
                    restSec = rest, driftVsBmsPct = socEst - r.socPct,
                    status = status, lastCalLabel = calLbl,
                    lastMs = r.timestampMs, lastI = r.currentA, lastV = r.packV,
                    samples = act.samples + 1,
                )
            }
        }

        // Smooth current EMA for steady, accurate ETA estimates
        val prevEma = emaCurrentA
        val nextEma = if (prevEma == null || prevEma * r.currentA < 0.0 || abs(r.currentA - prevEma) > 15.0) {
            r.currentA
        } else {
            prevEma * 0.75 + r.currentA * 0.25
        }
        emaCurrentA = nextEma

        val cells = JkProtocol.evaluateCells(r, cfg, irMap, hiCounts, loCounts)
        val (warnings, sev) = JkProtocol.evaluateWarnings(r, cfg, cells)
        val usage24h = JkProtocol.computeUsage24h(tcapHist, logs, r)
        val eta = JkProtocol.computeEtaText(r, cfg.capacityAh, currentOverrideA = nextEma)
        val pwrHist = (s.powerHistory + r.powerW).takeLast(90)

        prev2Reading = prev
        prevReading = r

        _state.update {
            it.copy(
                connState = "Connected",
                isSavedSnapshot = false,
                reading = r,
                cells = cells,
                cellDriftSec = cellDriftMap,
                warnings = warnings,
                severity = sev,
                days = daysMap,
                irDays = irMap,
                capTests = capList,
                logSamples = logs,
                lifetime = lf,
                actual = act,
                usage24h = usage24h,
                etaText = eta,
                dcirMohm = nextDcir,
                irEvents = nextIrEvents,
                fullCycleDrawnAh = fullCycleDrawn,
                sessionAhIn = sessIn,
                sessionAhOut = sessOut,
                powerHistory = pwrHist,
                rawHex = hex,
                lastRxMs = r.timestampMs,
            )
        }
        updateClockHourRecord(r, maxDtHr = 0.05)

        // Persist snapshot every 5s, full history every 60s
        if (r.timestampMs - lastSnapSaveMs > 5_000L) {
            lastSnapSaveMs = r.timestampMs
            storage.saveSnapshot(r, pwrHist, hex)
            storage.saveCellDriftSec(cellDriftMap)
        }
        if (r.timestampMs - lastSaveMs > 60_000L) {
            lastSaveMs = r.timestampMs
            persistAll()
        }

        // Cloud Remote Hosting: publish at configured interval (default 2s), or immediately on critical alert
        val curRemote = _state.value
        if (curRemote.remoteMode == "host" && CloudSync.isValidStreamId(curRemote.remoteHostId) && !remotePushInFlight) {
            val critSig = warnings.joinToString("|") { it.title }
            val urgent = sev == Severity.CRITICAL && critSig != lastAlertSig
            val intervalMs = (curRemote.remoteIntervalSec.coerceIn(2, 300)) * 1_000L
            val sig = buildPushSig(r, sev, "Connected")
            val changed = sig != lastPushedSig
            if (urgent || (r.timestampMs - lastRemotePushMs >= intervalMs && (changed || r.timestampMs - lastRemotePushMs >= 10_000L))) {
                lastRemotePushMs = r.timestampMs
                pushRemoteNow(
                    curRemote.remoteHostId, r, cfg, warnings, sev, eta,
                    curRemote.deviceName.ifBlank { "JK BMS" }, "Connected", sig,
                )
            }
        }

        updateStatusNotification(
            "SOC ${r.socPct}% · ${JkProtocol.fmt(r.packV, 2)} V · ${JkProtocol.fmt(r.currentA, 1)} A · Δ${JkProtocol.fmt(r.spreadMv / 1000.0, 3)} V",
        )

        // Dispatch protection alerts & initial remote report
        val now = r.timestampMs
        if (lastSentMs == 0L) {
            lastSentMs = now
            if (n.mode != "none") {
                AlertRouter.sendExternalAsync(
                    n, JkProtocol.formatStatusReport(r, cells, eta, usage24h, nextDcir, "monitoring started", cfg.ovp), ::appendDiag,
                )
            }
        }
        val sig = warnings.joinToString("|") { it.title }
        val isCrit = sev == Severity.CRITICAL || r.socPct <= cfg.lowSocPct
        if (isCrit && (sig != lastAlertSig || now - lastAlertMs > 900_000L)) {
            lastAlertSig = sig; lastAlertMs = now; lastSentMs = now
            val summary = warnings.joinToString(" · ") { it.title }.ifBlank { "Critical battery alert" }
            recordAlert(Severity.CRITICAL, "Battery protection alert", summary)
            if (n.systemNotify) pushAlertNotification("JK BMS Protection Alert", summary, Severity.CRITICAL)
            if (n.soundAlert) playTone(critical = true)
            if (n.mode != "none") {
                val msg = "ALERT\n${warnings.joinToString("\n") { it.title }}\n\n" +
                    JkProtocol.formatStatusReport(r, cells, eta, usage24h, nextDcir, "alert", cfg.ovp)
                AlertRouter.sendExternalAsync(n, msg, ::appendDiag)
            }
        } else if (!isCrit && lastAlertSig.isNotEmpty()) {
            lastAlertSig = ""
            recordAlert(Severity.OK, "Protection status cleared", "All battery readings returned to safe bounds.")
            if (n.systemNotify) pushAlertNotification("JK BMS Normal", "All readings are back within safe bounds.", Severity.OK)
            if (n.mode != "none") {
                val msg = "OK\n\n" + JkProtocol.formatStatusReport(r, cells, eta, usage24h, nextDcir, "normal", cfg.ovp)
                AlertRouter.sendExternalAsync(n, msg, ::appendDiag)
            }
        }
    }

    private fun recordAlert(severity: Severity, title: String, detail: String) {
        val entry = AlertRecord(
            id = "${System.currentTimeMillis()}_${(100..999).random()}",
            timestampMs = System.currentTimeMillis(),
            severity = severity,
            title = title,
            detail = detail,
        )
        _state.update { s ->
            val next = (listOf(entry) + s.alertHistory).take(100)
            storage.saveAlerts(next)
            s.copy(alertHistory = next)
        }
    }

    private fun playTone(critical: Boolean) {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_ALARM, 85)
            tg.startTone(if (critical) ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD else ToneGenerator.TONE_PROP_BEEP, if (critical) 500 else 200)
            handler.postDelayed({ try { tg.release() } catch (_: Throwable) {} }, 700L)
        } catch (_: Throwable) {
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
            nm.createNotificationChannel(
                NotificationChannel(CH_HOURLY, "Hourly Remote Summary", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }

    private fun contentPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun buildStatusNotification(text: String): Notification =
        NotificationCompat.Builder(this, CH_STATUS)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("JK BMS Monitor (Read-Only)")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(contentPendingIntent())
            .build()

    private fun updateStatusNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_STATUS_ID, buildStatusNotification(text))
    }

    fun pushAlertNotification(title: String, body: String, severity: Severity) {
        val n = NotificationCompat.Builder(this, CH_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(if (severity == Severity.CRITICAL) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_ALERT_ID, n)
    }

    fun pushHourlyRemoteNotification(title: String, body: String) {
        val n = NotificationCompat.Builder(this, CH_HOURLY)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(body.lineSequence().firstOrNull() ?: body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_REMOTE_HOURLY_ID, n)
    }
}
