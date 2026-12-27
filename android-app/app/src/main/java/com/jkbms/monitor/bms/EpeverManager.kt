package com.jkbms.monitor.bms

import android.annotation.SuppressLint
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
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Silent auto-connecting EPEVER Inverter / Charge Controller manager over WiFi and Bluetooth LE.
 * Runs alongside JK BMS so both devices can be monitored simultaneously.
 * Strictly READ-ONLY on inverter registers (Modbus FC 0x04 only).
 */
@SuppressLint("MissingPermission")
class EpeverManager(private val context: Context) {

    companion object {
        private const val PREF_NAME = "epever_cfg_v1"
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val FFE0_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val FFE1_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val FFF0_UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
        private val CANDIDATE_SLAVES = listOf(1, 10, 4, 3, 2, 5, 6, 7, 8, 9)
    }

    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val scanExecutor = Executors.newSingleThreadExecutor()
    private val btAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<EpeverUiState> = _state.asStateFlow()

    private val wifiRunning = AtomicBoolean(false)
    private val wifiScanning = AtomicBoolean(false)
    private val wifiListening = AtomicBoolean(false)
    private val wifiServerSockets = CopyOnWriteArrayList<ServerSocket>()
    @Volatile
    private var wifiSocket: Socket? = null
    private val txCounter = AtomicInteger(1)

    private var gatt: BluetoothGatt? = null
    private var bleWriteChar: BluetoothGattCharacteristic? = null
    private var bleNotifyChar: BluetoothGattCharacteristic? = null
    private val bleRxBuf = mutableListOf<Byte>()
    private val bleLock = Any()
    private var bleUserDisconnected = false
    private var bleReconnectAddr: String? = null
    private var bleReconnectAttempt = 0
    @Volatile
    private var bleDiscoveryStarted = false
    @Volatile
    private var bleAwaitingReq: PendingBleReq? = null
    private val bleRegCache = mutableMapOf<Int, Int>()
    private var blePollIndex = 0
    private var bleActiveProfile = "upower"
    private var bleActiveSlave = 1
    private var bleProbeStep = 0
    private var bleProbing = true
    private var blePollTimerActive = false
    private val blePendingCccd = AtomicInteger(0)
    private var bleDescriptorQueue = mutableListOf<BluetoothGattDescriptor>()
    private val bleSentDeviceId = AtomicBoolean(false)

    private data class PendingBleReq(
        val slaveId: Int,
        val startAddr: Int,
        val qty: Int,
        val sentAtMs: Long,
        val isProbe: Boolean,
        val profile: String,
        val isDeviceId: Boolean = false,
    )

