package com.jkbms.monitor.bms

import java.util.Locale

/**
 * Strictly READ-ONLY EPEVER Inverter / Charge Controller Modbus protocol engine.
 * Only sends Function Code 0x04 (Read Input Registers) — never writes controller registers.
 * Supports:
 *  - UPower-Hi / UP-Hi hybrid inverter registers:
 *      Utility/Grid: 0x3500 (V, A, P, Total kWh @ 0x350F, State @ 0x3511)
 *      AC Load:      0x3521 (V, A, Total kWh @ 0x3530, Heatsink Temp @ 0x3533)
 *      PV Solar:     0x3549 (V, A, P, Total kWh @ 0x3557)
 *      Battery:      0x3580 (V, A, SOC @ 0x3586, Temp @ 0x3512)
 *  - Tracer / XTRA / IPower registers:
 *      PV/Bat/Load:  0x3100..0x311A, Status 0x3201, Energy yield 0x3300..0x331A
 */

data class EpeverRegisterBatch(
    val startAddr: Int,
    val qty: Int,
)

data class DiscoveredWifiEndpoint(
    val host: String,
    val port: Int,
    val label: String,
)

data class EpeverReading(
    val timestampMs: Long,
    // PV Solar
    val pvVoltage: Double? = null,
    val pvCurrent: Double? = null,
    val pvPower: Double? = null,
    val pvTodayKwh: Double? = null,
    val pvTotalKwh: Double? = null,
    val pvStatus: String = "Standby",
    // Utility / Grid
    val gridVoltage: Double? = null,
    val gridCurrent: Double? = null,
    val gridPower: Double? = null,
    val gridTotalKwh: Double? = null,
    val gridStatus: String = "Standby",
    // AC Load
    val loadVoltage: Double? = null,
    val loadCurrent: Double? = null,
    val loadPower: Double? = null,
    val loadTodayKwh: Double? = null,
    val loadTotalKwh: Double? = null,
    val loadStatus: String = "Standby",
    // Battery & Inverter
    val batteryVoltage: Double? = null,
    val batteryCurrent: Double? = null,
    val batteryPower: Double? = null,
    val batterySocPct: Int? = null,
    val batteryTempC: Double? = null,
    val inverterTempC: Double? = null,
    val todayBatMaxV: Double? = null,
    val todayBatMinV: Double? = null,
    val chargingStage: String = "Standby",
    // Meta (internal)
    val profile: String = "EPEVER",
    val slaveId: Int = 1,
    val transport: String = "WiFi",
    val wireProto: String = "RTU-TCP",
    val rawHex: String = "",
)

data class ScannedEpever(
    val name: String,
    val address: String,
    val rssi: Int,
    val likelyEpever: Boolean,
)

data class EpeverUiState(
    val connState: String = "Disconnected", // Disconnected | Scanning | Connecting | Connected | Retrying | Failed
    val transport: String = "wifi", // wifi | ble
    val wifiHost: String = "10.10.100.254",
    val wifiPort: Int = 9999,
    val wifiProto: String = "auto",
    val sendWakeInit: Boolean = true,
    val isScanningWifi: Boolean = false,
    val wifiScanStatus: String = "",
    val foundWifiEndpoints: List<DiscoveredWifiEndpoint> = emptyList(),
    val bleName: String = "",
    val bleAddress: String = "",
    val isScanning: Boolean = false,
    val scannedDevices: List<ScannedEpever> = emptyList(),
    val profilePref: String = "auto",
    val slavePref: Int = 0,
    val detectedProfile: String = "",
    val detectedSlaveId: Int = 0,
    val detectedWireProto: String = "",
    val reading: EpeverReading? = null,
    val pvHistory: List<Double> = emptyList(),
    val loadHistory: List<Double> = emptyList(),
    val framesOk: Long = 0L,
    val framesBad: Long = 0L,
    val lastRxMs: Long = 0L,
    val lastRxAgeSec: Long = -1L,
    val negotiatedMtu: Int = 23,
    val reconnectAttempt: Int = 0,
    val uuidInfo: String = "",
    val lastHex: String = "",
    val detectedStickIp: String = "",
    val detectedStickInfo: String = "",
    val phoneWifiIp: String = "",
    val stickModeHint: String = "", // "" | "cloud" | "server" | "dual" | "locked"
    val isConfiguringStick: Boolean = false,
    val isListening: Boolean = false,
    val stickHttpOpen: Boolean = false,
    val wifiDiagLines: List<String> = emptyList(),
    val statusNote: String = "Tap Connect to find your EPEVER inverter automatically.",
)

