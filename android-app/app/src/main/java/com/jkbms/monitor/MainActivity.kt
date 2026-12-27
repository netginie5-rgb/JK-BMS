package com.jkbms.monitor

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.BmsBleService
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.CF_WORKER_CODE
import com.jkbms.monitor.bms.CloudSync
import com.jkbms.monitor.ui.AccentTeal
import com.jkbms.monitor.ui.AlertsTab
import com.jkbms.monitor.ui.AodOverlay
import com.jkbms.monitor.ui.BadRed
import com.jkbms.monitor.ui.BgCanvas
import com.jkbms.monitor.ui.GoodGreen
import com.jkbms.monitor.ui.HealthTab
import com.jkbms.monitor.ui.HistoryTab
import com.jkbms.monitor.ui.InkMain
import com.jkbms.monitor.ui.InkMuted
import com.jkbms.monitor.ui.LiveTab
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.jkbms.monitor.bms.EpeverUiState
import com.jkbms.monitor.ui.AccentAmber
import com.jkbms.monitor.ui.BorderCol
import com.jkbms.monitor.ui.EpeverTab
import com.jkbms.monitor.ui.InfoBlue
import com.jkbms.monitor.ui.InkSoft
import com.jkbms.monitor.ui.PanelBg
import com.jkbms.monitor.ui.RemoteTab
import com.jkbms.monitor.ui.SettingsTab
import com.jkbms.monitor.ui.SubPanelBg
import com.jkbms.monitor.ui.HourlyUsageTab
import com.jkbms.monitor.ui.WarnAmber