    private val ageTickRunnable = object : Runnable {
        override fun run() {
            val s = _state.value
            if (s.lastRxMs > 0L) {
                val age = ((System.currentTimeMillis() - s.lastRxMs) / 1000L).coerceAtLeast(0L)
                if (age != s.lastRxAgeSec) {
                    _state.update { it.copy(lastRxAgeSec = age) }
                }
            }
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    private val blePollRunnable = object : Runnable {
        override fun run() {
            if (!blePollTimerActive || gatt == null || bleWriteChar == null) return
            val now = System.currentTimeMillis()
            val pending = bleAwaitingReq
            if (pending != null && now - pending.sentAtMs < 1_800L) {
                mainHandler.postDelayed(this, 300L)
                return
            }
            if (pending != null) {
                _state.update { it.copy(framesBad = it.framesBad + 1L) }
                bleAwaitingReq = null
                if (pending.isProbe) bleProbeStep += 1
            }
            sendNextBlePoll()
            mainHandler.postDelayed(this, 500L)
        }
    }

    private val bleReconnectRunnable = Runnable {
        val addr = bleReconnectAddr
        if (!bleUserDisconnected && addr != null && gatt == null && _state.value.transport == "ble") {
            connectBle(addr, _state.value.bleName.ifBlank { "EPEVER" })
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            val dev = result?.device ?: return
            val addr = dev.address ?: return
            val rawName = try {
                result.scanRecord?.deviceName ?: dev.name ?: ""
            } catch (_: Throwable) {
                ""
            }
            val uuids = result.scanRecord?.serviceUuids.orEmpty().map { it.uuid.toString().lowercase() }
            val hasUartUuid = uuids.any {
                it.contains("ffe0") || it.contains("fff0") || it.contains("2b10") ||
                    it.contains("2b14") || it.contains("fee0") || it.contains("ae00")
            }
            val nameLow = rawName.lowercase()
            val isLikely = hasUartUuid ||
                nameLow.contains("epever") ||
                nameLow.contains("ebox") ||
                nameLow.contains("epsolar") ||
                nameLow.contains("upower") ||
                nameLow.contains("ipower") ||
                nameLow.contains("tracer") ||
                nameLow.contains("xtra") ||
                nameLow.contains("solar") ||
                nameLow.contains("rj45") ||
                nameLow.contains("bt05") ||
                nameLow.contains("hmsoft") ||
                nameLow.contains("jdy") ||
                nameLow.contains("dx-bt") ||
                nameLow.contains("hlk") ||
                nameLow.contains("usr") ||
                nameLow.contains("hf-") ||
                nameLow.contains("mlt-") ||
                nameLow.contains("hc-08") ||
                nameLow.contains("ble")

            if (rawName.isBlank() && !isLikely) return
            val display = rawName.ifBlank { "Inverter ${addr.takeLast(5)}" }

            _state.update { cur ->
                val list = cur.scannedDevices.toMutableList()
                val idx = list.indexOfFirst { it.address == addr }
                val entry = ScannedEpever(display, addr, result.rssi, isLikely)
                if (idx >= 0) list[idx] = entry else list.add(entry)
                list.sortWith(compareByDescending<ScannedEpever> { it.likelyEpever }.thenByDescending { it.rssi })
                cur.copy(scannedDevices = list.take(24))
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _state.update {
                it.copy(
                    isScanning = false,
                    statusNote = "Enable Bluetooth to search for your inverter.",
                )
            }
        }
    }

    init {
        mainHandler.postDelayed(ageTickRunnable, 1_000L)
    }

    private fun loadInitialState(): EpeverUiState {
        return EpeverUiState(
            transport = prefs.getString("transport", "wifi") ?: "wifi",
            wifiHost = prefs.getString("wifi_host", "") ?: "",
            wifiPort = prefs.getInt("wifi_port", 9999).coerceIn(1, 65535),
            wifiProto = prefs.getString("wifi_proto", "auto") ?: "auto",
            sendWakeInit = prefs.getBoolean("send_wake", true),
            bleName = prefs.getString("ble_name", "") ?: "",
            bleAddress = prefs.getString("ble_addr", "") ?: "",
            profilePref = prefs.getString("profile_pref", "auto") ?: "auto",
            slavePref = prefs.getInt("slave_pref", 0),
        )
    }

    fun setTransport(mode: String) {
        val clean = when (mode) {
            "ble" -> "ble"
            "remote" -> "remote"
            else -> "wifi"
        }
        val prev = _state.value.transport
        prefs.edit().putString("transport", clean).apply()
        // Keep active local link running when opening the Remote tab so Host mode keeps publishing
        if (clean != "remote" && prev != clean) {
            disconnect()
        }
        _state.update {
            it.copy(
                transport = clean,
                statusNote = when (clean) {
                    "wifi" -> "Tap Connect to link with your inverter over WiFi."
                    "ble" -> "Tap Scan to find your inverter over Bluetooth."
                    else -> "View or share live inverter & battery data anywhere over the internet."
                },
            )
        }
    }

    fun setSendWakeInit(enabled: Boolean) {
        prefs.edit().putBoolean("send_wake", enabled).apply()
        _state.update { it.copy(sendWakeInit = enabled) }
    }

    fun updateWifiConfig(host: String, port: Int, proto: String) {
        val cleanHost = host.trim()
        val cleanPort = port.coerceIn(1, 65535)
        val cleanProto = when (proto) {
            "rtu_tcp", "modbus_tcp" -> proto
            else -> "auto"
        }
        prefs.edit()
            .putString("wifi_host", cleanHost)
            .putInt("wifi_port", cleanPort)
            .putString("wifi_proto", cleanProto)
            .apply()
        _state.update {
            it.copy(wifiHost = cleanHost, wifiPort = cleanPort, wifiProto = cleanProto)
        }
    }

    fun updateProfilePref(profile: String) {
        val clean = when (profile) {
            "upower", "tracer" -> profile
            else -> "auto"
        }
        prefs.edit().putString("profile_pref", clean).apply()
        _state.update { it.copy(profilePref = clean) }
        bleProbing = clean == "auto"
        bleProbeStep = 0
        blePollIndex = 0
        bleRegCache.clear()
        if (clean != "auto") bleActiveProfile = clean
    }

    fun updateSlavePref(slaveId: Int) {
        val clean = if (slaveId in 0..10) slaveId else 0
        prefs.edit().putInt("slave_pref", clean).apply()
        _state.update { it.copy(slavePref = clean) }
        bleProbing = clean == 0 || _state.value.profilePref == "auto"
        bleProbeStep = 0
        blePollIndex = 0
        if (clean > 0) bleActiveSlave = clean
    }

    // -------------------------------------------------------------------------
    // Silent 1-Tap WiFi Auto-Discovery & Auto-Connect
    // -------------------------------------------------------------------------

    fun autoConnectWifi() {
        disconnectBleInternal()
        disconnectWifiInternal()
        wifiScanning.set(true)
        wifiRunning.set(true)

        _state.update {
            it.copy(
                transport = "wifi",
                connState = "Scanning",
                isScanningWifi = true,
                isListening = false,
                reconnectAttempt = 0,
                stickModeHint = "",
                detectedStickInfo = "",
                stickHttpOpen = false,
                wifiDiagLines = listOf("Starting WiFi scan…"),
                statusNote = "Searching WiFi for inverter…",
            )
        }

        scanExecutor.execute {
            val diag = ArrayList<String>(24)
            fun logDiag(line: String) {
                diag.add(line)
                if (diag.size > 120) diag.removeAt(0)
            }

            if (findWifiNetwork() == null) {
                logDiag("No WiFi network active on phone.")
                wifiScanning.set(false)
                wifiRunning.set(false)
                _state.update {
                    it.copy(
                        connState = "Failed",
                        isScanningWifi = false,
                        wifiDiagLines = diag.toList(),
                        statusNote = "Not on WiFi. Connect to your inverter WiFi, or use Remote Watch from another phone.",
                    )
                }
                return@execute
            }

            val savedHost = _state.value.wifiHost.trim()
            val savedPort = _state.value.wifiPort
            val gatewayIp = getWifiGatewayIp()
            val localIp = getWifiLocalIp()
            logDiag("Phone WiFi: ${localIp.ifEmpty { "?" }} · Gateway: ${gatewayIp.ifEmpty { "?" }}")
            val candidates = LinkedHashSet<Pair<String, Int>>()

            // 1) Fast High-Flying UDP 48899 discovery (with MulticastLock so Android delivers broadcast replies)
            val udpHosts = discoverViaHighFlyingUdp(gatewayIp)
            var stickIp = udpHosts.firstOrNull().orEmpty()
            var stickModeHint = ""
            var stickInfoSummary = ""
            val discoveredAtPorts = LinkedHashSet<Int>()

            if (udpHosts.isNotEmpty()) {
                logDiag("UDP 48899 found: ${udpHosts.joinToString(", ")}")
            } else {
                logDiag("UDP 48899: no reply")
            }

            for (h in udpHosts) {
                if (!wifiRunning.get()) break
                val info = inspectStickViaHfAt(h)
                if (info.netpRaw.isNotEmpty()) logDiag("AT+NETP ($h): ${info.netpRaw}")
                if (info.sockbRaw.isNotEmpty()) logDiag("AT+SOCKB ($h): ${info.sockbRaw}")
                if (info.tcptoRaw.isNotEmpty()) logDiag("AT+TCPTO ($h): ${info.tcptoRaw}")
                if (info.uartRaw.isNotEmpty()) logDiag("AT+UART ($h): ${info.uartRaw}")
                if (info.verRaw.isNotEmpty()) logDiag("AT+VER ($h): ${info.verRaw}")
                if (info.midRaw.isNotEmpty()) logDiag("AT+MID ($h): ${info.midRaw}")
                if (info.wmodeRaw.isNotEmpty()) logDiag("AT+WMODE ($h): ${info.wmodeRaw}")
                if (info.tmodeRaw.isNotEmpty()) logDiag("AT+TMODE ($h): ${info.tmodeRaw}")
                if (info.tcplkRaw.isNotEmpty()) logDiag("AT+TCPLK ($h): ${info.tcplkRaw}")
                if (info.summary.isNotEmpty() && stickInfoSummary.isEmpty()) {
                    stickInfoSummary = info.summary
                }
                if (info.serverPorts.isNotEmpty()) {
                    info.serverPorts.forEach { discoveredAtPorts.add(it) }
                    stickModeHint = if (info.hasClientMode) "dual" else "server"
                } else if (info.hasClientMode && stickModeHint.isEmpty()) {
                    stickModeHint = "cloud"
                }
            }

            // 2) Stage 1: Probe priority hosts (saved, UDP-found, gateway, ALL known EPEVER AP IPs) directly
            val priorityHosts = LinkedHashSet<String>()
            if (EpeverProtocol.isValidHost(savedHost)) priorityHosts.add(savedHost)
            udpHosts.forEach { priorityHosts.add(it) }
            if (gatewayIp.isNotEmpty()) priorityHosts.add(gatewayIp)
            EpeverProtocol.DEFAULT_STICK_IPS.forEach { priorityHosts.add(it) }

            val priorityPorts = LinkedHashSet<Int>().apply {
                addAll(discoveredAtPorts)
                if (savedPort in 1..65535) add(savedPort)
                addAll(EpeverProtocol.COMMON_WIFI_PORTS)
            }
            val fastFound = probeOpenPorts(priorityHosts.toList(), priorityPorts, timeoutMs = 450)
            if (fastFound.isNotEmpty()) {
                logDiag("Open TCP ports: ${fastFound.joinToString(", ") { "${it.host}:${it.port}" }}")
                // Put saved endpoint first only if it actually responded on TCP!
                if (fastFound.any { it.host == savedHost && it.port == savedPort }) {
                    candidates.add(savedHost to savedPort)
                }
                fastFound.forEach { candidates.add(it.host to it.port) }
            } else {
                logDiag("Priority hosts had no open Modbus/bridge TCP ports.")
            }

            // 3) Stage 2: Fast subnet scan if Stage 1 did not already find a strong stick port on a known stick host
            val hasStrongHit = fastFound.any { ep ->
                ep.port in EpeverProtocol.CORE_WIFI_PORTS &&
                    (ep.host in udpHosts || ep.host == savedHost || ep.host in EpeverProtocol.DEFAULT_STICK_IPS)
            }
            var didSubnetScan = false
            val discovered = if (hasStrongHit) {
                fastFound
            } else {
                didSubnetScan = true
                _state.update {
                    it.copy(statusNote = "Scanning local WiFi (${if (localIp.isNotEmpty()) localIp.substringBeforeLast('.') + ".x" else "subnet"})…")
                }
                val primaryScan = discoverWifiEndpoints(priorityHosts.toList(), EpeverProtocol.PRIMARY_STICK_PORTS, timeoutMs = 220)
                if (primaryScan.isNotEmpty()) {
                    primaryScan
                } else {
                    discoverWifiEndpoints(priorityHosts.toList(), listOf(10000, 15000, 8000, 20108, 4001, 5000, 8234), timeoutMs = 220)
                }
            }
            if (discovered.isNotEmpty()) {
                if (didSubnetScan) {
                    logDiag("Subnet scan found: ${discovered.joinToString(", ") { "${it.host}:${it.port}" }}")
                }
                discovered.forEach { candidates.add(it.host to it.port) }
            }

            if (stickIp.isEmpty()) {
                stickIp = discovered.firstOrNull { it.host != gatewayIp }?.host
                    ?: gatewayIp.takeIf { it in EpeverProtocol.DEFAULT_STICK_IPS }
                    ?: ""
            }

            // Check stick embedded web server (HTTP :80) to confirm setup URL & detect firmware banner
            var httpOpen = false
            if (stickIp.isNotEmpty()) {
                val (open80, banner) = probeStickHttp(stickIp)
                httpOpen = open80
                if (open80) {
                    logDiag("HTTP :80 open on $stickIp${if (banner.isNotEmpty()) " ($banner)" else ""}")
                } else {
                    logDiag("HTTP :80 closed on $stickIp")
                }
            }

            wifiScanning.set(false)
            _state.update {
                it.copy(
                    isScanningWifi = false,
                    foundWifiEndpoints = discovered,
                    detectedStickIp = stickIp,
                    detectedStickInfo = stickInfoSummary,
                    phoneWifiIp = localIp,
                    stickModeHint = stickModeHint,
                    stickHttpOpen = httpOpen,
                    wifiDiagLines = diag.toList(),
                )
            }

            if (!wifiRunning.get()) return@execute

            if (candidates.isEmpty()) {
                val netHint = if (localIp.isNotEmpty()) " (${localIp.substringBeforeLast('.')}.x)" else ""
                _state.update {
                    it.copy(
                        connState = "Failed",
                        wifiDiagLines = diag.toList(),
                        statusNote = when {
                            stickModeHint == "cloud" && stickIp.isNotEmpty() ->
                                "WiFi stick at $stickIp is in cloud-only mode (no local data port open). Try Enable Local Mode, Open Stick Setup, or Bluetooth."
                            stickIp.isNotEmpty() ->
                                "Found stick at $stickIp, but ports 9999/8899/502/8088 are all closed. Tap Open Stick Setup or Enable Local Mode."
                            else ->
                                "No inverter WiFi device found on your network$netHint. Try Listen Mode, connect to the stick hotspot (HN_EP…), or enter its address under Manual Connect."
                        },
                    )
                }
                wifiRunning.set(false)
                return@execute
            }

            val list = candidates.toList()
            val tried = LinkedHashSet<Pair<String, Int>>()
            var sawAnyBytes = false
            var sawNonModbus = false
            var sawExcOnly = false
            var lastNonModbusKind = ""

            for (idx in list.indices) {
                if (!wifiRunning.get()) return@execute
                val (host, port) = list[idx]
                tried.add(host to port)
                _state.update {
                    it.copy(
                        connState = "Connecting",
                        statusNote = if (list.size > 1) {
                            "Checking inverter $host:$port (${idx + 1}/${list.size})…"
                        } else {
                            "Checking inverter $host:$port…"
                        },
                    )
                }
                val probeOutcome = tryConnectAndProbe(host, port, diag)
                if (probeOutcome.sawBytes) sawAnyBytes = true
                if (probeOutcome.sawNonModbus) sawNonModbus = true
                if (probeOutcome.sawExcOnly) sawExcOnly = true
                if (probeOutcome.nonModbusKind.isNotEmpty()) lastNonModbusKind = probeOutcome.nonModbusKind
                val matched = probeOutcome.match
                if (matched != null) {
                    val (wire, profile, slave, fc, usedWake) = matched
                    logDiag("MATCH: $host:$port · $wire · $profile · slave=$slave · FC=0x0$fc · wake=$usedWake")
                    updateWifiConfig(host, port, "auto")
                    _state.update { it.copy(detectedStickIp = host, wifiDiagLines = diag.toList()) }
                    executor.execute {
                        runWifiPollLoop(host, port, wire, profile, slave, fc, usedWake)
                    }
                    return@execute
                }
            }

            // If we only tried priority/router hosts and none matched, do one subnet sweep before giving up
            if (!didSubnetScan && !sawExcOnly && wifiRunning.get()) {
                val extraScan = discoverWifiEndpoints(priorityHosts.toList(), EpeverProtocol.PRIMARY_STICK_PORTS, timeoutMs = 220)
                    .filter { (it.host to it.port) !in tried }
                if (extraScan.isNotEmpty()) {
                    logDiag("Fallback subnet scan found: ${extraScan.joinToString(", ") { "${it.host}:${it.port}" }}")
                    for (ep in extraScan) {
                        if (!wifiRunning.get()) return@execute
                        val probeOutcome = tryConnectAndProbe(ep.host, ep.port, diag)
                        if (probeOutcome.sawBytes) sawAnyBytes = true
                        if (probeOutcome.sawNonModbus) sawNonModbus = true
                        if (probeOutcome.sawExcOnly) sawExcOnly = true
                        if (probeOutcome.nonModbusKind.isNotEmpty()) lastNonModbusKind = probeOutcome.nonModbusKind
                        val matched = probeOutcome.match
                        if (matched != null) {
                            val (wire, profile, slave, fc, usedWake) = matched
                            logDiag("MATCH: ${ep.host}:${ep.port} · $wire · $profile · slave=$slave · FC=0x0$fc · wake=$usedWake")
                            updateWifiConfig(ep.host, ep.port, "auto")
                            _state.update { it.copy(detectedStickIp = ep.host, wifiDiagLines = diag.toList()) }
                            executor.execute {
                                runWifiPollLoop(ep.host, ep.port, wire, profile, slave, fc, usedWake)
                            }
                            return@execute
                        }
                    }
                }
            }

            wifiRunning.set(false)
            val foundStick = udpHosts.isNotEmpty() || discovered.isNotEmpty()
            val kindSuffix = if (lastNonModbusKind.isNotEmpty()) " ($lastNonModbusKind)" else ""
            _state.update {
                it.copy(
                    connState = "Failed",
                    detectedStickIp = stickIp.ifEmpty { if (foundStick) discovered.firstOrNull()?.host.orEmpty() else "" },
                    wifiDiagLines = diag.toList(),
                    statusNote = when {
                        sawExcOnly -> "Inverter replied over WiFi (Modbus exception) but didn't match standard register blocks. Tap Copy Report below."
                        stickModeHint == "cloud" -> "Your WiFi stick is in cloud-only mode. Tap Enable Local Mode (Port 9999), Open Stick Setup, or use Bluetooth."
                        sawNonModbus -> "WiFi stick replied with non-Modbus packets$kindSuffix. Tap WiFi Diagnostics below or Open Stick Setup."
                        foundStick && !sawAnyBytes -> "Port opened on ${stickIp.ifEmpty { list.first().first }} but inverter did not answer (check baud 115200, slave ID 1/10, and close Solar Guardian)."
                        else -> "Inverter did not reply. Close Solar Guardian app, check WiFi Diagnostics below, or try Bluetooth."
                    },
                )
            }
        }
    }

    /** Built-in passive TCP server mode: catches an EPEVER WiFi stick dialing out to this phone. */
    fun startWifiListener() {
        disconnectBleInternal()
        disconnectWifiInternal()
        if (findWifiNetwork() == null) {
            _state.update {
                it.copy(
                    connState = "Failed",
                    isListening = false,
                    statusNote = "Connect to WiFi first to use Listen mode.",
                )
            }
            return
        }
        val localIp = getWifiLocalIp()
        wifiRunning.set(true)
        wifiListening.set(true)
        _state.update {
            it.copy(
                transport = "wifi",
                connState = "Listening",
                isListening = true,
                isScanningWifi = false,
                phoneWifiIp = localIp,
                statusNote = if (localIp.isNotEmpty()) {
                    "Listening for your WiFi stick… Point stick to $localIp : 8899 (or 9999)."
                } else {
                    "Waiting for your inverter WiFi stick to connect… Point the stick to this phone or tap Connect."
                },
            )
        }
        val listenPorts = listOf(8899, 9999, 15000)
        for (p in listenPorts) {
            scanExecutor.execute {
                var srv: ServerSocket? = null
                try {
                    srv = ServerSocket()
                    srv.reuseAddress = true
                    srv.bind(InetSocketAddress(p))
                    wifiServerSockets.add(srv)
                    val accepted = srv.accept()
                    if (!wifiRunning.get() || !wifiListening.get()) {
                        try { accepted.close() } catch (_: Throwable) {}
                        return@execute
                    }
                    // First stick wins — close all listeners and switch to active polling
                    wifiListening.set(false)
                    closeServerSockets()
                    accepted.tcpNoDelay = true
                    accepted.soTimeout = 750
                    wifiSocket = accepted
                    _state.update {
                        it.copy(
                            connState = "Connecting",
                            isListening = false,
                            statusNote = "Inverter stick connected! Reading data…",
                        )
                    }
                    val remoteHost = accepted.inetAddress?.hostAddress.orEmpty()
                    val listenDiag = ArrayList<String>(16)
                    listenDiag.add("Listen mode accepted $remoteHost on local port $p")
                    val outcome = probeConnectedSocket(accepted, defaultPort = p, diag = listenDiag)
                    val foundMatch = outcome.match
                    if (foundMatch != null) {
                        val (wire, profile, slave, fc, usedWake) = foundMatch
                        listenDiag.add("MATCH (listen): $wire · $profile · slave=$slave · FC=0x0$fc")
                        _state.update { it.copy(detectedStickIp = remoteHost, wifiDiagLines = listenDiag.toList()) }
                        executor.execute {
                            runWifiPollLoop(remoteHost, p, wire, profile, slave, fc, usedWake)
                        }
                    } else {
                        try { accepted.close() } catch (_: Throwable) {}
                        if (wifiSocket === accepted) wifiSocket = null
                        wifiRunning.set(false)
                        val kindInfo = if (outcome.nonModbusKind.isNotEmpty()) " (${outcome.nonModbusKind})" else ""
                        _state.update {
                            it.copy(
                                connState = "Failed",
                                isListening = false,
                                detectedStickIp = remoteHost,
                                wifiDiagLines = listenDiag.toList(),
                                statusNote = "Stick $remoteHost connected on :$p but did not answer standard inverter reads$kindInfo. Check WiFi Diagnostics or try Bluetooth.",
                            )
                        }
                    }
                } catch (_: Throwable) {
                    try { srv?.close() } catch (_: Throwable) {}
                }
            }
        }
    }

    fun getStickSetupUrl(): String? {
        val ip = _state.value.detectedStickIp.trim()
        if (ip.isEmpty() || !EpeverProtocol.isValidHost(ip)) return null
        return "http://$ip"
    }

    fun scanWifiLan() {
        autoConnectWifi()
    }

    fun applyRemoteReading(reading: EpeverReading, updatedAtMs: Long) {
        val now = System.currentTimeMillis()
        val age = ((now - updatedAtMs) / 1000L).coerceAtLeast(0L)
        val isStale = age > 30L
        _state.update { cur ->
            val pvP = reading.pvPower ?: 0.0
            val ldP = reading.loadPower ?: 0.0
            cur.copy(
                connState = if (isStale) "Remote (Stale)" else "Remote",
                reading = reading,
                lastRxMs = updatedAtMs,
                lastRxAgeSec = age,
                detectedProfile = reading.profile,
                pvHistory = (cur.pvHistory + pvP).takeLast(60),
                loadHistory = (cur.loadHistory + ldP).takeLast(60),
                statusNote = if (isStale) {
                    "Remote data paused (${age}s ago)."
                } else {
                    "Live remote view · ${reading.profile}"
                },
            )
        }
    }

    /**
     * Explicit user-triggered helper to enable local TCP-Server port 9999 on a High-Flying
     * (HF-LPT270 / EPEVER WiFi-2.4G-RJ45-D) stick via documented UDP 48899 AT commands.
     * - Default (localOnlyFallback = false): configures Socket B (keeps Solar Guardian cloud on Socket A).
     * - Fallback (localOnlyFallback = true): switches Socket A (AT+NETP) to TCP,SERVER,9999,0.0.0.0.
     * Note: strictly configures the WiFi stick socket ONLY — zero writes to inverter registers.
     */
    fun enableStickLocalMode(localOnlyFallback: Boolean = false) {
        val targetIp = _state.value.detectedStickIp.trim()
        if (targetIp.isEmpty() || !EpeverProtocol.isValidHost(targetIp)) {
            _state.update {
                it.copy(statusNote = "Tap Connect first so we can find your WiFi stick address.")
            }
            return
        }
        if (_state.value.isConfiguringStick) return
        wifiRunning.set(false)
        wifiListening.set(false)
        closeServerSockets()
        _state.update {
            it.copy(
                isConfiguringStick = true,
                connState = "Connecting",
                statusNote = if (localOnlyFallback) {
                    "Switching stick $targetIp to local-only mode (port 9999)…"
                } else {
                    "Enabling dual-socket local access (port 9999) on stick $targetIp…"
                },
            )
        }
        scanExecutor.execute {
            var udp: DatagramSocket? = null
            var applied = false
            var appliedPort = 9999
            var rejectedByFirmware = false
            var verifyReply = ""
            var updatedSummary = _state.value.detectedStickInfo
            val atLog = ArrayList<String>(12)
            fun aLog(msg: String) {
                atLog.add(msg)
                if (atLog.size > 16) atLog.removeAt(0)
            }
            try {
                val wifiNet = findWifiNetwork()
                val sock = DatagramSocket()
                udp = sock
                sock.soTimeout = 700
                try { wifiNet?.bindSocket(sock) } catch (_: Throwable) {}
                val target = InetAddress.getByName(targetIp)

                fun drainUdp() {
                    try {
                        sock.soTimeout = 60
                        val junk = DatagramPacket(ByteArray(256), 256)
                        repeat(3) { sock.receive(junk) }
                    } catch (_: Throwable) {
                    }
                }

                fun sendOnly(cmd: String) {
                    val data = cmd.toByteArray(Charsets.US_ASCII)
                    sock.send(DatagramPacket(data, data.size, target, EpeverProtocol.HF_DISCOVERY_PORT))
                }

                fun sendRecv(cmd: String, timeoutMs: Int = 850): String {
                    drainUdp()
                    sock.soTimeout = timeoutMs
                    sendOnly(cmd)
                    val buf = ByteArray(256)
                    val resp = DatagramPacket(buf, buf.size)
                    sock.receive(resp)
                    return String(resp.data, 0, resp.length, Charsets.US_ASCII).trim()
                }

                val hello = try { sendRecv(EpeverProtocol.HF_DISCOVERY_MAGIC, 900) } catch (_: Throwable) { "" }
                if (hello.isEmpty()) {
                    _state.update {
                        it.copy(
                            isConfiguringStick = false,
                            connState = "Failed",
                            wifiDiagLines = (it.wifiDiagLines + "AT setup: no UDP 48899 hello reply from $targetIp").takeLast(40),
                            statusNote = "Stick $targetIp did not respond to setup. Keep phone on the same WiFi, tap Open Stick Setup, or use Bluetooth.",
                        )
                    }
                    return@execute
                }
                // Fire-and-forget "+ok" — many HF-LPT270 firmwares send NO reply
                sendOnly("+ok")
                drainUdp()

                fun sendCmd(cmdBase: String, timeoutMs: Int = 850): String {
                    val r1 = try { sendRecv("$cmdBase\r", timeoutMs) } catch (_: Throwable) { "" }
                    if (r1.isNotEmpty()) return r1
                    return try { sendRecv("$cmdBase\r\n", timeoutMs) } catch (_: Throwable) { "" }
                }

                if (!localOnlyFallback) {
                    // HF-LPT270 FW 3.00.16 uses 3-arg AT+SOCKB=TCPS,<port>,NONE; try alternates cleanly
                    val sockbCmds = listOf(
                        "AT+SOCKB=TCPS,9999,NONE",
                        "AT+SOCKB=TCP,Server,9999,0.0.0.0",
                        "AT+SOCKB=TCP,SERVER,9999,0.0.0.0",
                        "AT+SOCKB=TCP,9999,0.0.0.0",
                    )
                    var anyOk = false
                    for (cmd in sockbCmds) {
                        val resp = sendCmd(cmd, 850)
                        aLog("$cmd -> ${resp.ifEmpty { "(no reply)" }}")
                        val ru = resp.uppercase()
                        if (ru.contains("+OK") && !ru.contains("+ERR")) {
                            anyOk = true
                            break
                        }
                    }
                    if (!anyOk) {
                        rejectedByFirmware = true
                        verifyReply = sendCmd("AT+SOCKB", 700)
                        aLog("AT+SOCKB -> ${verifyReply.ifEmpty { "(no reply)" }}")
                    } else {
                        val ptb = sendCmd("AT+TCPPTB=9999", 550)
                        if (ptb.isNotEmpty()) aLog("AT+TCPPTB=9999 -> $ptb")
                        val tcpto = sendCmd("AT+TCPTO=0", 550)
                        if (tcpto.isNotEmpty()) aLog("AT+TCPTO=0 -> $tcpto")
                        verifyReply = sendCmd("AT+SOCKB", 750)
                        aLog("AT+SOCKB -> ${verifyReply.ifEmpty { "(no reply)" }}")
                        val vu = verifyReply.uppercase()
                        applied = (vu.contains("SERVER") || vu.contains("TCPS") || vu.contains("TCP")) && vu.contains("9999")
                        if (!applied) rejectedByFirmware = true
                    }
                } else {
                    // Match stick's exact Title Case format seen in AT+NETP (+ok=TCP,Client,15000,...)
                    val netpCandidates = listOf(
                        "AT+NETP=TCP,Server,9999,0.0.0.0" to 9999,
                        "AT+NETP=TCP,SERVER,9999,0.0.0.0" to 9999,
                        "AT+NETP=TCP,Server,8899,0.0.0.0" to 8899,
                    )
                    var anyOk = false
                    for ((cmd, p) in netpCandidates) {
                        val resp = sendCmd(cmd, 850)
                        aLog("$cmd -> ${resp.ifEmpty { "(no reply)" }}")
                        val ru = resp.uppercase()
                        if (ru.contains("+OK") && !ru.contains("+ERR")) {
                            anyOk = true
                            appliedPort = p
                            break
                        }
                    }
                    if (!anyOk) {
                        rejectedByFirmware = true
                        verifyReply = sendCmd("AT+NETP", 700)
                        aLog("AT+NETP -> ${verifyReply.ifEmpty { "(no reply)" }}")
                    } else {
                        // Documented zuzkins/ha-epever requirement: TCP Timeout = 0 so local socket stays alive
                        val tcpto = sendCmd("AT+TCPTO=0", 550)
                        if (tcpto.isNotEmpty()) aLog("AT+TCPTO=0 -> $tcpto")
                        verifyReply = sendCmd("AT+NETP", 750)
                        aLog("AT+NETP -> ${verifyReply.ifEmpty { "(no reply)" }}")
                        val vu = verifyReply.uppercase()
                        applied = (vu.contains("SERVER") || vu.contains("TCPS")) && vu.contains(appliedPort.toString())
                        if (!applied && (vu.contains("CLIENT") || vu.contains("TCPC"))) {
                            rejectedByFirmware = true
                        }
                    }
                }

                if (applied) {
                    updateWifiConfig(targetIp, appliedPort, "auto")
                    try { sendOnly("AT+Z\r") } catch (_: Throwable) {}
                    updatedSummary = if (localOnlyFallback) {
                        "Socket A: TCP Server :$appliedPort"
                    } else {
                        "Socket A: Cloud · Socket B: TCP Server :$appliedPort"
                    }
                } else {
                    try { sendOnly("AT+Q\r") } catch (_: Throwable) {}
                }
            } catch (e: Throwable) {
                aLog("AT err: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(48)}")
                rejectedByFirmware = true
            } finally {
                try { udp?.close() } catch (_: Throwable) {}
            }

            if (applied) {
                _state.update {
                    it.copy(
                        isConfiguringStick = false,
                        stickModeHint = if (localOnlyFallback) "server" else "dual",
                        detectedStickInfo = updatedSummary,
                        wifiDiagLines = (it.wifiDiagLines + atLog + "AT setup accepted ($verifyReply). Waiting 10s for stick reboot…").takeLast(80),
                        statusNote = "Stick accepted port $appliedPort! Waiting 10s for reboot, then verifying…",
                    )
                }
                // HF-LPT270 sticks take 6–12 seconds after AT+Z to rejoin WiFi before listening
                mainHandler.postDelayed({
                    scanExecutor.execute {
                        val postCheck = inspectStickViaHfAt(targetIp)
                        if (localOnlyFallback && postCheck.hasClientMode && postCheck.serverPorts.isEmpty()) {
                            _state.update {
                                it.copy(
                                    connState = "Failed",
                                    stickModeHint = "locked",
                                    detectedStickInfo = postCheck.summary.ifEmpty { it.detectedStickInfo },
                                    wifiDiagLines = (it.wifiDiagLines + "AFTER REBOOT: firmware reverted to ${postCheck.netpRaw.ifEmpty { "TCP-CLIENT" }}").takeLast(80),
                                    statusNote = "Stick firmware reverted back to cloud-only after reboot (known NW9272/HuiNeng lock). Use Bluetooth or an Elfin EW11 / ESP32 bridge for reliable local WiFi.",
                                )
                            }
                        } else {
                            autoConnectWifi()
                        }
                    }
                }, 10_000L)
            } else if (!localOnlyFallback) {
                _state.update {
                    it.copy(
                        isConfiguringStick = false,
                        connState = "Failed",
                        wifiDiagLines = (it.wifiDiagLines + atLog + "AT+SOCKB not accepted (${verifyReply.ifEmpty { "empty" }}).").takeLast(80),
                        statusNote = "Dual-socket (Socket B) isn't supported on this firmware. Tap 'Local-Only (Port 9999)' right next to it, or Open Stick Setup (admin / admin).",
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        isConfiguringStick = false,
                        connState = "Failed",
                        stickModeHint = "locked",
                        wifiDiagLines = (it.wifiDiagLines + atLog + "AT+NETP rejected/unconfirmed (${verifyReply.ifEmpty { "empty" }}).").takeLast(80),
                        statusNote = if (rejectedByFirmware) {
                            "This stick firmware blocks remote mode changes. Open Stick Setup (http://$targetIp, login admin/admin), set TCP-Server port 9999 & Timeout 0, save & replug — or use Bluetooth / an Elfin EW11 bridge."
                        } else {
                            "Could not confirm local mode on $targetIp. Open Stick Setup (http://$targetIp, login admin/admin) to set TCP-Server port 9999 & Timeout 0, or use Bluetooth."
                        },
                    )
                }
            }
        }
    }

    /**
     * Switches a High-Flying HF-LPT270 WiFi stick back to official EPEVER Solar Guardian cloud mode
     * (TCP,Client,15000,sg.mysolarguardian.com) and reboots it. Only invoked on explicit user tap.
     */
    fun restoreStickSolarGuardianCloud() {
        val targetIp = _state.value.detectedStickIp.ifBlank {
            getWifiGatewayIp().ifBlank { "10.10.100.254" }
        }
        if (_state.value.isConfiguringStick) return
        disconnectWifiInternal()
        _state.update {
            it.copy(
                isConfiguringStick = true,
                statusNote = "Restoring official Solar Guardian cloud on $targetIp…",
            )
        }
        scanExecutor.execute {
            var udp: DatagramSocket? = null
            val atLog = ArrayList<String>(8)
            try {
                val wifiNet = findWifiNetwork()
                val sock = DatagramSocket()
                udp = sock
                sock.soTimeout = 800
                try { wifiNet?.bindSocket(sock) } catch (_: Throwable) {}
                val target = InetAddress.getByName(targetIp)

                fun drainUdp() {
                    try {
                        sock.soTimeout = 60
                        val junk = DatagramPacket(ByteArray(256), 256)
                        repeat(3) { sock.receive(junk) }
                    } catch (_: Throwable) {}
                }

                fun sendOnly(cmd: String) {
                    val data = cmd.toByteArray(Charsets.US_ASCII)
                    sock.send(DatagramPacket(data, data.size, target, EpeverProtocol.HF_DISCOVERY_PORT))
                }

                fun sendRecv(cmd: String, timeoutMs: Int = 850): String {
                    drainUdp()
                    sock.soTimeout = timeoutMs
                    sendOnly(cmd)
                    val buf = ByteArray(256)
                    val resp = DatagramPacket(buf, buf.size)
                    sock.receive(resp)
                    return String(resp.data, 0, resp.length, Charsets.US_ASCII).trim()
                }

                fun sendCmd(cmdBase: String, timeoutMs: Int = 850): String {
                    val r1 = try { sendRecv("$cmdBase\r", timeoutMs) } catch (_: Throwable) { "" }
                    if (r1.isNotEmpty()) return r1
                    return try { sendRecv("$cmdBase\r\n", timeoutMs) } catch (_: Throwable) { "" }
                }

                val hello = try { sendRecv(EpeverProtocol.HF_DISCOVERY_MAGIC, 900) } catch (_: Throwable) { "" }
                if (hello.isEmpty()) {
                    _state.update {
                        it.copy(
                            isConfiguringStick = false,
                            statusNote = "Stick $targetIp did not respond. Keep phone on the same WiFi and try again.",
                        )
                    }
                    return@execute
                }
                sendOnly("+ok")
                drainUdp()

                var applied = false
                for (cmd in listOf(
                    "AT+NETP=TCP,Client,15000,sg.mysolarguardian.com",
                    "AT+NETP=TCP,CLIENT,15000,sg.mysolarguardian.com",
                )) {
                    val resp = sendCmd(cmd, 900)
                    atLog.add("$cmd -> ${resp.ifEmpty { "(no reply)" }}")
                    if (resp.uppercase().startsWith("+OK")) {
                        applied = true
                        break
                    }
                }
                if (applied) {
                    val toResp = sendCmd("AT+TCPTO=0", 700)
                    atLog.add("AT+TCPTO=0 -> ${toResp.ifEmpty { "(no reply)" }}")
                    val qResp = sendCmd("AT+NETP", 700)
                    atLog.add("AT+NETP -> ${qResp.ifEmpty { "(no reply)" }}")
                    try { sendCmd("AT+Z", 600) } catch (_: Throwable) {}
                    _state.update {
                        it.copy(
                            isConfiguringStick = false,
                            stickModeHint = "cloud",
                            detectedStickInfo = "Socket A: TCP Client → sg.mysolarguardian.com:15000",
                            wifiDiagLines = (it.wifiDiagLines + atLog + "Restored Solar Guardian cloud. Rebooting stick…").takeLast(120),
                            statusNote = "Official Solar Guardian cloud restored! Wait ~10s and open the Solar Guardian app.",
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            isConfiguringStick = false,
                            wifiDiagLines = (it.wifiDiagLines + atLog + "Cloud restore rejected.").takeLast(120),
                            statusNote = "Could not restore Solar Guardian cloud on $targetIp. Use Open Stick Setup (admin/admin).",
                        )
                    }
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        isConfiguringStick = false,
                        wifiDiagLines = (it.wifiDiagLines + atLog + "Cloud restore err: ${e.message.orEmpty().take(48)}").takeLast(120),
                        statusNote = "Error restoring Solar Guardian cloud: ${e.message.orEmpty().take(48)}",
                    )
                }
            } finally {
                try { udp?.close() } catch (_: Throwable) {}
            }
        }
    }

    fun getWifiDiagReport(): String {
        val s = _state.value
        val lines = mutableListOf(
            "EPEVER WiFi Diagnostic Report",
            "State: ${s.connState}",
            "Phone WiFi IP: ${s.phoneWifiIp.ifEmpty { "unknown" }}",
            "Stick IP: ${s.detectedStickIp.ifEmpty { "not found" }} (HTTP :80=${if (s.stickHttpOpen) "open" else "closed"})",
            "Stick Mode: ${s.stickModeHint.ifEmpty { "unknown" }}",
            "Stick Info: ${s.detectedStickInfo.ifEmpty { "none" }}",
            "Profile Pref: ${s.profilePref} · Slave Pref: ${if (s.slavePref > 0) s.slavePref else "auto"}",
            "Saved Endpoint: ${s.wifiHost.ifEmpty { "none" }}:${s.wifiPort}",
            "--- Log ---",
        )
        lines.addAll(s.wifiDiagLines)
        return lines.joinToString("\n")
    }

    private fun probeStickHttp(host: String): Pair<Boolean, String> {
        var sock: Socket? = null
        return try {
            val wifiNet = findWifiNetwork()
            sock = try { wifiNet?.socketFactory?.createSocket() ?: Socket() } catch (_: Throwable) { Socket() }
            try { wifiNet?.bindSocket(sock) } catch (_: Throwable) {}
            sock.soTimeout = 900
            sock.connect(InetSocketAddress(host, 80), 900)
            val out = sock.getOutputStream()
            out.write("GET / HTTP/1.0\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            val buf = ByteArray(1024)
            val n = sock.getInputStream().read(buf)
            if (n <= 0) return true to ""
            val body = String(buf, 0, n, Charsets.ISO_8859_1)
            val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(body)?.groupValues?.getOrNull(1)?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            val server = Regex("(?im)^Server:\\s*(.+)$").find(body)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val hint = when {
                body.contains("HuiNeng", ignoreCase = true) -> "HuiNeng"
                body.contains("NW9272", ignoreCase = true) -> "NW9272"
                body.contains("LPT270", ignoreCase = true) -> "HF-LPT270"
                else -> ""
            }
            val banner = listOf(title, server, hint).filter { it.isNotEmpty() }.distinct().joinToString(" · ").take(64)
            true to banner
        } catch (_: Throwable) {
            false to ""
        } finally {
            try { sock?.close() } catch (_: Throwable) {}
        }
    }

    private data class StickAtInfo(
        val serverPorts: List<Int> = emptyList(),
        val hasClientMode: Boolean = false,
        val netpRaw: String = "",
        val sockbRaw: String = "",
        val tcptoRaw: String = "",
        val verRaw: String = "",
        val uartRaw: String = "",
        val midRaw: String = "",
        val wmodeRaw: String = "",
        val tmodeRaw: String = "",
        val tcplkRaw: String = "",
        val summary: String = "",
    )

    private fun intToIpv4(ip: Int): String {
        if (ip == 0) return ""
        return "${ip and 0xFF}.${(ip ushr 8) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 24) and 0xFF}"
    }

    @Suppress("DEPRECATION")
    private fun getWifiLocalIp(): String {
        try {
            val wifiNet = findWifiNetwork()
            if (wifiNet != null) {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val props = cm?.getLinkProperties(wifiNet)
                val ip = props?.linkAddresses
                    ?.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }
                    ?.address?.hostAddress
                if (!ip.isNullOrEmpty() && ip.count { c -> c == '.' } == 3) return ip
            }
        } catch (_: Throwable) {
        }
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val dhcpIp = intToIpv4(wm?.dhcpInfo?.ipAddress ?: 0)
            if (dhcpIp.isNotEmpty() && dhcpIp != "0.0.0.0") return dhcpIp
        } catch (_: Throwable) {
        }
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            var fallback = ""
            while (ifaces != null && ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val n = ni.name.orEmpty().lowercase()
                if (!n.contains("wlan") && !n.contains("ap") && !n.contains("wifi")) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress) {
                        val h = a.hostAddress.orEmpty()
                        if (h.count { c -> c == '.' } == 3) {
                            fallback = h
                            break
                        }
                    }
                }
                if (fallback.isNotEmpty()) break
            }
            fallback
        } catch (_: Throwable) {
            ""
        }
    }

    @Suppress("DEPRECATION")
    private fun getWifiGatewayIp(): String {
        try {
            val wifiNet = findWifiNetwork()
            if (wifiNet != null) {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val props = cm?.getLinkProperties(wifiNet)
                val gw = props?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
                val h = gw?.hostAddress.orEmpty()
                if (EpeverProtocol.isValidHost(h) && h != "0.0.0.0") return h
                // Some AP hotspots omit isDefaultRoute on Android 10–15 — inspect any IPv4 gateway
                val anyGw = props?.routes?.firstOrNull {
                    it.gateway is Inet4Address && it.gateway?.hostAddress != "0.0.0.0"
                }?.gateway?.hostAddress.orEmpty()
                if (EpeverProtocol.isValidHost(anyGw) && anyGw != "0.0.0.0") return anyGw
            }
        } catch (_: Throwable) {
        }
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val dhcpGw = intToIpv4(wm?.dhcpInfo?.gateway ?: 0)
            if (EpeverProtocol.isValidHost(dhcpGw) && dhcpGw != "0.0.0.0") dhcpGw else ""
        } catch (_: Throwable) {
            ""
        }
    }

    /** Strictly READ-ONLY documented Hi-Flying AT query (AT+NETP / AT+SOCKB / AT+TCPPTB / AT+VER / AT+UART) over UDP 48899. */
    private fun inspectStickViaHfAt(host: String): StickAtInfo {
        var udp: DatagramSocket? = null
        val serverPorts = LinkedHashSet<Int>()
        var hasClient = false
        var netpRaw = ""
        var sockbRaw = ""
        var tcptoRaw = ""
        var verRaw = ""
        var uartRaw = ""
        var midRaw = ""
        var wmodeRaw = ""
        var tmodeRaw = ""
        var tcplkRaw = ""
        var tcpptbPort: Int? = null
        var sockbServerNoPort = false

        fun parseSocketReply(raw: String, fallbackPort: Int? = null): String {
            val cleaned = raw.substringAfter("=", "").trim()
            if (cleaned.isEmpty() || cleaned.equals("NONE", ignoreCase = true) || cleaned.equals("OFF", ignoreCase = true)) {
                return "Off"
            }
            val upper = cleaned.uppercase()
            val parts = cleaned.split(',').map { it.trim() }
            val isServer = upper.contains("SERVER") || upper.startsWith("TCPS")
            val isClient = upper.contains("CLIENT") || upper.startsWith("TCPC")
            val port = when {
                parts.size >= 3 -> parts[2].toIntOrNull()
                parts.size == 2 -> parts[1].toIntOrNull()
                else -> null
            } ?: fallbackPort
            val remote = if (parts.size >= 4) parts[3] else ""
            return when {
                isServer -> {
                    if (port != null && port in 1..65535) serverPorts.add(port)
                    else sockbServerNoPort = true
                    if (port != null) "TCP Server :$port" else "TCP Server"
                }
                isClient -> {
                    hasClient = true
                    val dest = listOfNotNull(remote.takeIf { it.isNotEmpty() && it != "0.0.0.0" }, port?.toString()).joinToString(":")
                    if (dest.isNotEmpty()) "TCP Client → $dest" else "TCP Client"
                }
                else -> cleaned
            }
        }

        try {
            val wifiNet = findWifiNetwork()
            val sock = DatagramSocket()
            udp = sock
            sock.soTimeout = 500
            try { wifiNet?.bindSocket(sock) } catch (_: Throwable) {}
            val target = InetAddress.getByName(host)

            fun sendOnly(cmd: String) {
                val data = cmd.toByteArray(Charsets.US_ASCII)
                sock.send(DatagramPacket(data, data.size, target, EpeverProtocol.HF_DISCOVERY_PORT))
            }

            fun sendRecv(cmd: String, timeoutMs: Int = 500): String {
                sock.soTimeout = timeoutMs
                sendOnly(cmd)
                val buf = ByteArray(256)
                val resp = DatagramPacket(buf, buf.size)
                sock.receive(resp)
                return String(resp.data, 0, resp.length, Charsets.US_ASCII).trim()
            }

            val hello = sendRecv(EpeverProtocol.HF_DISCOVERY_MAGIC, 550)
            if (hello.isEmpty()) return StickAtInfo()

            // Fire-and-forget "+ok": many HF-LPT270 firmwares send NO reply here
            sendOnly("+ok")
            try {
                sock.soTimeout = 140
                val drain = DatagramPacket(ByteArray(256), 256)
                sock.receive(drain)
            } catch (_: Throwable) {
            }

            fun safeQuery(cmd: String): String = try {
                val r = sendRecv(cmd, 450)
                if (r.uppercase().contains("+ERR")) "" else r
            } catch (_: Throwable) {
                ""
            }

            netpRaw = safeQuery("AT+NETP\r")
            sockbRaw = safeQuery("AT+SOCKB\r")
            tcptoRaw = safeQuery("AT+TCPTO\r")
            val ptbRaw = safeQuery("AT+TCPPTB\r")
            tcpptbPort = ptbRaw.substringAfter("=", "").trim().toIntOrNull()?.takeIf { it in 1..65535 }
            verRaw = safeQuery("AT+VER\r").substringAfter("=", "").trim()
            uartRaw = safeQuery("AT+UART\r").substringAfter("=", "").trim()
            midRaw = safeQuery("AT+MID\r").substringAfter("=", "").trim()
            wmodeRaw = safeQuery("AT+WMODE\r").substringAfter("=", "").trim()
            tmodeRaw = safeQuery("AT+TMODE\r").substringAfter("=", "").trim()
            tcplkRaw = safeQuery("AT+TCPLK\r").substringAfter("=", "").trim()

            try { sendOnly("AT+Q\r") } catch (_: Throwable) {}
        } catch (_: Throwable) {
        } finally {
            try { udp?.close() } catch (_: Throwable) {}
        }

        val summaryParts = ArrayList<String>(4)
        if (netpRaw.isNotEmpty()) {
            summaryParts.add("Socket A: ${parseSocketReply(netpRaw)}")
        }
        if (sockbRaw.isNotEmpty()) {
            summaryParts.add("Socket B: ${parseSocketReply(sockbRaw, tcpptbPort)}")
        } else if (tcpptbPort != null) {
            summaryParts.add("Port B: $tcpptbPort")
        }
        if (verRaw.isNotEmpty()) {
            summaryParts.add("FW $verRaw")
        }
        if (sockbServerNoPort && tcpptbPort != null) {
            serverPorts.add(tcpptbPort)
        }

        return StickAtInfo(
            serverPorts = serverPorts.toList(),
            hasClientMode = hasClient,
            netpRaw = netpRaw,
            sockbRaw = sockbRaw,
            tcptoRaw = tcptoRaw,
            verRaw = verRaw,
            uartRaw = uartRaw,
            midRaw = midRaw,
            wmodeRaw = wmodeRaw,
            tmodeRaw = tmodeRaw,
            tcplkRaw = tcplkRaw,
            summary = summaryParts.joinToString(" · "),
        )
    }

    /** Documented High-Flying UDP 48899 discovery on WiFi with MulticastLock for Android 12–15. */
    private fun discoverViaHighFlyingUdp(gatewayIp: String = ""): List<String> {
        val found = LinkedHashSet<String>()
        var udp: DatagramSocket? = null
        var mLock: WifiManager.MulticastLock? = null
        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            mLock = wm?.createMulticastLock("epever_udp_disc")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            val wifiNet = findWifiNetwork()
            udp = DatagramSocket()
            udp.broadcast = true
            udp.soTimeout = 650
            try {
                wifiNet?.bindSocket(udp)
            } catch (_: Throwable) {
            }

            val targets = LinkedHashSet<String>()
            if (gatewayIp.isNotEmpty()) targets.add(gatewayIp)
            EpeverProtocol.DEFAULT_STICK_IPS.forEach { targets.add(it) }
            targets.add("255.255.255.255")
            if (wifiNet != null) {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val props = cm?.getLinkProperties(wifiNet)
                props?.linkAddresses.orEmpty().forEach { la ->
                    val addr = la.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: ""
                        if (ip.count { it == '.' } == 3) {
                            targets.add("${ip.substringBeforeLast('.')}.255")
                        }
                    }
                }
            }

            val payload = EpeverProtocol.HF_DISCOVERY_MAGIC.toByteArray(Charsets.US_ASCII)
            for (round in 0 until 2) {
                if (!wifiRunning.get()) break
                for (t in targets) {
                    try {
                        val pkt = DatagramPacket(
                            payload,
                            payload.size,
                            InetAddress.getByName(t),
                            EpeverProtocol.HF_DISCOVERY_PORT,
                        )
                        udp.send(pkt)
                    } catch (_: Throwable) {
                    }
                }
                val buf = ByteArray(256)
                val deadline = System.currentTimeMillis() + 800L
                while (System.currentTimeMillis() < deadline && wifiRunning.get()) {
                    try {
                        val resp = DatagramPacket(buf, buf.size)
                        udp.receive(resp)
                        val text = String(resp.data, 0, resp.length, Charsets.US_ASCII).trim()
                        if (text.isNotEmpty() && !text.startsWith(EpeverProtocol.HF_DISCOVERY_MAGIC)) {
                            val ipPart = text.substringBefore(',').trim()
                            if (ipPart.count { it == '.' } == 3 && EpeverProtocol.isValidHost(ipPart)) {
                                found.add(ipPart)
                            } else {
                                resp.address?.hostAddress?.let { found.add(it) }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        break
                    } catch (_: Throwable) {
                        break
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { udp?.close() } catch (_: Throwable) {}
            try { if (mLock?.isHeld == true) mLock.release() } catch (_: Throwable) {}
        }
        return found.toList()
    }

    private fun probeOpenPorts(
        hosts: List<String>,
        ports: Collection<Int>,
        timeoutMs: Int = 350,
    ): List<DiscoveredWifiEndpoint> {
        val found = CopyOnWriteArrayList<DiscoveredWifiEndpoint>()
        val validHosts = hosts.filter { EpeverProtocol.isValidHost(it) }.distinct()
        if (validHosts.isEmpty() || ports.isEmpty()) return emptyList()
        val wifiNet = findWifiNetwork()
        val pool = Executors.newFixedThreadPool(minOf(48, validHosts.size * ports.size))
        val latch = CountDownLatch(validHosts.size * ports.size)
        for (h in validHosts) {
            for (p in ports) {
                pool.execute {
                    var sock: Socket? = null
                    try {
                        if (wifiRunning.get()) {
                            sock = try {
                                wifiNet?.socketFactory?.createSocket() ?: Socket()
                            } catch (_: Throwable) {
                                Socket()
                            }
                            try { wifiNet?.bindSocket(sock) } catch (_: Throwable) {}
                            sock.connect(InetSocketAddress(h, p), timeoutMs)
                            found.add(DiscoveredWifiEndpoint(h, p, "Found"))
                        }
                    } catch (_: Throwable) {
                    } finally {
                        try { sock?.close() } catch (_: Throwable) {}
                        latch.countDown()
                    }
                }
            }
        }
        try { latch.await(4, TimeUnit.SECONDS) } catch (_: Throwable) {}
        pool.shutdownNow()
        return sortEndpoints(found)
    }

    private fun sortEndpoints(found: List<DiscoveredWifiEndpoint>): List<DiscoveredWifiEndpoint> =
        found.distinctBy { it.host to it.port }.sortedWith(compareBy<DiscoveredWifiEndpoint> {
            when (it.port) {
                9999 -> 0
                8899 -> 1
                502 -> 2
                8088 -> 3
                10000 -> 4
                15000 -> 5
                else -> 6
            }
        }.thenBy { if (it.host == "10.10.100.254") 1 else 0 })

    private fun discoverWifiEndpoints(
        priorityHosts: List<String> = emptyList(),
        ports: List<Int> = EpeverProtocol.CORE_WIFI_PORTS,
        timeoutMs: Int = 300,
    ): List<DiscoveredWifiEndpoint> {
        val found = CopyOnWriteArrayList<DiscoveredWifiEndpoint>()
        try {
            val wifiNet = findWifiNetwork()
            val prefixes = mutableSetOf<String>()
            var localIp = ""

            if (wifiNet != null) {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val props = cm?.getLinkProperties(wifiNet)
                props?.linkAddresses.orEmpty().forEach { la ->
                    val addr = la.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: ""
                        if (ip.count { c -> c == '.' } == 3) {
                            localIp = ip
                            prefixes.add(ip.substringBeforeLast('.'))
                        }
                    }
                }
            }

            val hosts = LinkedHashSet<String>()
            priorityHosts.forEach { if (EpeverProtocol.isValidHost(it)) hosts.add(it) }
            hosts.add("10.10.100.254")
            prefixes.forEach { prefix ->
                for (hostNum in 1..254) {
                    val candidate = "$prefix.$hostNum"
                    if (candidate != localIp) hosts.add(candidate)
                }
            }
            if (prefixes.isEmpty()) {
                for (hostNum in 1..254) hosts.add("192.168.1.$hostNum")
            }

            val pool = Executors.newFixedThreadPool(64)
            val latch = CountDownLatch(hosts.size)

            for (h in hosts) {
                pool.execute {
                    try {
                        for (p in ports) {
                            if (!wifiRunning.get()) break
                            var sock: Socket? = null
                            try {
                                sock = try {
                                    wifiNet?.socketFactory?.createSocket() ?: Socket()
                                } catch (_: Throwable) {
                                    Socket()
                                }
                                try { wifiNet?.bindSocket(sock) } catch (_: Throwable) {}
                                sock.connect(InetSocketAddress(h, p), timeoutMs)
                                found.add(DiscoveredWifiEndpoint(h, p, "Found"))
                            } catch (_: Throwable) {
                            } finally {
                                try {
                                    sock?.close()
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            latch.await(15, TimeUnit.SECONDS)
            pool.shutdownNow()
        } catch (_: Throwable) {
        }

        return sortEndpoints(found)
    }

    private data class ProbeMatch(
        val wire: String,
        val profile: String,
        val slaveId: Int,
        val fc: Int = EpeverProtocol.FC_READ_INPUT_REGS,
        val usedWake: Boolean = false,
    )

    private data class ProbeOutcome(
        val match: ProbeMatch? = null,
        val sawBytes: Boolean = false,
        val sawNonModbus: Boolean = false,
        val nonModbusKind: String = "",
        val sawExcOnly: Boolean = false,
    )

    private data class DetectedProfile(
        val profile: String,
        val fc: Int,
        val firstOkAddr: Int,
        val firstOkHex: String,
    )

    private data class BatchQueryResult(
        val parsed: ModbusParseResult,
        val totalRead: Int,
        val rawHex: String = "",
        val rawSample: ByteArray = ByteArray(0),
    )

    private fun peekPassiveBytesDetailed(input: InputStream, waitMs: Long = 350L): Pair<Int, ByteArray> {
        val acc = ArrayList<Byte>(64)
        val deadline = System.currentTimeMillis() + waitMs
        try {
            while (System.currentTimeMillis() < deadline && wifiRunning.get() && acc.size < 128) {
                if (input.available() > 0) {
                    val buf = ByteArray(128)
                    val n = input.read(buf)
                    if (n <= 0) break
                    for (i in 0 until n) if (acc.size < 128) acc.add(buf[i])
                } else {
                    Thread.sleep(40L)
                }
            }
        } catch (_: Throwable) {
        }
        return acc.size to acc.toByteArray()
    }

    private fun probeConnectedSocket(
        socket: Socket,
        defaultPort: Int,
        diag: MutableList<String>? = null,
    ): ProbeOutcome {
        fun dLog(msg: String) {
            if (diag != null) {
                diag.add(msg)
                if (diag.size > 120) diag.removeAt(0)
            }
        }
        val primaryWire = if (defaultPort == 502) "Modbus-TCP" else "RTU-TCP"
        val altWire = if (defaultPort == 502) "RTU-TCP" else "Modbus-TCP"
        val profPref = _state.value.profilePref
        val profileCandidates = when (profPref) {
            "upower" -> listOf("upower")
            "tracer" -> listOf("tracer")
            else -> listOf("upower", "tracer")
        }
        val slavePref = _state.value.slavePref
        val slaves = if (slavePref > 0) listOf(slavePref) else listOf(1, 10, 4, 3, 2, 5, 255)
        var sawBytes = false
        var sawNonModbus = false
        var sawExcOnly = false
        var nonModbusKind = ""

        try {
            socket.soTimeout = 950
            val input = socket.getInputStream()
            val output = socket.getOutputStream()

            // Passively peek first in case the stick sends a login/heartbeat on connect
            val (pn, pbytes) = peekPassiveBytesDetailed(input, 450L)
            if (pn > 0) {
                sawBytes = true
                val kind = EpeverProtocol.classifyNonModbusBytes(pbytes)
                if (kind.isNotEmpty()) nonModbusKind = kind
                dLog("Passive connect bytes ($pn B, $kind): ${EpeverProtocol.toHex(pbytes, 24)}")
            }

            for (round in listOf("clean", "wake")) {
                if (round == "wake") {
                    val (wn, whex) = sendWakeFrameAndPeek(input, output)
                    if (wn > 0) {
                        sawBytes = true
                        dLog("Listen wake reply ($wn B): $whex")
                    }
                }
                for (wire in listOf(primaryWire, altWire)) {
                    for (s in slaves) {
                        for (p in profileCandidates) {
                            val batch = EpeverProtocol.probeBatchesFor(p).first()
                            if (!wifiRunning.get() || socket.isClosed) {
                                return ProbeOutcome(null, sawBytes, sawNonModbus, nonModbusKind, sawExcOnly)
                            }
                            val qr = queryWifiBatchDetailed(input, output, wire, s, batch.startAddr, batch.qty, timeoutMs = 900L)
                            if (qr.totalRead > 0) sawBytes = true
                            val res = qr.parsed
                            if (res is ModbusParseResult.Ok) {
                                return ProbeOutcome(ProbeMatch(wire, p, res.slaveId, usedWake = round == "wake"), true, false)
                            }
                            if (res is ModbusParseResult.Exception) {
                                sawExcOnly = true
                                dLog("Listen $wire slave=${res.slaveId} ${String.format("0x%04X", batch.startAddr)} -> EXC 0x${res.exceptionCode.toString(16)}")
                                val found = detectWorkingProfile(socket, input, output, wire, res.slaveId, profileCandidates, { dLog(it) })
                                if (found != null) {
                                    return ProbeOutcome(ProbeMatch(wire, found.profile, res.slaveId, found.fc, usedWake = round == "wake"), true, false)
                                }
                            }
                            if (qr.totalRead >= 4) {
                                sawNonModbus = true
                                val kind = EpeverProtocol.classifyNonModbusBytes(qr.rawSample)
                                if (kind.isNotEmpty()) nonModbusKind = kind
                                dLog("Listen $wire s=$s non-Modbus ($kind): ${qr.rawHex}")
                            }
                        }
                    }
                    // Try FC 0x03 holding regs & 0x2B Device ID on fast slaves
                    val fastSlaves = if (slavePref > 0) listOf(slavePref) else listOf(1, 10)
                    for (s in fastSlaves) {
                        if (!wifiRunning.get() || socket.isClosed) {
                            return ProbeOutcome(null, sawBytes, sawNonModbus, nonModbusKind, sawExcOnly)
                        }
                        val p = profileCandidates.first()
                        val batch = EpeverProtocol.probeBatchesFor(p).first()
                        val hqr = queryWifiBatchDetailed(
                            input, output, wire, s, batch.startAddr, batch.qty,
                            timeoutMs = 800L,
                            fc = EpeverProtocol.FC_READ_HOLDING_REGS,
                        )
                        if (hqr.totalRead > 0) sawBytes = true
                        if (hqr.parsed is ModbusParseResult.Ok) {
                            return ProbeOutcome(
                                ProbeMatch(wire, p, hqr.parsed.slaveId, EpeverProtocol.FC_READ_HOLDING_REGS, usedWake = round == "wake"),
                                true, false,
                            )
                        }
                        val (idRes, idRaw) = queryWifiDeviceIdDetailed(input, output, wire, s, timeoutMs = 700L)
                        if (idRaw > 0) sawBytes = true
                        if (idRes is ModbusParseResult.DeviceId) {
                            dLog("Listen ID s=${idRes.slaveId}: ${idRes.model} ${idRes.firmware}".trim())
                            val inferred = EpeverProtocol.inferProfileFromModel(idRes.model)
                            val prof = if (profPref != "auto") profPref else (inferred ?: "upower")
                            val found = detectWorkingProfile(socket, input, output, wire, idRes.slaveId, listOf(prof) + profileCandidates.filter { it != prof }, { dLog(it) })
                            if (found != null) {
                                return ProbeOutcome(ProbeMatch(wire, found.profile, idRes.slaveId, found.fc, usedWake = round == "wake"), true, false)
                            }
                            sawExcOnly = true
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            dLog("Listen probe err: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(48)}")
        }
        return ProbeOutcome(null, sawBytes, sawNonModbus, nonModbusKind, sawExcOnly)
    }

    private fun tryConnectAndProbe(
        host: String,
        port: Int,
        diag: MutableList<String>? = null,
    ): ProbeOutcome {
        fun dLog(msg: String) {
            if (diag != null) {
                diag.add(msg)
                if (diag.size > 120) diag.removeAt(0)
            }
        }

        val primaryWire = if (port == 502) "Modbus-TCP" else "RTU-TCP"
        val altWire = if (port == 502) "RTU-TCP" else "Modbus-TCP"
        val profPref = _state.value.profilePref
        val profileCandidates = when (profPref) {
            "upower" -> listOf("upower")
            "tracer" -> listOf("tracer")
            else -> listOf("upower", "tracer")
        }
        val slavePref = _state.value.slavePref
        val fastSlaves = if (slavePref > 0) listOf(slavePref) else listOf(1, 10, 4, 3)
        val extraSlaves = if (slavePref > 0) emptyList() else listOf(2, 5, 255)

        var sawBytes = false
        var sawNonModbus = false
        var sawExcOnly = false
        var nonModbusKind = ""
        val probedExcSlaves = HashSet<String>()
        var firstExcTarget: Pair<String, Int>? = null

        // Research-backed probe order:
        // 1) Clean FC 0x04 reads on 0x3500 (UPower-Hi/UC5542) & 0x3100 (Tracer) FIRST — no 7s 0x2B stall!
        // 2) EPEVER WiFi-2.4G-RJ45-D magic wake (20 02 00 00) -> same socket + reconnect socket (HA/Python fix!)
        // 3) Alternate wire framing (Modbus-TCP <-> RTU-TCP) both clean and woken
        val plans = listOf(
            Triple("clean", primaryWire, fastSlaves),
            Triple("wake_same", primaryWire, fastSlaves + extraSlaves),
            Triple("wake_reopen", primaryWire, fastSlaves),
            Triple("clean", altWire, fastSlaves),
            Triple("wake_same", altWire, fastSlaves),
        )

        for ((mode, wire, slaves) in plans) {
            if (!wifiRunning.get()) return ProbeOutcome(null, sawBytes, sawNonModbus, nonModbusKind, sawExcOnly)
            // Once we got a valid-CRC Modbus exception on this framing, skip wake frames & alternate wire framing
            if (sawExcOnly && (mode != "clean" || wire != primaryWire)) continue
            val doWake = mode != "clean"
            var socket: Socket? = null
            try {
                socket = openWifiSocket(host, port)
                socket.soTimeout = 950
                wifiSocket = socket
                var input = socket.getInputStream()
                var output = socket.getOutputStream()

                if (mode == "wake_same") {
                    val (wn, whex) = sendWakeFrameAndPeek(input, output)
                    if (wn > 0) {
                        sawBytes = true
                        dLog("$host:$port wake reply ($wn B): $whex")
                    }
                } else if (mode == "wake_reopen") {
                    // Documented HA/pymodbus sequence: send 20 02 00 00, close, then reconnect cleanly for Modbus
                    val (wn, whex) = sendWakeFrameAndPeek(input, output)
                    if (wn > 0) {
                        sawBytes = true
                        dLog("$host:$port wake-reopen reply ($wn B): $whex")
                    }
                    try { socket.close() } catch (_: Throwable) {}
                    try { Thread.sleep(450L) } catch (_: Throwable) {}
                    socket = openWifiSocket(host, port)
                    socket.soTimeout = 950
                    wifiSocket = socket
                    input = socket.getInputStream()
                    output = socket.getOutputStream()
                } else {
                    val (pn, pbytes) = peekPassiveBytesDetailed(input, 200L)
                    if (pn > 0) {
                        sawBytes = true
                        val kind = EpeverProtocol.classifyNonModbusBytes(pbytes)
                        if (kind.isNotEmpty()) nonModbusKind = kind
                        dLog("$host:$port passive ($pn B, $kind): ${EpeverProtocol.toHex(pbytes, 24)}")
                    }
                }

                // 1) Fast direct FC 0x04 input register probe (0x3500 UPower-Hi/UC5542, 0x3100 Tracer)
                for (s in slaves) {
                    if (!wifiRunning.get() || socket.isClosed) break
                    for (p in profileCandidates) {
                        val batch = EpeverProtocol.probeBatchesFor(p).first()
                        val qr = queryWifiBatchDetailed(input, output, wire, s, batch.startAddr, batch.qty, timeoutMs = 950L)
                        if (qr.totalRead > 0) sawBytes = true
                        val res = qr.parsed
                        if (res is ModbusParseResult.Ok) {
                            if (res.slaveId != s) {
                                dLog("$host:$port auto-detected actual slave=$s -> ${res.slaveId}")
                            }
                            dLog("$host:$port $wire s=${res.slaveId} ${String.format("0x%04X", batch.startAddr)} -> OK (${qr.rawHex})")
                            return ProbeOutcome(ProbeMatch(wire, p, res.slaveId, usedWake = doWake), sawBytes = true, sawNonModbus = false)
                        }
                        if (res is ModbusParseResult.Exception) {
                            sawExcOnly = true
                            val key = "$wire:${res.slaveId}"
                            if (firstExcTarget == null) firstExcTarget = wire to res.slaveId
                            dLog("$host:$port $wire slave=${res.slaveId} ${String.format("0x%04X", batch.startAddr)} -> EXC 0x${res.exceptionCode.toString(16)}")
                            if (probedExcSlaves.add(key)) {
                                // Only accept a profile/FC match once a real ModbusParseResult.Ok register replies!
                                val found = detectWorkingProfile(socket, input, output, wire, res.slaveId, profileCandidates, { dLog(it) })
                                if (found != null) {
                                    dLog("FOUND OK: $wire s=${res.slaveId} ${found.profile} FC=0x0${found.fc} @ ${String.format("0x%04X", found.firstOkAddr)} (${found.firstOkHex})")
                                    return ProbeOutcome(ProbeMatch(wire, found.profile, res.slaveId, found.fc, usedWake = doWake), sawBytes = true, sawNonModbus = false)
                                }
                            }
                            // Move to next slave ID instead of looping on the same EXC slave
                            break
                        }
                        if (qr.totalRead >= 4) {
                            sawNonModbus = true
                            val kind = EpeverProtocol.classifyNonModbusBytes(qr.rawSample)
                            if (kind.isNotEmpty()) nonModbusKind = kind
                            dLog("$host:$port $wire s=$s non-Modbus (${qr.totalRead} B, $kind): ${qr.rawHex}")
                        }
                    }
                }

                // 2) Fallback: FC 0x03 Holding Registers & 0x2B/0x0E Device Identification on primary fast slaves
                if (mode != "wake_reopen") {
                    for (s in fastSlaves) {
                        if (!wifiRunning.get() || socket.isClosed) break
                        val p = profileCandidates.first()
                        val batch = EpeverProtocol.probeBatchesFor(p).first()
                        val hqr = queryWifiBatchDetailed(
                            input, output, wire, s, batch.startAddr, batch.qty,
                            timeoutMs = 850L,
                            fc = EpeverProtocol.FC_READ_HOLDING_REGS,
                        )
                        if (hqr.totalRead > 0) sawBytes = true
                        if (hqr.parsed is ModbusParseResult.Ok) {
                            dLog("$host:$port $wire s=${hqr.parsed.slaveId} FC=0x03 ${String.format("0x%04X", batch.startAddr)} -> OK (${hqr.rawHex})")
                            return ProbeOutcome(ProbeMatch(wire, p, hqr.parsed.slaveId, EpeverProtocol.FC_READ_HOLDING_REGS, usedWake = doWake), sawBytes = true, sawNonModbus = false)
                        }
                        if (hqr.parsed is ModbusParseResult.Exception) {
                            sawExcOnly = true
                            if (firstExcTarget == null) firstExcTarget = wire to hqr.parsed.slaveId
                            dLog("$host:$port $wire slave=${hqr.parsed.slaveId} FC=0x03 ${String.format("0x%04X", batch.startAddr)} -> EXC 0x${hqr.parsed.exceptionCode.toString(16)}")
                        }
                        val (idRes, idRaw) = queryWifiDeviceIdDetailed(input, output, wire, s, timeoutMs = 700L)
                        if (idRaw > 0) sawBytes = true
                        if (idRes is ModbusParseResult.DeviceId) {
                            dLog("$host:$port ID s=${idRes.slaveId}: model=\"${idRes.model}\" fw=\"${idRes.firmware}\"")
                            val inferred = EpeverProtocol.inferProfileFromModel(idRes.model)
                            val prof = if (profPref != "auto") profPref else (inferred ?: "upower")
                            val ordered = listOf(prof) + profileCandidates.filter { it != prof }
                            val found = detectWorkingProfile(socket, input, output, wire, idRes.slaveId, ordered, { dLog(it) })
                            if (found != null) {
                                return ProbeOutcome(ProbeMatch(wire, found.profile, idRes.slaveId, found.fc, usedWake = doWake), sawBytes = true, sawNonModbus = false)
                            }
                            sawExcOnly = true
                            if (firstExcTarget == null) firstExcTarget = wire to idRes.slaveId
                        } else if (idRes is ModbusParseResult.Exception) {
                            sawExcOnly = true
                            dLog("$host:$port $wire slave=${idRes.slaveId} 0x2B -> EXC 0x${idRes.exceptionCode.toString(16)}")
                            if (firstExcTarget == null) firstExcTarget = wire to idRes.slaveId
                        }
                    }
                }

                socket.close()
                if (wifiSocket === socket) wifiSocket = null
            } catch (e: Throwable) {
                dLog("$host:$port $mode/$wire err: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(48)}")
                try { socket?.close() } catch (_: Throwable) {}
                if (wifiSocket === socket) wifiSocket = null
            }
        }

        // 3) If the inverter answered valid Modbus EXC across standard 0x31xx/0x35xx probes,
        // perform ONE fast strictly READ-ONLY bus & register sweep to map the exact UC5542 layout.
        val excTarget = firstExcTarget
        if (sawExcOnly && excTarget != null && wifiRunning.get()) {
            val (sweepWire, sweepSlave) = excTarget
            var sweepSocket: Socket? = null
            try {
                sweepSocket = openWifiSocket(host, port)
                sweepSocket.soTimeout = 450
                wifiSocket = sweepSocket
                val input = sweepSocket.getInputStream()
                val output = sweepSocket.getOutputStream()

                // 3a) Check which slave IDs (1..10) respond on this RS-485 bus
                val liveSlaves = ArrayList<String>()
                var slaveMatch: ProbeMatch? = null
                for (sid in 1..10) {
                    if (!wifiRunning.get() || sweepSocket.isClosed) break
                    val q35 = queryWifiBatchDetailed(input, output, sweepWire, sid, 0x3500, 1, timeoutMs = 280L, fc = EpeverProtocol.FC_READ_INPUT_REGS)
                    val q31 = queryWifiBatchDetailed(input, output, sweepWire, sid, 0x3100, 1, timeoutMs = 280L, fc = EpeverProtocol.FC_READ_INPUT_REGS)
                    val q30 = queryWifiBatchDetailed(input, output, sweepWire, sid, 0x3000, 1, timeoutMs = 280L, fc = EpeverProtocol.FC_READ_INPUT_REGS)
                    val p35 = q35.parsed
                    val p31 = q31.parsed
                    val p30 = q30.parsed
                    if (p35 is ModbusParseResult.Ok && slaveMatch == null) {
                        slaveMatch = ProbeMatch(sweepWire, "upower", sid, EpeverProtocol.FC_READ_INPUT_REGS, usedWake = false)
                    } else if (p31 is ModbusParseResult.Ok && slaveMatch == null) {
                        slaveMatch = ProbeMatch(sweepWire, "tracer", sid, EpeverProtocol.FC_READ_INPUT_REGS, usedWake = false)
                    }
                    fun tag(r: ModbusParseResult): String = when (r) {
                        is ModbusParseResult.Ok -> "OK(${r.registers.firstOrNull() ?: 0})"
                        is ModbusParseResult.Exception -> "E${r.exceptionCode}"
                        else -> "-"
                    }
                    if (p35 !is ModbusParseResult.Incomplete || p31 !is ModbusParseResult.Incomplete || p30 !is ModbusParseResult.Incomplete) {
                        liveSlaves.add("s$sid[${tag(p35)}/${tag(p31)}/${tag(p30)}]")
                    }
                    try { Thread.sleep(20L) } catch (_: InterruptedException) { break }
                }
                if (liveSlaves.isNotEmpty()) {
                    dLog("Bus slaves (3500/3100/3000): ${liveSlaves.joinToString(" ")}")
                }
                if (slaveMatch != null) {
                    return ProbeOutcome(slaveMatch, sawBytes = true, sawNonModbus = false)
                }

                // 3b) Sweep all candidate blocks on BOTH FC 0x04 (Input) and FC 0x03 (Holding)
                val nonZeroHits = ArrayList<String>()
                val zeroHits = ArrayList<String>()
                var excCount = 0
                var matchFromSweep: ProbeMatch? = null
                val knownRealtime = setOf(0x3500, 0x3521, 0x3549, 0x3580, 0x3100, 0x310C, 0x311A, 0x331A)
                var firstDumpDone = false
                val dumpPairs = ArrayList<String>()

                for (fc in listOf(EpeverProtocol.FC_READ_INPUT_REGS, EpeverProtocol.FC_READ_HOLDING_REGS)) {
                    for (addr in EpeverProtocol.DIAGNOSTIC_SWEEP_ADDRS) {
                        if (!wifiRunning.get() || sweepSocket.isClosed) break
                        val qr = queryWifiBatchDetailed(input, output, sweepWire, sweepSlave, addr, 1, timeoutMs = 350L, fc = fc)
                        val parsed = qr.parsed
                        if (parsed is ModbusParseResult.Ok && parsed.registers.isNotEmpty()) {
                            val v = parsed.registers[0]
                            val label = String.format("0x%04X/%d=%d", addr, fc, v)
                            if (v != 0) nonZeroHits.add(String.format("0x%04X/%d=%d(0x%04X)", addr, fc, v, v))
                            else zeroHits.add(label)
                            if (matchFromSweep == null && addr in knownRealtime) {
                                val prof = if (addr >= 0x3500) "upower" else "tracer"
                                matchFromSweep = ProbeMatch(sweepWire, prof, sweepSlave, fc, usedWake = false)
                            }
                            if (!firstDumpDone && v != 0) {
                                firstDumpDone = true
                                for (off in 0 until 8) {
                                    val dq = queryWifiBatchDetailed(input, output, sweepWire, sweepSlave, addr + off, 1, timeoutMs = 300L, fc = fc)
                                    val dp = dq.parsed
                                    if (dp is ModbusParseResult.Ok && dp.registers.isNotEmpty()) {
                                        dumpPairs.add(String.format("%04X=%d", addr + off, dp.registers[0]))
                                    }
                                    try { Thread.sleep(15L) } catch (_: InterruptedException) { break }
                                }
                            }
                        } else if (parsed is ModbusParseResult.Exception) {
                            excCount += 1
                        }
                        try { Thread.sleep(20L) } catch (_: InterruptedException) { break }
                    }
                }

                // 3c) Contiguous probe of 0x3000..0x300F (FC 0x04) since UC5542 replied OK on 0x3000
                val blk3000 = ArrayList<String>()
                for (a in 0x3000..0x300F) {
                    if (!wifiRunning.get() || sweepSocket.isClosed) break
                    val qr = queryWifiBatchDetailed(input, output, sweepWire, sweepSlave, a, 1, timeoutMs = 280L, fc = EpeverProtocol.FC_READ_INPUT_REGS)
                    val p = qr.parsed
                    if (p is ModbusParseResult.Ok && p.registers.isNotEmpty()) {
                        blk3000.add(String.format("%02X=%d", a - 0x3000, p.registers[0]))
                    } else if (p is ModbusParseResult.Exception) {
                        blk3000.add(String.format("%02X=E%d", a - 0x3000, p.exceptionCode))
                    }
                    try { Thread.sleep(15L) } catch (_: InterruptedException) { break }
                }

                if (nonZeroHits.isNotEmpty()) {
                    dLog("Sweep NON-ZERO [${nonZeroHits.size}]: ${nonZeroHits.take(14).joinToString(", ")}")
                    if (nonZeroHits.size > 14) dLog("Sweep NON-ZERO cont: ${nonZeroHits.drop(14).take(14).joinToString(", ")}")
                }
                if (dumpPairs.isNotEmpty()) {
                    dLog("First block dump: ${dumpPairs.joinToString(" ")}")
                }
                if (zeroHits.isNotEmpty()) {
                    dLog("Sweep ZERO [${zeroHits.size}]: ${zeroHits.take(12).joinToString(", ")}")
                }
                if (blk3000.isNotEmpty()) {
                    dLog("0x3000..0F/FC4: ${blk3000.joinToString(" ")}")
                }
                dLog("Sweep summary ($sweepWire s=$sweepSlave): ${nonZeroHits.size} nz, ${zeroHits.size} zero, $excCount EXC")

                if (matchFromSweep != null) {
                    return ProbeOutcome(matchFromSweep, sawBytes = true, sawNonModbus = false)
                }
                sweepSocket.close()
                if (wifiSocket === sweepSocket) wifiSocket = null
            } catch (e: Throwable) {
                dLog("Sweep err: ${e.javaClass.simpleName}: ${e.message.orEmpty().take(40)}")
                try { sweepSocket?.close() } catch (_: Throwable) {}
                if (wifiSocket === sweepSocket) wifiSocket = null
            }
        }

        if (!sawBytes) {
            dLog("Probed $host:$port -> TCP opened, 0 B reply across ${plans.size} plans")
        }
        return ProbeOutcome(null, sawBytes, sawNonModbus, nonModbusKind, sawExcOnly)
    }

    private fun detectWorkingProfile(
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        wireProto: String,
        slaveId: Int,
        candidates: List<String>,
        dLog: ((String) -> Unit)? = null,
    ): DetectedProfile? {
        val prevTimeout = try { socket.soTimeout } catch (_: Throwable) { 950 }
        try { socket.soTimeout = 900 } catch (_: Throwable) {}
        val summary = ArrayList<String>()
        try {
            // Query Device ID first (strictly read-only 0x2B/0x0E) to log model & firmware if supported
            val (idRes, _) = queryWifiDeviceIdDetailed(input, output, wireProto, slaveId, timeoutMs = 700L)
            if (idRes is ModbusParseResult.DeviceId) {
                dLog?.invoke("ID ($wireProto s=$slaveId): model=\"${idRes.model}\" fw=\"${idRes.firmware}\"")
            } else if (idRes is ModbusParseResult.Exception) {
                summary.add("ID:EXC${idRes.exceptionCode}")
            }

            // Probe both FC 0x04 (Input) and FC 0x03 (Holding) across all verified real-time registers
            for (fc in listOf(EpeverProtocol.FC_READ_INPUT_REGS, EpeverProtocol.FC_READ_HOLDING_REGS)) {
                for (p in candidates) {
                    for (probe in EpeverProtocol.probeBatchesFor(p)) {
                        if (!wifiRunning.get() || socket.isClosed) return null
                        val qr = queryWifiBatchDetailed(
                            input, output, wireProto, slaveId, probe.startAddr, probe.qty,
                            timeoutMs = 750L,
                            fc = fc,
                        )
                        val res = qr.parsed
                        val tag = String.format("0x%04X/%d", probe.startAddr, fc)
                        if (res is ModbusParseResult.Ok) {
                            summary.add("$tag=OK")
                            dLog?.invoke("Probe s=$slaveId: ${summary.joinToString(" ")}")
                            return DetectedProfile(p, fc, probe.startAddr, qr.rawHex)
                        } else if (res is ModbusParseResult.Exception) {
                            summary.add("$tag=EXC${res.exceptionCode}")
                        } else {
                            summary.add("$tag=TO")
                        }
                        try { Thread.sleep(40L) } catch (_: InterruptedException) { return null }
                    }
                }
            }
            if (summary.isNotEmpty()) {
                dLog?.invoke("Probe s=$slaveId (no OK): ${summary.take(24).joinToString(" ")}")
            }
        } finally {
            try { socket.soTimeout = prevTimeout } catch (_: Throwable) {}
        }
        return null
    }

    fun connectWifi(host: String? = null, port: Int? = null, proto: String? = null) {
        val targetHost = (host ?: _state.value.wifiHost).trim()
        if (targetHost.isEmpty()) {
            autoConnectWifi()
            return
        }
        val targetPort = (port ?: _state.value.wifiPort).coerceIn(1, 65535)
        val targetProto = proto ?: _state.value.wifiProto
        if (!EpeverProtocol.isValidHost(targetHost)) {
            autoConnectWifi()
            return
        }
        updateWifiConfig(targetHost, targetPort, targetProto)
        disconnectBleInternal()
        disconnectWifiInternal()
        wifiRunning.set(true)

        _state.update {
            it.copy(
                transport = "wifi",
                connState = "Connecting",
                wifiDiagLines = listOf("Manual connect → $targetHost:$targetPort"),
                statusNote = "Connecting to $targetHost:$targetPort…",
            )
        }
        executor.execute {
            val diag = ArrayList<String>(24)
            val localIp = getWifiLocalIp()
            val gatewayIp = getWifiGatewayIp()
            diag.add("Manual connect → $targetHost:$targetPort")
            diag.add("Phone WiFi: ${localIp.ifEmpty { "?" }} · Gateway: ${gatewayIp.ifEmpty { "?" }}")
            val outcome = tryConnectAndProbe(targetHost, targetPort, diag)
            val matched = outcome.match
            if (matched != null) {
                val (wire, profile, slave, fc, usedWake) = matched
                diag.add("MATCH: $targetHost:$targetPort · $wire · $profile · slave=$slave · FC=0x0$fc · wake=$usedWake")
                _state.update { it.copy(detectedStickIp = targetHost, phoneWifiIp = localIp, wifiDiagLines = diag.toList()) }
                runWifiPollLoop(targetHost, targetPort, wire, profile, slave, fc, usedWake)
            } else if (host == null) {
                autoConnectWifi()
            } else {
                val (httpOpen, banner) = probeStickHttp(targetHost)
                if (httpOpen) diag.add("HTTP :80 open on $targetHost${if (banner.isNotEmpty()) " ($banner)" else ""}")
                else diag.add("HTTP :80 closed on $targetHost")
                val info = inspectStickViaHfAt(targetHost)
                if (info.netpRaw.isNotEmpty()) diag.add("AT+NETP ($targetHost): ${info.netpRaw}")
                if (info.sockbRaw.isNotEmpty()) diag.add("AT+SOCKB ($targetHost): ${info.sockbRaw}")
                if (info.verRaw.isNotEmpty()) diag.add("AT+VER ($targetHost): ${info.verRaw}")
                val modeHint = when {
                    info.serverPorts.isNotEmpty() -> if (info.hasClientMode) "dual" else "server"
                    info.hasClientMode -> "cloud"
                    else -> ""
                }
                val kindSuffix = if (outcome.nonModbusKind.isNotEmpty()) " (${outcome.nonModbusKind})" else ""
                wifiRunning.set(false)
                _state.update {
                    it.copy(
                        connState = "Failed",
                        detectedStickIp = if (httpOpen || info.summary.isNotEmpty()) targetHost else it.detectedStickIp,
                        detectedStickInfo = info.summary.ifEmpty { it.detectedStickInfo },
                        stickModeHint = modeHint.ifEmpty { it.stickModeHint },
                        stickHttpOpen = httpOpen,
                        phoneWifiIp = localIp,
                        wifiDiagLines = diag.toList(),
                        statusNote = when {
                            outcome.sawExcOnly ->
                                "Inverter at $targetHost:$targetPort replied (Modbus exception) but didn't match standard register blocks. Tap Copy Report below."
                            modeHint == "cloud" ->
                                "Stick at $targetHost is in cloud-only mode. Tap Enable Local Mode (Port 9999), Open Stick Setup, or Bluetooth."
                            outcome.sawBytes ->
                                "Device at $targetHost:$targetPort replied with non-Modbus data$kindSuffix. Close Solar Guardian or check WiFi Diagnostics."
                            else ->
                                "Could not reach inverter at $targetHost:$targetPort. Check address, port, and WiFi Diagnostics below."
                        },
                    )
                }
            }
        }
    }

    fun disconnect() {
        wifiScanning.set(false)
        disconnectWifiInternal()
        disconnectBleInternal()
        _state.update {
            it.copy(
                connState = "Disconnected",
                isScanning = false,
                isScanningWifi = false,
                isListening = false,
                reconnectAttempt = 0,
                statusNote = "Disconnected.",
            )
        }
    }

    private fun closeServerSockets() {
        for (s in wifiServerSockets) {
            try { s.close() } catch (_: Throwable) {}
        }
        wifiServerSockets.clear()
    }

    private fun disconnectWifiInternal() {
        wifiRunning.set(false)
        wifiListening.set(false)
        closeServerSockets()
        try {
            wifiSocket?.close()
        } catch (_: Throwable) {
        }
        wifiSocket = null
    }

    @Suppress("DEPRECATION")
    private fun findWifiNetwork(): Network? {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return null
            val active = cm.activeNetwork
            if (active != null) {
                val caps = cm.getNetworkCapabilities(active)
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                    return active
                }
            }
            cm.allNetworks.firstOrNull { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun openWifiSocket(host: String, port: Int): Socket {
        val wifiNet = findWifiNetwork()
        var socket: Socket? = null
        try {
            socket = try {
                wifiNet?.socketFactory?.createSocket() ?: Socket()
            } catch (_: Throwable) {
                Socket()
            }
            socket.tcpNoDelay = true
            socket.soTimeout = 1_800
            socket.connect(InetSocketAddress(host, port), 2_800)
            return socket
        } catch (e: IOException) {
            try { socket?.close() } catch (_: Throwable) {}
            // Fast-fail on genuine refused/timeout so closed ports don't double-wait
            if (wifiNet == null || e is ConnectException || e is SocketTimeoutException) throw e
            val fallback = Socket()
            fallback.tcpNoDelay = true
            fallback.soTimeout = 1_800
            fallback.connect(InetSocketAddress(host, port), 2_800)
            return fallback
        }
    }

    private fun drainInput(input: InputStream) {
        try {
            while (input.available() > 0) {
                val skipBuf = ByteArray(256)
                if (input.read(skipBuf) <= 0) break
            }
        } catch (_: Throwable) {
        }
    }

    private fun sendWakeFrame(input: InputStream, output: OutputStream) {
        sendWakeFrameAndPeek(input, output)
    }

    private fun sendWakeFrameAndPeek(input: InputStream, output: OutputStream): Pair<Int, String> {
        return try {
            output.write(EpeverProtocol.WIFI_WAKE_MAGIC)
            output.flush()
            Thread.sleep(320L)
            val acc = ArrayList<Byte>(32)
            while (input.available() > 0 && acc.size < 64) {
                val skipBuf = ByteArray(64)
                val n = input.read(skipBuf)
                if (n <= 0) break
                for (i in 0 until n) acc.add(skipBuf[i])
            }
            val hex = if (acc.isNotEmpty()) EpeverProtocol.toHex(acc.toByteArray(), 24) else ""
            acc.size to hex
        } catch (_: Throwable) {
            0 to ""
        }
    }

    private fun queryWifiDeviceIdDetailed(
        input: InputStream,
        output: OutputStream,
        wireProto: String,
        slaveId: Int,
        timeoutMs: Long,
    ): Pair<ModbusParseResult, Int> {
        var totalRead = 0
        return try {
            drainInput(input)
            val req = if (wireProto == "Modbus-TCP") {
                EpeverProtocol.buildReadDeviceIdTcp(
                    txId = txCounter.getAndIncrement() and 0xFFFF,
                    slaveId = slaveId,
                )
            } else {
                EpeverProtocol.buildReadDeviceIdRtu(slaveId)
            }
            output.write(req)
            output.flush()

            val acc = mutableListOf<Byte>()
            val tmp = ByteArray(256)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline && wifiRunning.get()) {
                val read = input.read(tmp)
                if (read < 0) return ModbusParseResult.Incomplete to totalRead
                if (read > 0) {
                    totalRead += read
                    for (i in 0 until read) acc.add(tmp[i])
                    val parsed = if (wireProto == "Modbus-TCP") {
                        EpeverProtocol.parseTcpResponse(acc)
                    } else {
                        EpeverProtocol.parseRtuResponse(acc, slaveId)
                    }
                    if (parsed !is ModbusParseResult.Incomplete) return parsed to totalRead
                }
            }
            ModbusParseResult.Incomplete to totalRead
        } catch (_: Throwable) {
            ModbusParseResult.Incomplete to totalRead
        }
    }

    private fun runWifiPollLoop(
        host: String,
        port: Int,
        initialWire: String,
        initialProfile: String,
        initialSlave: Int,
        initialFc: Int = EpeverProtocol.FC_READ_INPUT_REGS,
        usedWake: Boolean = false,
    ) {
        val activeWire: String = initialWire
        var activeProfile: String = initialProfile
        var activeSlave: Int = initialSlave
        val activeFc: Int = initialFc
        var attempt = 0
        var swappedProfileOnce = false

        while (wifiRunning.get()) {
            var socket: Socket? = wifiSocket
            try {
                if (socket == null || socket.isClosed || !socket.isConnected) {
                    attempt += 1
                    _state.update {
                        it.copy(
                            connState = "Retrying",
                            reconnectAttempt = attempt,
                            statusNote = "Reconnecting to inverter…",
                        )
                    }
                    socket = openWifiSocket(host, port)
                    wifiSocket = socket
                    if (usedWake && _state.value.sendWakeInit) {
                        sendWakeFrame(socket.getInputStream(), socket.getOutputStream())
                    }
                    attempt = 0
                }

                socket.soTimeout = 1_650
                val input = socket.getInputStream()
                val output = socket.getOutputStream()

                // Stay in "Connecting" until the first valid ModbusParseResult.Ok register is decoded!
                _state.update {
                    it.copy(
                        connState = if (it.reading != null) "Connected" else "Connecting",
                        detectedWireProto = activeWire,
                        detectedProfile = if (activeProfile == "upower") "UPower-Hi" else "Tracer/IPower",
                        detectedSlaveId = activeSlave,
                        statusNote = if (it.reading != null) {
                            "Live · ${if (activeProfile == "upower") "UPower-Hi" else "Tracer/IPower"}"
                        } else {
                            "Reading inverter registers…"
                        },
                    )
                }

                val regs = mutableMapOf<Int, Int>()
                val unsupportedAddrs = HashSet<Int>()
                var loggedFirstCycle = false
                var hasValidFrame = false
                var consecutiveMisses = 0

                while (wifiRunning.get()) {
                    val latestPref = _state.value.profilePref
                    if (latestPref != "auto" && latestPref != activeProfile) {
                        activeProfile = latestPref
                        regs.clear()
                        unsupportedAddrs.clear()
                        loggedFirstCycle = false
                    }
                    val latestSlave = _state.value.slavePref
                    if (latestSlave > 0 && latestSlave != activeSlave) {
                        activeSlave = latestSlave
                        regs.clear()
                        unsupportedAddrs.clear()
                        loggedFirstCycle = false
                    }

                    val batches = EpeverProtocol.batchesFor(activeProfile)
                    var anyOkThisCycle = false
                    var lastRaw = ""
                    val cycleLog = if (!loggedFirstCycle) ArrayList<String>(batches.size) else null

                    for (b in batches) {
                        if (!wifiRunning.get()) return
                        if (b.startAddr in unsupportedAddrs) continue
                        val res = queryWifiBatch(input, output, activeWire, activeSlave, b.startAddr, b.qty, timeoutMs = 1_500L, fc = activeFc)
                        if (res is ModbusParseResult.Ok) {
                            anyOkThisCycle = true
                            res.registers.forEachIndexed { i, v ->
                                regs[b.startAddr + i] = v
                            }
                            lastRaw = EpeverProtocol.toHex(res.rawBytes)
                            cycleLog?.add(String.format("0x%04X=OK", b.startAddr))
                            _state.update { it.copy(framesOk = it.framesOk + 1L, lastHex = lastRaw) }
                        } else if (res is ModbusParseResult.Exception) {
                            if (res.exceptionCode == 0x02) {
                                // Unsupported register block on this firmware — skip cleanly on future cycles
                                unsupportedAddrs.add(b.startAddr)
                            }
                            cycleLog?.add(String.format("0x%04X=EXC%d", b.startAddr, res.exceptionCode))
                        } else {
                            cycleLog?.add(String.format("0x%04X=TO", b.startAddr))
                            _state.update { it.copy(framesBad = it.framesBad + 1L) }
                        }
                        try {
                            Thread.sleep(180L)
                        } catch (_: InterruptedException) {
                            return
                        }
                    }

                    if (!loggedFirstCycle && cycleLog != null) {
                        loggedFirstCycle = true
                        val line = "Poll ($activeProfile s=$activeSlave FC=0x0$activeFc): ${cycleLog.joinToString(" ")}"
                        _state.update {
                            it.copy(wifiDiagLines = (it.wifiDiagLines + line).takeLast(120))
                        }
                    }

                    if (anyOkThisCycle) {
                        consecutiveMisses = 0
                        hasValidFrame = true
                        val profileLabel = if (activeProfile == "upower") "UPower-Hi" else "Tracer/IPower"
                        _state.update {
                            it.copy(
                                connState = "Connected",
                                detectedWireProto = activeWire,
                                detectedProfile = profileLabel,
                                detectedSlaveId = activeSlave,
                                statusNote = "Live · $profileLabel",
                            )
                        }
                        publishReading(regs, activeProfile, activeSlave, "WiFi", activeWire, lastRaw)
                    } else {
                        consecutiveMisses += 1
                        if (!hasValidFrame && _state.value.profilePref == "auto" && !swappedProfileOnce) {
                            swappedProfileOnce = true
                            activeProfile = if (activeProfile == "upower") "tracer" else "upower"
                            regs.clear()
                            unsupportedAddrs.clear()
                            loggedFirstCycle = false
                            continue
                        }
                        if (!hasValidFrame && unsupportedAddrs.size >= batches.size) {
                            // Every single block returned EXC 0x02 — stop looping fake Connected/Retrying!
                            wifiRunning.set(false)
                            try { socket.close() } catch (_: Throwable) {}
                            wifiSocket = null
                            _state.update {
                                it.copy(
                                    connState = "Failed",
                                    statusNote = "Inverter replied, but all standard registers returned EXC 0x02. Tap Copy Report below.",
                                )
                            }
                            return
                        }
                        if (consecutiveMisses >= 3) {
                            throw IllegalStateException("Inverter stopped replying")
                        }
                    }

                    try {
                        Thread.sleep(1_600L)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            } catch (e: Throwable) {
                try {
                    socket?.close()
                } catch (_: Throwable) {
                }
                wifiSocket = null
                if (!wifiRunning.get()) return
                val reason = when (e) {
                    is ConnectException -> "Inverter busy — close Solar Guardian app."
                    is SocketTimeoutException -> "Waiting for inverter signal…"
                    else -> "Reconnecting to inverter…"
                }
                _state.update {
                    it.copy(
                        connState = "Retrying",
                        framesBad = it.framesBad + 1L,
                        statusNote = reason,
                    )
                }
                try {
                    Thread.sleep((attempt.coerceAtMost(4) * 2_000L).coerceAtLeast(2_000L))
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    private fun queryWifiBatch(
        input: InputStream,
        output: OutputStream,
        wireProto: String,
        slaveId: Int,
        startAddr: Int,
        qty: Int,
        timeoutMs: Long,
        fc: Int = EpeverProtocol.FC_READ_INPUT_REGS,
    ): ModbusParseResult = queryWifiBatchDetailed(input, output, wireProto, slaveId, startAddr, qty, timeoutMs, fc).parsed

    private fun queryWifiBatchDetailed(
        input: InputStream,
        output: OutputStream,
        wireProto: String,
        slaveId: Int,
        startAddr: Int,
        qty: Int,
        timeoutMs: Long,
        fc: Int = EpeverProtocol.FC_READ_INPUT_REGS,
    ): BatchQueryResult {
        var totalRead = 0
        val acc = mutableListOf<Byte>()
        val expectedBytes = qty * 2
        val strictSlave = if (slaveId == 0 || slaveId == 255) null else slaveId
        return try {
            drainInput(input)
            val req = if (wireProto == "Modbus-TCP") {
                EpeverProtocol.buildReadRegistersTcp(
                    txId = txCounter.getAndIncrement() and 0xFFFF,
                    slaveId = slaveId,
                    startAddr = startAddr,
                    qty = qty,
                    fc = fc,
                )
            } else {
                EpeverProtocol.buildReadRegistersRtu(slaveId, startAddr, qty, fc)
            }
            output.write(req)
            output.flush()

            val tmp = ByteArray(256)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline && wifiRunning.get()) {
                val read = input.read(tmp)
                if (read < 0) break
                if (read > 0) {
                    totalRead += read
                    for (i in 0 until read) if (acc.size < 512) acc.add(tmp[i])
                    val parsed = if (wireProto == "Modbus-TCP") {
                        EpeverProtocol.parseTcpResponse(acc.toMutableList())
                    } else {
                        EpeverProtocol.parseRtuResponse(acc.toMutableList(), strictSlave, expectedBytes)
                    }
                    if (parsed !is ModbusParseResult.Incomplete) {
                        val sample = acc.take(32).toByteArray()
                        return BatchQueryResult(parsed, totalRead, EpeverProtocol.toHex(sample, 24), sample)
                    }
                    // If strict slave didn't match, check valid CRC from ANY slave ID (e.g. inverter on ID 10!)
                    if (wireProto != "Modbus-TCP" && strictSlave != null && acc.size >= 5) {
                        val anySlave = EpeverProtocol.parseRtuResponse(acc.toMutableList(), null, expectedBytes)
                        if (anySlave is ModbusParseResult.Ok || anySlave is ModbusParseResult.Exception) {
                            val sample = acc.take(32).toByteArray()
                            return BatchQueryResult(anySlave, totalRead, EpeverProtocol.toHex(sample, 24), sample)
                        }
                    }
                }
            }
            val sample = acc.take(32).toByteArray()
            BatchQueryResult(ModbusParseResult.Incomplete, totalRead, EpeverProtocol.toHex(sample, 24), sample)
        } catch (_: Throwable) {
            val sample = acc.take(32).toByteArray()
            BatchQueryResult(ModbusParseResult.Incomplete, totalRead, EpeverProtocol.toHex(sample, 24), sample)
        }
    }

    // -------------------------------------------------------------------------
    // Bluetooth LE (0x2B14/0x2B10, 0xFFE0/0xFFE1, 0xFFF0, cross-service)
    // -------------------------------------------------------------------------

    fun startBleScan() {
        val adapter = btAdapter
        if (adapter == null || !adapter.isEnabled) {
            _state.update { it.copy(statusNote = "Enable Bluetooth first.") }
            return
        }
        disconnectWifiInternal()
        prefs.edit().putString("transport", "ble").apply()
        val scanner = adapter.bluetoothLeScanner ?: run {
            _state.update { it.copy(statusNote = "Bluetooth scanner unavailable.") }
            return
        }
        try {
            scanner.stopScan(scanCallback)
        } catch (_: Throwable) {
        }
        _state.update {
            it.copy(
                transport = "ble",
                isScanning = true,
                scannedDevices = emptyList(),
                statusNote = "Scanning for EPEVER inverter…",
            )
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)
        mainHandler.postDelayed({ stopBleScan() }, 10_000L)
    }

    fun stopBleScan() {
        try {
            btAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Throwable) {
        }
        _state.update {
            if (!it.isScanning) it
            else it.copy(
                isScanning = false,
                statusNote = if (it.scannedDevices.isEmpty()) {
                    "No inverter found. Close Solar Guardian and move closer."
                } else {
                    "Tap your inverter to connect."
                },
            )
        }
    }

    fun connectBle(address: String, name: String) {
        stopBleScan()
        disconnectWifiInternal()
        disconnectBleInternal()
        val adapter = btAdapter ?: return
        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (_: Throwable) {
            _state.update { it.copy(connState = "Failed", statusNote = "Could not connect to inverter.") }
            return
        }

        bleUserDisconnected = false
        bleReconnectAddr = address
        prefs.edit()
            .putString("transport", "ble")
            .putString("ble_addr", address)
            .putString("ble_name", name)
            .apply()

        _state.update {
            it.copy(
                transport = "ble",
                bleAddress = address,
                bleName = name,
                connState = "Connecting",
                statusNote = "Connecting to $name…",
            )
        }
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, gattCallback)
        }
    }

    private fun disconnectBleInternal() {
        bleUserDisconnected = true
        blePollTimerActive = false
        mainHandler.removeCallbacks(blePollRunnable)
        mainHandler.removeCallbacks(bleReconnectRunnable)
        bleAwaitingReq = null
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Throwable) {
        }
        gatt = null
        bleWriteChar = null
        bleNotifyChar = null
    }

    private fun startBleDiscoveryOnce(g: BluetoothGatt) {
        if (bleDiscoveryStarted) return
        bleDiscoveryStarted = true
        mainHandler.postDelayed({ g.discoverServices() }, 250L)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                bleDiscoveryStarted = false
                bleReconnectAttempt = 0
                _state.update { it.copy(connState = "Connecting", statusNote = "Connecting to inverter…") }
                try {
                    // Exact MTU used by Solar Guardian / EPEVER BLE modules
                    g.requestMtu(247)
                } catch (_: Throwable) {
                }
                mainHandler.postDelayed({ startBleDiscoveryOnce(g) }, 1_200L)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                blePollTimerActive = false
                mainHandler.removeCallbacks(blePollRunnable)
                bleAwaitingReq = null
                try {
                    g.close()
                } catch (_: Throwable) {
                }
                if (gatt === g) {
                    gatt = null
                    bleWriteChar = null
                    bleNotifyChar = null
                }
                if (!bleUserDisconnected && bleReconnectAddr != null) {
                    bleReconnectAttempt += 1
                    val delay = (bleReconnectAttempt.coerceAtMost(5) * 2_500L)
                    _state.update {
                        it.copy(
                            connState = "Retrying",
                            reconnectAttempt = bleReconnectAttempt,
                            statusNote = "Reconnecting to inverter…",
                        )
                    }
                    mainHandler.postDelayed(bleReconnectRunnable, delay)
                } else {
                    _state.update { it.copy(connState = "Disconnected") }
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            _state.update { it.copy(negotiatedMtu = mtu) }
            startBleDiscoveryOnce(g)
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.update { it.copy(connState = "Failed", statusNote = "Could not open inverter link.") }
                return
            }

            var notifyC: BluetoothGattCharacteristic? = null
            var writeC: BluetoothGattCharacteristic? = null
            var chosenSvcUuid = ""

            var ch2b10: BluetoothGattCharacteristic? = null
            var ch2b14: BluetoothGattCharacteristic? = null
            var ch2b16: BluetoothGattCharacteristic? = null
            for (svc in g.services.orEmpty()) {
                for (ch in svc.characteristics.orEmpty()) {
                    val u = ch.uuid.toString().lowercase()
                    if (u.startsWith("00002b10") && isNotifiable(ch)) ch2b10 = ch
                    if (u.startsWith("00002b14") && isWritable(ch)) ch2b14 = ch
                    if (u.startsWith("00002b16") && isNotifiable(ch)) ch2b16 = ch
                }
            }
            if (ch2b10 != null && ch2b14 != null) {
                notifyC = ch2b10
                writeC = ch2b14
                chosenSvcUuid = "2B14/2B10"
            }

            if (notifyC == null || writeC == null) {
                val ffe0 = g.getService(FFE0_UUID)
                val c = ffe0?.getCharacteristic(FFE1_UUID)
                if (c != null) {
                    notifyC = c
                    writeC = c
                    chosenSvcUuid = "FFE0/FFE1"
                }
            }

            if (notifyC == null || writeC == null) {
                val fff0 = g.getService(FFF0_UUID)
                if (fff0 != null) {
                    val chars = fff0.characteristics.orEmpty()
                    val nFound = chars.firstOrNull { isNotifiable(it) }
                    val wFound = chars.firstOrNull { isWritable(it) }
                    if (nFound != null && wFound != null) {
                        notifyC = nFound
                        writeC = wFound
                        chosenSvcUuid = "FFF0"
                    }
                }
            }

            if (notifyC == null || writeC == null) {
                for (svc in g.services.orEmpty()) {
                    val chars = svc.characteristics.orEmpty()
                    val nFound = chars.firstOrNull { isNotifiable(it) }
                    val wFound = chars.firstOrNull { isWritable(it) }
                    if (nFound != null && wFound != null) {
                        notifyC = nFound
                        writeC = wFound
                        chosenSvcUuid = shortUuid(svc.uuid)
                        break
                    }
                }
            }

            if (notifyC == null || writeC == null) {
                var anyN: BluetoothGattCharacteristic? = null
                var anyW: BluetoothGattCharacteristic? = null
                for (svc in g.services.orEmpty()) {
                    val su = shortUuid(svc.uuid)
                    if (su == "0x1800" || su == "0x1801") continue
                    for (ch in svc.characteristics.orEmpty()) {
                        if (anyN == null && isNotifiable(ch)) anyN = ch
                        if (anyW == null && isWritable(ch)) anyW = ch
                    }
                }
                if (anyN != null && anyW != null) {
                    notifyC = anyN
                    writeC = anyW
                    chosenSvcUuid = "Cross"
                }
            }

            val finalNotify: BluetoothGattCharacteristic? = notifyC
            val finalWrite: BluetoothGattCharacteristic? = writeC
            if (finalNotify == null || finalWrite == null) {
                _state.update {
                    it.copy(
                        connState = "Failed",
                        statusNote = "Incompatible inverter adapter.",
                    )
                }
                return
            }

            bleNotifyChar = finalNotify
            bleWriteChar = finalWrite
            bleRegCache.clear()
            bleProbing = _state.value.profilePref == "auto" || _state.value.slavePref == 0
            bleProbeStep = 0
            blePollIndex = 0
            bleSentDeviceId.set(false)
            if (_state.value.profilePref != "auto") bleActiveProfile = _state.value.profilePref
            if (_state.value.slavePref > 0) bleActiveSlave = _state.value.slavePref

            bleDescriptorQueue.clear()
            val notifyTargets = buildList {
                add(finalNotify)
                val mirror = ch2b16
                if (mirror != null && mirror !== finalNotify) add(mirror)
            }
            for (target in notifyTargets) {
                g.setCharacteristicNotification(target, true)
                val cccd = target.getDescriptor(CCCD_UUID)
                if (cccd != null) {
                    val valBytes = if ((target.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                        BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    } else {
                        BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    }
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        @Suppress("DEPRECATION")
                        cccd.value = valBytes
                    }
                    bleDescriptorQueue.add(cccd)
                }
            }

            _state.update {
                it.copy(
                    connState = "Connected",
                    uuidInfo = chosenSvcUuid,
                    statusNote = "Connected · Reading inverter…",
                )
            }

            blePollTimerActive = true
            mainHandler.removeCallbacks(blePollRunnable)
            if (bleDescriptorQueue.isNotEmpty()) {
                blePendingCccd.set(bleDescriptorQueue.size)
                writeNextCccdDescriptor(g)
                // Safety fallback if a dongle never fires onDescriptorWrite
                mainHandler.postDelayed({
                    if (blePollTimerActive && blePendingCccd.get() > 0) {
                        blePendingCccd.set(0)
                        mainHandler.post(blePollRunnable)
                    }
                }, 2_000L)
            } else {
                mainHandler.postDelayed(blePollRunnable, 400L)
            }
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (bleDescriptorQueue.isNotEmpty()) {
                writeNextCccdDescriptor(g)
                return
            }
            if (blePendingCccd.getAndSet(0) > 0 && blePollTimerActive) {
                mainHandler.removeCallbacks(blePollRunnable)
                mainHandler.postDelayed(blePollRunnable, 200L)
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value ?: return
                onBleBytes(bytes)
            }
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            onBleBytes(value)
        }
    }

    private fun isNotifiable(c: BluetoothGattCharacteristic): Boolean =
        (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
            (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

    private fun isWritable(c: BluetoothGattCharacteristic): Boolean =
        (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
            (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0

    private fun shortUuid(u: UUID): String {
        val s = u.toString().lowercase()
        return if (s.startsWith("0000") && s.endsWith("-0000-1000-8000-00805f9b34fb")) {
            "0x${s.substring(4, 8).uppercase()}"
        } else {
            s.take(8)
        }
    }

    private fun writeNextCccdDescriptor(g: BluetoothGatt) {
        if (bleDescriptorQueue.isEmpty()) return
        val next = bleDescriptorQueue.removeAt(0)
        val ch = next.characteristic
        val valBytes = if (ch != null && (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(next, valBytes)
            } else {
                @Suppress("DEPRECATION")
                next.value = valBytes
                @Suppress("DEPRECATION")
                g.writeDescriptor(next)
            }
        } catch (_: Throwable) {
            blePendingCccd.decrementAndGet()
        }
    }

    private fun sendNextBlePoll() {
        val g = gatt ?: return
        val w = bleWriteChar ?: return

        val reqSpec: PendingBleReq = if (bleProbing) {
            val slaves = if (_state.value.slavePref > 0) listOf(_state.value.slavePref) else CANDIDATE_SLAVES
            // First try Solar Guardian Read Device ID (FC 0x2B/0x0E) across slave IDs
            if (!bleSentDeviceId.get() && bleProbeStep < slaves.size) {
                val s = slaves[bleProbeStep]
                PendingBleReq(s, 0, 0, System.currentTimeMillis(), isProbe = true, profile = bleActiveProfile, isDeviceId = true)
            } else {
                if (bleSentDeviceId.compareAndSet(false, true)) {
                    bleProbeStep = 0
                }
                val profs = when (_state.value.profilePref) {
                    "upower" -> listOf("upower")
                    "tracer" -> listOf("tracer")
                    else -> listOf("upower", "tracer")
                }
                val combos = profs.flatMap { p ->
                    val pBatches = EpeverProtocol.probeBatchesFor(p)
                    slaves.flatMap { s -> pBatches.map { b -> Triple(p, s, b) } }
                }
                val (p, s, batch) = combos[bleProbeStep % combos.size]
                PendingBleReq(s, batch.startAddr, batch.qty, System.currentTimeMillis(), isProbe = true, profile = p)
            }
        } else {
            val batches = EpeverProtocol.batchesFor(bleActiveProfile)
            val batch = batches[blePollIndex % batches.size]
            blePollIndex = (blePollIndex + 1) % batches.size
            PendingBleReq(bleActiveSlave, batch.startAddr, batch.qty, System.currentTimeMillis(), isProbe = false, profile = bleActiveProfile)
        }

        synchronized(bleLock) {
            bleRxBuf.clear()
        }
        bleAwaitingReq = reqSpec
        val frame = if (reqSpec.isDeviceId) {
            EpeverProtocol.buildReadDeviceIdRtu(reqSpec.slaveId)
        } else {
            EpeverProtocol.buildReadInputRegistersRtu(reqSpec.slaveId, reqSpec.startAddr, reqSpec.qty)
        }
        writeBleBytes(g, w, frame)
    }

    private fun writeBleBytes(g: BluetoothGatt, c: BluetoothGattCharacteristic, bytes: ByteArray) {
        val writeType = if ((c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val maxChunk = if (_state.value.negotiatedMtu >= 28) _state.value.negotiatedMtu - 3 else 20
        var offset = 0
        try {
            while (offset < bytes.size) {
                val end = (offset + maxChunk).coerceAtMost(bytes.size)
                val chunk = if (offset == 0 && end == bytes.size) bytes else bytes.copyOfRange(offset, end)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(c, chunk, writeType)
                } else {
                    @Suppress("DEPRECATION")
                    c.writeType = writeType
                    @Suppress("DEPRECATION")
                    c.value = chunk
                    @Suppress("DEPRECATION")
                    g.writeCharacteristic(c)
                }
                offset = end
            }
        } catch (_: Throwable) {
        }
    }

    private fun onBleBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val pending = bleAwaitingReq ?: return
        val res: ModbusParseResult
        synchronized(bleLock) {
            for (b in bytes) bleRxBuf.add(b)
            if (bleRxBuf.size > 256) {
                val trim = bleRxBuf.size - 128
                repeat(trim) { bleRxBuf.removeAt(0) }
            }
            val expectedLen = if (pending.isDeviceId) null else pending.qty * 2
            res = EpeverProtocol.parseRtuResponse(bleRxBuf, pending.slaveId, expectedLen)
        }
        when (res) {
            is ModbusParseResult.DeviceId -> {
                bleAwaitingReq = null
                val hex = EpeverProtocol.toHex(res.rawBytes)
                bleProbing = false
                bleActiveSlave = res.slaveId
                val inferred = EpeverProtocol.inferProfileFromModel(res.model)
                if (_state.value.profilePref == "auto" && inferred != null) {
                    bleActiveProfile = inferred
                }
                blePollIndex = 0
                _state.update {
                    it.copy(
                        framesOk = it.framesOk + 1L,
                        lastHex = hex,
                        detectedProfile = if (bleActiveProfile == "upower") "UPower-Hi" else "Tracer/IPower",
                        detectedSlaveId = bleActiveSlave,
                        detectedWireProto = "BLE",
                        statusNote = "Live · ${res.model.ifBlank { if (bleActiveProfile == "upower") "UPower-Hi" else "Tracer/IPower" }}",
                    )
                }
            }
            is ModbusParseResult.Ok -> {
                bleAwaitingReq = null
                val hex = EpeverProtocol.toHex(res.rawBytes)
                if (pending.isProbe) {
                    bleProbing = false
                    bleActiveProfile = pending.profile
                    bleActiveSlave = pending.slaveId
                    blePollIndex = 0
                }
                res.registers.forEachIndexed { idx, v ->
                    bleRegCache[pending.startAddr + idx] = v
                }
                _state.update {
                    it.copy(
                        framesOk = it.framesOk + 1L,
                        lastHex = hex,
                        detectedProfile = if (bleActiveProfile == "upower") "UPower-Hi" else "Tracer/IPower",
                        detectedSlaveId = bleActiveSlave,
                        detectedWireProto = "BLE",
                        statusNote = "Live · ${if (bleActiveProfile == "upower") "UPower-Hi" else "Tracer/IPower"}",
                    )
                }
                publishReading(bleRegCache, bleActiveProfile, bleActiveSlave, "BLE", "BLE", hex)
            }
            is ModbusParseResult.Exception -> {
                bleAwaitingReq = null
                if (pending.isProbe) {
                    // Valid CRC exception confirms slave ID is alive! Move past DeviceId probe.
                    bleActiveSlave = res.slaveId
                    bleSentDeviceId.set(true)
                    bleProbeStep += 1
                }
            }
            ModbusParseResult.Incomplete -> {
            }
        }
    }

    private fun publishReading(
        regs: Map<Int, Int>,
        profile: String,
        slaveId: Int,
        transport: String,
        wireProto: String,
        rawHex: String,
    ) {
        val now = System.currentTimeMillis()
        val reading = EpeverProtocol.decodeRegisters(regs, profile, slaveId, transport, wireProto, rawHex)
        _state.update { cur ->
            val pvP = reading.pvPower ?: 0.0
            val ldP = reading.loadPower ?: 0.0
            cur.copy(
                reading = reading,
                lastRxMs = now,
                lastRxAgeSec = 0L,
                pvHistory = (cur.pvHistory + pvP).takeLast(60),
                loadHistory = (cur.loadHistory + ldP).takeLast(60),
            )
        }
    }

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        wifiScanning.set(false)
        disconnect()
        try {
            executor.shutdownNow()
            scanExecutor.shutdownNow()
        } catch (_: Throwable) {
        }
    }
}
