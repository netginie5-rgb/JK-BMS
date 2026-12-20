package com.jkbms.monitor.bms

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class Severity { OK, WARN, CRITICAL }

data class BmsSettings(
    val cellCount: Int = 16,
    val capacityAh: Double = 300.0,
    val ovp: Double = 3.45,
    val ovpr: Double = 3.36,
    val uvp: Double = 3.19,
    val uvpr: Double = 3.22,
    val maxChargeA: Double = 50.0,
    val maxDischargeA: Double = 80.0,
    val driftWarnMv: Double = 9.0,
    val driftCritMv: Double = 25.0,
    val lowSocPct: Int = 15,
    val highTempC: Double = 45.0,
    val flipCurrent: Boolean = false,
    val layout: String = "auto", // auto | 32 | 24
)

data class BmsDeviceInfo(
    val vendor: String,
    val hw: String,
    val sw: String,
    val powerOnCount: Long,
    val name: String,
    val manufactured: String,
    val serial: String,
)

data class BmsReading(
    val timestampMs: Long,
    val cells: List<Double>,
    val cellSumV: Double,
    val packV: Double,
    val currentA: Double,
    val socPct: Int,
    val remAh: Double,
    val nomAh: Double,
    val temp1C: Double,
    val temp2C: Double,
    val tempMosC: Double,
    val balanceA: Double,
    val cycles: Long,
    val runtimeSec: Long,
    val chargeOn: Boolean,
    val dischargeOn: Boolean,
    val balanceActive: Boolean,
    val totalCapAh: Double,
    val sohPct: Int,
    val errorMask: Int,
    val wireResMohm: List<Int>,
    val highV: Double,
    val lowV: Double,
    val highIndex: Int,
    val lowIndex: Int,
    val spreadMv: Double,
    val layoutMismatch: Boolean,
    val layoutUsed: String,
) {
    val powerW: Double get() = packV * currentA
    val avgCellV: Double get() = if (cells.isEmpty()) 0.0 else cellSumV / cells.size
    val maxTempC: Double get() = max(temp1C, max(temp2C, tempMosC))
    val stateLabel: String
        get() = when {
            currentA > 0.5 -> "Charging"
            currentA < -0.5 -> "Discharging"
            else -> "Idle"
        }
}

data class CellStatus(
    val index: Int,
    val voltage: Double,
    val devMv: Double,
    val severity: Severity,
    val label: String,
    val balRole: String,
)

data class ProtectionWarning(
    val id: String,
    val severity: Severity,
    val title: String,
    val detail: String,
)

data class AlertRecord(
    val timestampMs: Long,
    val severity: Severity,
    val title: String,
    val detail: String,
)

data class ScannedBms(
    val name: String,
    val address: String,
    val rssi: Int,
)

data class BmsUiState(
    val connState: String = "Disconnected",
    val deviceName: String = "",
    val deviceAddress: String = "",
    val isScanning: Boolean = false,
    val scannedDevices: List<ScannedBms> = emptyList(),
    val reading: BmsReading? = null,
    val deviceInfo: BmsDeviceInfo? = null,
    val warnings: List<ProtectionWarning> = emptyList(),
    val severity: Severity = Severity.OK,
    val cells: List<CellStatus> = emptyList(),
    val alertHistory: List<AlertRecord> = emptyList(),
    val sessionAhIn: Double = 0.0,
    val sessionAhOut: Double = 0.0,
    val powerHistory: List<Double> = emptyList(),
    val rawHex: String = "No frame received yet",
    val settings: BmsSettings = BmsSettings(),
    val statusNote: String = "Tap Scan & Connect to pair your JK BMS (read-only).",
)

object JkProtocol {
    val ERR_FLAGS = listOf(
        "Charge overtemperature",
        "Charge undertemperature",
        "Coprocessor communication",
        "Cell undervoltage",
        "Pack undervoltage",
        "Discharge overcurrent",
        "Discharge short circuit",
        "Discharge overtemperature",
        "Wire resistance",
        "MOS overtemperature",
        "Cell count mismatch",
        "Current sensor fault",
        "Cell overvoltage",
        "Pack overvoltage",
        "Charge overcurrent",
        "Charge short circuit",
    )

    private data class Offsets(
        val pv: Int,
        val cur: Int,
        val t1: Int,
        val t2: Int,
        val tmos: Int,
        val bal: Int,
        val soc: Int,
        val rem: Int,
        val nom: Int,
        val cyc: Int,
        val mos: Int,
        val run: Int,
        val tcap: Int,
        val soh: Int,
        val err: Int,
        val wire: Int,
    )

    private val LAYOUT_32 = Offsets(
        pv = 150, cur = 158, t1 = 162, t2 = 164, tmos = 144,
        bal = 170, soc = 173, rem = 174, nom = 178, cyc = 182,
        mos = 198, run = 194, tcap = 186, soh = 190, err = 166, wire = 80,
    )

