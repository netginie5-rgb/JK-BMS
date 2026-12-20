package com.jkbms.monitor.ui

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.EpeverProtocol
import com.jkbms.monitor.bms.EpeverUiState
import kotlin.math.max

@Composable
fun EpeverTab(
    state: EpeverUiState,
    onSelectTransport: (String) -> Unit,
    onConnectWifi: (String, Int, String) -> Unit,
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
        if (hostInput != state.wifiHost && state.connState == "Connected") {
            hostInput = state.wifiHost
        }
    }
    LaunchedEffect(state.wifiPort) {
        val pStr = state.wifiPort.toString()
        if (portInput != pStr && state.connState == "Connected") {
            portInput = pStr
        }
    }

    val isConnected = state.connState == "Connected"
    val stColor = when {
        isConnected && state.lastRxAgeSec > 12L -> WarnAmber
        isConnected -> GoodGreen
        state.connState in listOf("Connecting", "Retrying", "Scanning") -> WarnAmber
        state.connState == "Failed" -> BadRed
        else -> InkMuted
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        contentPadding = PaddingValues(bottom = 14.dp),
    ) {
        // 1) Compact Status & Transport Header
        item {
            PanelCard(borderColor = if (isConnected) GoodGreen.copy(alpha = 0.4f) else BorderCol) {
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
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .background(stColor, CircleShape),
                        )
                        Column {
                            Text(
                                "EPEVER INVERTER · ${state.transport.uppercase()} · RO",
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
                                "${state.connState.uppercase()}$agePart$detPart",
                                color = stColor,
                                fontSize = 9.5.sp,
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

                Spacer(Modifier.height(6.dp))

                // Dual transport toggle: WiFi (TCP) | Bluetooth (BLE)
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
                            .border(
                                1.dp,
                                if (wifiActive) AccentAmber else BorderCol,
                                RoundedCornerShape(7.dp),
                            )
                            .clickable { onSelectTransport("wifi"); showSetup = true }
                            .padding(vertical = 7.dp),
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
                            .border(
                                1.dp,
                                if (bleActive) InfoBlue else BorderCol,
                                RoundedCornerShape(7.dp),
                            )
                            .clickable { onSelectTransport("ble"); showSetup = true }
                            .padding(vertical = 7.dp),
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

        // 2) Connection Setup Panel (WiFi or Bluetooth)
        if (showSetup) {
            item {
                PanelCard {
                    if (state.transport == "wifi") {
                        SectionHeader("WiFi TCP Connection", state.wifiProto.uppercase())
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
                            SmallChipButton(
                                text = "eBOX AP",
                                onClick = { hostInput = "10.10.100.254"; portInput = "8899" },
                            )
                            SmallChipButton(
                                text = ":8899",
                                active = portInput == "8899",
                                onClick = { portInput = "8899" },
                            )
                            SmallChipButton(
                                text = ":9999",
                                active = portInput == "9999",
                                onClick = { portInput = "9999" },
                            )
                            SmallChipButton(
                                text = ":502",
                                active = portInput == "502",
                                onClick = { portInput = "502" },
                            )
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
                                        val p = portInput.toIntOrNull() ?: 8899
                                        onConnectWifi(hostInput, p, key)
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(7.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Button(
                                onClick = {
                                    val p = (portInput.toIntOrNull() ?: 8899).coerceIn(1, 65535)
                                    onConnectWifi(hostInput, p, state.wifiProto)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                                modifier = Modifier.weight(1f).height(36.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    if (isConnected) "Reconnect WiFi" else "Connect WiFi",
                                    color = Color(0xFF0A0B0E),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (isConnected) {
                                OutlinedButton(
                                    onClick = onDisconnect,
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                ) {
                                    Text("Stop", color = InkMain, fontSize = 11.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Direct TCP over local WiFi (works on eBOX-WIFI-01 / WiFi-2.4G-RJ45 AP hotspot 10.10.100.254:8899 or LAN router IP, no internet required).",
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
                            "Supports eBOX-BLE-01 & 0xFFE0/0xFFF0 UART bridges. Newer encrypted RJ45 A/D dongles may use proprietary UUIDs (shown in diagnostics).",
                            color = InkMuted,
                            fontSize = 9.5.sp,
                            lineHeight = 13.sp,
                        )
                    }

                    Spacer(Modifier.height(7.dp))
                    SectionHeader("Register Profile & Slave ID", "FC 0x04 Read-Only")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        listOf("auto" to "Auto", "upower" to "UPower-Hi", "tracer" to "Tracer/IPower").forEach { (k, lbl) ->
                            SmallChipButton(text = lbl, active = state.profilePref == k, onClick = { onSelectProfile(k) })
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        listOf(0 to "Auto ID", 1 to "ID 1", 3 to "ID 3", 10 to "ID 10").forEach { (id, lbl) ->
                            SmallChipButton(text = lbl, active = state.slavePref == id, onClick = { onSelectSlave(id) })
                        }
                    }
                }
            }
        }

        // 3) Live Cockpit Telemetry
        val r = state.reading
        item {
            PanelCard {
                SectionHeader("PV Solar Input", if (r != null) r.profile else "Waiting")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    MicroTile(
                        label = "PV VOLT",
                        value = EpeverProtocol.fmtOpt(r?.pvVoltage, 1, "V"),
                        valueColor = AccentAmber,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile(
                        label = "PV AMPS",
                        value = EpeverProtocol.fmtOpt(r?.pvCurrent, 2, "A"),
                        valueColor = InkMain,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile(
                        label = "PV POWER",
                        value = EpeverProtocol.fmtOpt(r?.pvPower, 0, "W"),
                        valueColor = GoodGreen,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PanelCard(compact = true) {
                    SectionHeader("Grid / Utility In", if (r?.gridVoltage != null) "0x3500" else "–")
                    DensePairRow(
                        "V", EpeverProtocol.fmtOpt(r?.gridVoltage, 1, "V"),
                        "A", EpeverProtocol.fmtOpt(r?.gridCurrent, 2, "A"),
                        c1 = InfoBlue,
                    )
                    Spacer(Modifier.height(3.dp))
                    KvRow("Grid Power", EpeverProtocol.fmtOpt(r?.gridPower, 0, "W"), InfoBlue)
                }
            }
        }

        item {
            PanelCard {
                SectionHeader("AC Load Output", if (r?.loadPower != null) "${EpeverProtocol.fmtOpt(r.loadPower, 0)} W" else "–")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    MicroTile(
                        label = "LOAD V",
                        value = EpeverProtocol.fmtOpt(r?.loadVoltage, 1, "V"),
                        valueColor = InkMain,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile(
                        label = "LOAD A",
                        value = EpeverProtocol.fmtOpt(r?.loadCurrent, 2, "A"),
                        valueColor = InkMain,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile(
                        label = "LOAD W",
                        value = EpeverProtocol.fmtOpt(r?.loadPower, 0, "W"),
                        valueColor = WarnAmber,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item {
            PanelCard {
                SectionHeader("Battery & Temps", r?.batterySocPct?.let { "$it% SOC" } ?: "Inverter Bus")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    MicroTile(
                        label = "BAT V",
                        value = EpeverProtocol.fmtOpt(r?.batteryVoltage, 2, "V"),
                        valueColor = AccentAmber,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile(
                        label = "CHG A",
                        value = EpeverProtocol.fmtOpt(r?.batteryCurrent, 2, "A"),
                        valueColor = GoodGreen,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile(
                        label = "CHG W",
                        value = EpeverProtocol.fmtOpt(r?.batteryPower, 0, "W"),
                        valueColor = GoodGreen,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(5.dp))
                DensePairRow(
                    "Bat Temp", EpeverProtocol.fmtOpt(r?.batteryTempC, 1, "°C"),
                    "Heatsink", EpeverProtocol.fmtOpt(r?.inverterTempC, 1, "°C"),
                    c1 = if ((r?.batteryTempC ?: 0.0) > 45.0) BadRed else InkMain,
                    c2 = if ((r?.inverterTempC ?: 0.0) > 65.0) BadRed else InkMain,
                )
            }
        }

        // 4) Dual Sparkline (PV vs Load)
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

        // 5) Diagnostics & Read-Only Modbus Frame Inspector
        item {
            PanelCard {
                SectionHeader("Modbus Diagnostics", "OK ${state.framesOk} · ERR ${state.framesBad}")
                KvRow("Status", state.statusNote, if (isConnected) InkMain else InkMuted)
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
private fun DualPowerChart(pv: List<Double>, load: List<Double>) {
    if (pv.size < 2 && load.size < 2) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .background(SubPanelBg, RoundedCornerShape(6.dp))
                .border(0.8.dp, BorderCol, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("Waiting for EPEVER power samples…", color = InkMuted, fontSize = 10.sp)
        }
        return
    }
    val mx = max(
        100.0,
        max(pv.maxOrNull() ?: 0.0, load.maxOrNull() ?: 0.0),
    )
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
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