sealed class ModbusParseResult {
    data class Ok(
        val slaveId: Int,
        val registers: List<Int>,
        val consumedBytes: Int,
        val txId: Int = 0,
        val rawBytes: ByteArray = ByteArray(0),
    ) : ModbusParseResult()

    data class Exception(
        val slaveId: Int,
        val exceptionCode: Int,
        val consumedBytes: Int,
    ) : ModbusParseResult()

    data class DeviceId(
        val slaveId: Int,
        val model: String,
        val firmware: String,
        val consumedBytes: Int,
        val rawBytes: ByteArray = ByteArray(0),
    ) : ModbusParseResult()

    data object Incomplete : ModbusParseResult()
}

object EpeverProtocol {
    const val FC_READ_HOLDING_REGS = 0x03
    const val FC_READ_INPUT_REGS = 0x04
    const val FC_HOLDING_EXCEPTION = 0x83
    const val FC_READ_EXCEPTION = 0x84
    const val FC_DEVICE_ID = 0x2B
    const val FC_DEVICE_ID_EXCEPTION = 0xAB
    const val SUB_READ_DEVICE_ID = 0x0E

    /** Wake/init command for EPEVER WiFi 2.4G RJ45-D adapters. */
    val WIFI_WAKE_MAGIC = byteArrayOf(0x20, 0x02, 0x00, 0x00)

    /** High-Flying module UDP broadcast discovery (documented Hi-Flying protocol). */
    const val HF_DISCOVERY_PORT = 48899
    const val HF_DISCOVERY_MAGIC = "HF-A11ASSISTHREAD"

    /** Known AP / default IPs across EPEVER WiFi-2.4G-RJ45-D / HF-LPT270 / HN_EP / eBox revisions. */
    val DEFAULT_STICK_IPS = listOf("10.10.100.254", "192.168.169.2", "11.11.11.254", "192.168.4.1")

    /** Common local ports used by EPEVER WiFi sticks and RS485 bridges (9999 & 8899 first). */
    val COMMON_WIFI_PORTS = listOf(9999, 8899, 502, 8088, 10000, 15000, 8000, 20108, 4001, 5000, 8234)
    val CORE_WIFI_PORTS = listOf(9999, 8899, 502, 8088, 10000, 15000)
    val PRIMARY_STICK_PORTS = listOf(9999, 8899, 502, 8088)

    // Strictly <= 8 registers per request for full BLE & WiFi compatibility.
    // Split around reserved gaps (e.g. 0x3532, 0x3582..0x3585) to prevent EXC 0x02 on strict firmware.
    val UPOWER_BATCHES = listOf(
        EpeverRegisterBatch(0x3500, 4), // Utility V, A, P_L, P_H
        EpeverRegisterBatch(0x350F, 2), // Utility Total kWh (L/H)
        EpeverRegisterBatch(0x3511, 2), // Utility State, Bat Temp
        EpeverRegisterBatch(0x3521, 4), // Load V, A, P_L, P_H
        EpeverRegisterBatch(0x3530, 2), // Load Total kWh (L/H)
        EpeverRegisterBatch(0x3533, 1), // Heatsink Temp
        EpeverRegisterBatch(0x3549, 4), // PV V, A, P_L, P_H
        EpeverRegisterBatch(0x3557, 2), // PV Total kWh (L/H)
        EpeverRegisterBatch(0x3580, 2), // Bat V, A
        EpeverRegisterBatch(0x3586, 1), // Bat SOC
        EpeverRegisterBatch(0x3100, 4), // Fallback PV V, A, P (if firmware maps 0x3100)
        EpeverRegisterBatch(0x311A, 1), // Fallback SOC %
        EpeverRegisterBatch(0x3201, 1), // Charging stage
        EpeverRegisterBatch(0x3300, 6), // Max/Min Bat V today + Consumed today (L/H)
        EpeverRegisterBatch(0x330C, 2), // Today PV kWh (L/H)
        EpeverRegisterBatch(0x331A, 1), // Real-time Bat V fallback
    )

