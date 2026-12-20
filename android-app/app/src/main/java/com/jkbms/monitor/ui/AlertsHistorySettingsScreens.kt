package com.jkbms.monitor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.BatteryIdentity
import com.jkbms.monitor.bms.BmsSettings
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.CHEM_PRESETS
import com.jkbms.monitor.bms.JkProtocol
import com.jkbms.monitor.bms.NotifySettings
import com.jkbms.monitor.bms.Severity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AlertsTab(
    state: BmsUiState,
    onUpdateNotify: (NotifySettings) -> Unit,
    onTestAlert: () -> Unit,
    onAcknowledge: (String) -> Unit,
    onClearHistory: () -> Unit,
) {
    val df = remember { SimpleDateFormat("MMM d HH:mm:ss", Locale.getDefault()) }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 14.dp),
    ) {
        item {
            PanelCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Battery protection notifications", color = InkMain, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("High-priority Android alerts + Telegram/WhatsApp", color = InkMuted, fontSize = 11.sp)
                    }
                    Button(
                        onClick = onTestAlert,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                    ) {
                        Text("Test Alert", color = Color(0xFF0A0B0E), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("System push alerts", color = InkMain, fontSize = 13.sp)
                        Text("Popup notifications for OVP, UVP, temp, disconnect", color = InkMuted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = state.notify.systemNotify,
                        onCheckedChange = { onUpdateNotify(state.notify.copy(systemNotify = it)) },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Audible warning chime", color = InkMain, fontSize = 13.sp)
                        Text("Alarm tone on critical protection events", color = InkMuted, fontSize = 11.sp)
                    }
                    Switch(
                        checked = state.notify.soundAlert,
                        onCheckedChange = { onUpdateNotify(state.notify.copy(soundAlert = it)) },
                    )
                }
            }
        }

        item {
            PanelCard {
                SectionHeader(
                    "Active protection warnings",
                    if (state.reading == null) "Waiting" else if (state.warnings.isEmpty()) "All safe" else "${state.warnings.size} active",
                )
                if (state.reading == null) {
                    Text(
                        "Connect your JK BMS to monitor all 16 hardware alarm registers plus custom OVP, UVP, drift, current, temperature, and low SOC checks.",
                        color = InkMuted, fontSize = 12.sp,
                    )
                } else if (state.warnings.isEmpty()) {
                    Text(
                        "✓ No active battery protection warnings. All monitored thresholds are within safe limits.",
                        color = GoodGreen, fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GoodGreen.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                            .border(1.dp, GoodGreen.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                            .padding(10.dp),
                    )
                } else {
                    state.warnings.forEach { w ->
                        val col = sevColor(w.severity)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(col.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                                .border(1.dp, col.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(w.title, color = col, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text(w.detail, color = InkSoft, fontSize = 11.sp)
                            }
                            Text(w.code, color = InkMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Notification history (${state.alertHistory.size})", color = InkMain, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                if (state.alertHistory.isNotEmpty()) {
                    SmallChipButton("Clear", danger = true, onClick = onClearHistory)
                }
            }
        }

        if (state.alertHistory.isEmpty()) {
            item {
                PanelCard {
                    Text("No alerts recorded yet. Tap Test Alert above to verify notifications and sound.", color = InkMuted, fontSize = 12.sp)
                }
            }
        } else {
            items(state.alertHistory, key = { it.id }) { a ->
                val col = sevColor(a.severity)
                PanelCard(borderColor = if (a.severity == Severity.CRITICAL) BadRed.copy(alpha = 0.6f) else BorderCol) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                "${if (a.severity == Severity.CRITICAL) "Critical" else if (a.severity == Severity.WARN) "Warning" else "Info"} · ${df.format(Date(a.timestampMs))}${if (a.acknowledged) " · Ack" else ""}",
                                color = col, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                            )
                            Text(a.title, color = InkMain, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(a.detail, color = InkMuted, fontSize = 11.sp)
                        }
                        if (!a.acknowledged) {
                            SmallChipButton("Ack") { onAcknowledge(a.id) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryTab(
    state: BmsUiState,
    onExportCsv: () -> Unit,
    onClearDays: () -> Unit,
) {
    val dayKeys = state.days.keys.sortedDescending()
    val df = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 14.dp),
    ) {
        item {
            PanelCard {
                SectionHeader("Daily energy and IR history", "${dayKeys.size} day(s)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallChipButton("Export CSV", active = true, onClick = onExportCsv)
                    if (dayKeys.isNotEmpty()) SmallChipButton("Clear days", danger = true, onClick = onClearDays)
                }
                Spacer(Modifier.height(10.dp))
                if (dayKeys.isEmpty()) {
                    Text("No daily records yet. Connected live telemetry logs energy, cell spread, peak W, IR, and temperature.", color = InkMuted, fontSize = 12.sp)
                } else {
                    dayKeys.forEach { k ->
                        val d = state.days[k] ?: return@forEach
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(SubPanelBg, RoundedCornerShape(8.dp))
                                .border(1.dp, BorderCol, RoundedCornerShape(8.dp))
                                .padding(10.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(k, color = InkMain, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text("Peak ${JkProtocol.fmt(d.pk, 0)} W · ${JkProtocol.fmt(d.tm, 0)} °C", color = AccentTeal, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            }
                            Text(
                                "Ah ${JkProtocol.fmt(d.ai, 0)}/${JkProtocol.fmt(d.ao, 0)} · kWh ${JkProtocol.fmt(d.wi / 1000.0, 2)}/${JkProtocol.fmt(d.wo / 1000.0, 2)}",
                                color = InkSoft, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                            )
                            Text(
                                "Max Δ ${JkProtocol.fmt(d.sp, 0)} mV · Max IR ${if (d.irMax > 0) "${JkProtocol.fmt(d.irMax, 2)} mΩ" else "–"} · Samples ${d.n}",
                                color = InkMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }

        item {
            PanelCard {
                SectionHeader("Recent log samples (30s interval)", "${state.logSamples.size} pts")
                if (state.logSamples.isEmpty()) {
                    Text("No samples saved yet. Readings are recorded automatically every 30 seconds.", color = InkMuted, fontSize = 12.sp)
                } else {
                    state.logSamples.takeLast(40).reversed().forEach { s ->
                        KvRow(
                            df.format(Date(s.epochSec * 1000L)),
                            "${JkProtocol.fmt(s.packV, 2)}V ${JkProtocol.fmt(s.currentA, 1)}A · ${s.socPct}% · ${JkProtocol.fmt(s.temp1C, 0)}°C",
                            AccentTeal,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsTab(
    state: BmsUiState,
    onSaveSettings: (BmsSettings) -> Unit,
    onSaveNotify: (NotifySettings) -> Unit,
    onSaveIdentity: (BatteryIdentity) -> Unit,
    onTestAlert: () -> Unit,
    onSendReportNow: () -> Unit,
    onCopyCfWorker: () -> Unit,
    onExportJson: () -> Unit,
    onExportCsv: () -> Unit,
    onClearLog: () -> Unit,
) {
    // Identity state
    var brand by remember(state.identity) { mutableStateOf(state.identity.brand) }
    var model by remember(state.identity) { mutableStateOf(state.identity.model) }
    var batch by remember(state.identity) { mutableStateOf(state.identity.batch) }
    var installDate by remember(state.identity) { mutableStateOf(state.identity.installDate) }
    var ratedCycles by remember(state.identity) { mutableStateOf(state.identity.ratedCycles.toString()) }

    // BMS thresholds state
    var cells by remember(state.settings) { mutableStateOf(state.settings.cellCount.toString()) }
    var cap by remember(state.settings) { mutableStateOf(state.settings.capacityAh.toString()) }
    var ovp by remember(state.settings) { mutableStateOf(state.settings.ovp.toString()) }
    var ovpr by remember(state.settings) { mutableStateOf(state.settings.ovpr.toString()) }
    var uvp by remember(state.settings) { mutableStateOf(state.settings.uvp.toString()) }
    var uvpr by remember(state.settings) { mutableStateOf(state.settings.uvpr.toString()) }
    var rcv by remember(state.settings) { mutableStateOf(state.settings.rcv.toString()) }
    var rfv by remember(state.settings) { mutableStateOf(state.settings.rfv.toString()) }
    var maxChg by remember(state.settings) { mutableStateOf(state.settings.maxChargeA.toString()) }
    var maxDsg by remember(state.settings) { mutableStateOf(state.settings.maxDischargeA.toString()) }
    var irStep by remember(state.settings) { mutableStateOf(state.settings.irStepA.toString()) }
    var driftWarn by remember(state.settings) { mutableStateOf(state.settings.driftWarnMv.toString()) }
    var driftCrit by remember(state.settings) { mutableStateOf(state.settings.driftCritMv.toString()) }
    var lowSoc by remember(state.settings) { mutableStateOf(state.settings.lowSocPct.toString()) }
    var highTemp by remember(state.settings) { mutableStateOf(state.settings.highTempC.toString()) }
    var flipCurrent by remember(state.settings) { mutableStateOf(state.settings.flipCurrent) }
    var layout by remember(state.settings) { mutableStateOf(state.settings.layout) }

    // Notify state
    var mode by remember(state.notify) { mutableStateOf(state.notify.mode) }
    var interval by remember(state.notify) { mutableStateOf(state.notify.intervalMin.toString()) }
    var tgToken by remember(state.notify) { mutableStateOf(state.notify.tgToken) }
    var tgChatId by remember(state.notify) { mutableStateOf(state.notify.tgChatId) }
    var proxyPreset by remember(state.notify) { mutableStateOf(state.notify.proxyPreset) }
    var tgProxyUrl by remember(state.notify) { mutableStateOf(state.notify.tgProxyUrl) }
    var phone by remember(state.notify) { mutableStateOf(state.notify.phone) }
    var callMeBotKey by remember(state.notify) { mutableStateOf(state.notify.callMeBotKey) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        // 1. Chemistry Presets
        item {
            PanelCard {
                SectionHeader("Chemistry presets", "Quick setup")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CHEM_PRESETS.forEach { p ->
                        SmallChipButton(p.label, active = state.settings.cellCount == p.cellCount && state.settings.ovp == p.ovp) {
                            cells = p.cellCount.toString()
                            ovp = p.ovp.toString()
                            uvp = p.uvp.toString()
                            onSaveSettings(state.settings.copy(cellCount = p.cellCount, ovp = p.ovp, uvp = p.uvp))
                        }
                    }
                }
            }
        }

        // 2. Battery Identity
        item {
            PanelCard {
                SectionHeader("Battery identity", "Stored locally")
                OutlinedTextField(value = brand, onValueChange = { brand = it }, label = { Text("Cell maker (e.g. EVE, CATL)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Cell model (e.g. LF304)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = batch, onValueChange = { batch = it }, label = { Text("Batch / serial (optional)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = installDate, onValueChange = { installDate = it }, label = { Text("Installed date (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = ratedCycles, onValueChange = { ratedCycles = it }, label = { Text("Rated cycle life") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        onSaveIdentity(
                            BatteryIdentity(brand.trim(), model.trim(), batch.trim(), installDate.trim(), ratedCycles.toIntOrNull() ?: 6000),
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save battery identity", color = Color(0xFF0A0B0E), fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 3. Battery & Protection Thresholds
        item {
            PanelCard {
                SectionHeader("Battery & warning thresholds", "Read-only limits")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to "Auto", "32" to "32S", "24" to "24S").forEach { (k, lbl) ->
                        SmallChipButton("Layout: $lbl", active = layout == k) { layout = k }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Flip current polarity (+/-)", color = InkSoft, fontSize = 12.sp)
                    Switch(checked = flipCurrent, onCheckedChange = { flipCurrent = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = cells, onValueChange = { cells = it }, label = { Text("Cells (S)") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = cap, onValueChange = { cap = it }, label = { Text("Cap (Ah)") }, modifier = Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = ovp, onValueChange = { ovp = it }, label = { Text("OVP (V)") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = ovpr, onValueChange = { ovpr = it }, label = { Text("OVPR (V)") }, modifier = Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = uvp, onValueChange = { uvp = it }, label = { Text("UVP (V)") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = uvpr, onValueChange = { uvpr = it }, label = { Text("UVPR (V)") }, modifier = Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = rcv, onValueChange = { rcv = it }, label = { Text("RCV (V)") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = rfv, onValueChange = { rfv = it }, label = { Text("RFV (V)") }, modifier = Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = maxChg, onValueChange = { maxChg = it }, label = { Text("Max Chg (A)") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = maxDsg, onValueChange = { maxDsg = it }, label = { Text("Max Dsg (A)") }, modifier = Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = driftWarn, onValueChange = { driftWarn = it }, label = { Text("Drift Watch mV") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = driftCrit, onValueChange = { driftCrit = it }, label = { Text("Drift Alert mV") }, modifier = Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = lowSoc, onValueChange = { lowSoc = it }, label = { Text("Low SOC %") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = highTemp, onValueChange = { highTemp = it }, label = { Text("High °C") }, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = irStep, onValueChange = { irStep = it }, label = { Text("IR step threshold (A)") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        onSaveSettings(
                            state.settings.copy(
                                cellCount = cells.toIntOrNull()?.coerceIn(1, 32) ?: state.settings.cellCount,
                                capacityAh = cap.toDoubleOrNull() ?: state.settings.capacityAh,
                                ovp = ovp.toDoubleOrNull() ?: state.settings.ovp,
                                ovpr = ovpr.toDoubleOrNull() ?: state.settings.ovpr,
                                uvp = uvp.toDoubleOrNull() ?: state.settings.uvp,
                                uvpr = uvpr.toDoubleOrNull() ?: state.settings.uvpr,
                                rcv = rcv.toDoubleOrNull() ?: state.settings.rcv,
                                rfv = rfv.toDoubleOrNull() ?: state.settings.rfv,
                                maxChargeA = maxChg.toDoubleOrNull() ?: state.settings.maxChargeA,
                                maxDischargeA = maxDsg.toDoubleOrNull() ?: state.settings.maxDischargeA,
                                driftWarnMv = driftWarn.toDoubleOrNull() ?: state.settings.driftWarnMv,
                                driftCritMv = driftCrit.toDoubleOrNull() ?: state.settings.driftCritMv,
                                lowSocPct = lowSoc.toIntOrNull()?.coerceIn(1, 50) ?: state.settings.lowSocPct,
                                highTempC = highTemp.toDoubleOrNull() ?: state.settings.highTempC,
                                irStepA = irStep.toDoubleOrNull() ?: state.settings.irStepA,
                                flipCurrent = flipCurrent,
                                layout = layout,
                            ),
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save thresholds", color = Color(0xFF0A0B0E), fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 4. Remote Alerts (Telegram Proxy Router + WhatsApp Failover)
        item {
            PanelCard {
                SectionHeader("Remote alerts (Telegram & WhatsApp)", state.nextReportLabel)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("none" to "Off", "tg" to "Telegram", "both" to "TG + WA", "wa" to "WhatsApp").forEach { (k, lbl) ->
                        SmallChipButton(lbl, active = mode == k) { mode = k }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = interval, onValueChange = { interval = it }, label = { Text("Report interval (minutes)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = tgToken, onValueChange = { tgToken = it.trim() },
                    label = { Text("Telegram Bot Token") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(value = tgChatId, onValueChange = { tgChatId = it.trim() }, label = { Text("Telegram Chat ID") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("smart_pk" to "Auto", "custom_cf" to "CF Worker", "corsproxy" to "corsproxy", "allorigins" to "allorigins", "direct" to "Direct")
                        .forEach { (k, lbl) -> SmallChipButton(lbl, active = proxyPreset == k) { proxyPreset = k } }
                }
                OutlinedTextField(value = tgProxyUrl, onValueChange = { tgProxyUrl = it.trim() }, label = { Text("Custom CF Worker URL") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = phone, onValueChange = { phone = it.trim() }, label = { Text("WhatsApp phone (+cc...)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = callMeBotKey, onValueChange = { callMeBotKey = it.trim() },
                    label = { Text("CallMeBot API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        onSaveNotify(
                            state.notify.copy(
                                mode = mode,
                                intervalMin = interval.toIntOrNull()?.coerceAtLeast(1) ?: 30,
                                tgToken = tgToken, tgChatId = tgChatId,
                                proxyPreset = proxyPreset, tgProxyUrl = tgProxyUrl,
                                phone = phone, callMeBotKey = callMeBotKey,
                            ),
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save alert settings", color = Color(0xFF0A0B0E), fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onTestAlert, modifier = Modifier.weight(1f)) { Text("Test Proxy", color = InkMain, fontSize = 11.sp) }
                    OutlinedButton(onClick = onSendReportNow, modifier = Modifier.weight(1f)) { Text("Send Now", color = InkMain, fontSize = 11.sp) }
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SmallChipButton("Copy CF Worker code", onClick = onCopyCfWorker)
                    Text(state.reportStatus, color = InkMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    state.diagLines.joinToString("\n"),
                    color = InkSoft, fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SubPanelBg, RoundedCornerShape(8.dp))
                        .border(1.dp, BorderCol, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                )
            }
        }

        // 5. Export & Raw 300-byte BMS Frame
        item {
            PanelCard {
                SectionHeader("Backup & raw frame capture", "${state.logSamples.size} pts · ${state.irEvents} IR")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallChipButton("Share CSV", active = true, onClick = onExportCsv)
                    SmallChipButton("Share JSON", onClick = onExportJson)
                    SmallChipButton("Clear log", danger = true, onClick = onClearLog)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    state.rawHex,
                    color = InkMuted, fontFamily = FontFamily.Monospace, fontSize = 9.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SubPanelBg, RoundedCornerShape(8.dp))
                        .border(1.dp, BorderCol, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                )
            }
        }
    }
}

@Composable
fun AodOverlay(state: BmsUiState, onDismiss: () -> Unit) {
    val r = state.reading
    val col = sevColor(state.severity)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { onDismiss() }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (r == null) {
            Text("Waiting for JK BMS…\nTap anywhere to exit", color = InkMuted, fontSize = 16.sp)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "${r.socPct}%",
                    color = col,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 84.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${JkProtocol.fmt(r.packV, 2)} V  ·  ${signedVal(r.currentA, 1)} A",
                    color = InkMain,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                val vLow = state.settings.uvp * state.settings.cellCount
                val vHigh = state.settings.ovp * state.settings.cellCount
                val vPct = JkProtocol.voltageSocPct(r.packV, vLow, vHigh)
                Text(
                    "${signedVal(r.powerW, 0)} W  ·  Δ${JkProtocol.fmt(r.spreadMv, 0)} mV  ·  ${JkProtocol.fmt(r.maxTempC, 1)} °C",
                    color = InkSoft,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp,
                )
                Text(
                    "Volt %: ${JkProtocol.fmt(vPct, 0)}% (${JkProtocol.fmt(vLow, 1)}–${JkProtocol.fmt(vHigh, 1)}V)",
                    color = InfoBlue,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                )
                Text(
                    "${r.stateLabel} · ${state.etaText}",
                    color = InkMuted,
                    fontSize = 13.sp,
                )
                if (state.warnings.isNotEmpty()) {
                    Text(
                        "${state.warnings.size} warning(s): ${state.warnings.first().title}",
                        color = col,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(24.dp))
                Text("Tap anywhere to exit Always-On View", color = InkMuted.copy(alpha = 0.6f), fontSize = 11.sp)
            }
        }
    }
}
