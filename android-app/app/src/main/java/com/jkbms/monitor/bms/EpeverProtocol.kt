package com.jkbms.monitor.bms

import java.util.Locale

/**
 * Strictly READ-ONLY EPEVER Inverter / Charge Controller Modbus protocol engine.
 * Only sends Function Code 0x04 (Read Input Registers). Never writes controller registers.
 * Supports:
 *  - Modbus-RTU (with CRC-16/MODBUS) over Bluetooth LE or transparent WiFi TCP (ports 9999/8899/8088)
 *  - Modbus-TCP (MBAP header, no CRC) over WiFi port 502 / TCP gateways
 *  - Optional 4-byte EPEVER WiFi RJ45-D wake/init frame (20 02 00 00) before local polling
 *  - Profiles: UPower-Hi hybrid inverter (0x3500 block) and Tracer/XTRA/IPower (0x3100 block)
 *  - Solar Guardian energy counters (0x3300 block: daily/total PV & Load kWh, battery min/max V)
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
    val pvVoltage: Double? = null,
    val pvCurrent: Double? = null,
    val pvPower: Double? = null,
    val gridVoltage: Double? = null,
    val gridCurrent: Double? = null,
    val gridPower: Double? = null,
    val loadVoltage: Double? = null,
    val loadCurrent: Double? = null,
    val loadPower: Double? = null,
    val batteryVoltage: Double? = null,
    val batteryCurrent: Double? = null,
    val batteryPower: Double? = null,
    val batterySocPct: Int? = null,
    val batteryTempC: Double? = null,
    val inverterTempC: Double? = null,
    val todayGenKwh: Double? = null,
    val totalGenKwh: Double? = null,
    val todayConsumedKwh: Double? = null,
    val totalConsumedKwh: Double? = null,
    val todayBatMaxV: Double? = null,
    val todayBatMinV: Double? = null,
    val chargingStage: String = "Standby",
    val profile: String = "Unknown",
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
    val wifiProto: String = "auto", // auto | rtu_tcp | modbus_tcp
    val sendWakeInit: Boolean = true,
    val isScanningWifi: Boolean = false,
    val wifiScanStatus: String = "",
    val foundWifiEndpoints: List<DiscoveredWifiEndpoint> = emptyList(),
    val bleName: String = "",
    val bleAddress: String = "",
    val isScanning: Boolean = false,
    val scannedDevices: List<ScannedEpever> = emptyList(),
    val profilePref: String = "auto", // auto | upower | tracer
    val slavePref: Int = 0, // 0 = auto (1, 3, 10)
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
    val uuidInfo: String = "No BLE device connected yet.",
    val lastHex: String = "No Modbus frame received yet.",
    val statusNote: String = "Tap Auto Find WiFi or Scan BLE (read-only FC 0x04).",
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

    data object Incomplete : ModbusParseResult()
}

object EpeverProtocol {
    const val FC_READ_INPUT_REGS = 0x04
    const val FC_READ_EXCEPTION = 0x84

    /** Magic wake/init command required by some EPEVER WiFi 2.4G RJ45-D adapters after reboot. */
    val WIFI_WAKE_MAGIC = byteArrayOf(0x20, 0x02, 0x00, 0x00)

    /** Common TCP ports used by EPEVER WiFi adapters & serial-to-WiFi bridges. */
    val COMMON_WIFI_PORTS = listOf(9999, 8899, 8088, 502, 15000, 15002)

    // Strictly <= 8 registers per request so responses fit cleanly in default 20-byte BLE ATT MTU too.
    val UPOWER_BATCHES = listOf(
        EpeverRegisterBatch(0x3500, 4), // Grid V, A, P_L, P_H
        EpeverRegisterBatch(0x3512, 1), // Battery Temp
        EpeverRegisterBatch(0x3521, 2), // AC Load Output V, A
        EpeverRegisterBatch(0x3533, 1), // Inverter Heat Sink Temp
        EpeverRegisterBatch(0x331A, 1), // Real-time Battery Voltage
        EpeverRegisterBatch(0x3100, 4), // PV V, A, P_L, P_H (if exposed)
        EpeverRegisterBatch(0x311A, 1), // Battery SOC %
        EpeverRegisterBatch(0x3201, 1), // Charging equipment status
        EpeverRegisterBatch(0x3300, 6), // Max/Min Bat V today + Consumed energy today (L/H)
        EpeverRegisterBatch(0x330A, 4), // Total consumed (L/H) + Today generated (L/H)
        EpeverRegisterBatch(0x3312, 2), // Total generated (L/H)
    )

    val TRACER_BATCHES = listOf(
        EpeverRegisterBatch(0x3100, 8), // PV V/A/P_L/P_H + Charging V/A/P_L/P_H
        EpeverRegisterBatch(0x310C, 6), // Load V/A/P_L/P_H + Bat Temp + Device Temp
        EpeverRegisterBatch(0x311A, 1), // Battery SOC %
        EpeverRegisterBatch(0x3201, 1), // Charging equipment status
        EpeverRegisterBatch(0x3300, 6), // Max/Min Bat V today + Consumed energy today (L/H)
        EpeverRegisterBatch(0x330A, 4), // Total consumed (L/H) + Today generated (L/H)
        EpeverRegisterBatch(0x3312, 2), // Total generated (L/H)
        EpeverRegisterBatch(0x331A, 1), // Real-time Battery Voltage
    )

    fun batchesFor(profile: String): List<EpeverRegisterBatch> =
        if (profile == "upower") UPOWER_BATCHES else TRACER_BATCHES

    fun probeBatchFor(profile: String): EpeverRegisterBatch =
        if (profile == "upower") EpeverRegisterBatch(0x3500, 4) else EpeverRegisterBatch(0x3100, 4)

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

    /** Builds an 8-byte strictly READ-ONLY Modbus-RTU 0x04 request. */
    fun buildReadInputRegistersRtu(slaveId: Int, startAddr: Int, qty: Int): ByteArray {
        val safeQty = qty.coerceIn(1, 16)
        val out = ByteArray(8)
        out[0] = (slaveId and 0xFF).toByte()
        out[1] = FC_READ_INPUT_REGS.toByte()
        out[2] = ((startAddr ushr 8) and 0xFF).toByte()
        out[3] = (startAddr and 0xFF).toByte()
        out[4] = ((safeQty ushr 8) and 0xFF).toByte()
        out[5] = (safeQty and 0xFF).toByte()
        val crc = crc16Modbus(out, 6)
        out[6] = (crc and 0xFF).toByte()
        out[7] = ((crc ushr 8) and 0xFF).toByte()
        return out
    }

    /** Builds a 12-byte strictly READ-ONLY Modbus-TCP 0x04 request (MBAP + PDU). */
    fun buildReadInputRegistersTcp(txId: Int, slaveId: Int, startAddr: Int, qty: Int): ByteArray {
        val safeQty = qty.coerceIn(1, 16)
        val out = ByteArray(12)
        out[0] = ((txId ushr 8) and 0xFF).toByte()
        out[1] = (txId and 0xFF).toByte()
        out[2] = 0x00
        out[3] = 0x00
        out[4] = 0x00
        out[5] = 0x06
        out[6] = (slaveId and 0xFF).toByte()
        out[7] = FC_READ_INPUT_REGS.toByte()
        out[8] = ((startAddr ushr 8) and 0xFF).toByte()
        out[9] = (startAddr and 0xFF).toByte()
        out[10] = ((safeQty ushr 8) and 0xFF).toByte()
        out[11] = (safeQty and 0xFF).toByte()
        return out
    }

    fun parseRtuResponse(buf: MutableList<Byte>, expectedSlave: Int? = null): ModbusParseResult {
        while (buf.size >= 5) {
            val slave = buf[0].toInt() and 0xFF
            val fc = buf[1].toInt() and 0xFF

            if (expectedSlave != null && slave != expectedSlave) {
                buf.removeAt(0)
                continue
            }

            if (fc == FC_READ_EXCEPTION) {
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

            if (fc != FC_READ_INPUT_REGS) {
                buf.removeAt(0)
                continue
            }

            val byteCount = buf[2].toInt() and 0xFF
            if (byteCount <= 0 || byteCount > 64 || (byteCount % 2) != 0) {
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

            if (fc == FC_READ_EXCEPTION && totalLen >= 9) {
                val code = frame[8].toInt() and 0xFF
                repeat(totalLen) { buf.removeAt(0) }
                return ModbusParseResult.Exception(slave, code, totalLen)
            }

            if (fc != FC_READ_INPUT_REGS) {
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

    private fun decodeChargingStage(statusReg: Int?): String {
        if (statusReg == null) return "Standby"
        val stageBits = (statusReg ushr 2) and 0x03
        return when (stageBits) {
            1 -> "Float"
            2 -> "Boost"
            3 -> "Equalize"
            else -> if ((statusReg and 0x01) != 0) "Running" else "Standby"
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
        val pvV = u16(regs, 0x3100)?.let { it / 100.0 }
        val pvA = u16(regs, 0x3101)?.let { it / 100.0 }
        val pvW = u32Lwf(regs, 0x3102)?.let { it / 100.0 }
            ?: if (pvV != null && pvA != null) pvV * pvA else null

        val batV = u16(regs, 0x331A)?.let { it / 100.0 }
            ?: u16(regs, 0x3104)?.let { it / 100.0 }
        val batA = u16(regs, 0x3105)?.let { it / 100.0 }
        val batW = u32Lwf(regs, 0x3106)?.let { it / 100.0 }
            ?: if (batV != null && batA != null) batV * batA else null
        val batSoc = u16(regs, 0x311A)?.coerceIn(0, 100)

        val todayBatMaxV = u16(regs, 0x3300)?.let { it / 100.0 }
        val todayBatMinV = u16(regs, 0x3301)?.let { it / 100.0 }
        val todayConsumedKwh = u32Lwf(regs, 0x3304)?.let { it / 100.0 }
        val totalConsumedKwh = u32Lwf(regs, 0x330A)?.let { it / 100.0 }
        val todayGenKwh = u32Lwf(regs, 0x330C)?.let { it / 100.0 }
        val totalGenKwh = u32Lwf(regs, 0x3312)?.let { it / 100.0 }
        val chgStage = decodeChargingStage(u16(regs, 0x3201))

        return if (profile == "upower") {
            val gridV = u16(regs, 0x3500)?.let { it / 100.0 }
            val gridA = u16(regs, 0x3501)?.let { it / 100.0 }
            val gridW = u32Lwf(regs, 0x3502)?.let { it / 100.0 }
                ?: if (gridV != null && gridA != null) gridV * gridA else null
            val loadV = u16(regs, 0x3521)?.let { it / 100.0 }
            val loadA = u16(regs, 0x3522)?.let { it / 100.0 }
            val loadW = if (loadV != null && loadA != null) loadV * loadA else null
            val batTemp = s16(regs, 0x3512)?.let { it / 100.0 }
            val invTemp = s16(regs, 0x3533)?.let { it / 100.0 }

            EpeverReading(
                timestampMs = System.currentTimeMillis(),
                pvVoltage = pvV,
                pvCurrent = pvA,
                pvPower = pvW,
                gridVoltage = gridV,
                gridCurrent = gridA,
                gridPower = gridW,
                loadVoltage = loadV,
                loadCurrent = loadA,
                loadPower = loadW,
                batteryVoltage = batV,
                batteryCurrent = batA,
                batteryPower = batW,
                batterySocPct = batSoc,
                batteryTempC = batTemp,
                inverterTempC = invTemp,
                todayGenKwh = todayGenKwh,
                totalGenKwh = totalGenKwh,
                todayConsumedKwh = todayConsumedKwh,
                totalConsumedKwh = totalConsumedKwh,
                todayBatMaxV = todayBatMaxV,
                todayBatMinV = todayBatMinV,
                chargingStage = chgStage,
                profile = "UPower-Hi",
                slaveId = slaveId,
                transport = transportLabel,
                wireProto = wireProto,
                rawHex = rawHex,
            )
        } else {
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
                loadVoltage = loadV,
                loadCurrent = loadA,
                loadPower = loadW,
                batteryVoltage = batV,
                batteryCurrent = batA,
                batteryPower = batW,
                batterySocPct = batSoc,
                batteryTempC = batTemp,
                inverterTempC = devTemp,
                todayGenKwh = todayGenKwh,
                totalGenKwh = totalGenKwh,
                todayConsumedKwh = todayConsumedKwh,
                totalConsumedKwh = totalConsumedKwh,
                todayBatMaxV = todayBatMaxV,
                todayBatMinV = todayBatMinV,
                chargingStage = chgStage,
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

    fun isValidHost(host: String): Boolean {
        val h = host.trim()
        if (h.isEmpty() || h.length > 253) return false
        return h.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == ':' }
    }
}