    val TRACER_BATCHES = listOf(
        EpeverRegisterBatch(0x3100, 8), // PV V/A/P_L/P_H + Charging V/A/P_L/P_H
        EpeverRegisterBatch(0x310C, 6), // Load V/A/P_L/P_H + Bat Temp + Device Temp
        EpeverRegisterBatch(0x311A, 1), // Battery SOC %
        EpeverRegisterBatch(0x3201, 1), // Charging equipment status
        EpeverRegisterBatch(0x3300, 6), // Max/Min Bat V today + Consumed today (L/H)
        EpeverRegisterBatch(0x330A, 4), // Total consumed (L/H) + Today generated (L/H)
        EpeverRegisterBatch(0x3312, 2), // Total generated (L/H)
        EpeverRegisterBatch(0x331A, 1), // Real-time Battery Voltage
    )

    /** Read-only fallback base addresses swept when standard 0x31xx/0x35xx probes return EXC 0x02. */
    val DIAGNOSTIC_SWEEP_ADDRS = listOf(
        // 0x30xx (where UC5542 replied OK on 0x3000!)
        0x3000, 0x3001, 0x3002, 0x3003, 0x3004, 0x3005, 0x3006, 0x3007, 0x3008, 0x300E,
        0x3010, 0x3014, 0x3020, 0x3030, 0x3040, 0x3050, 0x3060, 0x3080, 0x30A0, 0x30C0,
        // Extended EPEVER / hybrid / ±1 offset blocks
        0x3400, 0x3401, 0x3410, 0x34FF, 0x3501, 0x351A, 0x351B, 0x3520, 0x3540, 0x354A, 0x3560, 0x3581, 0x3590, 0x35A0,
        0x3600, 0x3700, 0x3800, 0x3900, 0x3A00, 0x3B00, 0x3C00, 0x3D00, 0x3E00, 0x3F00,
        // Alternate holding/input bases used by other hybrid/inverter firmwares
        0x0000, 0x0001, 0x0002, 0x0010, 0x0020, 0x0100, 0x0101, 0x0200, 0x0300, 0x0400, 0x0500,
        0x1000, 0x1001, 0x1100, 0x1500, 0x2000, 0x2100, 0x2500,
        0x4000, 0x5000, 0x6000, 0x7000, 0x8000,
        0x9000, 0x9001, 0x9002, 0x9003, 0x9067, 0x9600, 0x9601, 0x9607, 0xA000, 0xB000, 0xC000, 0xF000,
    )

    fun batchesFor(profile: String): List<EpeverRegisterBatch> =
        if (profile == "upower") UPOWER_BATCHES else TRACER_BATCHES

    /**
     * Only genuine real-time telemetry blocks — NEVER stub/rated 0x3000,
     * which can reply 0x0000 on UC5542 even when all real-time blocks return EXC 0x02.
     */
    fun probeBatchesFor(profile: String): List<EpeverRegisterBatch> =
        if (profile == "upower") {
            listOf(
                EpeverRegisterBatch(0x3500, 2),
                EpeverRegisterBatch(0x3549, 2),
                EpeverRegisterBatch(0x3580, 2),
                EpeverRegisterBatch(0x3521, 2),
                EpeverRegisterBatch(0x3512, 1),
                EpeverRegisterBatch(0x3500, 1),
            )
        } else {
            listOf(
                EpeverRegisterBatch(0x3100, 2),
                EpeverRegisterBatch(0x331A, 1),
                EpeverRegisterBatch(0x311A, 1),
                EpeverRegisterBatch(0x310C, 2),
                EpeverRegisterBatch(0x3201, 1),
            )
        }

    fun crc16Modbus(bytes: ByteArray, length: Int = bytes.size): Int {
        var crc = 0xFFFF
        for (i in 0 until length) {
            crc = crc xor (bytes[i].toInt() and 0xFF)
            for (bit in 0 until 8) {
                crc = if ((crc and 0x0001) != 0) {
                    (crc ushr 1) xor 0xA001
                } else {
                    crc ushr 1
                }
            }
        }
        return crc and 0xFFFF
    }

    /** Strictly READ-ONLY Modbus-RTU 0x2B/0x0E Read Device Identification (Solar Guardian handshake). */
    fun buildReadDeviceIdRtu(slaveId: Int): ByteArray {
        val out = ByteArray(7)
        out[0] = (slaveId and 0xFF).toByte()
        out[1] = FC_DEVICE_ID.toByte()
        out[2] = SUB_READ_DEVICE_ID.toByte()
        out[3] = 0x01 // Basic Device Identification
        out[4] = 0x00 // Starting Object ID (VendorName)
        val crc = crc16Modbus(out, 5)
        out[5] = (crc and 0xFF).toByte()
        out[6] = ((crc ushr 8) and 0xFF).toByte()
        return out
    }