    private val LAYOUT_24 = Offsets(
        pv = 118, cur = 126, t1 = 130, t2 = 132, tmos = 112,
        bal = 136, soc = 139, rem = 140, nom = 144, cyc = 148,
        mos = 164, run = 160, tcap = 152, soh = 156, err = 134, wire = 64,
    )

    /**
     * Strictly read-only commands:
     * 0x97 = device info request
     * 0x96 = live cell telemetry request
     */
    fun buildReadCommand(cmd: Byte): ByteArray {
        val frame = ByteArray(20)
        frame[0] = 0xAA.toByte()
        frame[1] = 0x55.toByte()
        frame[2] = 0x90.toByte()
        frame[3] = 0xEB.toByte()
        frame[4] = cmd
        frame[5] = 0x00
        var sum = 0
        for (i in 0 until 19) sum += frame[i].toInt() and 0xFF
        frame[19] = (sum and 0xFF).toByte()
        return frame
    }

    private fun u8(f: ByteArray, o: Int): Int = f[o].toInt() and 0xFF
    private fun u16(f: ByteArray, o: Int): Int =
        ByteBuffer.wrap(f, o, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
    private fun s16(f: ByteArray, o: Int): Int =
        ByteBuffer.wrap(f, o, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt()
    private fun u32(f: ByteArray, o: Int): Long =
        ByteBuffer.wrap(f, o, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
    private fun s32(f: ByteArray, o: Int): Int =
        ByteBuffer.wrap(f, o, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun ascii(f: ByteArray, o: Int, len: Int): String {
        val sb = StringBuilder()
        for (i in o until min(o + len, f.size)) {
            val c = f[i].toInt() and 0xFF
            if (c == 0) break
            if (c in 32..126) sb.append(c.toChar())
        }
        return sb.toString().trim()
    }

    fun parseDeviceInfo(f: ByteArray): BmsDeviceInfo = BmsDeviceInfo(
        vendor = ascii(f, 6, 16),
        hw = ascii(f, 22, 8),
        sw = ascii(f, 30, 8),
        powerOnCount = u32(f, 42),
        name = ascii(f, 46, 16),
        manufactured = ascii(f, 78, 8),
        serial = ascii(f, 86, 11),
    )

    fun decodeTelemetry(f: ByteArray, s: BmsSettings): BmsReading {
        val n = s.cellCount.coerceIn(1, 32)
        val cells = List(n) { i -> u16(f, 6 + 2 * i) / 1000.0 }
        val sum = cells.sum()

        val candidates = when (s.layout) {
            "32" -> listOf("32" to LAYOUT_32)
            "24" -> listOf("24" to LAYOUT_24)
            else -> listOf("32" to LAYOUT_32, "24" to LAYOUT_24)
        }
        var best = candidates.first()
        var bestErr = Double.MAX_VALUE
        var bestPv = 0.0
        for (c in candidates) {
            val pv = u32(f, c.second.pv) / 1000.0
            val err = abs(pv - sum)
            if (err < bestErr) {
                bestErr = err
                best = c
                bestPv = pv
            }
        }
        val o = best.second
        val sign = if (s.flipCurrent) -1.0 else 1.0
        val current = (s32(f, o.cur) / 1000.0) * sign
        val bal = s16(f, o.bal) / 1000.0
        val hi = cells.maxOrNull() ?: 0.0
        val lo = cells.minOrNull() ?: 0.0
        val hiI = cells.indexOf(hi).coerceAtLeast(0)
        val loI = cells.indexOf(lo).coerceAtLeast(0)

        return BmsReading(
            timestampMs = System.currentTimeMillis(),
            cells = cells,
            cellSumV = sum,
            packV = bestPv,
            currentA = current,
            socPct = u8(f, o.soc),
            remAh = u32(f, o.rem) / 1000.0,
            nomAh = u32(f, o.nom) / 1000.0,
            temp1C = s16(f, o.t1) / 10.0,
            temp2C = s16(f, o.t2) / 10.0,
            tempMosC = s16(f, o.tmos) / 10.0,
            balanceA = bal,
            cycles = u32(f, o.cyc),
            runtimeSec = u32(f, o.run),
            chargeOn = u8(f, o.mos) != 0,
            dischargeOn = u8(f, o.mos + 1) != 0,
            balanceActive = abs(bal) >= 0.05,
            totalCapAh = u32(f, o.tcap) / 1000.0,
            sohPct = u8(f, o.soh),
            errorMask = u16(f, o.err),
            wireResMohm = List(n) { i -> u16(f, o.wire + 2 * i) },
            highV = hi,
            lowV = lo,
            highIndex = hiI,
            lowIndex = loI,
            spreadMv = (hi - lo) * 1000.0,
            layoutMismatch = bestErr > 0.5,
            layoutUsed = best.first,
        )
    }

    fun evaluateCells(r: BmsReading, s: BmsSettings): List<CellStatus> {
        val avg = r.avgCellV
        return r.cells.mapIndexed { idx, v ->
            val devMv = (v - avg) * 1000.0
            val (sev, label) = when {
                v >= s.ovp -> Severity.CRITICAL to "Over V"
                v >= s.ovp - 0.003 -> Severity.WARN to "Near OVP"
                v <= s.uvp + 0.015 -> Severity.CRITICAL to "Low V"
                abs(devMv) >= s.driftCritMv -> Severity.CRITICAL to "Imbalance"
                abs(devMv) >= s.driftWarnMv -> Severity.WARN to "Drift"
                v <= s.uvp + 0.04 -> Severity.WARN to "Low"
                else -> Severity.OK to "Healthy"
            }
            val role = if (r.balanceActive) {
                when (idx) {
                    r.highIndex -> "BAL -"
                    r.lowIndex -> "BAL +"
                    else -> ""
                }
            } else {
                ""
            }
            CellStatus(idx, v, devMv, sev, label, role)
        }
    }

    fun activeAlarms(errMask: Int): List<String> =
        ERR_FLAGS.filterIndexed { i, _ -> (errMask and (1 shl i)) != 0 }

    fun evaluateWarnings(
        r: BmsReading,
        s: BmsSettings,
        cells: List<CellStatus>,
    ): Pair<List<ProtectionWarning>, Severity> {
        val list = mutableListOf<ProtectionWarning>()
        activeAlarms(r.errorMask).forEachIndexed { idx, name ->
            list += ProtectionWarning(
                "hw_$idx",
                Severity.CRITICAL,
                "BMS alarm: $name",
                "Reported directly by the JK BMS protection register.",
            )
        }
        if (r.layoutMismatch) {
            list += ProtectionWarning(
                "layout",
                Severity.CRITICAL,
                "Cell sum mismatch",
                "Sum ${"%.2f".format(r.cellSumV)} V differs from pack ${"%.2f".format(r.packV)} V.",
            )
        }
        val ovM = (s.ovp - r.highV) * 1000.0
        val uvM = (r.lowV - s.uvp) * 1000.0
        if (ovM <= 0) {
            list += ProtectionWarning("ovp", Severity.CRITICAL, "Overvoltage limit reached", "Cell C${r.highIndex + 1} at ${"%.3f".format(r.highV)} V")
        } else if (ovM < 3) {
            list += ProtectionWarning("ovp_w", Severity.WARN, "Overvoltage ${"%.0f".format(ovM)} mV away", "Cell C${r.highIndex + 1} approaching OVP")
        }
        if (uvM <= 0) {
            list += ProtectionWarning("uvp", Severity.CRITICAL, "Undervoltage limit reached", "Cell C${r.lowIndex + 1} at ${"%.3f".format(r.lowV)} V")
        } else if (uvM < 40) {
            list += ProtectionWarning("uvp_w", Severity.WARN, "Undervoltage ${"%.0f".format(uvM)} mV away", "Cell C${r.lowIndex + 1} approaching UVP")
        }
        if (r.maxTempC >= s.highTempC) {
            list += ProtectionWarning("temp", Severity.CRITICAL, "High temperature ${"%.1f".format(r.maxTempC)} °C", "Exceeds ${s.highTempC} °C limit")
        }
        if (r.currentA > s.maxChargeA) {
            list += ProtectionWarning("chg_oc", Severity.CRITICAL, "Charge overcurrent", "${"%.1f".format(r.currentA)} A exceeds ${s.maxChargeA} A")
        }
        if (r.currentA < -s.maxDischargeA) {
            list += ProtectionWarning("dsg_oc", Severity.CRITICAL, "Discharge overcurrent", "${"%.1f".format(-r.currentA)} A exceeds ${s.maxDischargeA} A")
        }
        if (r.spreadMv >= s.driftCritMv) {
            list += ProtectionWarning("drift", Severity.CRITICAL, "High imbalance (${"%.0f".format(r.spreadMv)} mV)", "C${r.highIndex + 1} vs C${r.lowIndex + 1}")
        } else if (r.spreadMv >= s.driftWarnMv) {
            list += ProtectionWarning("drift_w", Severity.WARN, "Cell drift (${"%.0f".format(r.spreadMv)} mV)", "Above ${s.driftWarnMv} mV watch threshold")
        }
        if (r.socPct <= s.lowSocPct) {
            list += ProtectionWarning("soc", Severity.CRITICAL, "Low charge (${r.socPct}%)", "Below ${s.lowSocPct}% alert level")
        }
        val badCells = cells.count { it.severity == Severity.CRITICAL }
        val warnCells = cells.count { it.severity == Severity.WARN }
        val overall = when {
            list.any { it.severity == Severity.CRITICAL } || badCells > 0 -> Severity.CRITICAL
            list.any { it.severity == Severity.WARN } || warnCells > 0 -> Severity.WARN
            else -> Severity.OK
        }
        return list to overall
    }

    fun toHex(f: ByteArray): String = f.joinToString(" ") { "%02x".format(it) }
}