class MainActivity : ComponentActivity() {
    private val serviceState = mutableStateOf<BmsBleService?>(null)
    private var bound = false
    private var keepAwakeState = mutableStateOf(false)
    private val pendingDeepLinkCode = mutableStateOf<String?>(null)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as BmsBleService.LocalBinder).getService()
            serviceState.value = svc
            bound = true
            consumePendingDeepLink(svc)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceState.value = null
            bound = false
        }
    }

    private fun extractDeepLinkCode(intent: Intent?): String? {
        val raw = intent?.dataString ?: return null
        val code = CloudSync.normalizeStreamId(raw)
        return if (CloudSync.isValidStreamId(code)) code else null
    }

    private fun consumePendingDeepLink(svc: BmsBleService) {
        val code = pendingDeepLinkCode.value ?: return
        pendingDeepLinkCode.value = null
        svc.startRemoteWatch(code) { ok, msg ->
            runOnUiThread {
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val code = extractDeepLinkCode(intent) ?: return
        val svc = serviceState.value
        if (svc != null) {
            svc.startRemoteWatch(code) { _, msg ->
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
            }
        } else {
            pendingDeepLinkCode.value = code
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingDeepLinkCode.value = extractDeepLinkCode(intent)
        val intent = Intent(this, BmsBleService::class.java)
        startService(intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgCanvas,
                    surface = PanelBg,
                    primary = AccentTeal,
                    onPrimary = Color(0xFF090D16),
                    onBackground = InkMain,
                    onSurface = InkMain,
                ),
            ) {
                val svc = serviceState.value
                if (svc != null) {
                    val uiState by svc.state.collectAsState()
                    val epeverState by svc.epever.state.collectAsState()
                    val keepAwake by keepAwakeState
                    BmsRootScreen(
                        state = uiState,
                        epeverState = epeverState,
                        keepAwake = keepAwake,
                        onStartScan = { svc.startScan() },
                        onConnect = { addr, devName -> svc.connectAddress(addr, devName) },
                        onDisconnect = { svc.disconnectUser() },
                        onToggleAwake = {
                            val next = !keepAwakeState.value
                            keepAwakeState.value = next
                            if (next) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        },
                        onAodActiveChange = { active ->
                            if (active || keepAwakeState.value) {
                                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            } else {
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                        },
                        onAnchorActual = { svc.anchorActual(it) },
                        onResetActual = { svc.resetActual() },
                        onResetDriftTimers = { svc.resetCellDriftTimers() },
                        onTestAlert = { svc.sendTestAlert() },
                        onSendReportNow = { svc.sendReportNow() },
                        onAcknowledge = { svc.acknowledgeAlert(it) },
                        onClearAlerts = { svc.clearAlerts() },
                        onClearDays = { svc.clearDays() },
                        onClearLog = { svc.clearLog() },
                        onSaveSettings = {
                            svc.updateSettings(it)
                            Toast.makeText(this, "Thresholds saved", Toast.LENGTH_SHORT).show()
                        },
                        onSaveNotify = {
                            svc.updateNotify(it)
                            Toast.makeText(this, "Alert settings saved", Toast.LENGTH_SHORT).show()
                        },
                        onSaveIdentity = {
                            svc.updateIdentity(it)
                            Toast.makeText(this, "Battery identity saved", Toast.LENGTH_SHORT).show()
                        },
                        onCopyCfWorker = {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("CF Worker", CF_WORKER_CODE))
                            Toast.makeText(this, "CF Worker code copied", Toast.LENGTH_SHORT).show()
                        },
                        onExportCsv = { shareText("jk-bms-log.csv", svc.exportCsvString()) },
                        onExportJson = { shareText("jk-bms-backup.json", svc.exportBackupJsonString()) },
                        onExportHourlyCsv = { shareText("jk-bms-hourly-records.csv", svc.exportHourlyCsvString()) },
                        onClearHourlyUsage = {
                            svc.clearHourlyUsage()
                            Toast.makeText(this, "Hourly usage history cleared", Toast.LENGTH_SHORT).show()
                        },
                        onCopyRawFrames = {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("JK BMS Raw Frames", svc.getRawFramesReport()))
                            Toast.makeText(this, "Raw BMS frames copied", Toast.LENGTH_SHORT).show()
                        },
                        onStartRemoteHost = {
                            svc.startRemoteHost()
                            Toast.makeText(this, "Sharing enabled — QR & PIN ready", Toast.LENGTH_SHORT).show()
                        },
                        onStartRemoteWatch = { input ->
                            svc.startRemoteWatch(input) { ok, msg ->
                                runOnUiThread {
                                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onPasteAndWatch = {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty().trim()
                            if (clipText.isBlank()) {
                                Toast.makeText(this, "Clipboard is empty — copy a PIN or link first", Toast.LENGTH_SHORT).show()
                            } else {
                                svc.startRemoteWatch(clipText) { _, msg ->
                                    runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
                                }
                            }
                        },
                        onStopRemote = {
                            svc.stopRemote()
                            Toast.makeText(this, "Remote sync stopped", Toast.LENGTH_SHORT).show()
                        },
                        onCopyRemoteCode = { code ->
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val label = if (CloudSync.isValidPin(code)) "JK BMS 6-Digit PIN" else "JK BMS Pairing Code"
                            cm.setPrimaryClip(ClipData.newPlainText(label, code))
                            Toast.makeText(this, if (CloudSync.isValidPin(code)) "PIN copied" else "Pairing code copied", Toast.LENGTH_SHORT).show()
                        },
                        onShareRemoteLink = { code ->
                            val pin = svc.state.value.remotePin
                            val pinValid = pin.length == 6 && svc.state.value.remotePinExpiresAtMs > System.currentTimeMillis()
                            val pinLine = if (pinValid) "6-Digit PIN: ${CloudSync.formatPin(pin)}\n" else ""
                            shareText(
                                "JK BMS Remote Monitor",
                                "Watch my JK BMS live:\n$pinLine\nOne-tap link:\n${CloudSync.buildWatchUrl(code)}\n\nDirect app link:\n${CloudSync.buildDeepLink(code)}\n\nFallback code: $code",
                            )
                        },
                        onGeneratePin = {
                            svc.generateOrRefreshPairingPin(forceNew = true)
                            Toast.makeText(this, "Generating new 6-digit PIN…", Toast.LENGTH_SHORT).show()
                        },
                        onRemoveSavedRemote = { sid ->
                            svc.removeSavedRemoteDevice(sid)
                            Toast.makeText(this, "Removed saved device", Toast.LENGTH_SHORT).show()
                        },
                        onSetRemoteInterval = { sec ->
                            svc.setRemoteIntervalSec(sec)
                            Toast.makeText(this, "Remote refresh set to ${sec}s", Toast.LENGTH_SHORT).show()
                        },
                        onTestRemote = {
                            svc.testRemoteConnection()
                        },
                        onToggleRemoteHourly = { enabled ->
                            svc.setRemoteHourlyNotif(enabled)
                            Toast.makeText(
                                this,
                                if (enabled) "Hourly remote summary ON" else "Hourly remote summary OFF",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onSendRemoteHourlyNow = {
                            val sent = svc.sendRemoteHourlyReportNow()
                            Toast.makeText(
                                this,
                                if (sent) "Hourly summary notification sent" else "No remote reading yet",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onEpeverSelectTransport = { svc.epever.setTransport(it) },
                        onEpeverConnectWifi = { host, port, proto ->
                            svc.promoteToForeground()
                            svc.epever.connectWifi(host, port, proto)
                        },
                        onEpeverScanWifiLan = {
                            svc.promoteToForeground()
                            svc.epever.scanWifiLan()
                        },
                        onEpeverToggleWakeInit = { svc.epever.setSendWakeInit(it) },
                        onEpeverStartBleScan = {
                            svc.promoteToForeground()
                            svc.epever.startBleScan()
                        },
                        onEpeverConnectBle = { addr, devName ->
                            svc.promoteToForeground()
                            svc.epever.connectBle(addr, devName)
                        },
                        onEpeverDisconnect = { svc.epever.disconnect() },
                        onEpeverSelectProfile = { svc.epever.updateProfilePref(it) },
                        onEpeverSelectSlave = { svc.epever.updateSlavePref(it) },
                        onEpeverStartWifiListener = {
                            svc.promoteToForeground()
                            svc.epever.startWifiListener()
                        },
                        onEpeverOpenStickSetup = {
                            val url = svc.epever.getStickSetupUrl()
                            if (url != null) {
                                try {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                } catch (_: Throwable) {
                                    Toast.makeText(this, "Could not open setup page", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                Toast.makeText(this, "Tap Connect first to find the WiFi stick", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onEpeverEnableStickLocalMode = { localOnly ->
                            svc.promoteToForeground()
                            svc.epever.enableStickLocalMode(localOnly)
                        },
                        onEpeverRestoreCloudMode = {
                            svc.promoteToForeground()
                            svc.epever.restoreStickSolarGuardianCloud()
                        },
                        onEpeverCopyWifiDiag = {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("EPEVER WiFi Diagnostics", svc.epever.getWifiDiagReport()))
                            Toast.makeText(this, "WiFi diagnostic report copied", Toast.LENGTH_SHORT).show()
                        },
                    )
                } else {
                    Box(
                        Modifier.fillMaxSize().background(BgCanvas),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Starting JK BMS service…", color = InkMuted)
                    }
                }
            }
        }
    }

    private fun shareText(title: String, body: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        startActivity(Intent.createChooser(send, "Share $title"))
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
private fun BmsRootScreen(
    state: BmsUiState,
    epeverState: EpeverUiState,
    keepAwake: Boolean,
    onStartScan: () -> Unit,
    onConnect: (String, String) -> Unit,
    onDisconnect: () -> Unit,
    onToggleAwake: () -> Unit,
    onAodActiveChange: (Boolean) -> Unit = {},
    onAnchorActual: (Int) -> Unit,
    onResetActual: () -> Unit,
    onResetDriftTimers: () -> Unit,
    onTestAlert: () -> Unit,
    onSendReportNow: () -> Unit,
    onAcknowledge: (String) -> Unit,
    onClearAlerts: () -> Unit,
    onClearDays: () -> Unit,
    onClearLog: () -> Unit,
    onSaveSettings: (com.jkbms.monitor.bms.BmsSettings) -> Unit,
    onSaveNotify: (com.jkbms.monitor.bms.NotifySettings) -> Unit,
    onSaveIdentity: (com.jkbms.monitor.bms.BatteryIdentity) -> Unit,
    onCopyCfWorker: () -> Unit,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
    onExportHourlyCsv: () -> Unit,
    onClearHourlyUsage: () -> Unit,
    onCopyRawFrames: () -> Unit,
    onStartRemoteHost: () -> Unit,
    onStartRemoteWatch: (String) -> Unit,
    onPasteAndWatch: () -> Unit,
    onStopRemote: () -> Unit,
    onCopyRemoteCode: (String) -> Unit,
    onShareRemoteLink: (String) -> Unit,
    onGeneratePin: () -> Unit,
    onRemoveSavedRemote: (String) -> Unit,
    onSetRemoteInterval: (Int) -> Unit,
    onTestRemote: () -> Unit,
    onToggleRemoteHourly: (Boolean) -> Unit,
    onSendRemoteHourlyNow: () -> Unit,
    onEpeverSelectTransport: (String) -> Unit,
    onEpeverConnectWifi: (String, Int, String) -> Unit,
    onEpeverScanWifiLan: () -> Unit,
    onEpeverToggleWakeInit: (Boolean) -> Unit,
    onEpeverStartBleScan: () -> Unit,
    onEpeverConnectBle: (String, String) -> Unit,
    onEpeverDisconnect: () -> Unit,
    onEpeverSelectProfile: (String) -> Unit,
    onEpeverSelectSlave: (Int) -> Unit,
    onEpeverStartWifiListener: () -> Unit,
    onEpeverOpenStickSetup: () -> Unit,
    onEpeverEnableStickLocalMode: (Boolean) -> Unit,
    onEpeverRestoreCloudMode: () -> Unit,
    onEpeverCopyWifiDiag: () -> Unit,
) {
    var activeSource by remember { mutableIntStateOf(0) } // 0 = JK BMS | 1 = EPEVER
    var tab by remember { mutableIntStateOf(0) }
    var showAod by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) {
            if (activeSource == 1) onEpeverStartBleScan() else onStartScan()
        }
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

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val ensureNotifPermission = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    DisposableEffect(showAod) {
        onAodActiveChange(showAod)
        onDispose {
            if (showAod) onAodActiveChange(false)
        }
    }

    if (showAod) {
        AodOverlay(state = state, onDismiss = { showAod = false })
        return
    }

    Scaffold(
        containerColor = BgCanvas,
        bottomBar = {
            if (activeSource == 0) {
                NavigationBar(containerColor = PanelBg) {
                val tabs = listOf(
                    "Live" to "L",
                    "Hlth" to "H",
                    "Hours" to "1h",
                    "Alrt" to "A",
                    "Hist" to "D",
                    "Sync" to "R",
                    "About" to "S",
                )
                tabs.forEachIndexed { idx, (label, badge) ->
                    val savedHours = state.completedHourRecords.size
                    val dot = when {
                        idx == 2 && savedHours > 0 -> "${savedHours}h"
                        idx == 3 && state.warnings.isNotEmpty() -> "${state.warnings.size}"
                        else -> badge
                    }
                    val iconColor = when {
                        idx == 3 && state.warnings.isNotEmpty() -> BadRed
                        idx == 5 && state.remoteMode == "viewer" -> InfoBlue
                        idx == 5 && state.remoteMode == "host" -> GoodGreen
                        tab == idx -> AccentTeal
                        else -> InkMuted
                    }
                    NavigationBarItem(
                        selected = tab == idx,
                        onClick = { tab = idx },
                        icon = {
                            Text(
                                dot,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = iconColor,
                            )
                        },
                        label = {
                            Text(
                                label,
                                fontSize = 9.sp,
                                lineHeight = 10.sp,
                                letterSpacing = 0.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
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
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("JK BMS PRO", color = InkMain, fontSize = 16.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.1.sp)
                    val stColor = when {
                        state.connState == "Connected" && state.lastRxAgeSec > 12L -> WarnAmber
                        state.connState == "Connected" -> GoodGreen
                        state.connState == "Remote" -> com.jkbms.monitor.ui.InfoBlue
                        state.connState == "Remote (Stale)" -> WarnAmber
                        state.connState in listOf("Retrying", "Connecting", "Discovering") -> WarnAmber
                        state.connState == "Failed" -> BadRed
                        else -> InkMuted
                    }
                    val ageTag = when {
                        state.connState == "Connected" && state.lastRxAgeSec >= 0L -> " · ${state.lastRxAgeSec}s"
                        state.connState.startsWith("Remote") && state.lastRxAgeSec >= 0L -> " · ${state.lastRxAgeSec}s"
                        state.connState == "Retrying" && state.reconnectAttempt > 0 -> " · #${state.reconnectAttempt}"
                        else -> ""
                    }
                    Text(
                        "${state.connState.uppercase()}$ageTag${if (state.deviceName.isNotBlank()) " · ${state.deviceName}" else ""} · RO",
                        color = stColor,
                        fontSize = 11.5.sp,
                        lineHeight = 13.sp,
                        letterSpacing = 0.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (activeSource == 0) {
                    if (state.connState == "Connected") {
                        OutlinedButton(
                            onClick = onDisconnect,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) { Text("Disc", color = InkMain, fontSize = 11.sp) }
                    } else {
                        Button(
                            onClick = requestBleAndScan,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentTeal),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text(if (state.isScanning) "Scanning…" else "Scan BMS", color = Color(0xFF090D16), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Compact top device switcher: monitor JK BMS & EPEVER Inverter simultaneously
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val bmsDot = when {
                    state.connState == "Connected" -> GoodGreen
                    state.connState == "Remote" -> InfoBlue
                    state.connState in listOf("Retrying", "Connecting", "Discovering") -> WarnAmber
                    else -> InkMuted
                }
                val invDot = when {
                    epeverState.connState == "Connected" -> GoodGreen
                    epeverState.connState == "Remote" -> InfoBlue
                    epeverState.connState in listOf("Retrying", "Connecting", "Scanning", "Listening", "Remote (Stale)") -> WarnAmber
                    epeverState.connState == "Failed" -> BadRed
                    else -> InkMuted
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .background(if (activeSource == 0) AccentAmber.copy(alpha = 0.16f) else SubPanelBg, RoundedCornerShape(7.dp))
                        .border(1.dp, if (activeSource == 0) AccentAmber else BorderCol, RoundedCornerShape(7.dp))
                        .clickable { activeSource = 0 }
                        .padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).background(bmsDot, CircleShape))
                    Spacer(Modifier.size(5.dp))
                    Text("JK BMS", color = if (activeSource == 0) AccentAmber else InkSoft, fontSize = 12.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold)
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .background(if (activeSource == 1) InfoBlue.copy(alpha = 0.16f) else SubPanelBg, RoundedCornerShape(7.dp))
                        .border(1.dp, if (activeSource == 1) InfoBlue else BorderCol, RoundedCornerShape(7.dp))
                        .clickable { activeSource = 1 }
                        .padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).background(invDot, CircleShape))
                    Spacer(Modifier.size(5.dp))
                    Text(
                        "EPEVER (${if (epeverState.transport == "remote") "CLOUD" else epeverState.transport.uppercase()})",
                        color = if (activeSource == 1) InfoBlue else InkSoft,
                        fontSize = 12.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            if (activeSource == 1) {
                EpeverTab(
                    state = epeverState,
                    onSelectTransport = onEpeverSelectTransport,
                    onConnectWifi = onEpeverConnectWifi,
                    onScanWifiLan = onEpeverScanWifiLan,
                    onToggleWakeInit = onEpeverToggleWakeInit,
                    onStartBleScan = requestBleAndScan,
                    onConnectBle = onEpeverConnectBle,
                    onDisconnect = onEpeverDisconnect,
                    onSelectProfile = onEpeverSelectProfile,
                    onSelectSlave = onEpeverSelectSlave,
                    onStartWifiListener = onEpeverStartWifiListener,
                    onOpenStickSetup = onEpeverOpenStickSetup,
                    onEnableStickLocalMode = onEpeverEnableStickLocalMode,
                    onRestoreCloudMode = onEpeverRestoreCloudMode,
                    onCopyWifiDiag = onEpeverCopyWifiDiag,
                    remoteMode = state.remoteMode,
                    remotePin = state.remotePin,
                    remoteHostId = state.remoteHostId,
                    remoteDiag = state.remoteDiag,
                    onStartRemoteHost = onStartRemoteHost,
                    onStartRemoteWatch = { code ->
                        ensureNotifPermission()
                        onStartRemoteWatch(code)
                    },
                    onStopRemote = onStopRemote,
                    onGeneratePin = onGeneratePin,
                    onCopyRemoteCode = onCopyRemoteCode,
                    onShareRemoteLink = onShareRemoteLink,
                    onOpenRemoteTab = {
                        activeSource = 0
                        tab = 5
                    },
                )
            } else {
                when (tab) {
                    0 -> LiveTab(
                        state = state,
                        keepAwake = keepAwake,
                        onConnect = onConnect,
                        onToggleAwake = onToggleAwake,
                        onOpenAod = { showAod = true },
                        onAnchorActual = onAnchorActual,
                        onResetActual = onResetActual,
                        onGoAlerts = { tab = 3 },
                        onGoRemote = { tab = 5 },
                        onResetDriftTimers = onResetDriftTimers,
                        onCopyRawFrames = onCopyRawFrames,
                        epeverState = epeverState,
                        onOpenInverter = { activeSource = 1 },
                    )
                    1 -> HealthTab(state = state)
                    2 -> HourlyUsageTab(
                        state = state,
                        onExportCsv = onExportHourlyCsv,
                        onClear = onClearHourlyUsage,
                    )
                    3 -> AlertsTab(
                        state = state,
                        onUpdateNotify = onSaveNotify,
                        onTestAlert = onTestAlert,
                        onAcknowledge = onAcknowledge,
                        onClearHistory = onClearAlerts,
                    )
                    4 -> HistoryTab(
                        state = state,
                        onExportCsv = onExportCsv,
                        onClearDays = onClearDays,
                    )
                    5 -> RemoteTab(
                        state = state,
                        onStartRemoteHost = onStartRemoteHost,
                        onStartRemoteWatch = { code ->
                            ensureNotifPermission()
                            onStartRemoteWatch(code)
                        },
                        onPasteAndWatch = {
                            ensureNotifPermission()
                            onPasteAndWatch()
                        },
                        onStopRemote = onStopRemote,
                        onCopyRemoteCode = onCopyRemoteCode,
                        onShareRemoteLink = onShareRemoteLink,
                        onGeneratePin = onGeneratePin,
                        onRemoveSavedRemote = onRemoveSavedRemote,
                        onSetRemoteInterval = onSetRemoteInterval,
                        onTestRemote = onTestRemote,
                        onToggleRemoteHourly = { enabled ->
                            if (enabled) ensureNotifPermission()
                            onToggleRemoteHourly(enabled)
                        },
                        onSendRemoteHourlyNow = {
                            ensureNotifPermission()
                            onSendRemoteHourlyNow()
                        },
                        onGoLive = { tab = 0 },
                    )
                    6 -> SettingsTab()
                }
            }
        }
    }
}