    /** Strictly READ-ONLY Modbus-TCP 0x2B/0x0E Read Device Identification. */
    fun buildReadDeviceIdTcp(txId: Int, slaveId: Int): ByteArray {
        val out = ByteArray(11)
        out[0] = ((txId ushr 8) and 0xFF).toByte()
        out[1] = (txId and 0xFF).toByte()
        out[2] = 0x00
        out[3] = 0x00
        out[4] = 0x00
        out[5] = 0x05
        out[6] = (slaveId and 0xFF).toByte()
        out[7] = FC_DEVICE_ID.toByte()
        out[8] = SUB_READ_DEVICE_ID.toByte()
        out[9] = 0x01
        out[10] = 0x00
        return out
    }

    /** Strictly READ-ONLY Modbus-RTU 0x04 / 0x03 request. */
    fun buildReadRegistersRtu(slaveId: Int, startAddr: Int, qty: Int, fc: Int = FC_READ_INPUT_REGS): ByteArray {
        val safeQty = qty.coerceIn(1, 16)
        val safeFc = if (fc == FC_READ_HOLDING_REGS) FC_READ_HOLDING_REGS else FC_READ_INPUT_REGS
        val out = ByteArray(8)
        out[0] = (slaveId and 0xFF).toByte()
        out[1] = safeFc.toByte()
        out[2] = ((startAddr ushr 8) and 0xFF).toByte()
        out[3] = (startAddr and 0xFF).toByte()
        out[4] = ((safeQty ushr 8) and 0xFF).toByte()
        out[5] = (safeQty and 0xFF).toByte()
        val crc = crc16Modbus(out, 6)
        out[6] = (crc and 0xFF).toByte()
        out[7] = ((crc ushr 8) and 0xFF).toByte()
        return out
    }

    /** Strictly READ-ONLY Modbus-RTU 0x04 request. */
    fun buildReadInputRegistersRtu(slaveId: Int, startAddr: Int, qty: Int): ByteArray =
        buildReadRegistersRtu(slaveId, startAddr, qty, FC_READ_INPUT_REGS)

    /** Strictly READ-ONLY Modbus-TCP 0x04 / 0x03 request (MBAP + PDU). */
    fun buildReadRegistersTcp(txId: Int, slaveId: Int, startAddr: Int, qty: Int, fc: Int = FC_READ_INPUT_REGS): ByteArray {
        val safeQty = qty.coerceIn(1, 16)
        val safeFc = if (fc == FC_READ_HOLDING_REGS) FC_READ_HOLDING_REGS else FC_READ_INPUT_REGS
        val out = ByteArray(12)
        out[0] = ((txId ushr 8) and 0xFF).toByte()
        out[1] = (txId and 0xFF).toByte()
        out[2] = 0x00
        out[3] = 0x00
        out[4] = 0x00
        out[5] = 0x06
        out[6] = (slaveId and 0xFF).toByte()
        out[7] = safeFc.toByte()
        out[8] = ((startAddr ushr 8) and 0xFF).toByte()
        out[9] = (startAddr and 0xFF).toByte()
        out[10] = ((safeQty ushr 8) and 0xFF).toByte()
        out[11] = (safeQty and 0xFF).toByte()
        return out
    }

    /** Strictly READ-ONLY Modbus-TCP 0x04 request (MBAP + PDU). */
    fun buildReadInputRegistersTcp(txId: Int, slaveId: Int, startAddr: Int, qty: Int): ByteArray =
        buildReadRegistersTcp(txId, slaveId, startAddr, qty, FC_READ_INPUT_REGS)

    private fun parseDeviceIdObjects(pdu: ByteArray, startIdx: Int): Pair<String, String> {
        // pdu[startIdx] = object count
        if (startIdx >= pdu.size) return "" to ""
        val count = pdu[startIdx].toInt() and 0xFF
        var pos = startIdx + 1
        var model = ""
        var fw = ""
        for (i in 0 until count) {
            if (pos + 2 > pdu.size) break
            val objId = pdu[pos].toInt() and 0xFF
            val len = pdu[pos + 1].toInt() and 0xFF
            pos += 2
            if (pos + len > pdu.size) break
            val text = String(pdu, pos, len, Charsets.US_ASCII).trim()
            pos += len
            when (objId) {
                0x01 -> model = text
                0x02 -> fw = text
            }
        }
        return model to fw
    }

