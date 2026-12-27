package com.jkbms.monitor.bms

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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

    fun verifyFrameChecksum(frame: ByteArray): Boolean {
        if (frame.size < 300) return false
        if ((frame[0].toInt() and 0xFF) != 0x55 ||
            (frame[1].toInt() and 0xFF) != 0xAA ||
            (frame[2].toInt() and 0xFF) != 0xEB ||
            (frame[3].toInt() and 0xFF) != 0x90
        ) return false
        var sum = 0
        for (i in 0 until 299) {
            sum += frame[i].toInt() and 0xFF
        }
        return (sum and 0xFF) == (frame[299].toInt() and 0xFF)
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

    fun parseLiveSettings(f: ByteArray, layoutHint: String = "auto"): BmsLiveSettings {
        val is32 = layoutHint != "24"
        fun optV(o: Int): Double? {
            if (o + 4 > f.size) return null
            val v = u32(f, o) / 1000.0
            return if (v in 1.5..4.8) v else null
        }
        fun optA(o: Int): Double? {
            if (o + 4 > f.size) return null
            val v = u32(f, o) / 1000.0
            return if (v in 0.5..600.0) v else null
        }
        fun optT(o: Int): Double? {
            if (o + 4 > f.size) return null
            val v = s32(f, o) / 10.0
            return if (v in -40.0..150.0) v else null
        }
        fun optSec(o: Int): Int? {
            if (o + 4 > f.size) return null
            val v = u32(f, o)
            return if (v in 0L..86_400L) v.toInt() else null
        }
        fun optBool(o: Int): Boolean? {
            if (o >= f.size) return null
            val v = u8(f, o)
            return when (v) {
                0 -> false
                1 -> true
                else -> null
            }
        }
        val smartSleepV = optV(6)
        val uvpV = optV(10)
        val uvprV = optV(14)
        val ovpV = optV(18)
        val ovprV = optV(22)
        val balTrigV = if (30 <= f.size - 4) (u32(f, 26) / 1000.0).takeIf { it in 0.001..0.5 } else null
        val soc100V = optV(30)
        val soc0V = optV(34)
        val rcvV = if (is32) optV(38) else null
        val rfvV = if (is32) optV(42) else null
        val powerOffV = optV(if (is32) 46 else 38)
        val maxChgA = optA(if (is32) 50 else 42)
        val chgOcpDelayS = optSec(if (is32) 54 else 46)
        val chgOcprS = optSec(if (is32) 58 else 50)
        val maxDsgA = optA(if (is32) 62 else 54)
        val dsgOcpDelayS = optSec(if (is32) 66 else 58)
        val dsgOcprS = optSec(if (is32) 70 else 62)
        val scpRecS = optSec(if (is32) 74 else 66)
        val maxBalA = if (is32) (u32(f, 78) / 1000.0).takeIf { it in 0.1..10.0 } else (u32(f, 70) / 1000.0).takeIf { it in 0.1..10.0 }
        val chgOtpC = optT(if (is32) 82 else 74)
        val chgOtprC = optT(if (is32) 86 else 78)
        val dsgOtpC = optT(if (is32) 90 else 82)
        val dsgOtprC = optT(if (is32) 94 else 86)
        val chgUtpC = optT(if (is32) 98 else 90)
        val chgUtprC = optT(if (is32) 102 else 94)
        val mosOtpC = optT(if (is32) 106 else 98)
        val mosOtprC = optT(if (is32) 110 else 102)
        val cellCnt = if (is32) u32(f, 114).takeIf { it in 3L..32L }?.toInt() else u32(f, 106).takeIf { it in 3L..24L }?.toInt()
        val chgSw = optBool(if (is32) 118 else 110)
        val dsgSw = optBool(if (is32) 122 else 114)
        val balSw = optBool(if (is32) 126 else 118)
        val capAh = (u32(f, if (is32) 130 else 122) / 1000.0).takeIf { it in 1.0..5_000.0 }
        val scpUs = u32(f, if (is32) 134 else 126).takeIf { it in 10L..5_000L }?.toInt()
        val startBalV = optV(if (is32) 138 else 130)

        val pairs = buildList {
            cellCnt?.let { add("Cell Count" to "${it}S") }
            capAh?.let { add("Nominal Capacity" to "${fmt(it, 1)} Ah") }
            ovpV?.let { add("Cell OVP" to "${fmt(it, 3)} V") }
            ovprV?.let { add("Cell OVPR" to "${fmt(it, 3)} V") }
            rcvV?.let { add("RCV (Req Chg V)" to "${fmt(it, 3)} V") }
            rfvV?.let { add("RFV (Float V)" to "${fmt(it, 3)} V") }
            soc100V?.let { add("SOC 100% V" to "${fmt(it, 3)} V") }
            soc0V?.let { add("SOC 0% V" to "${fmt(it, 3)} V") }
            uvprV?.let { add("Cell UVPR" to "${fmt(it, 3)} V") }
            uvpV?.let { add("Cell UVP" to "${fmt(it, 3)} V") }
            powerOffV?.let { add("Power-Off V" to "${fmt(it, 3)} V") }
            smartSleepV?.let { add("Smart Sleep V" to "${fmt(it, 3)} V") }
            balTrigV?.let { add("Balance Trigger Δ" to "${fmt(it * 1000.0, 0)} mV") }
            startBalV?.let { add("Start Balance V" to "${fmt(it, 3)} V") }
            maxBalA?.let { add("Max Balance A" to "${fmt(it, 2)} A") }
            maxChgA?.let { add("Max Charge A" to "${fmt(it, 1)} A") }
            maxDsgA?.let { add("Max Discharge A" to "${fmt(it, 1)} A") }
            chgOcpDelayS?.let { add("CHG OCP Delay" to "${it} s") }
            chgOcprS?.let { add("CHG OCP Recov" to "${it} s") }
            dsgOcpDelayS?.let { add("DSG OCP Delay" to "${it} s") }
            dsgOcprS?.let { add("DSG OCP Recov" to "${it} s") }
            scpUs?.let { add("SCP Delay" to "${it} µs") }
            scpRecS?.let { add("SCP Recovery" to "${it} s") }
            chgOtpC?.let { add("CHG OTP / R" to "${fmt(it, 0)} / ${chgOtprC?.let { r -> fmt(r, 0) } ?: "–"} °C") }
            chgUtpC?.let { add("CHG UTP / R" to "${fmt(it, 0)} / ${chgUtprC?.let { r -> fmt(r, 0) } ?: "–"} °C") }
            dsgOtpC?.let { add("DSG OTP / R" to "${fmt(it, 0)} / ${dsgOtprC?.let { r -> fmt(r, 0) } ?: "–"} °C") }
            mosOtpC?.let { add("MOS OTP / R" to "${fmt(it, 0)} / ${mosOtprC?.let { r -> fmt(r, 0) } ?: "–"} °C") }
            chgSw?.let { add("BMS Charge Switch" to if (it) "ON" else "OFF") }
            dsgSw?.let { add("BMS Discharge Switch" to if (it) "ON" else "OFF") }
            balSw?.let { add("BMS Balancer Switch" to if (it) "ON" else "OFF") }
        }
        return BmsLiveSettings(
            receivedAtMs = System.currentTimeMillis(),
            layoutUsed = if (is32) "32" else "24",
            cellCount = cellCnt,
            capacityAh = capAh,
            smartSleepV = smartSleepV,
            uvpV = uvpV,
            uvprV = uvprV,
            ovpV = ovpV,
            ovprV = ovprV,
            balTriggerV = balTrigV,
            soc100V = soc100V,
            soc0V = soc0V,
            rcvV = rcvV,
            rfvV = rfvV,
            powerOffV = powerOffV,
            maxChargeA = maxChgA,
            chgOcpDelayS = chgOcpDelayS,
            chgOcprS = chgOcprS,
            maxDischargeA = maxDsgA,
            dsgOcpDelayS = dsgOcpDelayS,
            dsgOcprS = dsgOcprS,
            scpRecoverS = scpRecS,
            maxBalanceA = maxBalA,
            chgOtpC = chgOtpC,
            chgOtprC = chgOtprC,
            dsgOtpC = dsgOtpC,
            dsgOtprC = dsgOtprC,
            chgUtpC = chgUtpC,
            chgUtprC = chgUtprC,
            mosOtpC = mosOtpC,
            mosOtprC = mosOtprC,
            startBalV = startBalV,
            chargeSwitch = chgSw,
            dischargeSwitch = dsgSw,
            balanceSwitch = balSw,
            scpDelayUs = scpUs,
            rawPairs = pairs,
        )
    }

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
        val is32 = best.first == "32"
        val sign = if (s.flipCurrent) -1.0 else 1.0
        val current = (s32(f, o.cur) / 1000.0) * sign
        val bal = s16(f, o.bal) / 1000.0
        val hi = cells.maxOrNull() ?: 0.0
        val lo = cells.minOrNull() ?: 0.0
        val hiI = cells.indexOf(hi).coerceAtLeast(0)
        val loI = cells.indexOf(lo).coerceAtLeast(0)
        val err32 = if (is32 && o.err + 4 <= f.size) u32(f, o.err) else u16(f, o.err).toLong()
        val balActRaw = if (o.bal + 2 < f.size) u8(f, o.bal + 2).takeIf { it in 0..2 } ?: 0 else 0
        val prechargeOn = is32 && f.size > 200 && u8(f, 200) == 1
        val userAlarm = if (is32 && f.size > 201) u8(f, 201) else 0
        val docpRel = if (is32 && f.size > 203) u16(f, 202) else 0
        val dscpRel = if (is32 && f.size > 205) u16(f, 204) else 0
        val cocpRel = if (is32 && f.size > 207) u16(f, 206) else 0
        val cscpRel = if (is32 && f.size > 209) u16(f, 208) else 0
        val wireWarn = if (is32 && f.size > 213) u32(f, 210) else 0L
        val enabledMask = if (is32 && f.size > 217) u32(f, 214) else 0L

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
            balanceActive = abs(bal) >= 0.05 || balActRaw != 0,
            totalCapAh = u32(f, o.tcap) / 1000.0,
            sohPct = if (is32) u8(f, o.soh).takeIf { it in 1..100 } ?: 0 else 0,
            errorMask = u16(f, o.err),
            wireResMohm = List(n) { i -> u16(f, o.wire + 2 * i) },
            highV = hi,
            lowV = lo,
            highIndex = hiI,
            lowIndex = loI,
            spreadMv = (hi - lo) * 1000.0,
            layoutMismatch = bestErr > 0.5,
            layoutUsed = best.first,
            errorMask32 = err32,
            balAction = balActRaw,
            prechargeOn = prechargeOn,
            userAlarmMask = userAlarm,
            docpReleaseSec = docpRel,
            dscpReleaseSec = dscpRel,
            cocpReleaseSec = cocpRel,
            cscpReleaseSec = cscpRel,
            wireResWarnMask = wireWarn,
            enabledCellsMask = enabledMask,
            rawFrameSize = f.size,
        )
    }

    fun lfpCellOcvToSoc(vCell: Double): Double {
        // EVE LF280K / LF304 300Ah prismatic LiFePO4 rested 25°C OCV-to-SOC table
        val pts = listOf(
            2.50 to 0.0,
            2.80 to 2.0,
            3.00 to 10.0,
            3.15 to 14.0,
            3.20 to 20.0,
            3.22 to 30.0,
            3.25 to 40.0,
            3.26 to 50.0,
            3.27 to 60.0,
            3.30 to 70.0,
            3.32 to 80.0,
            3.35 to 90.0,
            3.40 to 99.0,
            3.45 to 100.0,
        )
        if (vCell <= pts.first().first) return 0.0
        if (vCell >= pts.last().first) return 100.0
        for (i in 1 until pts.size) {
            val (v0, s0) = pts[i - 1]
            val (v1, s1) = pts[i]
            if (vCell <= v1) return s0 + ((vCell - v0) / (v1 - v0)) * (s1 - s0)
        }
        return 50.0
    }

    /**
     * Linear battery capacity percentage between configured low (0%) and high (100%) voltages.
     */
    fun voltageSocPct(voltage: Double, lowV: Double, highV: Double): Double {
        val span = max(0.001, highV - lowV)
        return (((voltage - lowV) / span) * 100.0).coerceIn(0.0, 100.0)
    }

    /**
     * Chemistry-aware cell voltage -> SOC% estimate.
     * Uses the realistic LiFePO4 OCV curve when ovp < 3.8V (avoiding flat-plateau linear distortion),
     * and linear interpolation between uvp/ovp for NMC packs (ovp >= 3.8V).
     */
    fun estimateSocPctFromCellV(vCell: Double, uvp: Double, ovp: Double): Double =
        if (ovp < 3.8) lfpCellOcvToSoc(vCell) else voltageSocPct(vCell, uvp, ovp)

    private fun median(sorted: List<Double>): Double {
        if (sorted.isEmpty()) return 0.0
        val m = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[m] else (sorted[m - 1] + sorted[m]) / 2.0
    }

    fun computeIrDayMedian(ir: Map<String, IrDayRecord>, key: String): List<Double>? {
        val samples = ir[key]?.samples ?: return null
        if (samples.size < 3) return null
        val cols = samples.maxOfOrNull { it.size } ?: return null
        val out = List(cols) { j ->
            val sorted = samples.mapNotNull { row ->
                row.getOrNull(j)?.takeIf { it.isFinite() && it in 0.02..8.0 }
            }.sorted()
            median(sorted)
        }
        return if (out.count { it > 0.02 } >= max(1, (cols + 1) / 2)) out else null
    }

    fun getLatestCellIr(ir: Map<String, IrDayRecord>): List<Double>? {
        val stacked = ir.keys.sorted().takeLast(3).flatMap { ir[it]?.samples.orEmpty() }
        if (stacked.size < 3) return null
        val cols = stacked.maxOfOrNull { it.size } ?: return null
        val out = List(cols) { j ->
            val sorted = stacked.mapNotNull { row ->
                row.getOrNull(j)?.takeIf { it.isFinite() && it in 0.02..8.0 }
            }.sorted()
            median(sorted)
        }
        return if (out.count { it > 0.02 } >= max(1, (cols + 1) / 2)) out else null
    }

    fun evaluateCells(
        r: BmsReading,
        s: BmsSettings,
        ir: Map<String, IrDayRecord>,
        hiCounts: Map<Int, Int>,
        loCounts: Map<Int, Int>,
        remoteCellIr: List<Double>? = null,
    ): List<CellStatus> {
        val avg = r.avgCellV
        val irArr = remoteCellIr?.takeIf { it.any { v -> v > 0.02 } } ?: getLatestCellIr(ir)
        val medIr = irArr?.filter { it > 0.02 }?.sorted()?.let { median(it) } ?: 0.0

        val ranks = IntArray(r.cells.size)
        r.cells.indices.sortedByDescending { r.cells[it] }.forEachIndexed { pos, cellIdx ->
            ranks[cellIdx] = pos + 1
        }
        val totH = max(1, hiCounts.values.sum())
        val totL = max(1, loCounts.values.sum())

        return r.cells.mapIndexed { idx, v ->
            val devMv = (v - avg) * 1000.0
            val neighborMv = if (idx > 0) (v - r.cells[idx - 1]) * 1000.0 else null
            val cellIr = irArr?.getOrNull(idx)?.takeIf { it > 0.02 }
            val irRatio = if (cellIr != null && medIr > 0.0) cellIr / medIr else 1.0
            val reasons = mutableListOf<String>()
            var sev = Severity.OK
            var label = "Healthy"

            when {
                v >= s.ovp -> {
                    sev = Severity.CRITICAL; label = "Over V"; reasons += "At OVP"
                }
                v >= s.ovp - 0.003 -> {
                    sev = Severity.WARN; label = "Near limit"; reasons += "Near OVP"
                }
                v <= s.uvp + 0.015 -> {
                    sev = Severity.CRITICAL; label = "Low V"; reasons += "Near UVP"
                }
                abs(devMv) >= s.driftCritMv -> {
                    sev = Severity.CRITICAL; label = "Imbalance"
                    reasons += "${if (devMv >= 0) "+" else ""}${fmt(devMv / 1000.0, 3)} V"
                }
                irRatio >= 1.5 -> {
                    sev = Severity.CRITICAL; label = "High IR"
                    reasons += "${"%.1f".format(Locale.US, irRatio)}x IR"
                }
                abs(devMv) >= s.driftWarnMv -> {
                    sev = Severity.WARN; label = "Drift"
                    reasons += "${if (devMv >= 0) "+" else ""}${fmt(devMv / 1000.0, 3)} V"
                }
                irRatio >= 1.25 -> {
                    sev = Severity.WARN; label = "Weak IR"
                    reasons += "${"%.1f".format(Locale.US, irRatio)}x IR"
                }
                v <= s.uvp + 0.04 -> {
                    sev = Severity.WARN; label = "Low"; reasons += "Low V"
                }
            }
            if (sev == Severity.OK && avg >= s.ovp - 0.03) {
                label = when {
                    r.currentA >= 3.0 -> "Charging"
                    r.socPct >= 90 -> "Full"
                    else -> "Healthy"
                }
            }
            val role = if (r.balanceActive) {
                when (idx) {
                    r.highIndex -> "BAL -"
                    r.lowIndex -> "BAL +"
                    else -> ""
                }
            } else ""

            CellStatus(
                index = idx,
                voltage = v,
                devMv = devMv,
                neighborMv = neighborMv,
                cellIrMohm = cellIr,
                irRatio = irRatio,
                severity = sev,
                label = label,
                reasons = reasons,
                balRole = role,
                rank = ranks[idx],
                hiPct = (((hiCounts[idx] ?: 0).toDouble() / totH) * 100.0).roundToInt(),
                loPct = (((loCounts[idx] ?: 0).toDouble() / totL) * 100.0).roundToInt(),
            )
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
        val avg = r.avgCellV
        val ovM = (s.ovp - r.highV) * 1000.0
        val uvM = (r.lowV - s.uvp) * 1000.0
        val tMax = r.maxTempC

        activeAlarms(r.errorMask).forEachIndexed { idx, name ->
            list += ProtectionWarning(
                "hw_$idx", "BMS_ALARM", Severity.CRITICAL,
                "BMS alarm: $name",
                "Reported directly by the JK BMS protection register.",
            )
        }
        if (r.layoutMismatch) {
            list += ProtectionWarning(
                "layout", "LAYOUT", Severity.CRITICAL,
                "Cell sum mismatch",
                "Sum ${fmt(r.cellSumV, 2)} V differs from pack ${fmt(r.packV, 2)} V. Check layout in Settings.",
            )
        }
        if (ovM <= 0) {
            list += ProtectionWarning("ovp", "OVP", Severity.CRITICAL, "Cell overvoltage limit reached", "C${r.highIndex + 1} at ${fmt(r.highV, 3)} V (limit ${fmt(s.ovp, 3)} V)")
        } else if (ovM < 3) {
            list += ProtectionWarning("ovp_w", "OVP", Severity.WARN, "Overvoltage ${fmt(ovM, 0)} mV away", "Highest cell C${r.highIndex + 1} at ${fmt(r.highV, 3)} V")
        }
        if (uvM <= 0) {
            list += ProtectionWarning("uvp", "UVP", Severity.CRITICAL, "Cell undervoltage limit reached", "C${r.lowIndex + 1} at ${fmt(r.lowV, 3)} V (limit ${fmt(s.uvp, 3)} V)")
        } else if (uvM < 40) {
            list += ProtectionWarning("uvp_w", "UVP", Severity.WARN, "Undervoltage ${fmt(uvM, 0)} mV away", "Lowest cell C${r.lowIndex + 1} at ${fmt(r.lowV, 3)} V")
        }
        if (tMax >= s.highTempC) {
            list += ProtectionWarning("temp", "TEMP", Severity.CRITICAL, "High temperature ${fmt(tMax, 1)} °C", "T1 ${fmt(r.temp1C, 1)} · T2 ${fmt(r.temp2C, 1)} · MOS ${fmt(r.tempMosC, 1)} °C")
        } else if (tMax >= s.highTempC - 8) {
            list += ProtectionWarning("temp_w", "TEMP", Severity.WARN, "Elevated temperature ${fmt(tMax, 1)} °C", "Approaching ${fmt(s.highTempC, 0)} °C alert limit.")
        }
        if (r.currentA > s.maxChargeA) {
            list += ProtectionWarning("chg_oc", "CHG_I", Severity.CRITICAL, "Charge overcurrent", "${fmt(r.currentA, 1)} A exceeds ${fmt(s.maxChargeA, 0)} A")
        }
        if (r.currentA < -s.maxDischargeA) {
            list += ProtectionWarning("dsg_oc", "DSG_I", Severity.CRITICAL, "Discharge overcurrent", "${fmt(-r.currentA, 1)} A exceeds ${fmt(s.maxDischargeA, 0)} A")
        }
        if (r.spreadMv >= s.driftCritMv) {
            list += ProtectionWarning("drift", "DRIFT", Severity.CRITICAL, "High cell imbalance (${fmt(r.spreadMv / 1000.0, 3)} V)", "C${r.highIndex + 1} (${fmt(r.highV, 3)} V) vs C${r.lowIndex + 1} (${fmt(r.lowV, 3)} V)")
        } else if (r.spreadMv >= s.driftWarnMv) {
            list += ProtectionWarning("drift_w", "DRIFT", Severity.WARN, "Cell drift detected (${fmt(r.spreadMv / 1000.0, 3)} V)", "Above ${fmt(s.driftWarnMv / 1000.0, 3)} V watch threshold.")
        }
        if (r.socPct <= s.lowSocPct) {
            list += ProtectionWarning("soc", "SOC", Severity.CRITICAL, "Low battery charge (${r.socPct}%)", "${fmt(r.remAh, 1)} Ah remaining (limit ${s.lowSocPct}%).")
        }
        if (avg >= s.ovp - 0.03 && abs(r.currentA) < 3.0 && r.socPct < 90) {
            list += ProtectionWarning("cal_top", "CAL", Severity.WARN, "Possible SOC calibration drift", "Cells sit near ${fmt(avg, 3)} V at low current while BMS reads ${r.socPct}%.")
        }
        val badCells = cells.filter { it.severity == Severity.CRITICAL }
        if (badCells.isNotEmpty()) {
            list += ProtectionWarning(
                "cells_bad", "CELL", Severity.CRITICAL,
                "${badCells.size} cell(s) need attention",
                badCells.joinToString(", ") { "C${it.index + 1} (${it.label})" },
            )
        }
        val hasCrit = list.any { it.severity == Severity.CRITICAL }
        val hasWarn = list.any { it.severity == Severity.WARN } || cells.any { it.severity == Severity.WARN }
        val overall = when {
            hasCrit -> Severity.CRITICAL
            hasWarn -> Severity.WARN
            else -> Severity.OK
        }
        return list to overall
    }

    /**
     * Nominal pack voltage for accurate stored kWh calculation (independent of load/charge terminal sag/surge).
     */
    fun nominalPackVoltage(cellCount: Int, ovp: Double): Double {
        val n = max(1, cellCount)
        return n * if (ovp >= 3.8) 3.7 else 3.2
    }

    /**
     * Format duration in hours into compact readable string without ever producing "60m".
     */
    private fun formatEtaDuration(hours: Double): String {
        val totalMin = (max(0.0, hours) * 60.0).roundToInt()
        return when {
            totalMin < 1 -> "<1m"
            totalMin < 60 -> "${totalMin}m"
            totalMin < 1440 -> "${totalMin / 60}h ${totalMin % 60}m"
            else -> "${totalMin / 1440}d ${(totalMin % 1440) / 60}h"
        }
    }

    /**
     * Piecewise EVE LF280K / LF304 LiFePO4 discharge capacity derating factor vs coldest cell temp (°C).
     * Reference 25°C = 1.00, 0°C ≈ 0.87, -10°C ≈ 0.72, 45°C ≈ 1.02.
     */
    fun lfpTempCapacityFactor(tempC: Double?): Double {
        if (tempC == null || !tempC.isFinite()) return 1.0
        val pts = listOf(
            -20.0 to 0.60,
            -10.0 to 0.72,
            0.0 to 0.87,
            10.0 to 0.94,
            20.0 to 0.985,
            25.0 to 1.00,
            35.0 to 1.015,
            45.0 to 1.02,
        )
        if (tempC <= pts.first().first) return pts.first().second
        if (tempC >= pts.last().first) return pts.last().second
        for (i in 1 until pts.size) {
            val (t0, f0) = pts[i - 1]
            val (t1, f1) = pts[i]
            if (tempC <= t1) return f0 + ((tempC - t0) / (t1 - t0)) * (f1 - f0)
        }
        return 1.0
    }

    /**
     * Dynamic Arrhenius-inspired DCIR multiplier vs temperature and SOC%.
     * Cold packs and <20% SOC experience sharp resistance rise increasing I*R voltage sag.
     */
    fun lfpDynamicDcirFactor(tempC: Double?, socPct: Double): Double {
        val tempMult = if (tempC == null || !tempC.isFinite()) {
            1.0
        } else {
            when {
                tempC <= -10.0 -> 2.80
                tempC <= 0.0 -> 2.80 - ((tempC + 10.0) / 10.0) * 0.70 // 2.80 -> 2.10
                tempC <= 10.0 -> 2.10 - (tempC / 10.0) * 0.65         // 2.10 -> 1.45
                tempC <= 25.0 -> 1.45 - ((tempC - 10.0) / 15.0) * 0.45 // 1.45 -> 1.00
                tempC <= 45.0 -> 1.00 - ((tempC - 25.0) / 20.0) * 0.18 // 1.00 -> 0.82
                else -> 0.80
            }
        }
        val socMult = when {
            socPct >= 25.0 -> 1.00
            socPct >= 10.0 -> 1.00 + ((25.0 - socPct) / 15.0) * 0.45 // up to +45%
            else -> 1.45 + ((10.0 - max(0.0, socPct)) / 10.0) * 0.35 // up to +80%
        }
        return (tempMult * socMult).coerceIn(0.75, 4.0)
    }

    /**
     * Typical pure-sine 48V inverter efficiency curve vs AC/DC load ratio.
     * Drops at light loads (idle tare overhead), peaks ~94% at 25–60% load, dips slightly above 80%.
     */
    fun inverterEfficiencyForLoad(loadW: Double, ratedW: Double = 5000.0): Double {
        val ratio = (max(0.0, loadW) / max(500.0, ratedW)).coerceIn(0.0, 1.2)
        return when {
            ratio <= 0.01 -> 0.76
            ratio <= 0.05 -> 0.76 + ((ratio - 0.01) / 0.04) * 0.09 // 0.76 -> 0.85
            ratio <= 0.15 -> 0.85 + ((ratio - 0.05) / 0.10) * 0.06 // 0.85 -> 0.91
            ratio <= 0.35 -> 0.91 + ((ratio - 0.15) / 0.20) * 0.032 // 0.91 -> 0.942
            ratio <= 0.65 -> 0.942 - ((ratio - 0.35) / 0.30) * 0.012 // 0.942 -> 0.930
            ratio <= 1.0 -> 0.930 - ((ratio - 0.65) / 0.35) * 0.042 // 0.930 -> 0.888
            else -> 0.875
        }
    }

    fun computeEtaText(
        r: BmsReading,
        capAh: Double,
        reservePct: Int = 5,
        currentOverrideA: Double? = null,
        sohPct: Int? = null,
        cellIrMohm: Double? = null,
    ): String {
        val (remAhRaw, capRaw) = resolveRingAh(r, capAh)
        val effI = currentOverrideA?.takeIf { it.isFinite() } ?: r.currentA
        val safeReservePct = reservePct.coerceIn(0, 20).toDouble()
        val coldTempC = min(r.temp1C, r.temp2C)
        val tempFactor = lfpTempCapacityFactor(coldTempC)
        val sohFactor = if (sohPct != null && sohPct in 50..100) sohPct / 100.0 else 1.0
        val effCap = capRaw * sohFactor
        val effRem = remAhRaw * sohFactor
        return when {
            effI < -0.5 -> {
                val baseCellR = if (cellIrMohm != null && cellIrMohm.isFinite() && cellIrMohm >= 0.15) min(4.0, cellIrMohm) else 0.55
                val dcirFactor = lfpDynamicDcirFactor(coldTempC, r.socPct.toDouble())
                val sagOhm = (baseCellR * dcirFactor) / 1000.0
                val floorPct = if (r.highV < 3.8) {
                    lfpCellOcvToSoc(3.15 + min(0.08, (-effI) * sagOhm)).coerceIn(0.0, 22.0)
                } else 0.0
                val usedReserve = max(safeReservePct, floorPct)
                val usableAh = max(0.0, (effRem - effCap * (usedReserve / 100.0)) * tempFactor)
                val peukertK = if (coldTempC < 10.0) 1.03 else 1.02
                val refA = max(1.0, effCap / 20.0)
                val pFactor = Math.pow(max(0.5, -effI / refA), peukertK - 1.0)
                if (usableAh <= 0.1) "Low (≤${usedReserve.toInt()}%)"
                else "${formatEtaDuration(usableAh / (-effI * pFactor))} to ${usedReserve.toInt()}%"
            }
            effI > 0.5 -> {
                val needAh = max(0.0, effCap - effRem)
                // Taper slightly above 92% SOC to reflect constant-voltage absorption tail
                val cvTailFactor = if (r.socPct >= 92) 1.15 else 1.0
                if (needAh <= 0.1 || r.socPct >= 100) "Full"
                else "${formatEtaDuration((needAh / (effI * 0.99)) * cvTailFactor)} to 100%"
            }
            else -> "Standby"
        }
    }

    data class IndependentBackup(
        val socPct: Double,
        val usableAh: Double,
        val usableKwh: Double,
        val usableDcKwh: Double,
        val usableAcKwh: Double,
        val reservePctUsed: Double,
        val sagCompV: Double,
        val dcirEffMohm: Double,
        val tempFactor: Double,
        val sohPctUsed: Int,
        val invEffUsed: Double,
        val busLossW: Double,
        val spreadLossPct: Double,
        val limiter: String,      // Weak C# | Pack V | Reserve
        val peukertFactor: Double,
        val capAh: Double,
        val loadA: Double,
        val loadW: Double,
        val loadSource: String,   // Live | Recent | Avg | Idle
        val energySource: String, // ∫I·dt | Cell V
        val backupHours: Double?,
        val backupLabel: String,
    )

    /**
     * Advanced independent backup meter calculated purely from measured cell voltages
     * (with temperature/SOC-scaled DCIR + sense wire sag compensation) or an anchored ∫I·dt engine,
     * applying EVE LiFePO4 temp capacity curve, SoH derating, Peukert rate exponent,
     * weakest-cell cutoff floor, pack I²R resistive loss, and dynamic inverter efficiency curve.
     * Never reads BMS SOC% or BMS remaining Ah.
     */
    fun computeIndependentBackup(
        lowCellV: Double,
        packV: Double,
        currentA: Double,
        cellCount: Int,
        capacityAh: Double,
        uvp: Double,
        ovp: Double,
        actual: ActualEngineState?,
        lifetime: LifetimeStats?,
        reservePct: Int = 5,
        avgCellV: Double? = null,
        tempC: Double? = null,
        invEff: Double? = null,
        cellIrMohm: Double? = null,
        sohPct: Int? = null,
        lowCellIndex: Int = 0,
        wireResMohm: List<Int> = emptyList(),
        spreadMv: Double = 0.0,
        recentLoadW: Double? = null,
        ratedInvW: Double = 5000.0,
    ): IndependentBackup {
        val ratedCap = max(1.0, actual?.capEstAh?.takeIf { it > 1.0 } ?: capacityAh)
        val safeSohPct = if (sohPct != null && sohPct in 50..100) sohPct else 100
        val cap = max(1.0, ratedCap * (safeSohPct / 100.0))
        val calLbl = actual?.lastCalLabel.orEmpty()
        val isAnchoredInd = actual != null && actual.remAh != null &&
            (calLbl.startsWith("Manual") || calLbl.startsWith("Anchored"))

        // Base measured cell DCIR (clamped 0.15–4.0 mΩ), fallback 0.55 mΩ (300Ah prismatic LFP + busbar)
        val baseCellMohm = if (cellIrMohm != null && cellIrMohm.isFinite() && cellIrMohm >= 0.15) {
            min(4.0, cellIrMohm)
        } else 0.55
        // Add measured BMS sense/busbar wire resistance for the limiting cell when valid (>0)
        val wireMohmRaw = wireResMohm.getOrNull(lowCellIndex)?.takeIf { it in 1..12 }?.toDouble() ?: 0.0
        val baseEffCellV = if (avgCellV != null && avgCellV > 1.0) lowCellV * 0.72 + avgCellV * 0.28 else lowCellV
        val prelimSoc = estimateSocPctFromCellV(baseEffCellV, uvp, ovp).coerceIn(0.0, 100.0)
        val dcirScale = lfpDynamicDcirFactor(tempC, prelimSoc)
        val dcirEffMohm = (baseCellMohm * dcirScale) + (wireMohmRaw * 0.25)
        val rCellOhm = dcirEffMohm / 1000.0
        val sagCompV = if (currentA < -1.0) min(0.09, abs(currentA) * rCellOhm) else 0.0

        val indRemAh: Double
        val indSoc: Double
        val energySource: String
        if (isAnchoredInd && actual?.remAh != null) {
            indRemAh = actual.remAh.coerceIn(0.0, cap)
            indSoc = ((indRemAh / cap) * 100.0).coerceIn(0.0, 100.0)
            energySource = "∫I·dt"
        } else {
            val effCellV = baseEffCellV + sagCompV
            indSoc = estimateSocPctFromCellV(effCellV, uvp, ovp).coerceIn(0.0, 100.0)
            indRemAh = (indSoc / 100.0) * cap
            energySource = "Cell V"
        }

        // EVE LF280K/LF304 temperature capacity derating curve
        val tempFactor = lfpTempCapacityFactor(tempC)

        // Imbalance spread penalty (large spread means high cell stops charge & low cell stops discharge earlier)
        val spreadLossPct = if (spreadMv > 15.0) {
            ((spreadMv - 15.0) / 10.0 * 0.6).coerceIn(0.0, 8.0)
        } else 0.0

        val baseReserve = reservePct.coerceIn(0, 20).toDouble()
        val disLoadForFloor = if (currentA < -0.5) -currentA else 0.0
        val weakSagV = min(0.09, disLoadForFloor * rCellOhm)
        val uvpFloorPct = if (ovp < 3.8) {
            lfpCellOcvToSoc(uvp + weakSagV).coerceIn(0.0, 28.0)
        } else 0.0
        val weakCellMarginPct = if (avgCellV != null && avgCellV > lowCellV + 0.008 && ovp < 3.8) {
            val lowSoc = lfpCellOcvToSoc(lowCellV + weakSagV)
            val avgSoc = lfpCellOcvToSoc(avgCellV + sagCompV * 0.85)
            max(0.0, avgSoc - lowSoc).coerceAtMost(12.0)
        } else 0.0
        val reservePctUsed = max(baseReserve, uvpFloorPct + spreadLossPct * 0.5 + weakCellMarginPct * 0.35).coerceIn(0.0, 35.0)
        val limiter = when {
            uvpFloorPct >= baseReserve && weakCellMarginPct >= 2.0 -> "Weak C${lowCellIndex + 1}"
            uvpFloorPct >= baseReserve -> "UVP ${fmt(uvp, 2)}V"
            else -> "Res ${baseReserve.toInt()}%"
        }

        val usableAh = max(0.0, (indRemAh - cap * (reservePctUsed / 100.0)) * tempFactor * (1.0 - spreadLossPct / 100.0))
        val nomV = nominalPackVoltage(cellCount, ovp)

        val loadA: Double
        val loadW: Double
        val loadSource: String
        val disHrs = (lifetime?.disSec ?: 0.0) / 3600.0
        if (currentA < -0.5) {
            loadA = -currentA
            loadW = abs(packV * currentA)
            loadSource = "Live"
        } else if (recentLoadW != null && recentLoadW > 20.0) {
            loadW = recentLoadW
            loadA = recentLoadW / max(1.0, if (packV > 1.0) packV else nomV)
            loadSource = "Recent"
        } else if (lifetime != null && lifetime.disSec > 60.0 && lifetime.ahOut > 0.01 && disHrs > 0.0) {
            loadA = lifetime.ahOut / disHrs
            loadW = lifetime.whOut / disHrs
            loadSource = "Avg"
        } else {
            loadA = 0.0
            loadW = 0.0
            loadSource = "Idle"
        }

        val invEffUsed = invEff?.coerceIn(0.72, 1.0) ?: inverterEfficiencyForLoad(loadW, ratedInvW)
        val packResOhm = ((baseCellMohm * dcirScale * cellCount) + wireMohmRaw * cellCount * 0.15) / 1000.0
        val busLossW = if (loadA > 0.2) (loadA * loadA * packResOhm) else 0.0
        val usableDcKwh = (usableAh * nomV) / 1000.0
        val usableAcKwh = usableDcKwh * invEffUsed

        val backupHours: Double?
        val backupLabel: String
        var peukertFactor = 1.0
        if (loadA > 0.1) {
            if (usableAh <= 0.1) {
                backupHours = 0.0
                backupLabel = "Low"
            } else {
                // Peukert rate correction relative to C/20 reference rate (k = 1.02 LFP, 1.03 when cold)
                val baseK = actual?.peukert?.takeIf { it in 1.0..1.25 } ?: 1.02
                val k = if (tempC != null && tempC < 10.0) max(baseK, 1.03) else baseK
                val refA = max(1.0, cap / 20.0)
                peukertFactor = Math.pow(max(0.5, loadA / refA), k - 1.0)
                // Add small self-heating I²R equivalent current on heavy discharge loads
                val i2rExtraA = if (packV > 1.0) busLossW / packV else 0.0
                val effectiveA = (loadA + i2rExtraA * 0.5) * peukertFactor
                val hrs = usableAh / effectiveA
                backupHours = hrs
                backupLabel = formatEtaDuration(hrs)
            }
        } else {
            backupHours = null
            backupLabel = "–"
        }
        return IndependentBackup(
            socPct = indSoc,
            usableAh = usableAh,
            usableKwh = usableAcKwh,
            usableDcKwh = usableDcKwh,
            usableAcKwh = usableAcKwh,
            reservePctUsed = reservePctUsed,
            sagCompV = sagCompV,
            dcirEffMohm = dcirEffMohm,
            tempFactor = tempFactor,
            sohPctUsed = safeSohPct,
            invEffUsed = invEffUsed,
            busLossW = busLossW,
            spreadLossPct = spreadLossPct,
            limiter = limiter,
            peukertFactor = peukertFactor,
            capAh = cap,
            loadA = loadA,
            loadW = loadW,
            loadSource = loadSource,
            energySource = energySource,
            backupHours = backupHours,
            backupLabel = backupLabel,
        )
    }

    fun computeUsage24h(tcapHist: List<TcapSample>, log: List<LogSample>, last: BmsReading?): Usage24h {
        val cut = System.currentTimeMillis() - 86_400_000L
        if (tcapHist.size >= 2 && last != null && last.totalCapAh > 0 && last.totalCapAh < 1e7) {
            val recent = tcapHist.filter { it.timestampMs >= cut }
            if (recent.size >= 2) {
                val oldest = recent.first()
                val spanHrs = (last.timestampMs - oldest.timestampMs) / 3_600_000.0
                val dAh = last.totalCapAh - oldest.tcapAh
                // Only use BMS cumulative throughput delta when span covers most of a day (>= 18h)
                if (spanHrs >= 18.0 && dAh >= 0.0) {
                    val avgV = (last.packV + oldest.packV) / 2.0
                    return Usage24h(
                        whOut24 = dAh * avgV,
                        ahOut24 = dAh,
                        pts = recent.size,
                        source = "bms_tcap",
                        spanHours = spanHrs,
                    )
                }
            }
        }
        var whOut = 0.0; var whIn = 0.0; var ahOut = 0.0; var ahIn = 0.0; var pts = 0
        for (i in 1 until log.size) {
            val a = log[i - 1]; val b = log[i]
            val t0 = a.epochSec * 1000L; val t1 = b.epochSec * 1000L
            if (t1 < cut) continue
            val s = max(t0, cut)
            if (t1 <= s) continue
            val h = min((t1 - s) / 3_600_000.0, 0.25)
            val avgI = (a.currentA + b.currentA) / 2.0
            val avgV = (a.packV + b.packV) / 2.0
            if (avgI < -0.15) {
                val ah = -avgI * h
                ahOut += ah; whOut += ah * avgV
            } else if (avgI > 0.15) {
                val ah = avgI * h
                ahIn += ah; whIn += ah * avgV
            }
            pts++
        }
        return Usage24h(whOut, whIn, ahOut, ahIn, pts, "log")
    }

    fun formatStatusReport(
        r: BmsReading,
        cells: List<CellStatus>,
        eta: String,
        usage24h: Usage24h,
        dcir: Double?,
        tag: String,
        ovp: Double = 3.45,
    ): String {
        val ts = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(r.timestampMs))
        val weak = cells.filter { it.severity != Severity.OK }.joinToString(",") { "C${it.index + 1}(${it.label})" }
        val used24 = if (usage24h.pts > 0) {
            "\nUsed 24h: ${fmt(usage24h.whOut24, 0)} Wh (${fmt(usage24h.whOut24 / 1000.0, 2)} kWh) | In: ${fmt(usage24h.whIn24 / 1000.0, 2)} kWh"
        } else ""
        val irLine = if (dcir != null) "\nIR: ${fmt(dcir, 2)} mΩ" else ""
        val nomV = nominalPackVoltage(r.cells.size, ovp)
        return "BMS $tag ($ts)\n" +
            "SOC: ${r.socPct}% (${fmt(r.remAh, 1)} Ah / ${fmt((r.remAh * nomV) / 1000.0, 2)} kWh)\n" +
            "Pack: ${fmt(r.packV, 2)}V | ${fmt(r.currentA, 1)}A | ${fmt(r.powerW, 0)}W$used24\n" +
            "Cells: ${fmt(r.lowV, 3)}-${fmt(r.highV, 3)}V (Δ ${fmt(r.spreadMv / 1000.0, 3)}V)\n" +
            "Balancer: ${if (r.balanceActive) "${fmt(abs(r.balanceA), 2)}A C${r.highIndex + 1}->C${r.lowIndex + 1}" else "Idle"}\n" +
            "Temps: T1 ${fmt(r.temp1C, 1)} / T2 ${fmt(r.temp2C, 1)} / MOS ${fmt(r.tempMosC, 1)}°C\n" +
            "Health: ${weak.ifBlank { "All Healthy" }} | $eta$irLine"
    }

    /**
     * Resolve reliable SoH percentage and source tag.
     * Prefers a valid full-cycle capacity test, then BMS-reported SoH (local JK02_32S or synced remote)
     * only when consistent within ±15% of expected cycle-wear SoH, falling back to cycle-wear estimate.
     */
    fun resolveSohPct(
        r: BmsReading,
        capTests: List<CapacityTestRecord>,
        capacityAh: Double,
        cycCount: Int,
        ratedCycles: Int,
    ): Pair<Int, String> {
        val cap = max(1.0, capacityAh)
        val latest = capTests.lastOrNull()
        if (latest != null && latest.ah > 0.0) {
            val rawPct = (latest.ah / cap) * 100.0
            // Ignore premature legacy partial-discharge records (<65%) or spurious >110% spikes
            if (rawPct in 65.0..110.0) {
                return rawPct.roundToInt().coerceIn(1, 100) to "Measured"
            }
        }
        val rated = max(500, ratedCycles).toDouble()
        val est = (100.0 - (cycCount.toDouble() / rated) * 20.0).coerceIn(50.0, 100.0)
        // Trust JK02_32S byte 190 (and synced remote readings) only when in a sane band near cycle wear
        val hasBmsSohSource = r.layoutUsed == "32" || r.layoutUsed == "R"
        if (hasBmsSohSource && r.sohPct in 50..100 && abs(r.sohPct - est) <= 15.0) {
            return r.sohPct to "BMS"
        }
        return est.roundToInt() to "Est"
    }

    /**
     * Resolve accurate remaining & nominal Ah for the main SOC ring.
     * Uses configured capacityAh as the pack denominator when valid and aligns
     * numerator with SOC% if the BMS nominal register is zero or mismatched.
     */
    fun resolveRingAh(r: BmsReading, capacityAh: Double): Pair<Double, Double> {
        val cap = if (capacityAh > 1.0) capacityAh else max(1.0, r.nomAh)
        val nomMatches = r.nomAh > 1.0 && abs(r.nomAh - cap) <= cap * 0.05
        val rem = if (nomMatches) {
            r.remAh.coerceIn(0.0, cap)
        } else {
            (r.socPct.coerceIn(0, 100) / 100.0) * cap
        }
        return rem to cap
    }

    /**
     * Format cumulative cell drift elapsed seconds cleanly (0s, 45s, 3m 12s, 2h 15m, 1d 4h).
     */
    fun formatDriftTime(sec: Double): String {
        val total = max(0L, sec.toLong())
        return when {
            total < 60L -> "${total}s"
            total < 3600L -> "${total / 60L}m ${total % 60L}s"
            total < 86_400L -> "${total / 3600L}h ${(total % 3600L) / 60L}m"
            else -> "${total / 86_400L}d ${(total % 86_400L) / 3600L}h"
        }
    }

    /**
     * Exact start of the local clock hour containing [tsMs] (e.g. 07:53:21 -> 07:00:00.000).
     * Uses Calendar so half-hour/DST timezone offsets always align accurately to :00.
     */
    fun clockHourStartMs(tsMs: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = tsMs
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * Exact end of the local clock hour starting at [hourStartMs] (handles DST cleanly).
     */
    fun clockHourEndMs(hourStartMs: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = hourStartMs
        cal.add(Calendar.HOUR_OF_DAY, 1)
        return cal.timeInMillis
    }

    /**
     * Returns (cellIndex, signedDriftMv) for the cell farthest from the pack average voltage.
     */
    fun peakDriftCell(cells: List<Double>): Pair<Int, Double> {
        val valid = cells.filter { it > 0.0 }
        if (valid.isEmpty()) return -1 to 0.0
        val avg = valid.average()
        var bestIdx = -1
        var bestMv = 0.0
        cells.forEachIndexed { idx, cv ->
            if (cv > 0.0) {
                val dev = (cv - avg) * 1000.0
                if (abs(dev) > abs(bestMv)) {
                    bestMv = dev
                    bestIdx = idx
                }
            }
        }
        return bestIdx to bestMv
    }

    fun recomputeRecordUsedPct(rec: HourlyRecord, capacityAh: Double): HourlyRecord {
        val safeCap = max(1.0, capacityAh)
        return rec.copy(usedPct = (rec.ahUsed / safeCap) * 100.0)
    }

    /**
     * Exact duration of active battery discharge load required to complete 1 hour record (60 minutes).
     */
    const val TARGET_HOUR_LOAD_SEC = 3_600.0

    /**
     * One-time migration helper: packs legacy 1-min [HourlySample] buckets into exact
     * 60-minute on-battery-load [HourlyRecord] items. An hour completes ONLY once
     * 3,600 seconds of load have been drawn from the battery (never on wall-clock :00).
     */
    fun seedHourlyRecordsFromSamples(
        samples: List<HourlySample>,
        nowMs: Long = System.currentTimeMillis(),
        capacityAh: Double = 300.0,
    ): Pair<HourlyRecord?, List<HourlyRecord>> {
        if (samples.isEmpty()) return null to emptyList()
        val safeCap = max(1.0, capacityAh)
        val sorted = samples.sortedBy { it.timestampMs }
        val completed = mutableListOf<HourlyRecord>()
        var active: HourlyRecord? = null
        var prevTs = 0L

        for (s in sorted) {
            val isDis = s.currentA < -0.15
            val isActiveDis = isDis && s.powerW < -1.0
            val drawW = if (isActiveDis) -s.powerW else 0.0
            val drawA = if (isActiveDis) -s.currentA else 0.0
            val gapSec = if (prevTs > 0L && s.timestampMs > prevTs) {
                ((s.timestampMs - prevTs) / 1000.0).coerceIn(0.0, 300.0)
            } else 0.0
            prevTs = s.timestampMs

            if (active == null) {
                if (!isDis && s.onBatterySec <= 0.0) continue
                active = HourlyRecord(
                    hourStartMs = s.timestampMs,
                    hourEndMs = s.timestampMs,
                    completed = false,
                    firstSampleMs = s.timestampMs,
                    lastSampleMs = s.timestampMs,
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
                    startPackV = s.packV,
                    endPackV = s.packV,
                    minPackV = s.packV,
                    startSocPct = s.socPct,
                    endSocPct = s.socPct,
                    maxSpreadMv = s.spreadMv,
                    spreadHighCellIdx = s.highIndex,
                    spreadLowCellIdx = s.lowIndex,
                    mostDriftedCellIdx = s.driftedCellIdx,
                    maxDriftMv = s.driftedMv,
                    endHighCellIdx = s.highIndex,
                    endLowCellIdx = s.lowIndex,
                    endSpreadMv = s.spreadMv,
                    sampleCount = 1,
                )
            }

            val cur = active
            var addBatSec = s.onBatterySec.coerceAtLeast(0.0)
            var addAh = s.ahUsed.coerceAtLeast(0.0)
            var addWh = s.whUsed.coerceAtLeast(0.0)
            if (addBatSec <= 0.0) {
                if (gapSec > 0.0) {
                    active = cur.copy(
                        idleOrOffSec = cur.idleOrOffSec + gapSec,
                        lastSampleMs = s.timestampMs,
                    )
                }
                continue
            }

            while (addBatSec > 0.0) {
                val base = active ?: HourlyRecord(
                    hourStartMs = s.timestampMs,
                    hourEndMs = s.timestampMs,
                    firstSampleMs = s.timestampMs,
                    lastSampleMs = s.timestampMs,
                    startPackV = s.packV,
                    endPackV = s.packV,
                    minPackV = s.packV,
                    startSocPct = s.socPct,
                    endSocPct = s.socPct,
                    maxSpreadMv = s.spreadMv,
                    spreadHighCellIdx = s.highIndex,
                    spreadLowCellIdx = s.lowIndex,
                    mostDriftedCellIdx = s.driftedCellIdx,
                    maxDriftMv = s.driftedMv,
                    endHighCellIdx = s.highIndex,
                    endLowCellIdx = s.lowIndex,
                    endSpreadMv = s.spreadMv,
                    sampleCount = 1,
                )
                val needSec = (TARGET_HOUR_LOAD_SEC - base.onBatterySec).coerceAtLeast(0.0)
                val takeSec = min(addBatSec, needSec)
                val frac = if (addBatSec > 0.0) (takeSec / addBatSec).coerceIn(0.0, 1.0) else 0.0
                val partAh = addAh * frac
                val partWh = addWh * frac
                val totalAh = base.ahUsed + partAh
                val pickSpread = s.spreadMv >= base.maxSpreadMv
                val pickDrift = abs(s.driftedMv) >= abs(base.maxDriftMv)
                val nextMinPackV = when {
                    base.minPackV <= 0.0 -> s.packV
                    s.packV <= 0.0 -> base.minPackV
                    else -> min(base.minPackV, s.packV)
                }
                val nextMinLoadW = when {
                    !isActiveDis -> base.minLoadW
                    base.activeDisSamples == 0 || base.minLoadW <= 0.0 -> drawW
                    else -> min(base.minLoadW, drawW)
                }
                val updated = base.copy(
                    hourEndMs = s.timestampMs,
                    lastSampleMs = s.timestampMs,
                    ahUsed = totalAh,
                    whUsed = base.whUsed + partWh,
                    usedPct = (totalAh / safeCap) * 100.0,
                    onBatterySec = base.onBatterySec + takeSec,
                    peakLoadW = max(base.peakLoadW, drawW),
                    minLoadW = nextMinLoadW,
                    peakLoadA = max(base.peakLoadA, drawA),
                    activeDisSamples = base.activeDisSamples + (if (isActiveDis) 1 else 0),
                    loadWSum = base.loadWSum + drawW,
                    loadASum = base.loadASum + drawA,
                    endPackV = s.packV,
                    minPackV = nextMinPackV,
                    endSocPct = s.socPct,
                    maxSpreadMv = if (pickSpread) s.spreadMv else base.maxSpreadMv,
                    spreadHighCellIdx = if (pickSpread) s.highIndex else base.spreadHighCellIdx,
                    spreadLowCellIdx = if (pickSpread) s.lowIndex else base.spreadLowCellIdx,
                    mostDriftedCellIdx = if (pickDrift) s.driftedCellIdx else base.mostDriftedCellIdx,
                    maxDriftMv = if (pickDrift) s.driftedMv else base.maxDriftMv,
                    endHighCellIdx = s.highIndex,
                    endLowCellIdx = s.lowIndex,
                    endSpreadMv = s.spreadMv,
                    sampleCount = base.sampleCount + 1,
                )
                addBatSec -= takeSec
                addAh -= partAh
                addWh -= partWh
                if (updated.onBatterySec >= TARGET_HOUR_LOAD_SEC - 0.01) {
                    completed += updated.copy(completed = true, onBatterySec = TARGET_HOUR_LOAD_SEC)
                    active = null
                } else {
                    active = updated
                }
            }
        }
        return active to completed.sortedByDescending { it.hourStartMs }.take(168)
    }

    /**
     * Seed rolling 1-24h samples from existing 60s log history so upgraded installs have immediate data.
     */
    fun seedHourlyFromLog(log: List<LogSample>, nowMs: Long = System.currentTimeMillis()): List<HourlySample> {
        val cut = nowMs - 25L * 3_600_000L
        val recent = log.filter { it.epochSec * 1000L >= cut }.sortedBy { it.epochSec }
        if (recent.isEmpty()) return emptyList()
        val out = mutableListOf<HourlySample>()
        for (i in recent.indices) {
            val cur = recent[i]
            val prev = if (i > 0) recent[i - 1] else null
            val tMs = cur.epochSec * 1000L
            val dtSec = if (prev != null) ((cur.epochSec - prev.epochSec).toDouble()).coerceIn(0.0, 300.0) else 0.0
            val dtHr = dtSec / 3600.0
            val avgI = if (prev != null) (prev.currentA + cur.currentA) / 2.0 else cur.currentA
            val avgV = if (prev != null) (prev.packV + cur.packV) / 2.0 else cur.packV
            val isDis = avgI < -0.15
            val isChg = avgI > 0.15
            val cells = cur.cells.filter { it > 0.0 }
            val avgCell = if (cells.isNotEmpty()) cells.average() else 0.0
            var hiIdx = -1; var loIdx = -1; var drIdx = -1; var drMv = 0.0; var spMv = 0.0
            if (cur.cells.isNotEmpty() && cells.isNotEmpty()) {
                val mx = cells.maxOrNull() ?: 0.0
                val mn = cells.minOrNull() ?: 0.0
                hiIdx = cur.cells.indexOf(mx)
                loIdx = cur.cells.indexOf(mn)
                spMv = (mx - mn) * 1000.0
                cur.cells.forEachIndexed { idx, cv ->
                    if (cv > 0.0) {
                        val d = (cv - avgCell) * 1000.0
                        if (abs(d) > abs(drMv)) {
                            drMv = d
                            drIdx = idx
                        }
                    }
                }
            }
            val drawW = if (cur.currentA < -0.15) -cur.packV * cur.currentA else 0.0
            out += HourlySample(
                timestampMs = tMs,
                socPct = cur.socPct,
                packV = cur.packV,
                currentA = cur.currentA,
                powerW = cur.packV * cur.currentA,
                spreadMv = spMv,
                highIndex = hiIdx,
                lowIndex = loIdx,
                driftedCellIdx = drIdx,
                driftedMv = drMv,
                tempMaxC = cur.temp1C,
                onBatterySec = if (isDis && prev != null && prev.currentA < -0.15) dtSec else 0.0,
                ahUsed = if (isDis) -avgI * dtHr else 0.0,
                whUsed = if (isDis) -avgI * avgV * dtHr else 0.0,
                ahCharged = if (isChg) avgI * dtHr else 0.0,
                whCharged = if (isChg) avgI * avgV * dtHr else 0.0,
                peakLoadW = drawW,
            )
        }
        return out.takeLast(1500)
    }

    fun toHex(f: ByteArray): String = f.joinToString(" ") { "%02x".format(it) }

    fun todayKey(ts: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ts))

    fun fmt(v: Double, dec: Int): String = String.format(Locale.US, "%.${dec}f", v)
}
