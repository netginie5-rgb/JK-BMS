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
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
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
 * Independent Solar Guardian-compatible manager for EPEVER Inverter / Charge Controller over:
 *  1. WiFi (direct TCP Socket + 1-tap LAN auto-finder + 20 02 00 00 wake init + RTU-TCP/Modbus-TCP)
 *  2. Bluetooth LE (0x2B14/0x2B10 built-in BLE, 0xFFE0/0xFFE1 eBOX-BLE-01, 0xFFF0, cross-service UART)
 *
 * Strictly READ-ONLY on inverter registers: only sends Modbus FC 0x04 (Read Input Registers).
 */
@SuppressLint("MissingPermission")
class EpeverManager(private val context: Context) {

    companion object {
        private const val PREF_NAME = "epever_cfg_v1"
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val FFE0_UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val FFE1_UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val FFF0_UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
        private val CANDIDATE_SLAVES = listOf(1, 3, 10)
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

    private data class PendingBleReq(
        val slaveId: Int,
        val startAddr: Int,
        val qty: Int,
        val sentAtMs: Long,
        val isProbe: Boolean,
        val profile: String,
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
            if (pending != null && now - pending.sentAtMs < 2_200L) {
                mainHandler.postDelayed(this, 350L)
                return
            }
            if (pending != null) {
                _state.update { it.copy(framesBad = it.framesBad + 1L) }
                bleAwaitingReq = null
                if (pending.isProbe) {
                    bleProbeStep += 1
                }
            }
            sendNextBlePoll()
            mainHandler.postDelayed(this, 650L)
        }
    }

