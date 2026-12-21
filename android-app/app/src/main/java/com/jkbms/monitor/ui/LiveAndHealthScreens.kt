package com.jkbms.monitor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
    onGoRemote: () -> Unit,
    onResetDriftTimers: () -> Unit = {},
) {

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 14.dp),
    ) {
        if (state.connState != "Connected" && state.scannedDevices.isNotEmpty()) {
            item {
                PanelCard {
                    SectionHeader("Found JK BMS", "${state.scannedDevices.size}")
                    state.scannedDevices.forEach { d ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SubPanelBg, RoundedCornerShape(6.dp))
                                .border(0.8.dp, BorderCol, RoundedCornerShape(6.dp))
                                .clickable { onConnect(d.address, d.name) }
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(d.name, color = InkMain, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text(d.address, color = InkMuted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            }
                            Text("${d.rssi} dBm", color = AccentAmber, fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }

        val r = state.reading
        if (r == null) {
            val s = state.settings
            item {
                PanelCard {
                    Text("${s.cellCount}S · ${s.capacityAh.toInt()} Ah · Read-Only BLE", color = AccentAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("Connect your JK BMS", color = InkMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${state.statusNote}\nOnly read queries (0x97 info & 0x96 telemetry) are sent. Persistent foreground service keeps Bluetooth alive when screen locks.",
                        color = InkMuted,
                        fontSize = 11.5.sp,
                    )
                    if (state.deviceAddress.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { onConnect(state.deviceAddress, state.deviceName.ifBlank { "JK BMS" }) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                            modifier = Modifier.fillMaxWidth().height(38.dp),
                            contentPadding = PaddingValues(vertical = 4.dp),
                        ) {
                            Text("Reconnect ${state.deviceName.ifBlank { "JK BMS" }}", color = Color(0xFF0A0B0E), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
            item {
                PanelCard {
                    SectionHeader("Remote Monitoring", state.remoteStatus)
                    Text(
                        "Monitor another phone's JK BMS & EPEVER inverter live over the internet, or share this phone's live readings from the Remote tab at the bottom.",
                        color = InkMuted,
                        fontSize = 11.5.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = onGoRemote,
                        colors = ButtonDefaults.buttonColors(containerColor = InfoBlue),
                        modifier = Modifier.fillMaxWidth().height(36.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        Text("Open Remote Tab", color = Color(0xFF0A0B0E), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
            item {
                PanelCard {
                    SectionHeader("Configured limits", "${s.cellCount}S")
                    DensePairRow("Pack OVP", "${JkProtocol.fmt(s.ovp * s.cellCount, 1)}V", "Pack UVP", "${JkProtocol.fmt(s.uvp * s.cellCount, 1)}V")
                    DensePairRow("Cell OVP", "${JkProtocol.fmt(s.ovp, 3)}V", "Cell UVP", "${JkProtocol.fmt(s.uvp, 3)}V")
                    DensePairRow("Drift W/A", "${JkProtocol.fmt(s.driftWarnMv / 1000.0, 3)}/${JkProtocol.fmt(s.driftCritMv / 1000.0, 3)}V", "Low SOC", "${s.lowSocPct}%")
                    DensePairRow("Max Temp", "${s.highTempC.toInt()}°C", "Max I C/D", "${s.maxChargeA.toInt()}/${s.maxDischargeA.toInt()}A")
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
        val packLowV = s.uvp * s.cellCount
        val packHighV = s.ovp * s.cellCount
        val vCurveLabel = if (s.ovp < 3.8) "LFP curve" else "NMC"
        val vPctPack = JkProtocol.estimateSocPctFromCellV(r.packV / max(1, s.cellCount), s.uvp, s.ovp)
        val vPctLow = JkProtocol.estimateSocPctFromCellV(r.lowV, s.uvp, s.ovp)
        val vPctHigh = JkProtocol.estimateSocPctFromCellV(r.highV, s.uvp, s.ovp)
        val vEstAh = (vPctLow / 100.0) * s.capacityAh
        val vGapPct = vPctPack - r.socPct
        val vPctCol = if (vPctLow <= s.lowSocPct) BadRed else if (vPctLow <= 25.0) WarnAmber else InfoBlue
        val (ringRemAh, ringCapAh) = JkProtocol.resolveRingAh(r, s.capacityAh)
        val ahPct = (ringRemAh / max(1.0, ringCapAh)) * 100.0
        val socGap = r.socPct - ahPct
        val dk = state.days[JkProtocol.todayKey()] ?: DayRecord()
        val nomPackV = JkProtocol.nominalPackVoltage(s.cellCount, s.ovp)
        val storedKwh = (ringRemAh * nomPackV) / 1000.0
        val etaDisplay = JkProtocol.computeEtaText(r, s.capacityAh)
        val badCells = state.cells.count { it.severity == Severity.CRITICAL }
        val weakCells = state.cells.count { it.severity == Severity.WARN }

        val irDayKeys = state.irDays.keys.sorted().filter { JkProtocol.computeIrDayMedian(state.irDays, it) != null }
        val meanIrOf: (String) -> Double = { k ->
            val arr = JkProtocol.computeIrDayMedian(state.irDays, k)
            if (arr.isNullOrEmpty()) 0.0 else arr.average()
        }
        val irNow = when {
            state.remoteMode == "viewer" && state.remoteCellIr.any { it > 0.02 } ->
                state.remoteCellIr.filter { it > 0.02 }.average()
            irDayKeys.isNotEmpty() -> meanIrOf(irDayKeys.last())
            else -> state.dcirMohm
        }
        val irChg = if (irDayKeys.size > 1 && meanIrOf(irDayKeys.first()) > 0) {
            ((meanIrOf(irDayKeys.last()) / meanIrOf(irDayKeys.first())) - 1.0) * 100.0
        } else null
        val irSamples = if (state.remoteMode == "viewer") state.remoteIrSamples
        else state.irDays.keys.sorted().takeLast(3).sumOf { state.irDays[it]?.samples?.size ?: 0 }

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
        val (sohPctVal, sohSource) = JkProtocol.resolveSohPct(r, state.capTests, s.capacityAh, cycCount, ratedCycles)
        val maker = listOf(state.identity.brand, state.identity.model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "–" }

        // Stale / Saved Snapshot Slim Banner
        if (state.isSavedSnapshot) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF23180A), RoundedCornerShape(7.dp))
                        .border(0.9.dp, WarnAmber.copy(alpha = 0.65f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val whenStr = SimpleDateFormat("MMM d HH:mm", Locale.getDefault()).format(Date(r.timestampMs))
                    Text(
                        "SAVED · $whenStr${if (state.reconnectAttempt > 0) " · retry #${state.reconnectAttempt}" else ""}",
                        color = WarnAmber, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.deviceAddress.isNotBlank()) {
                        SmallChipButton("Reconnect", active = true) {
                            onConnect(state.deviceAddress, state.deviceName.ifBlank { "JK BMS" })
                        }
                    }
                }
            }
        }

        // 1. Ultra-compact Hero Cockpit + Temps + Controls
        item {
            PanelCard(borderColor = if (state.severity == Severity.OK) BorderCol else sevCol.copy(alpha = 0.7f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SocRingGauge(r.socPct, ringRemAh, ringCapAh, if (state.severity == Severity.OK) AccentAmber else sevCol)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${JkProtocol.fmt(r.packV, 2)} V",
                                color = InkMain,
                                fontFamily = FontFamily.Monospace,
                                style = tightStyle(25f, 1.05f, -0.3f),
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "${sevLabel(state.severity)} · ${r.layoutUsed}S",
                                color = sevCol,
                                style = tightStyle(11f, 1.05f, 0f),
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${signedVal(r.currentA, 1)} A · ${signedVal(pwr, 0)} W",
                                color = if (pwr > 5) GoodGreen else if (pwr < -5) BadRed else InkSoft,
                                fontFamily = FontFamily.Monospace,
                                style = tightStyle(14f, 1.08f, -0.1f),
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "${JkProtocol.fmt(storedKwh, 2)} kWh",
                                color = AccentAmber,
                                fontFamily = FontFamily.Monospace,
                                style = tightStyle(12.5f, 1.08f, -0.1f),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            "${r.stateLabel} · $etaDisplay",
                            color = InkSoft,
                            style = tightStyle(11.5f, 1.08f, 0f),
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("CHG ${if (r.chargeOn) "ON" else "OFF"}", color = if (r.chargeOn) GoodGreen else BadRed, style = tightStyle(10.5f, 1.05f, 0f), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                            Text("DSG ${if (r.dischargeOn) "ON" else "OFF"}", color = if (r.dischargeOn) GoodGreen else BadRed, style = tightStyle(10.5f, 1.05f, 0f), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (r.balanceActive) "BAL ${JkProtocol.fmt(abs(r.balanceA), 2)}A" else "BAL Idle",
                                color = if (r.balanceActive) InfoBlue else InkMuted,
                                style = tightStyle(10.5f, 1.05f, 0f),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("T1 ${JkProtocol.fmt(r.temp1C, 1)}°", color = InkSoft, style = tightStyle(11f, 1.05f, 0f), fontFamily = FontFamily.Monospace)
                            Text("T2 ${JkProtocol.fmt(r.temp2C, 1)}°", color = InkSoft, style = tightStyle(11f, 1.05f, 0f), fontFamily = FontFamily.Monospace)
                            Text("MOS ${JkProtocol.fmt(r.tempMosC, 1)}°", color = if (r.tempMosC >= s.highTempC - 8) WarnAmber else InkSoft, style = tightStyle(11f, 1.05f, 0f), fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                Spacer(Modifier.height(5.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SmallChipButton(if (keepAwake) "Awake ON" else "Awake", active = keepAwake, onClick = onToggleAwake)
                    SmallChipButton("AOD", onClick = onOpenAod)
                    val cloudLabel = when (state.remoteMode) {
                        "host" -> "Host ●"
                        "viewer" -> "Remote ●"
                        else -> "Remote"
                    }
                    SmallChipButton(cloudLabel, active = state.remoteMode != "off", onClick = onGoRemote)
                    if (state.warnings.isNotEmpty()) {
                        SmallChipButton("${state.warnings.size} Warn →", danger = state.severity == Severity.CRITICAL, active = state.severity == Severity.WARN, onClick = onGoAlerts)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (state.remoteMode == "viewer") state.remoteStatus
                        else "OK:${state.framesOk}${if (state.framesBad > 0) " B:${state.framesBad}" else ""} M:${state.negotiatedMtu}",
                        color = if (state.remoteMode == "viewer") InfoBlue else InkMuted,
                        style = tightStyle(10f, 1.05f, 0f),
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(Modifier.height(5.dp))
                LoadBar(
                    "Volt % ($vCurveLabel · ${JkProtocol.fmt(packLowV, 1)}–${JkProtocol.fmt(packHighV, 1)}V)",
                    "Pack ${JkProtocol.fmt(vPctPack, 0)}% · Lo ${JkProtocol.fmt(vPctLow, 0)}% · Hi ${JkProtocol.fmt(vPctHigh, 0)}% (~${JkProtocol.fmt(vEstAh, 0)}Ah)",
                    vPctPack,
                    vPctCol,
                )
            }
        }

        // 2. 12 Micro-KPI Tiles in just 3 tight 4-column rows!
        item {
            val usedWh = if (state.usage24h.pts > 0) state.usage24h.whOut24 else dk.wo
            val usedTxt = if (usedWh >= 1000) "${JkProtocol.fmt(usedWh / 1000.0, 2)}kWh" else "${JkProtocol.fmt(usedWh, 0)}Wh"
            val row1 = listOf(
                Triple("SPREAD", "${JkProtocol.fmt(r.spreadMv / 1000.0, 3)}V", if (r.spreadMv >= s.driftCritMv) BadRed else if (r.spreadMv >= s.driftWarnMv) WarnAmber else GoodGreen),
                Triple("AVG CELL", "${JkProtocol.fmt(avg, 3)}V", InkMain),
                Triple("OVP MGN", "${JkProtocol.fmt(ovM, 0)}mV", if (ovM <= 0) BadRed else if (ovM < 3) WarnAmber else GoodGreen),
                Triple("UVP MGN", "${JkProtocol.fmt(uvM, 0)}mV", if (uvM <= 0) BadRed else if (uvM < 40) WarnAmber else GoodGreen),
            )
            val row2 = listOf(
                Triple("HEALTHY", "${r.cells.size - weakCells - badCells}/${r.cells.size}", if (badCells > 0) BadRed else if (weakCells > 0) WarnAmber else GoodGreen),
                Triple("SOH ($sohSource)", "$sohPctVal%", if (sohPctVal < 80) BadRed else if (sohPctVal < 90) WarnAmber else AccentAmber),
                Triple("CELL IR", irNow?.let { "${JkProtocol.fmt(it, 2)}mΩ" } ?: "$irSamples/3", if (irChg != null && irChg > 20) WarnAmber else InkMain),
                Triple("SOC GAP", "${signedVal(socGap, 0)}%", if (abs(socGap) >= 8) WarnAmber else GoodGreen),
            )
            val row3 = listOf(
                Triple("HI CELL", "C${r.highIndex + 1} ${JkProtocol.fmt(r.highV, 3)}", InfoBlue),
                Triple("LO CELL", "C${r.lowIndex + 1} ${JkProtocol.fmt(r.lowV, 3)}", WarnAmber),
                Triple("VOLT %", "${JkProtocol.fmt(vPctPack, 0)}% (${signedVal(vGapPct, 0)})", vPctCol),
                Triple("CYCLES", "$cycCount/$ratedCycles", InkMain),
            )
            val row4 = listOf(
                Triple("HI V%", "${JkProtocol.fmt(vPctHigh, 0)}% (${JkProtocol.fmt(s.ovp, 2)}V)", InfoBlue),
                Triple("LO V%", "${JkProtocol.fmt(vPctLow, 0)}% (${JkProtocol.fmt(s.uvp, 2)}V)", vPctCol),
                Triple("V EST AH", "${JkProtocol.fmt(vEstAh, 0)}/${s.capacityAh.toInt()}", AccentAmber),
                Triple("USED 24H", usedTxt, InkMain),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(row1, row2, row3, row4).forEach { cols ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        cols.forEach { (lbl, value, col) ->
                            MicroTile(lbl, value, valueColor = col, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // 3. Compact Cell Matrix: ALL 16 cells visible in 4 rows (or 8-col on wide tablets!)
        item {
            val mnV = (r.cells.minOrNull() ?: 0.0) - 0.005
            val mxV = (r.cells.maxOrNull() ?: 0.0) + 0.005
            val spanV = max(0.001, mxV - mnV)
            val halfCells = max(1, (r.cells.size + 1) / 2)
            PanelCard {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "CELL MATRIX (${r.cells.size}S)",
                            color = AccentAmber,
                            style = tightStyle(11.5f, 1.08f, 0.2f),
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Drift in V · T1 (1–$halfCells) / T2 (${min(r.cells.size, halfCells + 1)}–${r.cells.size}) · ▼dis ▲rec",
                            color = InkMuted,
                            style = tightStyle(10f, 1.08f, 0f),
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.cellDriftSec.values.any { it >= 1.0 }) {
                        SmallChipButton("Reset Drift", onClick = onResetDriftTimers)
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cols = if (maxWidth >= 600.dp) 8 else 4
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        state.cells.chunked(cols).forEach { rowCells ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                rowCells.forEach { c ->
                                    val cCol = sevColor(c.severity)
                                    val borderC = if (c.severity != Severity.OK) cCol
                                    else if (c.balRole.isNotEmpty()) AccentAmber else BorderCol
                                    val pct = ((c.voltage - mnV) / spanV).coerceIn(0.06, 1.0).toFloat()
                                    val arrow = when (c.balRole) { "BAL -" -> "▼"; "BAL +" -> "▲"; else -> "" }
                                    val isProbe1 = c.index < halfCells
                                    val cellTemp = if (isProbe1) r.temp1C else r.temp2C
                                    val probeTag = if (isProbe1) "T1" else "T2"
                                    val tempCol = if (cellTemp >= s.highTempC) BadRed else if (cellTemp >= s.highTempC - 8.0) WarnAmber else InkSoft
                                    val driftSec = state.cellDriftSec[c.index] ?: 0.0
                                    val isDriftingNow = abs(c.devMv) >= s.driftWarnMv
                                    val driftTimeCol = when {
                                        isDriftingNow && abs(c.devMv) >= s.driftCritMv -> BadRed
                                        isDriftingNow -> WarnAmber
                                        driftSec >= 1.0 -> InkSoft
                                        else -> InkMuted
                                    }
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .background(SubPanelBg, RoundedCornerShape(6.dp))
                                            .border(0.9.dp, borderC, RoundedCornerShape(6.dp))
                                            .padding(horizontal = 5.dp, vertical = 3.5.dp),
                                        verticalArrangement = Arrangement.spacedBy(1.dp),
                                    ) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text("C${c.index + 1}", color = InkSoft, style = tightStyle(10.5f, 1.05f, 0f), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                            Text(
                                                "${arrow}#${c.rank}",
                                                color = if (c.balRole == "BAL -") InfoBlue else if (c.balRole == "BAL +") GoodGreen else InkMuted,
                                                style = tightStyle(9.5f, 1.05f, 0f),
                                                fontFamily = FontFamily.Monospace,
                                            )
                                        }
                                        Text(
                                            JkProtocol.fmt(c.voltage, 3),
                                            color = InkMain,
                                            fontFamily = FontFamily.Monospace,
                                            style = tightStyle(14.5f, 1.05f, -0.2f),
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                        )
                                        Box(Modifier.fillMaxWidth().height(3.dp).background(TrackBg, RoundedCornerShape(2.dp))) {
                                            Box(
                                                Modifier
                                                    .fillMaxWidth(pct)
                                                    .height(3.dp)
                                                    .background(if (c.severity == Severity.OK) AccentAmber else cCol, RoundedCornerShape(2.dp)),
                                            )
                                        }
                                        Text(
                                            "${signedVal(c.devMv / 1000.0, 3)}V",
                                            color = if (c.severity != Severity.OK) cCol else InkSoft,
                                            style = tightStyle(10f, 1.05f, -0.1f),
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                        )
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                "$probeTag ${JkProtocol.fmt(cellTemp, 1)}°",
                                                color = tempCol,
                                                style = tightStyle(9.5f, 1.05f, -0.1f),
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                            )
                                            c.cellIrMohm?.let {
                                                Text(
                                                    "${JkProtocol.fmt(it, 1)}mΩ",
                                                    color = InkMuted,
                                                    style = tightStyle(9f, 1.05f, -0.1f),
                                                    fontFamily = FontFamily.Monospace,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                        Text(
                                            "D ${JkProtocol.formatDriftTime(driftSec)}",
                                            color = driftTimeCol,
                                            style = tightStyle(9.5f, 1.05f, -0.1f),
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (isDriftingNow) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                repeat(cols - rowCells.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }

        // 4. Compact Power Trend Chart + Inline Peak/Avg Stats
        item {
            val mxC = max(0.0, state.powerHistory.maxOrNull() ?: 0.0)
            val mxD = min(0.0, state.powerHistory.minOrNull() ?: 0.0)
            val avgP = if (state.powerHistory.isNotEmpty()) state.powerHistory.average() else 0.0
            val half = max(1, state.powerHistory.size / 2)
            val prevAvgP = if (state.powerHistory.isNotEmpty()) state.powerHistory.take(half).average() else 0.0
            val trend = if (avgP > prevAvgP + 15) "Rising" else if (avgP < prevAvgP - 15) "Falling" else "Steady"
            PanelCard {
                SectionHeader("Power trend", "$trend · +${mxC.toInt()} / ${mxD.toInt()}W · avg ${signedVal(avgP, 0)}W")
                PowerTrendChart(state.powerHistory)
            }
        }

        // 5. Unified Energy & Independent ∫I·dt + Consumption Projections + Device Identity Panel
        item {
            val a = state.actual
            val info = state.deviceInfo
            val isRemote = state.remoteMode == "viewer"
            PanelCard {
                SectionHeader(
                    "Energy, Projections & Identity",
                    if (isRemote) "Remote · ${JkProtocol.fmt(hrs, 1)}h" else a.lastCalLabel,
                )
                Text(
                    "ENERGY & INDEPENDENT ∫I·dt ENGINE",
                    color = InfoBlue,
                    style = tightStyle(10f, 1.05f, 0.25f),
                    fontWeight = FontWeight.Bold,
                )
                DensePairRow("Today Ah", "${JkProtocol.fmt(dk.ai, 1)}/${JkProtocol.fmt(dk.ao, 1)}", "Today kWh", "${JkProtocol.fmt(dk.wi / 1000.0, 2)}/${JkProtocol.fmt(dk.wo / 1000.0, 2)}")
                DensePairRow("Sess Ah", "${JkProtocol.fmt(state.sessionAhIn, 2)}/${JkProtocol.fmt(state.sessionAhOut, 2)}", "Eff today", if (dk.wi > 50) "${JkProtocol.fmt((dk.wo / dk.wi) * 100.0, 0)}%" else "–")
                DensePairRow("Peak W", "${JkProtocol.fmt(dk.pk, 0)}W", "Full Drawn", state.fullCycleDrawnAh?.let { "${JkProtocol.fmt(it, 1)}Ah" } ?: "–")
                DensePairRow("∫I·dt SOC", a.socPct?.let { "${JkProtocol.fmt(it, 1)}%" } ?: "–", "∫I·dt Rem", "${a.remAh?.let { JkProtocol.fmt(it, 1) } ?: "–"}/${JkProtocol.fmt(a.capEstAh, 0)}Ah", AccentAmber, InkMain)
                DensePairRow("Act In", "${JkProtocol.fmt(a.ahIn, 2)}Ah/${JkProtocol.fmt(a.whIn / 1000.0, 2)}k", "Act Out", "${JkProtocol.fmt(a.ahOut, 2)}Ah/${JkProtocol.fmt(a.whOut / 1000.0, 2)}k", GoodGreen, WarnAmber)
                DensePairRow(
                    "Net Bal", "${signedVal(a.netAh, 2)}Ah",
                    "Drift/BMS", a.driftVsBmsPct?.let { "${signedVal(it, 1)}%" } ?: "–",
                    InkMain, if (a.driftVsBmsPct != null && abs(a.driftVsBmsPct) >= 8) WarnAmber else GoodGreen,
                )
                if (!isRemote) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SmallChipButton("Anchor 100%") { onAnchorActual(100) }
                        SmallChipButton("Anchor 0%") { onAnchorActual(0) }
                        SmallChipButton("Reset", danger = true) { onResetActual() }
                        Spacer(Modifier.weight(1f))
                        Text("OCV ${a.ocvSocPct?.let { "${JkProtocol.fmt(it, 0)}%" } ?: "–"}", color = InkMuted, style = tightStyle(11f, 1.08f, 0f), fontFamily = FontFamily.Monospace)
                    }
                } else {
                    DensePairRow("Anchor", a.lastCalLabel.take(18), "OCV Ref", a.ocvSocPct?.let { "${JkProtocol.fmt(it, 0)}%" } ?: "–")
                }

                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(BorderCol))
                Spacer(Modifier.height(5.dp))

                Text(
                    "CONSUMPTION PROJECTIONS · ${JkProtocol.fmt(hrs, 1)}H LOGGED",
                    color = InfoBlue,
                    style = tightStyle(10f, 1.05f, 0.25f),
                    fontWeight = FontWeight.Bold,
                )
                DensePairRow("Per hour", "${JkProtocol.fmt(kWhPerHr * 1000.0, 0)}Wh/${JkProtocol.fmt(ahPerHr, 1)}A", "Per 24h", formatEnergyPair(kWh24, ah24))
                DensePairRow("Avg/day", formatEnergyPair(kDay, aDay), "Proj/wk", formatEnergyPair(kDay * 7, aDay * 7))
                DensePairRow("Proj/mo", formatEnergyPair(kDay * 30, aDay * 30), "Chg/day", formatEnergyPair(kInDay, aInDay))
                DensePairRow("Net/day", "${signedVal(kInDay - kDay, 2)} kWh", "Cover", if (kDay > 0.05) "${JkProtocol.fmt((kInDay / kDay) * 100.0, 0)}%" else "–")
                DensePairRow("Avg load", if (state.lifetime.disSec > 60) "${JkProtocol.fmt(state.lifetime.whOut / (state.lifetime.disSec / 3600.0), 0)}W" else "–", "Backup", backupHrs?.let { "${JkProtocol.fmt(it, 1)}h" } ?: "–")

                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(BorderCol))
                Spacer(Modifier.height(5.dp))

                Text(
                    "DEVICE, IDENTITY & LIFETIME · $cycCount/$ratedCycles CYC",
                    color = InfoBlue,
                    style = tightStyle(10f, 1.05f, 0.25f),
                    fontWeight = FontWeight.Bold,
                )
                DensePairRow("Cell ID", maker, "In svc", state.identity.installDate.ifBlank { "–" })
                DensePairRow("Uptime", formatDaysHours(r.runtimeSec), "Log time", formatHours(state.lifetime.connSec))
                DensePairRow("D/C/I", "${formatHours(state.lifetime.disSec)}/${formatHours(state.lifetime.chgSec)}/${formatHours(state.lifetime.idleSec)}", "Eq cyc", JkProtocol.fmt(eqCycles, 2))
                DensePairRow("Log kWh", "${JkProtocol.fmt(state.lifetime.whOut / 1000.0, 2)}/${JkProtocol.fmt(state.lifetime.whIn / 1000.0, 2)}", "Life %", "${JkProtocol.fmt((cycCount.toDouble() / ratedCycles) * 100.0, 1)}%")
                if (info != null) {
                    DensePairRow("BMS", info.name.ifBlank { "–" }, "Vendor", info.vendor.ifBlank { "–" })
                    DensePairRow("HW / SW", "${info.hw.ifBlank { "–" }}/${info.sw.ifBlank { "–" }}", "Pwr-on", "${info.powerOnCount}")
                    KvRow("Serial / Mfg", "${info.serial.ifBlank { "–" }} · ${info.manufactured.ifBlank { "–" }}")
                }
            }
        }

        // 7. Compact Limits, Load Bars, All Registers & Sense Wire Resistance
        item {
            val chgPct = if (r.currentA > 0) (r.currentA / max(1.0, s.maxChargeA) * 100.0).coerceAtMost(150.0) else 0.0
            val dsgPct = if (r.currentA < 0) (-r.currentA / max(1.0, s.maxDischargeA) * 100.0).coerceAtMost(150.0) else 0.0
            val alarms = JkProtocol.activeAlarms(r.errorMask)
            PanelCard {
                SectionHeader("Limits, Registers & Wire mΩ", s.canProto.take(18))
                LoadBar(
                    "Charge load", "${if (r.currentA > 0) JkProtocol.fmt(r.currentA, 1) else "0.0"} / ${s.maxChargeA.toInt()} A (${chgPct.toInt()}%)",
                    chgPct, if (chgPct >= 100) BadRed else if (chgPct >= 80) WarnAmber else GoodGreen,
                )
                LoadBar(
                    "Discharge load", "${if (r.currentA < 0) JkProtocol.fmt(-r.currentA, 1) else "0.0"} / ${s.maxDischargeA.toInt()} A (${dsgPct.toInt()}%)",
                    dsgPct, if (dsgPct >= 100) BadRed else if (dsgPct >= 80) WarnAmber else AccentAmber,
                )
                Spacer(Modifier.height(3.dp))
                DensePairRow("Pack OVP", "${JkProtocol.fmt(s.ovp * s.cellCount, 1)}V", "RCV/100%", "${JkProtocol.fmt(s.rcv * s.cellCount, 1)}/${JkProtocol.fmt(s.soc100 * s.cellCount, 1)}V")
                DensePairRow("OVP/RCV/R", "${JkProtocol.fmt(s.ovp, 2)}/${JkProtocol.fmt(s.rcv, 2)}/${JkProtocol.fmt(s.ovpr, 2)}", "UVP/R/Off", "${JkProtocol.fmt(s.uvp, 2)}/${JkProtocol.fmt(s.uvpr, 2)}/${JkProtocol.fmt(s.pwroff, 2)}")
                DensePairRow("Bal Δ/Top", "${(s.balDelta * 1000).toInt()}mV/${JkProtocol.fmt(s.topBal, 2)}V", "SCP", "${s.scpUs}µs/${s.scprS}s")
                DensePairRow("Temp C/D/M", "${s.chgOtp.toInt()}/${s.dsgOtp.toInt()}/${s.cmosOtp.toInt()}°C", "Pack/Sum", "${JkProtocol.fmt(r.packV, 2)}/${JkProtocol.fmt(r.cellSumV, 2)}V")
                DensePairRow(
                    "Throughput",
                    if (r.totalCapAh > 0 && r.totalCapAh < 1e7) {
                        if (r.totalCapAh >= 1000) "${JkProtocol.fmt(r.totalCapAh / 1000.0, 2)} kAh" else "${JkProtocol.fmt(r.totalCapAh, 0)} Ah"
                    } else "–",
                    "Alarms",
                    if (alarms.isEmpty()) "None" else "${alarms.size} active",
                    InkMain,
                    if (alarms.isEmpty()) GoodGreen else BadRed,
                )
                if (alarms.isNotEmpty()) {
                    Text(alarms.joinToString(" · "), color = BadRed, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "Wire mΩ: " + if (r.wireResMohm.any { it > 0 }) {
                        r.wireResMohm.mapIndexed { idx, v -> "C${idx + 1}:$v" }.joinToString(" ")
                    } else "all 0",
                    color = InkMuted,
                    fontFamily = FontFamily.Monospace,
                    style = tightStyle(11f, 1.08f, 0f),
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
        mutableStateOf("Enter resting V1, loaded V2, and step ΔI (A) to estimate pack & per-cell IR.")
    }

    val irDays = state.irDays.keys.sorted().mapNotNull { k ->
        val vals = JkProtocol.computeIrDayMedian(state.irDays, k) ?: return@mapNotNull null
        Triple(k, vals, state.irDays[k]?.samples?.size ?: 0)
    }
    val latestIr = when {
        state.remoteMode == "viewer" && state.remoteCellIr.any { it > 0.02 } ->
            Triple("Remote", state.remoteCellIr, state.remoteIrSamples)
        else -> irDays.lastOrNull()
    }
    val effStepA = min(state.settings.irStepA, 8.0).coerceAtLeast(5.0).toInt()
    val flagged = state.cells.count { it.severity != Severity.OK }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 14.dp),
    ) {
        item {
            PanelCard {
                SectionHeader(
                    "Per-cell diagnosis (${state.settings.cellCount}S)",
                    if (state.reading == null) "Waiting" else if (flagged > 0) "$flagged flagged" else "All healthy",
                )
                if (state.cells.isEmpty()) {
                    Text("Connect your JK BMS to evaluate cell drift, margins, and IR.", color = InkMuted, fontSize = 11.5.sp)
                } else {
                    state.cells.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            pair.forEach { c ->
                                val col = sevColor(c.severity)
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .background(if (c.severity == Severity.OK) SubPanelBg else col.copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                                        .border(0.9.dp, if (c.severity == Severity.OK) BorderCol else col.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 7.dp, vertical = 5.dp),
                                    verticalArrangement = Arrangement.spacedBy(1.5.dp),
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("C${c.index + 1} ${c.balRole}".trim(), color = InkMain, fontWeight = FontWeight.Bold, style = tightStyle(12.5f, 1.08f, 0f), fontFamily = FontFamily.Monospace)
                                        Text(c.label, color = col, style = tightStyle(10.5f, 1.08f, 0f), fontWeight = FontWeight.Bold)
                                    }
                                    val halfHealth = max(1, (state.cells.size + 1) / 2)
                                    val isP1 = c.index < halfHealth
                                    val tLabel = if (isP1) "T1" else "T2"
                                    val tVal = state.reading?.let { if (isP1) it.temp1C else it.temp2C }
                                    val dSec = state.cellDriftSec[c.index] ?: 0.0
                                    Text("${JkProtocol.fmt(c.voltage, 3)}V (${signedVal(c.devMv / 1000.0, 3)}V)", color = InkSoft, fontFamily = FontFamily.Monospace, style = tightStyle(11.5f, 1.08f, -0.1f))
                                    Text(
                                        "$tLabel ${tVal?.let { "${JkProtocol.fmt(it, 1)}°" } ?: "–"} · Drift ${JkProtocol.formatDriftTime(dSec)}",
                                        color = if (abs(c.devMv) >= state.settings.driftWarnMv) WarnAmber else InkMuted,
                                        fontFamily = FontFamily.Monospace,
                                        style = tightStyle(10.5f, 1.08f, -0.1f),
                                    )
                                    Text("IR ${c.cellIrMohm?.let { "${JkProtocol.fmt(it, 2)}mΩ (${JkProtocol.fmt(c.irRatio, 1)}x)" } ?: "–"}", color = InkMuted, fontFamily = FontFamily.Monospace, style = tightStyle(10.5f, 1.08f, 0f))
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }

        item {
            PanelCard {
                SectionHeader(
                    if (latestIr != null) "Per-cell IR (${latestIr.first.takeLast(6)})" else "Cell internal resistance",
                    if (latestIr != null) "${latestIr.third} steps" else "≥ ${effStepA}A",
                )
                if (latestIr != null) {
                    val vals = latestIr.second
                    val validSorted = vals.filter { it > 0.02 }.sorted()
                    val med = validSorted.getOrNull(validSorted.size / 2)?.takeIf { it > 0 } ?: 0.1
                    val mx = max(0.5, vals.maxOrNull() ?: 1.0)
                    vals.forEachIndexed { idx, raw ->
                        val v = max(0.0, raw)
                        val ratio = if (v > 0.02) v / med else 0.0
                        val col = if (ratio > 1.5) BadRed else if (ratio > 1.25) WarnAmber else AccentAmber
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("C${idx + 1}", color = InkMuted, fontFamily = FontFamily.Monospace, style = tightStyle(11.5f, 1.05f, 0f), modifier = Modifier.width(34.dp))
                            Box(Modifier.weight(1f).height(7.dp).background(TrackBg, RoundedCornerShape(3.dp))) {
                                Box(Modifier.fillMaxWidth((v / mx).coerceIn(0.04, 1.0).toFloat()).height(7.dp).background(col, RoundedCornerShape(3.dp)))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (v > 0.02) "${JkProtocol.fmt(v, 2)}mΩ" else "–", color = InkMain, fontFamily = FontFamily.Monospace, style = tightStyle(11.5f, 1.05f, 0f), modifier = Modifier.width(62.dp))
                            Text(if (ratio > 0.0) "${JkProtocol.fmt(ratio, 1)}x" else "–", color = col, fontFamily = FontFamily.Monospace, style = tightStyle(11.5f, 1.05f, 0f), modifier = Modifier.width(36.dp))
                        }
                    }
                } else {
                    Text(
                        "Switch a load ≥ $effStepA A on/off while connected. Median per-cell IR bars appear after 3 clean steps (supports ramp transitions).",
                        color = InkMuted, fontSize = 11.sp,
                    )
                }
            }
        }

        item {
            PanelCard {
                SectionHeader("Capacity tests", "${state.capTests.size} logged")
                if (state.capTests.isEmpty()) {
                    Text("Auto-logs after a full charge discharged to ${JkProtocol.fmt(state.settings.uvp + 0.03, 2)} V/cell.", color = InkMuted, fontSize = 11.sp)
                } else {
                    val df = SimpleDateFormat("MM-dd", Locale.US)
                    state.capTests.takeLast(10).reversed().forEach { ct ->
                        val soh = (ct.ah / max(1.0, state.settings.capacityAh)) * 100.0
                        KvRow(df.format(Date(ct.timestampMs)), "${JkProtocol.fmt(ct.ah, 1)}Ah (${JkProtocol.fmt(soh, 0)}%) · ${JkProtocol.fmt(-ct.avgCurrentA, 1)}A · ${JkProtocol.fmt(ct.avgTempC, 0)}°C", AccentAmber)
                    }
                }
            }
        }

        item {
            PanelCard {
                SectionHeader("Manual IR pulse calculator")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    OutlinedTextField(value = v1, onValueChange = { v1 = it }, label = { Text("V1", fontSize = 11.sp) }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = v2, onValueChange = { v2 = it }, label = { Text("V2", fontSize = 11.sp) }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = di, onValueChange = { di = it }, label = { Text("ΔI (A)", fontSize = 11.sp) }, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        val a = v1.toDoubleOrNull(); val b = v2.toDoubleOrNull(); val step = di.toDoubleOrNull()
                        if (a == null || b == null || step == null || step == 0.0) {
                            calcOut = "Enter valid numbers for V1, V2, and ΔI."
                        } else {
                            val dv = abs(a - b)
                            val packMohm = (dv / abs(step)) * 1000.0
                            val cellMohm = packMohm / max(1, state.settings.cellCount)
                            calcOut = "ΔV ${JkProtocol.fmt(dv, 3)}V | ΔI ${JkProtocol.fmt(abs(step), 1)}A → Pack ${JkProtocol.fmt(packMohm, 2)} mΩ | Cell ${JkProtocol.fmt(cellMohm, 2)} mΩ"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                    modifier = Modifier.fillMaxWidth().height(36.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    Text("Calculate IR", color = Color(0xFF0A0B0E), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    calcOut, color = InkSoft, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                    modifier = Modifier.fillMaxWidth().background(SubPanelBg, RoundedCornerShape(6.dp)).border(0.8.dp, BorderCol, RoundedCornerShape(6.dp)).padding(7.dp),
                )
            }
        }
    }
}

@Composable
fun RemoteTab(
    state: BmsUiState,
    onStartRemoteHost: () -> Unit,
    onStartRemoteWatch: (String) -> Unit,
    onStopRemote: () -> Unit,
    onCopyRemoteCode: (String) -> Unit,
    onShareRemoteLink: (String) -> Unit,
    onSetRemoteInterval: (Int) -> Unit,
    onTestRemote: () -> Unit,
    onToggleRemoteHourly: (Boolean) -> Unit,
    onSendRemoteHourlyNow: () -> Unit,
    onGoLive: () -> Unit,
) {
    var watchInput by remember(state.remoteWatchId) { mutableStateOf(state.remoteWatchId) }
    val lastSyncLabel = if (state.remoteLastSyncMs > 0L) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(state.remoteLastSyncMs))
    } else "Never"

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            PanelCard(borderColor = if (state.remoteMode != "off") InfoBlue.copy(alpha = 0.7f) else BorderCol) {
                SectionHeader("Remote Monitoring (Cloud Sync)", "${state.remoteMode.uppercase()} · ${state.remoteStatus}")
                DensePairRow(
                    "Mode",
                    when (state.remoteMode) {
                        "host" -> "Host (Broadcasting)"
                        "viewer" -> "Viewer (Watching)"
                        else -> "Off"
                    },
                    "Last sync",
                    lastSyncLabel,
                    if (state.remoteMode == "host") GoodGreen else if (state.remoteMode == "viewer") InfoBlue else InkMuted,
                    InkSoft,
                )
                if (state.remoteHostPlatform.isNotBlank() && state.remoteMode == "viewer") {
                    DensePairRow("Host device", state.deviceName.ifBlank { "JK BMS" }, "Platform", state.remoteHostPlatform.uppercase())
                }
                if (state.remoteDiag.isNotBlank()) {
                    DensePairRow("Cloud check", state.remoteDiag, "Seq", if (state.remoteSeq > 0L) "#${state.remoteSeq}" else "–", InfoBlue, InkSoft)
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Refresh:", color = InkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    listOf(2, 5, 10).forEach { sec ->
                        SmallChipButton("${sec}s", active = state.remoteIntervalSec == sec) { onSetRemoteInterval(sec) }
                    }
                    Spacer(Modifier.weight(1f))
                    SmallChipButton("Test Cloud", active = false, onClick = onTestRemote)
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    "2s gives the fastest live updates. Use 5s or 10s if running continuously all day to conserve daily cloud quota.",
                    color = InkMuted,
                    fontSize = 10.5.sp,
                )
                if (state.remoteMode == "viewer" && state.reading != null) {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onGoLive,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                        modifier = Modifier.fillMaxWidth().height(36.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        Text("Open Live Remote Telemetry", color = Color(0xFF0A0B0E), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            PanelCard(borderColor = if (state.remoteMode == "host") GoodGreen.copy(alpha = 0.65f) else BorderCol) {
                SectionHeader("Host Mode (Broadcast This Phone)", if (state.remoteMode == "host") state.remoteStatus else "Idle")
                Text(
                    "When connected to your JK BMS via Bluetooth, start Host Mode to publish live data, Energy / Projections / Identity details, and inverter readings to the cloud.",
                    color = InkMuted,
                    fontSize = 11.5.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.remoteMode == "host") {
                        SmallChipButton("Stop Hosting", danger = true, onClick = onStopRemote)
                        SmallChipButton("Copy Code", active = true) { onCopyRemoteCode(state.remoteHostId) }
                        SmallChipButton("Share Link", active = true) { onShareRemoteLink(state.remoteHostId) }
                    } else {
                        Button(
                            onClick = onStartRemoteHost,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                            modifier = Modifier.weight(1f).height(36.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            Text("Host This BMS", color = Color(0xFF0A0B0E), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
                if (state.remoteHostId.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Pairing Code: ${state.remoteHostId}",
                        color = AccentAmber,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        item {
            PanelCard(borderColor = if (state.remoteMode == "viewer") InfoBlue.copy(alpha = 0.65f) else BorderCol) {
                SectionHeader("Watch Mode (Another Phone)", if (state.remoteMode == "viewer") state.remoteStatus else "Ready")
                Text(
                    "Paste the pairing code or full watch link from the Host phone. If you see 404, verify Host Mode says LIVE with the exact same code.",
                    color = InkMuted,
                    fontSize = 11.5.sp,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = watchInput,
                    onValueChange = { watchInput = it.trim() },
                    label = { Text("Pairing code (jk-...) or watch link", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { onStartRemoteWatch(watchInput) },
                        colors = ButtonDefaults.buttonColors(containerColor = InfoBlue),
                        modifier = Modifier.weight(1f).height(36.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        Text("Watch Live", color = Color(0xFF0A0B0E), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    if (state.remoteMode == "viewer") {
                        SmallChipButton("Stop", danger = true, onClick = onStopRemote)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val nextHourlyMin = if (state.remoteHourlyNotifEnabled && state.remoteLastHourlyNotifMs > 0L) {
                    max(0L, (state.remoteLastHourlyNotifMs + 3_600_000L - System.currentTimeMillis() + 59_999L) / 60_000L)
                } else 60L
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallChipButton(
                        if (state.remoteHourlyNotifEnabled) "1h Report ON" else "1h Report OFF",
                        active = state.remoteHourlyNotifEnabled,
                    ) { onToggleRemoteHourly(!state.remoteHourlyNotifEnabled) }
                    if (state.reading != null) {
                        SmallChipButton("Send Now", onClick = onSendRemoteHourlyNow)
                    }
                    Spacer(Modifier.weight(1f))
                    if (state.remoteHourlyNotifEnabled && state.remoteMode == "viewer") {
                        Text(
                            "Next ${nextHourlyMin}m",
                            color = InfoBlue,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "Pushes a full summary notification (SOC, V, A, W, SoH, V Est Ah, cells, temps, IR & inverter) every 1 hour on remote devices.",
                    color = InkMuted,
                    fontSize = 10.sp,
                )
            }
        }
    }
}