    fun inferProfileFromModel(model: String): String? {
        val m = model.uppercase(Locale.US)
        return when {
            m.contains("UP") || m.contains("HP") || m.contains("UPOWER") ||
                m.contains("UC") || m.contains("UCP") || m.contains("UNICORN") -> "upower"
            m.contains("TRACER") || m.contains("TRIRON") || m.contains("XTRA") ||
                m.contains("IPOWER") || m.contains("LS") || m.contains("VS") -> "tracer"
            else -> null
        }
    }

    fun parseRtuResponse(
        buf: MutableList<Byte>,
        expectedSlave: Int? = null,
        expectedByteCount: Int? = null,
    ): ModbusParseResult {
        while (buf.size >= 5) {
            val slave = buf[0].toInt() and 0xFF
            val fc = buf[1].toInt() and 0xFF

            if (expectedSlave != null && slave != expectedSlave) {
                buf.removeAt(0)
                continue
            }

            if (fc == FC_READ_EXCEPTION || fc == FC_HOLDING_EXCEPTION || fc == FC_DEVICE_ID_EXCEPTION) {
                val frame = ByteArray(5) { buf[it] }
                val gotCrc = (frame[3].toInt() and 0xFF) or ((frame[4].toInt() and 0xFF) shl 8)
                val expCrc = crc16Modbus(frame, 3)
                if (gotCrc == expCrc) {
                    val code = frame[2].toInt() and 0xFF
                    repeat(5) { buf.removeAt(0) }
                    return ModbusParseResult.Exception(slave, code, 5)
                }
                buf.removeAt(0)
                continue
            }

            if (fc == FC_DEVICE_ID && buf.size >= 10) {
                val mei = buf[2].toInt() and 0xFF
                if (mei == SUB_READ_DEVICE_ID) {
                    val objCount = buf[7].toInt() and 0xFF
                    if (objCount in 0..16) {
                        var pos = 8
                        var complete = true
                        for (i in 0 until objCount) {
                            if (pos + 2 > buf.size) {
                                complete = false
                                break
                            }
                            val len = buf[pos + 1].toInt() and 0xFF
                            pos += 2 + len
                            if (pos > buf.size) {
                                complete = false
                                break
                            }
                        }
                        if (!complete || pos + 2 > buf.size) {
                            return ModbusParseResult.Incomplete
                        }
                        val totalLen = pos + 2
                        val frame = ByteArray(totalLen) { buf[it] }
                        val gotCrc = (frame[totalLen - 2].toInt() and 0xFF) or
                            ((frame[totalLen - 1].toInt() and 0xFF) shl 8)
                        val expCrc = crc16Modbus(frame, totalLen - 2)
                        if (gotCrc == expCrc) {
                            val (model, fw) = parseDeviceIdObjects(frame, 7)
                            repeat(totalLen) { buf.removeAt(0) }
                            return ModbusParseResult.DeviceId(slave, model, fw, totalLen, rawBytes = frame)
                        }
                        buf.removeAt(0)
                        continue
                    }
                }
            }

            if (fc != FC_READ_INPUT_REGS && fc != FC_READ_HOLDING_REGS) {
                buf.removeAt(0)
                continue
            }

            val byteCount = buf[2].toInt() and 0xFF
            if (byteCount <= 0 || byteCount > 64 || (byteCount % 2) != 0 ||
                (expectedByteCount != null && byteCount != expectedByteCount)
            ) {
                buf.removeAt(0)
                continue
            }

            val totalLen = 5 + byteCount
            if (buf.size < totalLen) {
                return ModbusParseResult.Incomplete
            }

            val frame = ByteArray(totalLen) { buf[it] }
            val gotCrc = (frame[totalLen - 2].toInt() and 0xFF) or
                ((frame[totalLen - 1].toInt() and 0xFF) shl 8)
            val expCrc = crc16Modbus(frame, totalLen - 2)
            if (gotCrc != expCrc) {
                buf.removeAt(0)
                continue
            }

            val regs = ArrayList<Int>(byteCount / 2)
            for (i in 0 until (byteCount / 2)) {
                val hi = frame[3 + i * 2].toInt() and 0xFF
                val lo = frame[4 + i * 2].toInt() and 0xFF
                regs.add((hi shl 8) or lo)
            }
            repeat(totalLen) { buf.removeAt(0) }
            return ModbusParseResult.Ok(slave, regs, totalLen, rawBytes = frame)
        }
        return ModbusParseResult.Incomplete
    }

