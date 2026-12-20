package com.jkbms.monitor

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.BmsBleService
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.JkProtocol
import com.jkbms.monitor.bms.Severity

private val BgCanvas = Color(0xFF090D12)
private val PanelBg = Color(0xFF111720)
private val BorderCol = Color(0xFF222D3D)
private val InkMain = Color(0xFFE6ECF2)
private val InkMuted = Color(0xFF8B99AB)
private val AccentTeal = Color(0xFF14B8A6)
private val GoodGreen = Color(0xFF34D399)
private val WarnAmber = Color(0xFFFBBF24)
private val BadRed = Color(0xFFF87171)

class MainActivity : ComponentActivity() {
    private val serviceState = mutableStateOf<BmsBleService?>(null)
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            serviceState.value = (binder as BmsBleService.LocalBinder).getService()
            bound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceState.value = null
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(this, BmsBleService::class.java)
        startService(intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgCanvas,
                    surface = PanelBg,
                    primary = AccentTeal,
                    onPrimary = Color(0xFF061316),
                    onBackground = InkMain,
                    onSurface = InkMain,
                ),
            ) {
                val svc = serviceState.value
                if (svc != null) {
                    val uiState by svc.state.collectAsState()
                    BmsAppScreen(
                        state = uiState,
                        onStartScan = { svc.startScan() },
                        onConnect = { addr, devName -> svc.connectAddress(addr, devName) },
                        onDisconnect = { svc.disconnectUser() },
                        onTestAlert = {
                            svc.pushAlertNotification(
                                "JK BMS Test Alert",
                                "Native Android protection notification is working.",
                                Severity.OK,
                            )
                        },
                        onSaveSettings = { svc.updateSettings(it) },
                    )
                } else {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(BgCanvas),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Starting JK BMS service…", color = InkMuted)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (bound) {
            unbindService(connection)
            bound = false
        }
        super.onDestroy()
    }
}