    private val bleReconnectRunnable = Runnable {
        val addr = bleReconnectAddr
        if (!bleUserDisconnected && addr != null && gatt == null && _state.value.transport == "ble") {
            connectBle(addr, _state.value.bleName.ifBlank { "EPEVER BLE" })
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
                it.contains("ffe0") || it.contains("fff0") || it.contains("2b10") || it.contains("2b14")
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
                nameLow.contains("ble")

            if (rawName.isBlank() && !isLikely) return
            val display = rawName.ifBlank { "BLE ${addr.takeLast(5)}" }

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
                    statusNote = "BLE scan failed (code $errorCode). Enable Bluetooth and retry.",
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
            wifiHost = prefs.getString("wifi_host", "10.10.100.254") ?: "10.10.100.254",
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
        val clean = if (mode == "ble") "ble" else "wifi"
        prefs.edit().putString("transport", clean).apply()
        disconnect()
        _state.update {
            it.copy(
                transport = clean,
                statusNote = if (clean == "wifi") {
                    "Tap Auto Find WiFi to locate your EPEVER stick on LAN or AP hotspot."
                } else {
                    "Tap Scan BLE (supports XTRA/Tracer 0x2B14/0x2B10, eBOX 0xFFE0, and 0xFFF0)."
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
        val clean = if (slaveId in listOf(0, 1, 3, 10)) slaveId else 0
        prefs.edit().putInt("slave_pref", clean).apply()
        _state.update { it.copy(slavePref = clean) }
        bleProbing = clean == 0 || _state.value.profilePref == "auto"
        bleProbeStep = 0
        blePollIndex = 0
        if (clean > 0) bleActiveSlave = clean
    }

    // -------------------------------------------------------------------------
    // 1-Tap WiFi LAN Auto-Finder (detects phone subnet + eBOX AP 10.10.100.254)
    // -------------------------------------------------------------------------

    fun scanWifiLan() {
        if (wifiScanning.get()) return
        wifiScanning.set(true)
        _state.update {
            it.copy(
                isScanningWifi = true,
                foundWifiEndpoints = emptyList(),
                wifiScanStatus = "Scanning local WiFi for ports 9999 / 8899 / 8088 / 502…",
                statusNote = "Scanning WiFi LAN for EPEVER adapters…",
            )
        }
        scanExecutor.execute {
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

                // Always include common EPEVER AP hotspot & candidate hosts
                val hosts = LinkedHashSet<String>()
                hosts.add("10.10.100.254")
                prefixes.forEach { prefix ->
                    for (hostNum in 1..254) {
                        val candidate = "$prefix.$hostNum"
                        if (candidate != localIp) hosts.add(candidate)
                    }
                }
                if (prefixes.isEmpty()) {
                    for (hostNum in 1..254) {
                        hosts.add("192.168.1.$hostNum")
                    }
                }

                val ports = listOf(9999, 8899, 8088, 502)
                val pool = Executors.newFixedThreadPool(32)
                val latch = CountDownLatch(hosts.size)

                for (h in hosts) {
                    pool.execute {
                        try {
                            for (p in ports) {
                                if (!wifiScanning.get()) break
                                var sock: Socket? = null
                                try {
                                    sock = try {
                                        wifiNet?.socketFactory?.createSocket() ?: Socket()
                                    } catch (_: Throwable) {
                                        Socket()
                                    }
                                    sock.connect(InetSocketAddress(h, p), 220)
                                    val lbl = when {
                                        h == "10.10.100.254" -> "AP Hotspot :$p"
                                        p == 502 -> "Modbus-TCP :502"
                                        p == 9999 -> "RJ45 TCP :9999"
                                        p == 8088 -> "eBOX :8088"
                                        else -> "Bridge :$p"
                                    }
                                    found.add(DiscoveredWifiEndpoint(h, p, lbl))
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
                latch.await(9, TimeUnit.SECONDS)
                pool.shutdownNow()
            } catch (_: Throwable) {
            } finally {
                wifiScanning.set(false)
            }

            val sorted = found.sortedWith(compareBy<DiscoveredWifiEndpoint> {
                when (it.port) {
                    9999 -> 0
                    8088 -> 1
                    8899 -> 2
                    502 -> 3
                    else -> 4
                }
            }.thenBy { it.host })

            _state.update {
                val msg = if (sorted.isEmpty()) {
                    "No open TCP port found (9999/8899/8088/502). Close Solar Guardian app or set dongle to TCP-Server mode."
                } else {
                    "Found ${sorted.size} endpoint(s). Tap one below to connect."
                }
                it.copy(
                    isScanningWifi = false,
                    foundWifiEndpoints = sorted.take(12),
                    wifiScanStatus = msg,
                    statusNote = msg,
                )
            }

            if (sorted.size == 1 && !wifiRunning.get()) {
                val pick = sorted[0]
                mainHandler.post { connectWifi(pick.host, pick.port, "auto") }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Public unified connect/disconnect
    // -------------------------------------------------------------------------

    fun connectWifi(host: String? = null, port: Int? = null, proto: String? = null) {
        val cur = _state.value
        val targetHost = (host ?: cur.wifiHost).trim()
        val targetPort = (port ?: cur.wifiPort).coerceIn(1, 65535)
        val targetProto = proto ?: cur.wifiProto
        if (!EpeverProtocol.isValidHost(targetHost)) {
            _state.update {
                it.copy(
                    connState = "Failed",
                    statusNote = "Invalid IP/host. Example: 10.10.100.254 or 192.168.1.50",
                )
            }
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
                reconnectAttempt = 0,
                statusNote = "Connecting to $targetHost:$targetPort over WiFi…",
            )
        }
        executor.execute { runWifiLoop(targetHost, targetPort, targetProto) }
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
                reconnectAttempt = 0,
                statusNote = "Disconnected from EPEVER inverter.",
            )
        }
    }

    private fun disconnectWifiInternal() {
        wifiRunning.set(false)
        try {
            wifiSocket?.close()
        } catch (_: Throwable) {
        }
        wifiSocket = null
    }

    // -------------------------------------------------------------------------
    // WiFi (Direct TCP Socket: Modbus-RTU-over-TCP, Wake 20020000 & Modbus-TCP)
    // -------------------------------------------------------------------------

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
        val socket = try {
            wifiNet?.socketFactory?.createSocket() ?: Socket()
        } catch (_: Throwable) {
            Socket()
        }
        socket.tcpNoDelay = true
        socket.soTimeout = 2_400
        socket.connect(InetSocketAddress(host, port), 3_500)
        return socket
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
        try {
            output.write(EpeverProtocol.WIFI_WAKE_MAGIC)
            output.flush()
            Thread.sleep(220L)
            drainInput(input)
        } catch (_: Throwable) {
        }
    }

    private fun runWifiLoop(host: String, port: Int, protoPref: String) {
        var attempt = 0
        while (wifiRunning.get()) {
            var socket: Socket? = null
            try {
                attempt += 1
                _state.update {
                    it.copy(
                        connState = if (attempt == 1) "Connecting" else "Retrying",
                        reconnectAttempt = attempt,
                        statusNote = "Opening TCP $host:$port (attempt #$attempt)…",
                    )
                }
                socket = openWifiSocket(host, port)
                wifiSocket = socket
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                attempt = 0

                val wireCandidates = when (protoPref) {
                    "rtu_tcp" -> listOf("RTU-TCP")
                    "modbus_tcp" -> listOf("Modbus-TCP")
                    else -> if (port == 502) listOf("Modbus-TCP", "RTU-TCP") else listOf("RTU-TCP", "Modbus-TCP")
                }
                val profPref = _state.value.profilePref
                val profileCandidates = when (profPref) {
                    "upower" -> listOf("upower")
                    "tracer" -> listOf("tracer")
                    else -> listOf("upower", "tracer")
                }
                val slavePref = _state.value.slavePref
                val slaveCandidates = if (slavePref > 0) listOf(slavePref) else CANDIDATE_SLAVES

                _state.update {
                    it.copy(
                        connState = "Connecting",
                        statusNote = "TCP open on $host:$port. Probing inverter (0x04)…",
                    )
                }

                var detectedWire: String? = null
                var detectedProfile: String? = null
                var detectedSlave: Int? = null

                // Pass 1: probe normally; Pass 2 (if enabled): send 20 02 00 00 wake frame then re-probe
                val passes = if (_state.value.sendWakeInit) listOf(false, true) else listOf(false)
                passLoop@ for (doWake in passes) {
                    if (doWake) {
                        _state.update {
                            it.copy(statusNote = "Sending EPEVER RJ45-D wake frame (20 02 00 00) on $host:$port…")
                        }
                        sendWakeFrame(input, output)
                    }
                    for (w in wireCandidates) {
                        for (p in profileCandidates) {
                            for (s in slaveCandidates) {
                                if (!wifiRunning.get()) return
                                val probe = EpeverProtocol.probeBatchFor(p)
                                val res = queryWifiBatch(input, output, w, s, probe.startAddr, probe.qty)
                                if (res is ModbusParseResult.Ok) {
                                    detectedWire = w
                                    detectedProfile = p
                                    detectedSlave = s
                                    break@passLoop
                                }
                            }
                        }
                    }
                }

                val activeWire: String = detectedWire ?: ""
                var activeProfile: String = detectedProfile ?: ""
                var activeSlave: Int = detectedSlave ?: 0

                if (activeWire.isEmpty() || activeProfile.isEmpty() || activeSlave <= 0) {
                    _state.update {
                        it.copy(
                            connState = "Retrying",
                            statusNote = "TCP open ($host:$port) but no 0x04 reply. Close Solar Guardian app, check port (9999/8088/8899/502) or Slave ID.",
                            framesBad = it.framesBad + 1L,
                        )
                    }
                    Thread.sleep(2_500L)
                    continue
                }

                _state.update {
                    it.copy(
                        connState = "Connected",
                        detectedWireProto = activeWire,
                        detectedProfile = if (activeProfile == "upower") "UPower-Hi" else "Tracer/IPower",
                        detectedSlaveId = activeSlave,
                        statusNote = "Live WiFi · $activeWire · Slave $activeSlave · ${if (activeProfile == "upower") "UPower-Hi" else "Tracer/IPower"}",
                    )
                }

                val regs = mutableMapOf<Int, Int>()
                var consecutiveMisses = 0

                while (wifiRunning.get()) {
                    val latestPref = _state.value.profilePref
                    if (latestPref != "auto" && latestPref != activeProfile) {
                        activeProfile = latestPref
                        regs.clear()
                    }
                    val latestSlave = _state.value.slavePref
                    if (latestSlave > 0 && latestSlave != activeSlave) {
                        activeSlave = latestSlave
                        regs.clear()
                    }

                    val batches = EpeverProtocol.batchesFor(activeProfile)
                    var anyOkThisCycle = false
                    var lastRaw = ""

                    for (b in batches) {
                        if (!wifiRunning.get()) return
                        val res = queryWifiBatch(input, output, activeWire, activeSlave, b.startAddr, b.qty)
                        if (res is ModbusParseResult.Ok) {
                            anyOkThisCycle = true
                            res.registers.forEachIndexed { i, v ->
                                regs[b.startAddr + i] = v
                            }
                            lastRaw = EpeverProtocol.toHex(res.rawBytes)
                            _state.update {
                                it.copy(framesOk = it.framesOk + 1L, lastHex = lastRaw)
                            }
                        } else if (res is ModbusParseResult.Exception) {
                            // Optional block unsupported on this FW — ignore cleanly
                        } else {
                            _state.update { it.copy(framesBad = it.framesBad + 1L) }
                        }
                        try {
                            Thread.sleep(100L)
                        } catch (_: InterruptedException) {
                            return
                        }
                    }

                    if (anyOkThisCycle) {
                        consecutiveMisses = 0
                        publishReading(regs, activeProfile, activeSlave, "WiFi", activeWire, lastRaw)
                    } else {
                        consecutiveMisses += 1
                        if (consecutiveMisses >= 3) {
                            throw IllegalStateException("3 consecutive empty Modbus poll cycles")
                        }
                    }

                    try {
                        Thread.sleep(1_800L)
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
                    is ConnectException -> "Port $port refused on $host (try Auto Find WiFi or close Solar Guardian app)"
                    is SocketTimeoutException -> "Timeout reaching $host:$port (check AP/router IP)"
                    else -> e.message?.take(60) ?: "TCP error"
                }
                val backoffMs = (attempt.coerceAtMost(5) * 2_000L)
                _state.update {
                    it.copy(
                        connState = "Retrying",
                        framesBad = it.framesBad + 1L,
                        statusNote = "$reason · Retrying in ${backoffMs / 1000}s…",
                    )
                }
                try {
                    Thread.sleep(backoffMs)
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
    ): ModbusParseResult {
        return try {
            drainInput(input)
            val req = if (wireProto == "Modbus-TCP") {
                EpeverProtocol.buildReadInputRegistersTcp(
                    txId = txCounter.getAndIncrement() and 0xFFFF,
                    slaveId = slaveId,
                    startAddr = startAddr,
                    qty = qty,
                )
            } else {
                EpeverProtocol.buildReadInputRegistersRtu(slaveId, startAddr, qty)
            }
            output.write(req)
            output.flush()

            val acc = mutableListOf<Byte>()
            val tmp = ByteArray(256)
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && wifiRunning.get()) {
                val read = input.read(tmp)
                if (read < 0) return ModbusParseResult.Incomplete
                if (read > 0) {
                    for (i in 0 until read) acc.add(tmp[i])
                    val parsed = if (wireProto == "Modbus-TCP") {
                        EpeverProtocol.parseTcpResponse(acc)
                    } else {
                        EpeverProtocol.parseRtuResponse(acc, slaveId)
                    }
                    if (parsed !is ModbusParseResult.Incomplete) return parsed
                }
            }
            ModbusParseResult.Incomplete
        } catch (_: Throwable) {
            ModbusParseResult.Incomplete
        }
    }

    // -------------------------------------------------------------------------
    // Bluetooth LE (0x2B14/0x2B10 built-in, 0xFFE0/0xFFE1, 0xFFF0, cross-service)
    // -------------------------------------------------------------------------

    fun startBleScan() {
        val adapter = btAdapter
        if (adapter == null || !adapter.isEnabled) {
            _state.update { it.copy(statusNote = "Bluetooth is disabled. Enable Bluetooth first.") }
            return
        }
        disconnectWifiInternal()
        prefs.edit().putString("transport", "ble").apply()
        val scanner = adapter.bluetoothLeScanner ?: run {
            _state.update { it.copy(statusNote = "BLE scanner unavailable on this phone.") }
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
                statusNote = "Scanning for EPEVER / eBOX / XTRA / BLE-RJ45 adapters…",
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
                    "No BLE adapters found. Close Solar Guardian app and move closer."
                } else {
                    "Tap your EPEVER adapter to connect (read-only)."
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
            _state.update { it.copy(connState = "Failed", statusNote = "Invalid Bluetooth address.") }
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
                _state.update { it.copy(connState = "Connecting", statusNote = "Connected. Discovering EPEVER GATT services…") }
                try {
                    g.requestMtu(512)
                } catch (_: Throwable) {
                }
                mainHandler.postDelayed({ startBleDiscoveryOnce(g) }, 1_500L)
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
                            statusNote = "BLE dropped. Reconnecting in ${delay / 1000}s…",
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
                _state.update { it.copy(connState = "Failed", statusNote = "Service discovery failed ($status).") }
                return
            }

            var notifyC: BluetoothGattCharacteristic? = null
            var writeC: BluetoothGattCharacteristic? = null
            var chosenSvcUuid = ""

            // Priority 1: Built-in EPEVER BLE (XTRA G3 / Tracer / UP-Hi): TX 0x2B14, RX 0x2B10 (cross-service OK!)
            var ch2b10: BluetoothGattCharacteristic? = null
            var ch2b14: BluetoothGattCharacteristic? = null
            for (svc in g.services.orEmpty()) {
                for (ch in svc.characteristics.orEmpty()) {
                    val u = ch.uuid.toString().lowercase()
                    if (u.startsWith("00002b10") && isNotifiable(ch)) ch2b10 = ch
                    if (u.startsWith("00002b14") && isWritable(ch)) ch2b14 = ch
                }
            }
            if (ch2b10 != null && ch2b14 != null) {
                notifyC = ch2b10
                writeC = ch2b14
                chosenSvcUuid = "EPEVER 0x2B14 / 0x2B10"
            }

            // Priority 2: 0xFFE0/0xFFE1 (eBOX-BLE-01 & generic HM-10 bridges)
            if (notifyC == null || writeC == null) {
                val ffe0 = g.getService(FFE0_UUID)
                val c = ffe0?.getCharacteristic(FFE1_UUID)
                if (c != null) {
                    notifyC = c
                    writeC = c
                    chosenSvcUuid = "0xFFE0 / 0xFFE1"
                }
            }

            // Priority 3: 0xFFF0 service
            if (notifyC == null || writeC == null) {
                val fff0 = g.getService(FFF0_UUID)
                if (fff0 != null) {
                    val chars = fff0.characteristics.orEmpty()
                    val nFound = chars.firstOrNull { isNotifiable(it) }
                    val wFound = chars.firstOrNull { isWritable(it) }
                    if (nFound != null && wFound != null) {
                        notifyC = nFound
                        writeC = wFound
                        chosenSvcUuid = "0xFFF0 (${shortUuid(nFound.uuid)}/${shortUuid(wFound.uuid)})"
                    }
                }
            }

            // Priority 4: Any single non-standard service containing notify + write characteristics
            if (notifyC == null || writeC == null) {
                for (svc in g.services.orEmpty()) {
                    val chars = svc.characteristics.orEmpty()
                    val nFound = chars.firstOrNull { isNotifiable(it) }
                    val wFound = chars.firstOrNull { isWritable(it) }
                    if (nFound != null && wFound != null) {
                        notifyC = nFound
                        writeC = wFound
                        chosenSvcUuid = "${shortUuid(svc.uuid)} (${shortUuid(nFound.uuid)}/${shortUuid(wFound.uuid)})"
                        break
                    }
                }
            }

            // Priority 5: Cross-service fallback (skip standard GAP/GATT 0x1800/0x1801)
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
                    chosenSvcUuid = "Cross (${shortUuid(anyN.uuid)}/${shortUuid(anyW.uuid)})"
                }
            }

            val allSvcs = g.services.orEmpty().joinToString(", ") { shortUuid(it.uuid) }
            val finalNotify: BluetoothGattCharacteristic? = notifyC
            val finalWrite: BluetoothGattCharacteristic? = writeC
            if (finalNotify == null || finalWrite == null) {
                _state.update {
                    it.copy(
                        connState = "Failed",
                        uuidInfo = "Services: ${allSvcs.ifBlank { "none" }}",
                        statusNote = "No compatible BLE UART service found (may be encrypted dongle).",
                    )
                }
                return
            }

            bleNotifyChar = finalNotify
            bleWriteChar = finalWrite
            g.setCharacteristicNotification(finalNotify, true)
            val cccd = finalNotify.getDescriptor(CCCD_UUID)
            if (cccd != null) {
                val valBytes = if ((finalNotify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else {
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, valBytes)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = valBytes
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
            }

            bleRegCache.clear()
            bleProbing = _state.value.profilePref == "auto" || _state.value.slavePref == 0
            bleProbeStep = 0
            blePollIndex = 0
            if (_state.value.profilePref != "auto") bleActiveProfile = _state.value.profilePref
            if (_state.value.slavePref > 0) bleActiveSlave = _state.value.slavePref

            _state.update {
                it.copy(
                    connState = "Connected",
                    uuidInfo = "Using $chosenSvcUuid | All: $allSvcs",
                    statusNote = "BLE ready ($chosenSvcUuid). Probing read-only 0x04…",
                )
            }

            blePollTimerActive = true
            mainHandler.removeCallbacks(blePollRunnable)
            mainHandler.postDelayed(blePollRunnable, 500L)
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

    private fun sendNextBlePoll() {
        val g = gatt ?: return
        val w = bleWriteChar ?: return

        val reqSpec: PendingBleReq = if (bleProbing) {
            val profs = when (_state.value.profilePref) {
                "upower" -> listOf("upower")
                "tracer" -> listOf("tracer")
                else -> listOf("upower", "tracer")
            }
            val slaves = if (_state.value.slavePref > 0) listOf(_state.value.slavePref) else CANDIDATE_SLAVES
            val combos = profs.flatMap { p -> slaves.map { s -> p to s } }
            val (p, s) = combos[bleProbeStep % combos.size]
            val batch = EpeverProtocol.probeBatchFor(p)
            PendingBleReq(s, batch.startAddr, batch.qty, System.currentTimeMillis(), isProbe = true, profile = p)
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
        val frame = EpeverProtocol.buildReadInputRegistersRtu(reqSpec.slaveId, reqSpec.startAddr, reqSpec.qty)
        writeBleBytes(g, w, frame)
    }

    private fun writeBleBytes(g: BluetoothGatt, c: BluetoothGattCharacteristic, bytes: ByteArray) {
        val writeType = if ((c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, bytes, writeType)
            } else {
                @Suppress("DEPRECATION")
                c.writeType = writeType
                @Suppress("DEPRECATION")
                c.value = bytes
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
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
            res = EpeverProtocol.parseRtuResponse(bleRxBuf, pending.slaveId)
        }
        when (res) {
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
                        detectedWireProto = "RTU-BLE",
                        statusNote = "Live BLE · Slave $bleActiveSlave · ${if (bleActiveProfile == "upower") "UPower-Hi" else "Tracer/IPower"}",
                    )
                }
                publishReading(bleRegCache, bleActiveProfile, bleActiveSlave, "BLE", "RTU-BLE", hex)
            }
            is ModbusParseResult.Exception -> {
                bleAwaitingReq = null
                if (pending.isProbe) {
                    bleProbeStep += 1
                }
            }
            ModbusParseResult.Incomplete -> {
                // Keep waiting for rest of packet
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