    fun parseTcpResponse(buf: MutableList<Byte>): ModbusParseResult {
        while (buf.size >= 9) {
            val txId = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
            val protoId = ((buf[2].toInt() and 0xFF) shl 8) or (buf[3].toInt() and 0xFF)
            val mbapLen = ((buf[4].toInt() and 0xFF) shl 8) or (buf[5].toInt() and 0xFF)
            if (protoId != 0 || mbapLen < 3 || mbapLen > 128) {
                buf.removeAt(0)
                continue
            }
            val totalLen = 6 + mbapLen
            if (buf.size < totalLen) return ModbusParseResult.Incomplete

            val frame = ByteArray(totalLen) { buf[it] }
            val slave = frame[6].toInt() and 0xFF
            val fc = frame[7].toInt() and 0xFF

            if ((fc == FC_READ_EXCEPTION || fc == FC_HOLDING_EXCEPTION || fc == FC_DEVICE_ID_EXCEPTION) && totalLen >= 9) {
                val code = frame[8].toInt() and 0xFF
                repeat(totalLen) { buf.removeAt(0) }
                return ModbusParseResult.Exception(slave, code, totalLen)
            }

            if (fc == FC_DEVICE_ID && totalLen >= 14 && (frame[8].toInt() and 0xFF) == SUB_READ_DEVICE_ID) {
                val (model, fw) = parseDeviceIdObjects(frame, 13)
                repeat(totalLen) { buf.removeAt(0) }
                return ModbusParseResult.DeviceId(slave, model, fw, totalLen, rawBytes = frame)
            }

            if (fc != FC_READ_INPUT_REGS && fc != FC_READ_HOLDING_REGS) {
                repeat(totalLen) { buf.removeAt(0) }
                continue
            }

            val byteCount = frame[8].toInt() and 0xFF
            if (byteCount <= 0 || (byteCount % 2) != 0 || totalLen < 9 + byteCount) {
                repeat(totalLen) { buf.removeAt(0) }
                continue
            }
            val regs = ArrayList<Int>(byteCount / 2)
            for (i in 0 until (byteCount / 2)) {
                val hi = frame[9 + i * 2].toInt() and 0xFF
                val lo = frame[10 + i * 2].toInt() and 0xFF
                regs.add((hi shl 8) or lo)
            }
            repeat(totalLen) { buf.removeAt(0) }
            return ModbusParseResult.Ok(slave, regs, totalLen, txId = txId, rawBytes = frame)
        }
        return ModbusParseResult.Incomplete
    }

    private fun u16(map: Map<Int, Int>, addr: Int): Int? = map[addr]?.and(0xFFFF)

    private fun s16(map: Map<Int, Int>, addr: Int): Int? {
        val v = map[addr] ?: return null
        return if (v and 0x8000 != 0) v - 0x10000 else v
    }

    /** EPEVER 32-bit values span two registers in Low-Word-First order. */
    private fun u32Lwf(map: Map<Int, Int>, lowAddr: Int): Long? {
        val lo = map[lowAddr] ?: return null
        val hi = map[lowAddr + 1] ?: return null
        return ((hi.toLong() and 0xFFFFL) shl 16) or (lo.toLong() and 0xFFFFL)
    }

    private fun decodeChargingStage(statusReg: Int?, batPower: Double?): String {
        if (statusReg != null) {
            val stageBits = (statusReg ushr 2) and 0x03
            when (stageBits) {
                1 -> return "Float"
                2 -> return "Boost"
                3 -> return "Equalize"
                else -> if ((statusReg and 0x01) != 0) return "Running"
            }
        }
        if (batPower != null) {
            if (batPower > 5.0) return "Charging"
            if (batPower < -5.0) return "Discharging"
        }
        return "Standby"
    }

    private fun decodeGridStatus(stateReg: Int?, gridV: Double?): String {
        return when (stateReg) {
            0 -> "Normal"
            1 -> "Low Voltage"
            2 -> "High Voltage"
            3 -> "Disconnected"
            else -> when {
                gridV == null -> "Standby"
                gridV > 170.0 && gridV < 270.0 -> "Normal"
                gridV > 50.0 -> "Abnormal"
                else -> "Disconnected"
            }
        }
    }

