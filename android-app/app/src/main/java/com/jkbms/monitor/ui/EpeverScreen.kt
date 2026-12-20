package com.jkbms.monitor.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.EpeverProtocol
import com.jkbms.monitor.bms.EpeverReading
import com.jkbms.monitor.bms.EpeverUiState
import kotlin.math.max

@Composable
fun EpeverTab(
    state: EpeverUiState,
    onSelectTransport: (String) -> Unit,
    onConnectWifi: (String, Int, String) -> Unit,
    onScanWifiLan: () -> Unit,
    onToggleWakeInit: (Boolean) -> Unit,
    onStartBleScan: () -> Unit,
    onConnectBle: (String, String) -> Unit,
    onDisconnect: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onSelectSlave: (Int) -> Unit,
) {
    var hostInput by remember { mutableStateOf(state.wifiHost) }
    var portInput by remember { mutableStateOf(state.wifiPort.toString()) }
    var showSetup by remember { mutableStateOf(state.reading == null || state.connState != "Connected") }

    LaunchedEffect(state.wifiHost) {
        if (hostInput != state.wifiHost && (state.connState == "Connected" || state.foundWifiEndpoints.isNotEmpty())) {
            hostInput = state.wifiHost
        }
    }
    LaunchedEffect(state.wifiPort) {
        val pStr = state.wifiPort.toString()
        if (portInput != pStr && (state.connState == "Connected" || state.foundWifiEndpoints.isNotEmpty())) {
            portInput = pStr
        }
    }

    val isConnected = state.connState == "Connected"
    val stColor = when {
        isConnected && state.lastRxAgeSec > 12L -> WarnAmber
        isConnected -> GoodGreen
        state.connState in listOf("Connecting", "Retrying", "Scanning") || state.isScanningWifi -> WarnAmber
        state.connState == "Failed" -> BadRed
        else -> InkMuted
    }
    val r = state.reading

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        // 1) Compact Status + Live Diagnostic Banner (always visible at top!)
        item {
            PanelCard(borderColor = if (isConnected) GoodGreen.copy(alpha = 0.45f) else stColor.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(modifier = Modifier.size(9.dp).background(stColor, CircleShape))
                        Column {
                            Text(
                                "SOLAR GUARDIAN · EPEVER · RO",
                                color = InkMain,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val agePart = if (state.lastRxAgeSec >= 0L) " · ${state.lastRxAgeSec}s" else ""
                            val detPart = if (state.detectedProfile.isNotBlank()) {
                                " · ${state.detectedProfile} #${state.detectedSlaveId}"
                            } else ""
                            Text(
                                "${state.connState.uppercase()}$agePart$detPart · OK ${state.framesOk}/ERR ${state.framesBad}",
                                color = stColor,
                                fontSize = 9.3.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        SmallChipButton(
                            text = if (showSetup) "Hide" else "Setup",
                            active = showSetup,
                            onClick = { showSetup = !showSetup },
                        )
                        if (isConnected || state.connState == "Connecting" || state.connState == "Retrying") {
                            SmallChipButton(
                                text = "Disc",
                                danger = true,
                                onClick = onDisconnect,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(5.dp))
                Text(
                    state.statusNote,
                    color = if (isConnected) InkSoft else stColor,
                    fontSize = 10.sp,
                    lineHeight = 13.5.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SubPanelBg, RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                )

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val wifiActive = state.transport == "wifi"
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (wifiActive) AccentAmber.copy(alpha = 0.2f) else SubPanelBg,
                                RoundedCornerShape(7.dp),
                            )
                            .border(1.dp, if (wifiActive) AccentAmber else BorderCol, RoundedCornerShape(7.dp))
                            .clickable { onSelectTransport("wifi"); showSetup = true }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "WiFi (TCP)",
                            color = if (wifiActive) AccentAmber else InkSoft,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    val bleActive = state.transport == "ble"
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (bleActive) InfoBlue.copy(alpha = 0.2f) else SubPanelBg,
                                RoundedCornerShape(7.dp),
                            )
                            .border(1.dp, if (bleActive) InfoBlue else BorderCol, RoundedCornerShape(7.dp))
                            .clickable { onSelectTransport("ble"); showSetup = true }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Bluetooth (BLE)",
                            color = if (bleActive) InfoBlue else InkSoft,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // 2) Solar Guardian-Style Animated Power Flow Diagram
        item {
            PanelCard {
                SectionHeader("Power Flow", r?.chargingStage ?: "Standby")
                SolarGuardianFlowDiagram(reading = r)
            }
        }

        // 3) Solar Guardian Energy Yield Summary Strip (Today / Total PV & Load)
        item {
            PanelCard {
                SectionHeader("Energy Yield (0x3300)", if (r?.todayBatMaxV != null) "Bat ${EpeverProtocol.fmtOpt(r.todayBatMinV, 1)}–${EpeverProtocol.fmtOpt(r.todayBatMaxV, 1)}V" else "Daily / Total")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    MicroTile("TODAY PV", EpeverProtocol.fmtOpt(r?.todayGenKwh, 2, "kWh"), valueColor = AccentAmber, modifier = Modifier.weight(1f))
                    MicroTile("TOTAL PV", EpeverProtocol.fmtOpt(r?.totalGenKwh, 1, "kWh"), valueColor = GoodGreen, modifier = Modifier.weight(1f))
                    MicroTile("TODAY LD", EpeverProtocol.fmtOpt(r?.todayConsumedKwh, 2, "kWh"), valueColor = WarnAmber, modifier = Modifier.weight(1f))
                    MicroTile("TOTAL LD", EpeverProtocol.fmtOpt(r?.totalConsumedKwh, 1, "kWh"), valueColor = InfoBlue, modifier = Modifier.weight(1f))
                }
            }
        }

        // 4) Collapsible Connection Setup Panel
        if (showSetup) {
            item {
                PanelCard {
                    if (state.transport == "wifi") {
                        SectionHeader("WiFi Auto-Find & TCP", state.wifiProto.uppercase())
                        Button(
                            onClick = onScanWifiLan,
                            enabled = !state.isScanningWifi,
                            colors = ButtonDefaults.buttonColors(containerColor = InfoBlue),
                            modifier = Modifier.fillMaxWidth().height(36.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text(
                                if (state.isScanningWifi) "Scanning WiFi LAN (9999/8899/8088/502)…" else "Auto Find EPEVER on WiFi",
                                color = Color(0xFF0A0B0E),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        if (state.foundWifiEndpoints.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            state.foundWifiEndpoints.forEach { ep ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .background(SubPanelBg, RoundedCornerShape(6.dp))
                                        .border(0.9.dp, GoodGreen.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                                        .clickable {
                                            hostInput = ep.host
                                            portInput = ep.port.toString()
                                            onConnectWifi(ep.host, ep.port, "auto")
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("${ep.host}:${ep.port}", color = GoodGreen, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                                    Text(ep.label, color = InkSoft, fontSize = 9.5.sp)
                                }
                            }
                        }

                        Spacer(Modifier.height(7.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedTextField(
                                value = hostInput,
                                onValueChange = { hostInput = it },
                                label = { Text("IP / Host", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(2f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AccentAmber,
                                    unfocusedBorderColor = BorderCol,
                                    focusedTextColor = InkMain,
                                    unfocusedTextColor = InkMain,
                                    focusedLabelColor = AccentAmber,
                                    unfocusedLabelColor = InkMuted,
                                ),
                            )
                            OutlinedTextField(
                                value = portInput,
                                onValueChange = { raw -> portInput = raw.filter { it.isDigit() }.take(5) },
                                label = { Text("Port", fontSize = 10.sp) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AccentAmber,
                                    unfocusedBorderColor = BorderCol,
                                    focusedTextColor = InkMain,
                                    unfocusedTextColor = InkMain,
                                    focusedLabelColor = AccentAmber,
                                    unfocusedLabelColor = InkMuted,
                                ),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            SmallChipButton(text = "AP 10.10.100.254", onClick = { hostInput = "10.10.100.254"; portInput = "9999" })
                            SmallChipButton(text = ":9999", active = portInput == "9999", onClick = { portInput = "9999" })
                            SmallChipButton(text = ":8088", active = portInput == "8088", onClick = { portInput = "8088" })
                            SmallChipButton(text = ":8899", active = portInput == "8899", onClick = { portInput = "8899" })
                            SmallChipButton(text = ":502", active = portInput == "502", onClick = { portInput = "502" })
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            listOf("auto" to "Auto Proto", "rtu_tcp" to "RTU-TCP", "modbus_tcp" to "Modbus-TCP").forEach { (key, lbl) ->
                                SmallChipButton(
                                    text = lbl,
                                    active = state.wifiProto == key,
                                    onClick = {
                                        val p = portInput.toIntOrNull() ?: 9999
                                        onConnectWifi(hostInput, p, key)
                                    },
                                )
                            }
                            SmallChipButton(
                                text = if (state.sendWakeInit) "Wake ON" else "Wake OFF",
                                active = state.sendWakeInit,
                                onClick = { onToggleWakeInit(!state.sendWakeInit) },
                            )
                        }
                        Spacer(Modifier.height(7.dp))
                        Button(
                            onClick = {
                                val p = (portInput.toIntOrNull() ?: 9999).coerceIn(1, 65535)
                                onConnectWifi(hostInput, p, state.wifiProto)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                            modifier = Modifier.fillMaxWidth().height(36.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text(
                                if (isConnected) "Reconnect WiFi" else "Connect WiFi",
                                color = Color(0xFF0A0B0E),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "Tip: Close the official Solar Guardian app first (dongles only allow 1 TCP client). For WiFi-2.4G-RJ45-D, set Other Settings → TCP-Server port 9999 in the stick's web page; Wake ON sends 20 02 00 00 automatically.",
                            color = InkMuted,
                            fontSize = 9.5.sp,
                            lineHeight = 13.sp,
                        )
                    } else {
                        SectionHeader("Bluetooth LE Adapter", "MTU ${state.negotiatedMtu}")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Button(
                                onClick = onStartBleScan,
                                colors = ButtonDefaults.buttonColors(containerColor = InfoBlue),
                                modifier = Modifier.weight(1f).height(36.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    if (state.isScanning) "Scanning BLE…" else "Scan EPEVER BLE",
                                    color = Color(0xFF0A0B0E),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (state.bleAddress.isNotBlank() && !isConnected) {
                                OutlinedButton(
                                    onClick = { onConnectBle(state.bleAddress, state.bleName.ifBlank { "EPEVER BLE" }) },
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                ) {
                                    Text("Last", color = InkMain, fontSize = 11.sp)
                                }
                            }
                        }
                        if (state.scannedDevices.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            state.scannedDevices.forEach { dev ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .background(SubPanelBg, RoundedCornerShape(6.dp))
                                        .border(
                                            0.8.dp,
                                            if (dev.likelyEpever) InfoBlue.copy(alpha = 0.55f) else BorderCol,
                                            RoundedCornerShape(6.dp),
                                        )
                                        .clickable { onConnectBle(dev.address, dev.name) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            dev.name,
                                            color = if (dev.likelyEpever) InfoBlue else InkMain,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(dev.address, color = InkMuted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                                    }
                                    Text("${dev.rssi} dBm", color = InkMuted, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Supports built-in EPEVER BLE (0x2B14/0x2B10), eBOX-BLE-01 (0xFFE0/0xFFE1), 0xFFF0, and cross-service UART bridges. Close Solar Guardian app before scanning.",
                            color = InkMuted,
                            fontSize = 9.5.sp,
                            lineHeight = 13.sp,
                        )
                    }

                    Spacer(Modifier.height(7.dp))
                    SectionHeader("Profile & Slave ID", "FC 0x04 Read-Only")
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("auto" to "Auto", "upower" to "UPower-Hi", "tracer" to "Tracer/IPower").forEach { (k, lbl) ->
                            SmallChipButton(text = lbl, active = state.profilePref == k, onClick = { onSelectProfile(k) })
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(0 to "Auto ID", 1 to "ID 1", 3 to "ID 3", 10 to "ID 10").forEach { (id, lbl) ->
                            SmallChipButton(text = lbl, active = state.slavePref == id, onClick = { onSelectSlave(id) })
                        }
                    }
                }
            }
        }

        // 5) Detailed Parameter Tiles
        item {
            PanelCard {
                SectionHeader("Inverter Readings", r?.profile ?: "Waiting")
                DensePairRow("PV Volt", EpeverProtocol.fmtOpt(r?.pvVoltage, 1, "V"), "PV Amps", EpeverProtocol.fmtOpt(r?.pvCurrent, 2, "A"), c1 = AccentAmber)
                DensePairRow("Grid Volt", EpeverProtocol.fmtOpt(r?.gridVoltage, 1, "V"), "Grid Amps", EpeverProtocol.fmtOpt(r?.gridCurrent, 2, "A"), c1 = InfoBlue)
                DensePairRow("Load Volt", EpeverProtocol.fmtOpt(r?.loadVoltage, 1, "V"), "Load Amps", EpeverProtocol.fmtOpt(r?.loadCurrent, 2, "A"), c1 = WarnAmber)
                DensePairRow("Bat Volt", EpeverProtocol.fmtOpt(r?.batteryVoltage, 2, "V"), "Chg Amps", EpeverProtocol.fmtOpt(r?.batteryCurrent, 2, "A"), c1 = GoodGreen, c2 = GoodGreen)
                DensePairRow(
                    "Bat Temp", EpeverProtocol.fmtOpt(r?.batteryTempC, 1, "°C"),
                    "Heatsink", EpeverProtocol.fmtOpt(r?.inverterTempC, 1, "°C"),
                    c1 = if ((r?.batteryTempC ?: 0.0) > 45.0) BadRed else InkMain,
                    c2 = if ((r?.inverterTempC ?: 0.0) > 65.0) BadRed else InkMain,
                )
            }
        }

        // 6) Dual Sparkline (PV vs Load)
        item {
            PanelCard {
                SectionHeader("PV & Load Power Trend", "Last ${max(state.pvHistory.size, state.loadHistory.size)} pts")
                DualPowerChart(pv = state.pvHistory, load = state.loadHistory)
                Spacer(Modifier.height(3.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("— PV Solar (W)", color = GoodGreen, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                    Text("— AC Load (W)", color = WarnAmber, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 7) Diagnostics & Raw Hex
        item {
            PanelCard {
                SectionHeader("Modbus Diagnostics", "OK ${state.framesOk} · ERR ${state.framesBad}")
                KvRow(
                    "Active Link",
                    if (state.detectedWireProto.isNotBlank()) "${state.detectedWireProto} · ID ${state.detectedSlaveId}" else state.transport.uppercase(),
                )
                if (state.transport == "ble") {
                    KvRow("GATT UUID", state.uuidInfo, InkSoft)
                } else {
                    KvRow("TCP Target", "${state.wifiHost}:${state.wifiPort} (${state.wifiProto})", InkSoft)
                }
                Spacer(Modifier.height(4.dp))
                Text("LAST RX HEX (FC 0x04):", color = InkMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text(
                    state.lastHex,
                    color = InkSoft,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .background(SubPanelBg, RoundedCornerShape(5.dp))
                        .border(0.7.dp, BorderCol, RoundedCornerShape(5.dp))
                        .padding(6.dp),
                )
            }
        }
    }
}

@Composable
private fun SolarGuardianFlowDiagram(reading: EpeverReading?) {
    val pvW = reading?.pvPower ?: 0.0
    val gridW = reading?.gridPower ?: 0.0
    val loadW = reading?.loadPower ?: 0.0
    val batW = reading?.batteryPower ?: 0.0
    val pvFlowing = pvW > 2.0
    val gridFlowing = gridW > 2.0
    val loadFlowing = loadW > 2.0
    val batFlowing = batW > 2.0

    val infinite = rememberInfiniteTransition(label = "solar_flow")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "flow_phase",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(232.dp)
            .background(SubPanelBg, RoundedCornerShape(8.dp))
            .border(0.8.dp, BorderCol, RoundedCornerShape(8.dp)),
    ) {
        // Animated wiring lines
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val topEnd = Offset(cx, 56.dp.toPx())
            val botEnd = Offset(cx, size.height - 56.dp.toPx())
            val leftEnd = Offset(86.dp.toPx(), cy)
            val rightEnd = Offset(size.width - 86.dp.toPx(), cy)

            fun drawWire(from: Offset, to: Offset, active: Boolean, col: Color) {
                drawLine(
                    color = if (active) col.copy(alpha = 0.55f) else BorderCol,
                    start = from,
                    end = to,
                    strokeWidth = if (active) 2.5.dp.toPx() else 1.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                if (active) {
                    val dot = Offset(
                        x = from.x + (to.x - from.x) * phase,
                        y = from.y + (to.y - from.y) * phase,
                    )
                    drawCircle(color = col, radius = 4.dp.toPx(), center = dot)
                }
            }

            drawWire(topEnd, Offset(cx, cy - 28.dp.toPx()), pvFlowing, AccentAmber)
            drawWire(leftEnd, Offset(cx - 42.dp.toPx(), cy), gridFlowing, InfoBlue)
            drawWire(Offset(cx + 42.dp.toPx(), cy), rightEnd, loadFlowing, WarnAmber)
            drawWire(Offset(cx, cy + 28.dp.toPx()), botEnd, batFlowing, GoodGreen)
        }

        // Top: PV Solar
        FlowNodeBox(
            label = "PV SOLAR",
            mainValue = EpeverProtocol.fmtOpt(reading?.pvPower, 0, "W"),
            subValue = "${EpeverProtocol.fmtOpt(reading?.pvVoltage, 1, "V")} · ${EpeverProtocol.fmtOpt(reading?.pvCurrent, 1, "A")}",
            accent = AccentAmber,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
        )

        // Left: Grid
        FlowNodeBox(
            label = "GRID IN",
            mainValue = EpeverProtocol.fmtOpt(reading?.gridPower, 0, "W"),
            subValue = EpeverProtocol.fmtOpt(reading?.gridVoltage, 1, "V"),
            accent = InfoBlue,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
        )

        // Center: Inverter Hub
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .width(86.dp)
                .background(PanelBg, RoundedCornerShape(10.dp))
                .border(1.2.dp, if (reading != null) AccentAmber else BorderCol, RoundedCornerShape(10.dp))
                .padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("INVERTER", color = AccentAmber, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
            Text(
                reading?.profile?.take(9) ?: "EPEVER",
                color = InkMain,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
            Text(
                EpeverProtocol.fmtOpt(reading?.inverterTempC, 0, "°C"),
                color = InkMuted,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
            )
        }

        // Right: AC Load
        FlowNodeBox(
            label = "AC LOAD",
            mainValue = EpeverProtocol.fmtOpt(reading?.loadPower, 0, "W"),
            subValue = "${EpeverProtocol.fmtOpt(reading?.loadVoltage, 0, "V")} · ${EpeverProtocol.fmtOpt(reading?.loadCurrent, 1, "A")}",
            accent = WarnAmber,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
        )

        // Bottom: Battery
        FlowNodeBox(
            label = reading?.batterySocPct?.let { "BATTERY $it%" } ?: "BATTERY",
            mainValue = EpeverProtocol.fmtOpt(reading?.batteryVoltage, 2, "V"),
            subValue = "${EpeverProtocol.fmtOpt(reading?.batteryCurrent, 1, "A")} · ${EpeverProtocol.fmtOpt(reading?.batteryTempC, 0, "°C")}",
            accent = GoodGreen,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
        )
    }
}

@Composable
private fun FlowNodeBox(
    label: String,
    mainValue: String,
    subValue: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(86.dp)
            .background(PanelBg, RoundedCornerShape(8.dp))
            .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            mainValue,
            color = InkMain,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(subValue, color = InkMuted, fontSize = 8.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}

@Composable
private fun DualPowerChart(pv: List<Double>, load: List<Double>) {
    if (pv.size < 2 && load.size < 2) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .background(SubPanelBg, RoundedCornerShape(6.dp))
                .border(0.8.dp, BorderCol, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("Waiting for EPEVER power samples…", color = InkMuted, fontSize = 10.sp)
        }
        return
    }
    val mx = max(100.0, max(pv.maxOrNull() ?: 0.0, load.maxOrNull() ?: 0.0))
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(SubPanelBg, RoundedCornerShape(6.dp))
            .border(0.8.dp, BorderCol, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        val w = size.width
        val h = size.height
        drawLine(BorderCol, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 0.8.dp.toPx())
        if (pv.size >= 2) {
            val path = Path()
            pv.forEachIndexed { idx, value ->
                val x = (idx.toFloat() / max(1, pv.size - 1)) * w
                val y = h - ((value / mx).coerceIn(0.0, 1.0).toFloat() * h * 0.9f) - h * 0.05f
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, GoodGreen, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round))
        }
        if (load.size >= 2) {
            val path = Path()
            load.forEachIndexed { idx, value ->
                val x = (idx.toFloat() / max(1, load.size - 1)) * w
                val y = h - ((value / mx).coerceIn(0.0, 1.0).toFloat() * h * 0.9f) - h * 0.05f
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, WarnAmber, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}
