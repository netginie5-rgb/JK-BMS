package com.jkbms.monitor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.DayRecord
import com.jkbms.monitor.bms.JkProtocol
import com.jkbms.monitor.bms.Severity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

@Composable
fun LiveTab(
    state: BmsUiState,
    keepAwake: Boolean,
    onConnect: (String, String) -> Unit,
    onToggleAwake: () -> Unit,
    onOpenAod: () -> Unit,
    onAnchorActual: (Int) -> Unit,
    onResetActual: () -> Unit,
    onGoAlerts: () -> Unit,
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        if (state.connState != "Connected" && state.scannedDevices.isNotEmpty()) {
            item {
                PanelCard {
                    SectionHeader("Found JK BMS devices", "${state.scannedDevices.size}")
                    state.scannedDevices.forEach { d ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, BorderCol, RoundedCornerShape(8.dp))
                                .clickable { onConnect(d.address, d.name) }
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(d.name, color = InkMain, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                Text(d.address, color = InkMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            }
                            Text("${d.rssi} dBm", color = AccentTeal, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }

        val r = state.reading
        if (r == null) {
            val s = state.settings
            item {
                PanelCard {
                    Text("Read-only Bluetooth telemetry · ${s.cellCount}S · ${s.capacityAh.toInt()} Ah", color = AccentTeal, fontSize = 11.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Connect your JK BMS to inspect all cell health & diagnostics", color = InkMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${state.statusNote}\nOnly read queries (0x97 device info and 0x96 cell telemetry) are ever sent. Runs as an Android Foreground Service so Bluetooth stays connected with screen off.",
                        color = InkMuted,
                        fontSize = 12.sp,
                    )
                    if (state.deviceAddress.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { onConnect(state.deviceAddress, state.deviceName.ifBlank { "JK BMS" }) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Reconnect ${state.deviceName.ifBlank { "JK BMS" }}", color = Color(0xFF061316), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            item {
                PanelCard {
                    SectionHeader("Configured protection limits")
                    KvRow("Pack OVP / UVP", "${JkProtocol.fmt(s.ovp * s.cellCount, 2)} / ${JkProtocol.fmt(s.uvp * s.cellCount, 2)} V")
                    KvRow("Cell OVP / OVPR", "${JkProtocol.fmt(s.ovp, 3)} / ${JkProtocol.fmt(s.ovpr, 3)} V")
                    KvRow("Cell UVP / UVPR", "${JkProtocol.fmt(s.uvp, 3)} / ${JkProtocol.fmt(s.uvpr, 3)} V")
                    KvRow("Drift watch / alert", "${s.driftWarnMv.toInt()} / ${s.driftCritMv.toInt()} mV")
                    KvRow("Low SOC / High temp", "${s.lowSocPct}% / ${s.highTempC.toInt()} °C")
                    KvRow("Max chg / dsg current", "${s.maxChargeA.toInt()} / ${s.maxDischargeA.toInt()} A")
                }
            }
            return@LazyColumn
        }

        val s = state.settings
        val sevCol = sevColor(state.severity)
        val pwr = r.powerW
        val avg = r.avgCellV
        val ovM = (s.ovp - r.highV) * 1000.0
        val uvM = (r.lowV - s.uvp) * 1000.0
        val ahPct = (r.remAh / max(1.0, s.capacityAh)) * 100.0
        val socGap = r.socPct - ahPct
        val tMax = r.maxTempC
        val dk = state.days[JkProtocol.todayKey()] ?: DayRecord()
        val storedKwh = (r.remAh * r.packV) / 1000.0
        val badCells = state.cells.count { it.severity == Severity.CRITICAL }
        val weakCells = state.cells.count { it.severity == Severity.WARN }

        val irDayKeys = state.irDays.keys.sorted().filter { JkProtocol.computeIrDayMedian(state.irDays, it) != null }
        val meanIrOf: (String) -> Double = { k ->
            val arr = JkProtocol.computeIrDayMedian(state.irDays, k)
            if (arr.isNullOrEmpty()) 0.0 else arr.average()
        }
        val irNow = if (irDayKeys.isNotEmpty()) meanIrOf(irDayKeys.last()) else state.dcirMohm
        val irChg = if (irDayKeys.size > 1 && meanIrOf(irDayKeys.first()) > 0) {
            ((meanIrOf(irDayKeys.last()) / meanIrOf(irDayKeys.first())) - 1.0) * 100.0
        } else null
        val irSamples = state.irDays.keys.sorted().takeLast(3).sumOf { state.irDays[it]?.samples?.size ?: 0 }

        val latestCap = state.capTests.lastOrNull()
        val sohEst = latestCap?.let { (it.ah / max(1.0, s.capacityAh)) * 100.0 }

        val hrs = state.lifetime.connSec / 3600.0
        val kWhPerHr = if (hrs > 0.05) state.lifetime.whOut / 1000.0 / hrs else 0.0
        val ahPerHr = if (hrs > 0.05) state.lifetime.ahOut / hrs else 0.0
        val kWh24 = if (state.usage24h.pts > 0) state.usage24h.whOut24 / 1000.0 else kWhPerHr * 24.0
        val ah24 = if (state.usage24h.pts > 0) state.usage24h.ahOut24 else ahPerHr * 24.0
        val kDay = kWhPerHr * 24.0
        val aDay = ahPerHr * 24.0
        val kInDay = if (hrs > 0.05) (state.lifetime.whIn / 1000.0 / hrs) * 24.0 else 0.0
        val aInDay = if (hrs > 0.05) (state.lifetime.ahIn / hrs) * 24.0 else 0.0
        val backupHrs = if (kDay > 0.05) storedKwh / (kDay / 24.0) else null

        val eqCycles = state.lifetime.ahOut / max(1.0, s.capacityAh)
        val cycCount = max(r.cycles.toInt(), floor(eqCycles).toInt())
        val ratedCycles = state.identity.ratedCycles.coerceAtLeast(500)
        val maker = listOf(state.identity.brand, state.identity.model).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { "Not set (edit in Settings)" }

        if (state.isSavedSnapshot) {
            item {
                PanelCard(borderColor = WarnAmber.copy(alpha = 0.6f), bgColor = Color(0xFF1A150B)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Showing last saved reading", color = WarnAmber, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            val whenStr = SimpleDateFormat("MMM d HH:mm", Locale.getDefault()).format(Date(r.timestampMs))
                            Text("Saved $whenStr · Tap Reconnect to resume live stream", color = InkSoft, fontSize = 11.sp)
                        }
                        if (state.deviceAddress.isNotBlank()) {
                            SmallChipButton("Reconnect", active = true) {
                                onConnect(state.deviceAddress, state.deviceName.ifBlank { "JK BMS" })
                            }
                        }
                    }
                }
            }
        }

        // 1. Hero Ring + Live Summary
        item {
            PanelCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SocRingGauge(r.socPct, r.remAh, r.nomAh, if (state.severity == Severity.OK) AccentTeal else sevCol)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${sevLabel(state.severity)} · ${r.stateLabel} · ${state.etaText}",
                            color = sevCol,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${JkProtocol.fmt(r.packV, 2)} V",
                            color = InkMain,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "${signedVal(r.currentA, 1)} A · ${signedVal(pwr, 0)} W",
                            color = if (pwr > 5) GoodGreen else if (pwr < -5) BadRed else InkSoft,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${JkProtocol.fmt(storedKwh, 2)} kWh · Layout ${r.layoutUsed}S",
                            color = InkMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "CHG ${if (r.chargeOn) "ON" else "OFF"} · DSG ${if (r.dischargeOn) "ON" else "OFF"} · BAL ${if (r.balanceActive) "${JkProtocol.fmt(abs(r.balanceA), 2)}A" else "Idle"}",
                        color = if (r.chargeOn && r.dischargeOn) InkSoft else WarnAmber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallChipButton("Keep Awake: ${if (keepAwake) "On" else "Off"}", active = keepAwake, onClick = onToggleAwake)
                    SmallChipButton("Always-On View", onClick = onOpenAod)
                }
                if (state.warnings.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(sevCol.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                            .border(1.dp, sevCol.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .clickable { onGoAlerts() }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("${state.warnings.size} active warning(s)", color = sevCol, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text(
                                state.warnings.take(2).joinToString(" · ") { it.title },
                                color = InkSoft,
                                fontSize = 11.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text("Inspect →", color = sevCol, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 2. Primary 10-Metric Tiles Grid (2 per row for crisp mobile readability)
        val tiles = listOf(
            Triple("Cell spread", "${JkProtocol.fmt(r.spreadMv, 0)} mV", "avg ${JkProtocol.fmt(avg, 3)} V") to
                (if (r.spreadMv >= s.driftCritMv) BadRed else if (r.spreadMv >= s.driftWarnMv) WarnAmber else GoodGreen),
            Triple("Margin to OVP", "${JkProtocol.fmt(ovM, 0)} mV", "cutoff ${JkProtocol.fmt(s.ovp, 3)} V") to
                (if (ovM <= 0) BadRed else if (ovM < 3) WarnAmber else GoodGreen),
            Triple("Margin to UVP", "${JkProtocol.fmt(uvM, 0)} mV", "cutoff ${JkProtocol.fmt(s.uvp, 3)} V") to
                (if (uvM <= 0) BadRed else if (uvM < 40) WarnAmber else GoodGreen),
            Triple("Max temp", "${JkProtocol.fmt(tMax, 1)} °C", "T1 ${JkProtocol.fmt(r.temp1C, 1)} / T2 ${JkProtocol.fmt(r.temp2C, 1)} / M ${JkProtocol.fmt(r.tempMosC, 1)}") to
                (if (tMax >= s.highTempC) BadRed else if (tMax >= s.highTempC - 10) WarnAmber else GoodGreen),
            Triple("Cells healthy", "${r.cells.size - weakCells - badCells}/${r.cells.size}", "$weakCells watch · $badCells alert") to
                (if (badCells > 0) BadRed else if (weakCells > 0) WarnAmber else GoodGreen),
            Triple("Capacity (SoH)", sohEst?.let { "${JkProtocol.fmt(it, 0)}%" } ?: if (r.sohPct in 1..100) "${r.sohPct}%" else "Pending", latestCap?.let { "${JkProtocol.fmt(it.ah, 0)} Ah measured" } ?: "Needs full-to-low run") to
                (if (sohEst != null) (if (sohEst < 80) BadRed else if (sohEst < 90) WarnAmber else GoodGreen) else InkMain),
            Triple("Cell IR (DCIR)", irNow?.let { "${JkProtocol.fmt(it, 2)} mΩ" } ?: "–", if (irChg != null) "${signedVal(irChg, 0)}% drift · $irSamples steps" else "$irSamples/8 load steps") to
                (if (irChg != null) (if (irChg > 50) BadRed else if (irChg > 20) WarnAmber else GoodGreen) else InkMain),
            Triple("SOC vs Ah gap", "${signedVal(socGap, 0)}%", "BMS ${r.socPct}% · Ah ${JkProtocol.fmt(ahPct, 0)}%") to
                (if (abs(socGap) >= 8) WarnAmber else GoodGreen),
            Triple(
                "Used (24h)",
                run {
                    val wh = if (state.usage24h.pts > 0) state.usage24h.whOut24 else dk.wo
                    if (wh >= 1000) "${JkProtocol.fmt(wh / 1000.0, 2)} kWh" else "${JkProtocol.fmt(wh, 0)} Wh"
                },
                if (state.usage24h.source == "bms_tcap" && state.usage24h.spanHours > 0) {
                    "${JkProtocol.fmt(state.usage24h.ahOut24, 1)} Ah (${JkProtocol.fmt(state.usage24h.spanHours, 1)}h)"
                } else if (state.usage24h.pts > 0) {
                    "${JkProtocol.fmt(state.usage24h.ahOut24, 0)} Ah · in ${JkProtocol.fmt(state.usage24h.whIn24 / 1000.0, 2)} kWh"
                } else "From today log",
            ) to InkMain,
            Triple("Cycle count", "$cycCount", "of $ratedCycles rated") to InkMain,
        )
        items(tiles.chunked(2).size) { rowIdx ->
            val pair = tiles.chunked(2)[rowIdx]
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (data, col) ->
                    MetricTile(data.first, data.second, data.third, col, Modifier.weight(1f))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        // 3. Full Cell Voltage Map (2 columns with rank, bar, avg mV, prev mV, mΩ, hi/lo %)
        item {
            val mnV = (r.cells.minOrNull() ?: 0.0) - 0.006
            val mxV = (r.cells.maxOrNull() ?: 0.0) + 0.006
            val spanV = max(0.001, mxV - mnV)
            PanelCard {
                SectionHeader("Cell map (${r.cells.size}S)", "▼ dis · ▲ rec")
                state.cells.chunked(2).forEach { rowCells ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowCells.forEach { c ->
                            val cCol = sevColor(c.severity)
                            val borderC = if (c.severity != Severity.OK) cCol.copy(alpha = 0.7f)
                            else if (c.balRole.isNotEmpty()) AccentTeal else BorderCol
                            val pct = ((c.voltage - mnV) / spanV).coerceIn(0.06, 1.0).toFloat()
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(SubPanelBg, RoundedCornerShape(8.dp))
                                    .border(1.dp, borderC, RoundedCornerShape(8.dp))
                                    .padding(10.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("C${c.index + 1}", color = InkMain, fontWeight = FontWeight.Bold, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                    val arrow = when (c.balRole) { "BAL -" -> " ▼"; "BAL +" -> " ▲"; else -> "" }
                                    Text(
                                        "#${c.rank}$arrow",
                                        color = if (c.balRole == "BAL -") InfoBlue else if (c.balRole == "BAL +") GoodGreen else InkMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                Text(
                                    "${JkProtocol.fmt(c.voltage, 3)} V",
                                    color = InkMain,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.fillMaxWidth().height(5.dp).background(TrackBg, RoundedCornerShape(3.dp))) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(pct)
                                            .height(5.dp)
                                            .background(if (c.severity == Severity.OK) AccentTeal else cCol, RoundedCornerShape(3.dp)),
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    "avg ${signedVal(c.devMv, 1)} · prev ${c.neighborMv?.let { signedVal(it, 1) } ?: "–"}",
                                    color = InkMuted,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Text(
                                    "IR ${c.cellIrMohm?.let { "${JkProtocol.fmt(it, 2)} mΩ" } ?: "–"} · hi/lo ${c.hiPct}/${c.loPct}%",
                                    color = InkMuted,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Text(c.label, color = cCol, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (rowCells.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }

        // 4. Power Trend Chart
        item {
            val mxC = max(0.0, state.powerHistory.maxOrNull() ?: 0.0)
            val mxD = min(0.0, state.powerHistory.minOrNull() ?: 0.0)
            val avgP = if (state.powerHistory.isNotEmpty()) state.powerHistory.average() else 0.0
            val half = max(1, state.powerHistory.size / 2)
            val prevAvgP = if (state.powerHistory.isNotEmpty()) state.powerHistory.take(half).average() else 0.0
            val trend = if (avgP > prevAvgP + 15) "Rising" else if (avgP < prevAvgP - 15) "Falling" else "Steady"
            PanelCard {
                SectionHeader("Power trend", "$trend · avg ${signedVal(avgP, 0)} W")
                Text(
                    "Peak chg +${mxC.toInt()} W · Peak dsg ${mxD.toInt()} W · ${state.powerHistory.size} samples",
                    color = InkMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.height(8.dp))
                PowerTrendChart(state.powerHistory)
            }
        }

        // 5. Charge & Discharge Summary
        item {
            PanelCard {
                SectionHeader("Charge and discharge", r.stateLabel)
                KvRow("Power now", "${JkProtocol.fmt(pwr, 0)} W (${JkProtocol.fmt(r.currentA, 1)} A)")
                KvRow("Time estimate", state.etaText)
                KvRow("Today Ah in / out", "${JkProtocol.fmt(dk.ai, 1)} / ${JkProtocol.fmt(dk.ao, 1)} Ah")
                KvRow("Today energy in / out", "${JkProtocol.fmt(dk.wi / 1000.0, 2)} / ${JkProtocol.fmt(dk.wo / 1000.0, 2)} kWh")
                KvRow("Round-trip eff. today", if (dk.wi > 50) "${JkProtocol.fmt((dk.wo / dk.wi) * 100.0, 0)}%" else "–")
                KvRow("Peak power today", "${JkProtocol.fmt(dk.pk, 0)} W")
                KvRow("Session Ah in / out", "${JkProtocol.fmt(state.sessionAhIn, 2)} / ${JkProtocol.fmt(state.sessionAhOut, 2)} Ah")
                KvRow(
                    "Last 24h (out / in)",
                    if (state.usage24h.pts > 0) {
                        "${JkProtocol.fmt(state.usage24h.whOut24, 0)} / ${JkProtocol.fmt(state.usage24h.whIn24, 0)} Wh"
                    } else "${JkProtocol.fmt(dk.wo, 0)} / ${JkProtocol.fmt(dk.wi, 0)} Wh (today)",
                )
                KvRow(
                    "Drawn since full charge",
                    state.fullCycleDrawnAh?.let { "${JkProtocol.fmt(it, 1)} Ah" } ?: "No full charge yet",
                )
            }
        }

        // 6. Independent Charge Engine (Trapezoidal ∫I·dt)
        item {
            val a = state.actual
            PanelCard {
                SectionHeader("Independent charge engine", "Trapezoidal ∫I·dt")
                KvRow(
                    "Independent SOC / rem",
                    "${a.socPct?.let { "${JkProtocol.fmt(it, 1)}%" } ?: "–"} (${a.remAh?.let { JkProtocol.fmt(it, 1) } ?: "–"} / ${JkProtocol.fmt(a.capEstAh, 0)} Ah)",
                )
                KvRow("Actual charged", "${JkProtocol.fmt(a.ahIn, 2)} Ah · ${JkProtocol.fmt(a.whIn / 1000.0, 2)} kWh", GoodGreen)
                KvRow("Actual discharged", "${JkProtocol.fmt(a.ahOut, 2)} Ah · ${JkProtocol.fmt(a.whOut / 1000.0, 2)} kWh", WarnAmber)
                KvRow("Net balance (in − out)", "${signedVal(a.netAh, 2)} Ah · ${signedVal(a.netWh / 1000.0, 2)} kWh")
                KvRow("Wh round-trip eff.", if (a.whIn > 50) "${JkProtocol.fmt((a.whOut / a.whIn) * 100.0, 1)}%" else "–")
                KvRow("OCV reference (rest)", a.ocvSocPct?.let { "${JkProtocol.fmt(it, 0)}% (15m trim)" } ?: "–")
                KvRow(
                    "Drift vs BMS SOC",
                    a.driftVsBmsPct?.let { "${signedVal(it, 1)}%" } ?: "–",
                    if (a.driftVsBmsPct != null && abs(a.driftVsBmsPct) >= 8) WarnAmber else GoodGreen,
                )
                KvRow("Anchor / status", a.lastCalLabel)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallChipButton("Anchor 100%") { onAnchorActual(100) }
                    SmallChipButton("Anchor 0%") { onAnchorActual(0) }
                    SmallChipButton("Reset", danger = true) { onResetActual() }
                }
            }
        }

        // 7. Average Consumption Projections
        item {
            PanelCard {
                SectionHeader("Average consumption", if (hrs < 6) "est. ${JkProtocol.fmt(hrs, 1)}h" else "${hrs.toInt()}h logged")
                KvRow("Per hour", "${JkProtocol.fmt(kWhPerHr * 1000.0, 0)} Wh (${JkProtocol.fmt(ahPerHr, 1)} Ah)")
                KvRow("Per 24h", formatEnergyPair(kWh24, ah24))
                KvRow("Per day (avg)", formatEnergyPair(kDay, aDay))
                KvRow("Per week (proj.)", formatEnergyPair(kDay * 7, aDay * 7))
                KvRow("Per month (30d)", formatEnergyPair(kDay * 30, aDay * 30))
                KvRow("Avg charging / day", formatEnergyPair(kInDay, aInDay))
                KvRow("Net per day", "${signedVal(kInDay - kDay, 2)} kWh")
                KvRow("Charging covers use", if (kDay > 0.05) "${JkProtocol.fmt((kInDay / kDay) * 100.0, 0)}%" else "–")
                KvRow("Avg load (discharging)", if (state.lifetime.disSec > 60) "${JkProtocol.fmt(state.lifetime.whOut / (state.lifetime.disSec / 3600.0), 0)} W" else "–")
                KvRow("Backup at avg use", backupHrs?.let { "${JkProtocol.fmt(it, 1)} h" } ?: "–")
                KvRow("Today out / in", "${JkProtocol.fmt(dk.wo / 1000.0, 2)} / ${JkProtocol.fmt(dk.wi / 1000.0, 2)} kWh")
            }
        }

        // 8. Cells, Usage & Device Info
        item {
            val info = state.deviceInfo
            PanelCard {
                SectionHeader("Cells, usage and device", "$cycCount/$ratedCycles cyc")
                KvRow("Cell maker / model", maker)
                if (state.identity.batch.isNotBlank()) KvRow("Batch / serial", state.identity.batch)
                KvRow("In service", state.identity.installDate.ifBlank { "Set date in Settings" })
                KvRow("BMS powered-on time", "${formatHours(r.runtimeSec.toDouble())} (${formatDaysHours(r.runtimeSec)})")
                KvRow("Cycle life used", "${JkProtocol.fmt((cycCount.toDouble() / ratedCycles) * 100.0, 1)}%")
                KvRow("Logged by this app", formatHours(state.lifetime.connSec))
                KvRow("Dis / Chg / Idle", "${formatHours(state.lifetime.disSec)} / ${formatHours(state.lifetime.chgSec)} / ${formatHours(state.lifetime.idleSec)}")
                KvRow("Energy out / in (log)", "${JkProtocol.fmt(state.lifetime.whOut / 1000.0, 2)} / ${JkProtocol.fmt(state.lifetime.whIn / 1000.0, 2)} kWh")
                KvRow("Full cycles (logged)", JkProtocol.fmt(eqCycles, 2))
                if (info != null) {
                    KvRow("BMS name", info.name.ifBlank { "–" })
                    KvRow("Vendor", info.vendor.ifBlank { "–" })
                    KvRow("Hardware / software", "${info.hw.ifBlank { "–" }} / ${info.sw.ifBlank { "–" }}")
                    KvRow("Serial / power-on", "${info.serial.ifBlank { "–" }} · ${info.powerOnCount}")
                    if (info.manufactured.isNotBlank()) KvRow("Manufactured", info.manufactured)
                }
            }
        }

        // 9. BMS Limits & Safety Cautions
        item {
            val chgPct = if (r.currentA > 0) (r.currentA / max(1.0, s.maxChargeA) * 100.0).coerceAtMost(150.0) else 0.0
            val dsgPct = if (r.currentA < 0) (-r.currentA / max(1.0, s.maxDischargeA) * 100.0).coerceAtMost(150.0) else 0.0
            val notes = buildList {
                if (s.balDelta <= 0.01) add("Tight ${(s.balDelta * 1000).toInt()} mV balance delta may cycle balancer near full.")
                if (s.topBal < 3.4) add("Top balance starts at ${JkProtocol.fmt(s.topBal, 2)} V (below ${JkProtocol.fmt(s.soc100, 2)} V SOC-100%).")
                if (s.uvp > 3.0) add("Conservative ${JkProtocol.fmt(s.uvp, 2)} V UVP keeps reserve capacity.")
                if (r.highV >= s.ovp - 0.02) add("Approaching cell OVP cutoff.")
                if (r.lowV <= s.uvp + 0.02) add("Approaching cell UVP cutoff.")
            }
            PanelCard {
                SectionHeader("BMS limits and safety cautions", "${s.cellCount}S · ${s.capacityAh.toInt()} Ah")
                KvRow("Pack OVP / RCV / 100%", "${JkProtocol.fmt(s.ovp * s.cellCount, 2)} / ${JkProtocol.fmt(s.rcv * s.cellCount, 2)} / ${JkProtocol.fmt(s.soc100 * s.cellCount, 2)} V")
                KvRow("Cell OVP / RCV / OVPR", "${JkProtocol.fmt(s.ovp, 3)} / ${JkProtocol.fmt(s.rcv, 3)} / ${JkProtocol.fmt(s.ovpr, 3)} V")
                KvRow("Float / re-bulk (RFV)", "${JkProtocol.fmt(s.rfv, 3)} V (${JkProtocol.fmt(s.rfv * s.cellCount, 2)} V) · ${s.rcvH}h")
                KvRow("Cell UVP / UVPR / Off", "${JkProtocol.fmt(s.uvp, 3)} / ${JkProtocol.fmt(s.uvpr, 3)} / ${JkProtocol.fmt(s.pwroff, 2)} V")
                KvRow(
                    "Charge vs limit",
                    "${if (r.currentA > 0) JkProtocol.fmt(r.currentA, 1) else "0.0"} / ${s.maxChargeA.toInt()} A (${chgPct.toInt()}%)",
                    if (chgPct >= 100) BadRed else if (chgPct >= 80) WarnAmber else GoodGreen,
                )
                KvRow(
                    "Discharge vs limit",
                    "${if (r.currentA < 0) JkProtocol.fmt(-r.currentA, 1) else "0.0"} / ${s.maxDischargeA.toInt()} A (${dsgPct.toInt()}%)",
                    if (dsgPct >= 100) BadRed else if (dsgPct >= 80) WarnAmber else GoodGreen,
                )
                KvRow("Balancer config", "Δ ${JkProtocol.fmt(s.balDelta, 3)} V · Top ${JkProtocol.fmt(s.topBal, 2)} V · Max ${s.balMaxA} A")
                KvRow("Temp cutoffs C / D / M", "${s.chgOtp.toInt()}°C (${s.chgUtp.toInt()}..${s.chgOtp.toInt()}) / ${s.dsgOtp.toInt()}°C / ${s.cmosOtp.toInt()}°C")
                KvRow("Short circuit prot.", "${s.scpUs} µs · ${s.scprS} s recovery")
                KvRow("CAN protocol", s.canProto)
                if (notes.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        notes.joinToString(" "),
                        color = WarnAmber,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(WarnAmber.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                            .border(1.dp, WarnAmber.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                            .padding(9.dp),
                    )
                }
            }
        }

        // 10. All Read-Only BMS Registers + Sense Wire Resistance
        item {
            val alarms = JkProtocol.activeAlarms(r.errorMask)
            PanelCard {
                SectionHeader("All read-only BMS readings", "300-byte frame")
                KvRow("Pack V / cell sum", "${JkProtocol.fmt(r.packV, 2)} / ${JkProtocol.fmt(r.cellSumV, 2)} V")
                KvRow("Avg cell / spread", "${JkProtocol.fmt(avg, 3)} V / ${JkProtocol.fmt(r.spreadMv, 0)} mV")
                KvRow("High / Low cell", "C${r.highIndex + 1} ${JkProtocol.fmt(r.highV, 3)} / C${r.lowIndex + 1} ${JkProtocol.fmt(r.lowV, 3)} V")
                KvRow("Current / power", "${JkProtocol.fmt(r.currentA, 2)} A / ${JkProtocol.fmt(pwr, 0)} W")
                KvRow("Chg / Dsg MOS", "${if (r.chargeOn) "ON" else "OFF"} / ${if (r.dischargeOn) "ON" else "OFF"}")
                KvRow("Balancer current", if (r.balanceActive) "${JkProtocol.fmt(abs(r.balanceA), 2)} A (C${r.highIndex + 1}→C${r.lowIndex + 1})" else "Idle")
                KvRow("Temps T1 / T2 / MOS", "${JkProtocol.fmt(r.temp1C, 1)} / ${JkProtocol.fmt(r.temp2C, 1)} / ${JkProtocol.fmt(r.tempMosC, 1)} °C")
                KvRow("SOC / Remaining", "${r.socPct}% (${JkProtocol.fmt(r.remAh, 1)} / ${JkProtocol.fmt(r.nomAh, 0)} Ah)")
                KvRow("Cycles / Uptime", "${r.cycles} / ${formatDaysHours(r.runtimeSec)}")
                KvRow("BMS SOH", if (r.sohPct in 1..100) "${r.sohPct}%" else "–")
                KvRow(
                    "Lifetime throughput",
                    if (r.totalCapAh > 0 && r.totalCapAh < 1e7) {
                        if (r.totalCapAh >= 1000) "${JkProtocol.fmt(r.totalCapAh / 1000.0, 2)} kAh"
                        else "${JkProtocol.fmt(r.totalCapAh, 0)} Ah"
                    } else "–",
                )
                KvRow("Hardware alarms", if (alarms.isEmpty()) "None" else alarms.joinToString(", "), if (alarms.isEmpty()) GoodGreen else BadRed)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Sense wire resistance (mΩ): " + if (r.wireResMohm.any { it > 0 }) {
                        r.wireResMohm.mapIndexed { idx, v -> "C${idx + 1} $v" }.joinToString(" · ")
                    } else "all 0",
                    color = InkMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                )
            }
        }
    }
}

@Composable
fun HealthTab(state: BmsUiState) {
    var v1 by remember { mutableStateOf("") }
    var v2 by remember { mutableStateOf("") }
    var di by remember { mutableStateOf("") }
    var calcOut by remember {
        mutableStateOf("Enter resting voltage V1, loaded voltage V2, and current step ΔI (A) to estimate pack and per-cell IR.")
    }

    val irDays = state.irDays.keys.sorted().mapNotNull { k ->
        val vals = JkProtocol.computeIrDayMedian(state.irDays, k) ?: return@mapNotNull null
        Triple(k, vals, state.irDays[k]?.samples?.size ?: 0)
    }
    val latestIr = irDays.lastOrNull()
    val flagged = state.cells.count { it.severity != Severity.OK }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        // 1. Per-cell health diagnosis
        item {
            PanelCard {
                SectionHeader(
                    "Per-cell health diagnosis (${state.settings.cellCount}S)",
                    if (state.reading == null) "Waiting" else if (flagged > 0) "$flagged flagged" else "All healthy",
                )
                if (state.cells.isEmpty()) {
                    Text("Connect your JK BMS to evaluate cell drift, OVP/UVP margins, and internal resistance.", color = InkMuted, fontSize = 12.sp)
                } else {
                    state.cells.chunked(2).forEach { pair ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { c ->
                                val col = sevColor(c.severity)
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .background(if (c.severity == Severity.OK) SubPanelBg else col.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                                        .border(1.dp, if (c.severity == Severity.OK) BorderCol else col.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                        .padding(10.dp),
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Cell #${c.index + 1} ${c.balRole}".trim(), color = InkMain, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                        Text(c.label, color = col, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Text(
                                        "${JkProtocol.fmt(c.voltage, 3)} V (${signedVal(c.devMv, 0)} mV)",
                                        color = InkSoft,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                    )
                                    Text(
                                        "IR: ${c.cellIrMohm?.let { "${JkProtocol.fmt(it, 2)} mΩ (${JkProtocol.fmt(c.irRatio, 1)}x)" } ?: "–"}",
                                        color = InkMuted,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                    )
                                    Text(
                                        if (c.reasons.isEmpty()) "Balanced and nominal" else c.reasons.joinToString(", "),
                                        color = if (c.reasons.isEmpty()) InkMuted else col,
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }

        // 2. Per-cell Internal Resistance Bars
        item {
            PanelCard {
                SectionHeader(
                    if (latestIr != null) "Per-cell internal resistance (${latestIr.first.takeLast(5)})" else "Live cell internal resistance",
                    if (latestIr != null) "${latestIr.third} steps" else "≥ ${state.settings.irStepA.toInt()} A steps",
                )
                if (latestIr != null) {
                    val vals = latestIr.second
                    val med = vals.sorted().getOrNull(vals.size / 2)?.takeIf { it > 0 } ?: 0.1
                    val mx = max(0.5, vals.maxOrNull() ?: 1.0)
                    vals.forEachIndexed { idx, raw ->
                        val v = max(0.0, raw)
                        val ratio = v / med
                        val col = if (ratio > 1.5) BadRed else if (ratio > 1.25) WarnAmber else AccentTeal
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("C${idx + 1}", color = InkMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.width(34.dp))
                            Box(Modifier.weight(1f).height(10.dp).background(TrackBg, RoundedCornerShape(4.dp))) {
                                Box(Modifier.fillMaxWidth((v / mx).coerceIn(0.06, 1.0).toFloat()).height(10.dp).background(col, RoundedCornerShape(4.dp)))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("${JkProtocol.fmt(v, 2)} mΩ", color = InkMain, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.width(64.dp))
                            Text("${JkProtocol.fmt(ratio, 1)}x", color = col, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.width(34.dp))
                        }
                    }
                } else {
                    Text(
                        "Switch a load of at least ${state.settings.irStepA.toInt()} A on or off while connected. Median per-cell IR bars appear after 8 clean load steps.",
                        color = InkMuted,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        // 3. Capacity Tests
        item {
            PanelCard {
                SectionHeader("Capacity tests", "${state.capTests.size} logged")
                if (state.capTests.isEmpty()) {
                    Text(
                        "Automatically records a capacity test after a full charge discharged down to ${JkProtocol.fmt(state.settings.uvp + 0.03, 2)} V per cell.",
                        color = InkMuted,
                        fontSize = 12.sp,
                    )
                } else {
                    val df = SimpleDateFormat("MM-dd", Locale.US)
                    state.capTests.takeLast(10).reversed().forEach { ct ->
                        val soh = (ct.ah / max(1.0, state.settings.capacityAh)) * 100.0
                        KvRow(
                            df.format(Date(ct.timestampMs)),
                            "${JkProtocol.fmt(ct.ah, 1)} Ah (${JkProtocol.fmt(soh, 0)}%) · ${JkProtocol.fmt(-ct.avgCurrentA, 1)}A · ${JkProtocol.fmt(ct.avgTempC, 0)}°C",
                            AccentTeal,
                        )
                    }
                }
            }
        }

        // 4. Manual IR Pulse Calculator
        item {
            PanelCard {
                SectionHeader("Manual IR pulse calculator")
                OutlinedTextField(value = v1, onValueChange = { v1 = it }, label = { Text("Before load V1 (e.g. 52.800)") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = v2, onValueChange = { v2 = it }, label = { Text("Under load V2 (e.g. 51.900)") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = di, onValueChange = { di = it }, label = { Text("Current step ΔI in A (e.g. 45)") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val a = v1.toDoubleOrNull()
                        val b = v2.toDoubleOrNull()
                        val step = di.toDoubleOrNull()
                        if (a == null || b == null || step == null || step == 0.0) {
                            calcOut = "Enter valid numbers for V1, V2, and ΔI."
                        } else {
                            val dv = abs(a - b)
                            val packMohm = (dv / abs(step)) * 1000.0
                            val cellMohm = packMohm / max(1, state.settings.cellCount)
                            calcOut = "ΔV = ${JkProtocol.fmt(dv, 3)} V | ΔI = ${JkProtocol.fmt(abs(step), 1)} A\n" +
                                "Pack IR = ${JkProtocol.fmt(packMohm, 2)} mΩ\n" +
                                "Est. per-cell IR (${state.settings.cellCount}S) = ${JkProtocol.fmt(cellMohm, 2)} mΩ/cell"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Calculate pack & cell IR", color = Color(0xFF061316), fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    calcOut,
                    color = InkSoft,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SubPanelBg, RoundedCornerShape(8.dp))
                        .border(1.dp, BorderCol, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                )
            }
        }
    }
}