@Composable
private fun BmsAppScreen(
    state: BmsUiState,
    onStartScan: () -> Unit,
    onConnect: (String, String) -> Unit,
    onDisconnect: () -> Unit,
    onTestAlert: () -> Unit,
    onSaveSettings: (com.jkbms.monitor.bms.BmsSettings) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) onStartScan()
    }

    val requestBleAndScan = {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permLauncher.launch(perms.toTypedArray())
    }

    Scaffold(
        containerColor = BgCanvas,
        bottomBar = {
            NavigationBar(containerColor = PanelBg) {
                listOf("Live", "Cells", "Alerts", "Settings").forEachIndexed { idx, label ->
                    NavigationBarItem(
                        selected = tab == idx,
                        onClick = { tab = idx },
                        icon = { Text(label.take(1), fontWeight = FontWeight.Bold) },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentTeal,
                            selectedTextColor = AccentTeal,
                            unselectedIconColor = InkMuted,
                            unselectedTextColor = InkMuted,
                            indicatorColor = BgCanvas,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            // Top status bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("JK BMS Monitor", color = InkMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${state.connState} · Read-only",
                        color = if (state.connState == "Connected") GoodGreen else InkMuted,
                        fontSize = 12.sp,
                    )
                }
                if (state.connState == "Connected") {
                    OutlinedButton(onClick = onDisconnect) { Text("Disconnect", color = InkMain) }
                } else {
                    Button(
                        onClick = requestBleAndScan,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                    ) {
                        Text(if (state.isScanning) "Scanning…" else "Scan BMS", color = Color(0xFF061316))
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            when (tab) {
                0 -> LiveTab(state, onConnect)
                1 -> CellsTab(state)
                2 -> AlertsTab(state, onTestAlert)
                3 -> SettingsTab(state, onSaveSettings)
            }
        }
    }
}

@Composable
private fun LiveTab(state: BmsUiState, onConnect: (String, String) -> Unit) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        if (state.connState != "Connected" && state.scannedDevices.isNotEmpty()) {
            item {
                PanelCard {
                    Text("Found JK BMS devices", color = InkMain, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    state.scannedDevices.forEach { d ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, BorderCol, RoundedCornerShape(8.dp))
                                .clickable { onConnect(d.address, d.name) }
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(d.name, color = InkMain, fontWeight = FontWeight.Medium)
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
            item {
                PanelCard {
                    Text("Native persistent BLE monitor", color = InkMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        state.statusNote + "\n\nRuns as an Android Foreground Service so Bluetooth stays connected even when the screen turns off.",
                        color = InkMuted,
                        fontSize = 13.sp,
                    )
                    if (state.deviceAddress.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { onConnect(state.deviceAddress, state.deviceName.ifBlank { "JK BMS" }) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                        ) {
                            Text("Reconnect ${state.deviceName.ifBlank { "JK BMS" }}", color = Color(0xFF061316))
                        }
                    }
                }
            }
        } else {
            val sevColor = when (state.severity) {
                Severity.CRITICAL -> BadRed
                Severity.WARN -> WarnAmber
                Severity.OK -> GoodGreen
            }
            item {
                PanelCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${r.socPct}%",
                            color = sevColor,
                            fontSize = 44.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${"%.2f".format(r.packV)} V", color = InkMain, fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            Text(
                                "${"%.1f".format(r.currentA)} A · ${"%.0f".format(r.powerW)} W",
                                color = InkMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 14.sp,
                            )
                            Text("${r.stateLabel} · ${r.remAh.toInt()}/${r.nomAh.toInt()} Ah", color = sevColor, fontSize = 12.sp)
                        }
                    }
                }
            }

            if (state.warnings.isNotEmpty()) {
                item {
                    PanelCard(borderColor = sevColor) {
                        Text("${state.warnings.size} Active warning(s)", color = sevColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.height(4.dp))
                        state.warnings.forEach { w ->
                            Text("• ${w.title} — ${w.detail}", color = InkMain, fontSize = 12.sp)
                        }
                    }
                }
            }

            item {
                PanelCard {
                    KvRow("Cell spread", "${"%.0f".format(r.spreadMv)} mV (avg ${"%.3f".format(r.avgCellV)} V)")
                    KvRow("Highest / Lowest", "C${r.highIndex + 1} ${"%.3f".format(r.highV)} / C${r.lowIndex + 1} ${"%.3f".format(r.lowV)} V")
                    KvRow("Charge / Discharge MOS", "${if (r.chargeOn) "ON" else "OFF"} / ${if (r.dischargeOn) "ON" else "OFF"}")
                    KvRow("Balancer", if (r.balanceActive) "${"%.2f".format(kotlin.math.abs(r.balanceA))} A (C${r.highIndex + 1}→C${r.lowIndex + 1})" else "Idle")
                    KvRow("Temps T1 / T2 / MOS", "${"%.1f".format(r.temp1C)} / ${"%.1f".format(r.temp2C)} / ${"%.1f".format(r.tempMosC)} °C")
                    KvRow("Cycles / Uptime", "${r.cycles} / ${r.runtimeSec / 86400}d ${(r.runtimeSec % 86400) / 3600}h")
                    KvRow("Session Ah In / Out", "${"%.2f".format(state.sessionAhIn)} / ${"%.2f".format(state.sessionAhOut)} Ah")
                    KvRow("BMS SOH / Throughput", "${if (r.sohPct in 1..100) "${r.sohPct}%" else "–"} / ${"%.0f".format(r.totalCapAh)} Ah")
                    val alarms = JkProtocol.activeAlarms(r.errorMask)
                    KvRow("Hardware Alarms", if (alarms.isEmpty()) "None" else alarms.joinToString(", "))
                }
            }
        }
    }
}