    fun decodeRegisters(
        regs: Map<Int, Int>,
        profile: String,
        slaveId: Int,
        transportLabel: String,
        wireProto: String,
        rawHex: String,
    ): EpeverReading {
        val todayBatMaxV = u16(regs, 0x3300)?.let { it / 100.0 }
        val todayBatMinV = u16(regs, 0x3301)?.let { it / 100.0 }
        val todayConsumedKwh = u32Lwf(regs, 0x3304)?.let { it / 100.0 }
        val totalConsumed330A = u32Lwf(regs, 0x330A)?.let { it / 100.0 }
        val todayGenKwh = u32Lwf(regs, 0x330C)?.let { it / 100.0 }
        val totalGen3312 = u32Lwf(regs, 0x3312)?.let { it / 100.0 }

        return if (profile == "upower") {
            val gridV = u16(regs, 0x3500)?.let { it / 100.0 }
            val gridA = u16(regs, 0x3501)?.let { it / 100.0 }
            val gridW = u32Lwf(regs, 0x3502)?.let { it / 100.0 }
                ?: if (gridV != null && gridA != null) gridV * gridA else null
            val gridTotalKwh = u32Lwf(regs, 0x350F)?.let { it / 100.0 }
            val gridStatus = decodeGridStatus(u16(regs, 0x3511), gridV)

            val loadV = u16(regs, 0x3521)?.let { it / 100.0 }
            val loadA = u16(regs, 0x3522)?.let { it / 100.0 }
            val loadW = u32Lwf(regs, 0x3523)?.let { it / 100.0 }
                ?: if (loadV != null && loadA != null) loadV * loadA else null
            val loadTotalKwh = u32Lwf(regs, 0x3530)?.let { it / 100.0 } ?: totalConsumed330A

            val pvV = u16(regs, 0x3549)?.let { it / 100.0 } ?: u16(regs, 0x3100)?.let { it / 100.0 }
            val pvA = u16(regs, 0x354A)?.let { it / 100.0 } ?: u16(regs, 0x3101)?.let { it / 100.0 }
            val pvW = u32Lwf(regs, 0x354B)?.let { it / 100.0 }
                ?: u32Lwf(regs, 0x3102)?.let { it / 100.0 }
                ?: if (pvV != null && pvA != null) pvV * pvA else null
            val pvTotalKwh = u32Lwf(regs, 0x3557)?.let { it / 100.0 } ?: totalGen3312

            val batV = u16(regs, 0x3580)?.let { it / 100.0 } ?: u16(regs, 0x331A)?.let { it / 100.0 }
            val batA = s16(regs, 0x3581)?.let { it / 100.0 }
            val batW = if (batV != null && batA != null) batV * batA else null
            val batSoc = (u16(regs, 0x3586) ?: u16(regs, 0x311A))?.coerceIn(0, 100)
            val batTemp = s16(regs, 0x3512)?.let { it / 100.0 }
            val invTemp = s16(regs, 0x3533)?.let { it / 100.0 }

            EpeverReading(
                timestampMs = System.currentTimeMillis(),
                pvVoltage = pvV,
                pvCurrent = pvA,
                pvPower = pvW,
                pvTodayKwh = todayGenKwh,
                pvTotalKwh = pvTotalKwh,
                pvStatus = if ((pvW ?: 0.0) > 5.0) "Generating" else if ((pvV ?: 0.0) > 20.0) "Idle" else "Standby",
                gridVoltage = gridV,
                gridCurrent = gridA,
                gridPower = gridW,
                gridTotalKwh = gridTotalKwh,
                gridStatus = gridStatus,
                loadVoltage = loadV,
                loadCurrent = loadA,
                loadPower = loadW,
                loadTodayKwh = todayConsumedKwh,
                loadTotalKwh = loadTotalKwh,
                loadStatus = if ((loadW ?: 0.0) > 10.0) "Active" else "Standby",
                batteryVoltage = batV,
                batteryCurrent = batA,
                batteryPower = batW,
                batterySocPct = batSoc,
                batteryTempC = batTemp,
                inverterTempC = invTemp,
                todayBatMaxV = todayBatMaxV,
                todayBatMinV = todayBatMinV,
                chargingStage = decodeChargingStage(u16(regs, 0x3201), batW),
                profile = "UPower-Hi",
                slaveId = slaveId,
                transport = transportLabel,
                wireProto = wireProto,
                rawHex = rawHex,
            )
        } else {
            val pvV = u16(regs, 0x3100)?.let { it / 100.0 }
            val pvA = u16(regs, 0x3101)?.let { it / 100.0 }
            val pvW = u32Lwf(regs, 0x3102)?.let { it / 100.0 }
                ?: if (pvV != null && pvA != null) pvV * pvA else null

            val batV = u16(regs, 0x331A)?.let { it / 100.0 } ?: u16(regs, 0x3104)?.let { it / 100.0 }
            val batA = u16(regs, 0x3105)?.let { it / 100.0 }
            val batW = u32Lwf(regs, 0x3106)?.let { it / 100.0 }
                ?: if (batV != null && batA != null) batV * batA else null
            val batSoc = u16(regs, 0x311A)?.coerceIn(0, 100)

            val loadV = u16(regs, 0x310C)?.let { it / 100.0 }
            val loadA = u16(regs, 0x310D)?.let { it / 100.0 }
            val loadW = u32Lwf(regs, 0x310E)?.let { it / 100.0 }
                ?: if (loadV != null && loadA != null) loadV * loadA else null
            val batTemp = s16(regs, 0x3110)?.let { it / 100.0 }
            val devTemp = s16(regs, 0x3111)?.let { it / 100.0 }

            EpeverReading(
                timestampMs = System.currentTimeMillis(),
                pvVoltage = pvV,
                pvCurrent = pvA,
                pvPower = pvW,
                pvTodayKwh = todayGenKwh,
                pvTotalKwh = totalGen3312,
                pvStatus = if ((pvW ?: 0.0) > 5.0) "Generating" else if ((pvV ?: 0.0) > 15.0) "Idle" else "Standby",
                gridStatus = "Not Fitted",
                loadVoltage = loadV,
                loadCurrent = loadA,
                loadPower = loadW,
                loadTodayKwh = todayConsumedKwh,
                loadTotalKwh = totalConsumed330A,
                loadStatus = if ((loadW ?: 0.0) > 5.0) "Active" else "Standby",
                batteryVoltage = batV,
                batteryCurrent = batA,
                batteryPower = batW,
                batterySocPct = batSoc,
                batteryTempC = batTemp,
                inverterTempC = devTemp,
                todayBatMaxV = todayBatMaxV,
                todayBatMinV = todayBatMinV,
                chargingStage = decodeChargingStage(u16(regs, 0x3201), batW),
                profile = "Tracer/IPower",
                slaveId = slaveId,
                transport = transportLabel,
                wireProto = wireProto,
                rawHex = rawHex,
            )
        }
    }