@Composable
private fun CellsTab(state: BmsUiState) {
    if (state.cells.isEmpty()) {
        PanelCard {
            Text("Connect your JK BMS to view individual cell voltages and balance status.", color = InkMuted, fontSize = 13.sp)
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.cells) { c ->
            val col = when (c.severity) {
                Severity.CRITICAL -> BadRed
                Severity.WARN -> WarnAmber
                Severity.OK -> GoodGreen
            }
            Column(
                modifier = Modifier
                    .background(PanelBg, RoundedCornerShape(10.dp))
                    .border(1.dp, if (c.severity == Severity.OK) BorderCol else col, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("C${c.index + 1}", color = InkMain, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text(c.balRole, color = AccentTeal, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Text("%.3f V".format(c.voltage), color = InkMain, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("${if (c.devMv >= 0) "+" else ""}${"%.0f".format(c.devMv)} mV", color = InkMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(c.label, color = col, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun AlertsTab(state: BmsUiState, onTestAlert: () -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            PanelCard {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Protection alerts", color = InkMain, fontWeight = FontWeight.SemiBold)
                        Text("High-priority Android system notifications", color = InkMuted, fontSize = 12.sp)
                    }
                    Button(
                        onClick = onTestAlert,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                    ) {
                        Text("Test", color = Color(0xFF061316))
                    }
                }
            }
        }
        items(state.alertHistory) { a ->
            val col = when (a.severity) {
                Severity.CRITICAL -> BadRed
                Severity.WARN -> WarnAmber
                Severity.OK -> GoodGreen
            }
            PanelCard(borderColor = if (a.severity == Severity.CRITICAL) BadRed else BorderCol) {
                Text(a.title, color = col, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(a.detail, color = InkMain, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SettingsTab(
    state: BmsUiState,
    onSave: (com.jkbms.monitor.bms.BmsSettings) -> Unit,
) {
    var cells by remember(state.settings) { mutableStateOf(state.settings.cellCount.toString()) }
    var cap by remember(state.settings) { mutableStateOf(state.settings.capacityAh.toString()) }
    var ovp by remember(state.settings) { mutableStateOf(state.settings.ovp.toString()) }
    var uvp by remember(state.settings) { mutableStateOf(state.settings.uvp.toString()) }
    var temp by remember(state.settings) { mutableStateOf(state.settings.highTempC.toString()) }
    var soc by remember(state.settings) { mutableStateOf(state.settings.lowSocPct.toString()) }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            PanelCard {
                Text("Battery & warning thresholds", color = InkMain, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = cells, onValueChange = { cells = it }, label = { Text("Cells in series (S)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = cap, onValueChange = { cap = it }, label = { Text("Capacity (Ah)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = ovp, onValueChange = { ovp = it }, label = { Text("Cell OVP alert (V)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = uvp, onValueChange = { uvp = it }, label = { Text("Cell UVP alert (V)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = temp, onValueChange = { temp = it }, label = { Text("High temp alert (°C)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = soc, onValueChange = { soc = it }, label = { Text("Low SOC alert (%)") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        onSave(
                            state.settings.copy(
                                cellCount = cells.toIntOrNull()?.coerceIn(1, 32) ?: 16,
                                capacityAh = cap.toDoubleOrNull() ?: 300.0,
                                ovp = ovp.toDoubleOrNull() ?: 3.45,
                                uvp = uvp.toDoubleOrNull() ?: 3.19,
                                highTempC = temp.toDoubleOrNull() ?: 45.0,
                                lowSocPct = soc.toIntOrNull()?.coerceIn(1, 50) ?: 15,
                            ),
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save thresholds", color = Color(0xFF061316))
                }
            }
        }
        item {
            PanelCard {
                Text("Raw 300-byte BMS frame", color = InkMain, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                Text(state.rawHex, color = InkMuted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun PanelCard(borderColor: Color = BorderCol, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg, RoundedCornerShape(12.dp))
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
        content()
    }
}

@Composable
private fun KvRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = InkMuted, fontSize = 12.sp)
        Text(value, color = InkMain, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    }
}