    fun toHex(bytes: ByteArray, limit: Int = 40): String {
        val count = bytes.size.coerceAtMost(limit)
        val sb = StringBuilder(count * 3)
        for (i in 0 until count) {
            if (i > 0) sb.append(' ')
            sb.append(String.format(Locale.US, "%02X", bytes[i].toInt() and 0xFF))
        }
        if (bytes.size > limit) sb.append(" …")
        return sb.toString()
    }

    fun fmtOpt(value: Double?, decimals: Int = 1, suffix: String = ""): String {
        if (value == null || value.isNaN() || value.isInfinite()) return "–"
        return String.format(Locale.US, "%.${decimals}f%s", value, suffix)
    }

    fun classifyNonModbusBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val first = bytes[0].toInt() and 0xFF
        val last = bytes[bytes.size - 1].toInt() and 0xFF
        val asText = try {
            val printable = bytes.count { it in 0x20..0x7E || it == 0x0D.toByte() || it == 0x0A.toByte() }
            if (printable >= (bytes.size * 3) / 4) {
                String(bytes, Charsets.US_ASCII).replace(Regex("\\s+"), " ").trim().take(36)
            } else ""
        } catch (_: Throwable) { "" }
        return when {
            first == 0xA5 && (last == 0x15 || bytes.size >= 11) -> "Solarman V5 framing"
            first == 0xAA && bytes.size >= 2 && (bytes[1].toInt() and 0xFF) == 0x55 -> "AA55 cloud/bridge frame"
            first == 0x20 && bytes.size >= 2 && (bytes[1].toInt() and 0xFF) == 0x02 -> "EPEVER wake ack"
            asText.startsWith("HTTP/", ignoreCase = true) -> "HTTP web port"
            asText.isNotEmpty() -> "ASCII \"$asText\""
            else -> "binary/cloud packet"
        }
    }

    fun isValidHost(host: String): Boolean {
        val h = host.trim()
        if (h.isEmpty() || h.length > 253) return false
        return h.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == ':' }
    }
}
