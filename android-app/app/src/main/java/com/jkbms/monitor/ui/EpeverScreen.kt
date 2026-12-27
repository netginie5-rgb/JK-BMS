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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.EpeverProtocol
import com.jkbms.monitor.bms.EpeverReading
import com.jkbms.monitor.bms.EpeverUiState
import com.jkbms.monitor.bms.SettingsAudit
import com.jkbms.monitor.bms.Severity
import kotlin.math.max

@Suppress("UNUSED_PARAMETER")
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
    onStartWifiListener: () -> Unit = {},
    onOpenStickSetup: () -> Unit = {},
    onEnableStickLocalMode: (Boolean) -> Unit = {},
    onRestoreCloudMode: () -> Unit = {},
    onCopyWifiDiag: () -> Unit = {},
    remoteMode: String = "off",
    remotePin: String = "",
    remoteHostId: String = "",
    remoteDiag: String = "",
    onStartRemoteHost: () -> Unit = {},
    onStartRemoteWatch: (String) -> Unit = {},
    onStopRemote: () -> Unit = {},
    onGeneratePin: () -> Unit = {},
    onCopyRemoteCode: (String) -> Unit = {},
    onShareRemoteLink: (String) -> Unit = {},
    onOpenRemoteTab: () -> Unit = {},
) {
    val isConnected = state.connState == "Connected"
    val isListening = state.connState == "Listening" || state.isListening
    val isRemote = state.connState == "Remote" || state.connState == "Remote (Stale)"
    val isBusy = state.connState in listOf("Connecting", "Retrying", "Scanning", "Listening") ||
        state.isScanningWifi ||
        state.isScanning ||
        state.isConfiguringStick

    val statusLabel = when {
        state.connState == "Remote" -> "REMOTE LIVE"
        state.connState == "Remote (Stale)" -> "REMOTE PAUSED"
        state.isConfiguringStick -> "CONFIGURING…"
        isConnected && state.lastRxAgeSec > 12L -> "WAITING"
        isConnected -> "CONNECTED"
        isListening -> "LISTENING…"
        state.isScanningWifi || state.isScanning || state.connState == "Scanning" -> "SEARCHING…"
        state.connState == "Connecting" || state.connState == "Retrying" -> "CONNECTING…"
        else -> "OFFLINE"
    }
    val stColor = when {
        state.connState == "Remote" -> InfoBlue
        state.connState == "Remote (Stale)" -> WarnAmber
        isConnected && state.lastRxAgeSec > 12L -> WarnAmber
        isConnected -> GoodGreen
        isBusy -> WarnAmber
        state.connState == "Failed" -> BadRed
        else -> InkMuted
    }
    val r = state.reading
    val wifiActive = state.transport == "wifi"
    val bleActive = state.transport == "ble"
    val remoteActive = state.transport == "remote"

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 18.dp),
    ) {
        // 1) Clean Connection Header (no technical network/protocol clutter)
        item {
            PanelCard(borderColor = if (isConnected) GoodGreen.copy(alpha = 0.45f) else stColor.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(modifier = Modifier.size(10.dp).background(stColor, CircleShape))
                        Column {
                            Text(
                                "EPEVER INVERTER",
                                color = InkMain,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.4.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (r != null && (isConnected || isRemote)) "$statusLabel · ${r.profile}" else statusLabel,
                                color = stColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (isConnected || isListening || state.connState == "Connecting" || state.connState == "Retrying") {
                        SmallChipButton(
                            text = if (isListening) "Stop" else "Disconnect",
                            danger = true,
                            onClick = onDisconnect,
                        )
                    } else if (remoteActive) {
                        SmallChipButton(
                            text = if (remoteMode == "viewer" || remoteMode == "host") "Stop Cloud" else "Cloud Setup",
                            danger = remoteMode == "viewer" || remoteMode == "host",
                            onClick = {
                                if (remoteMode == "viewer" || remoteMode == "host") onStopRemote() else onOpenRemoteTab()
                            },
                        )
                    } else {
                        Button(
                            onClick = { if (wifiActive) onScanWifiLan() else onStartBleScan() },
                            enabled = !state.isScanningWifi && !state.isScanning,
                            colors = ButtonDefaults.buttonColors(containerColor = if (wifiActive) AccentAmber else InfoBlue),
                            modifier = Modifier.height(32.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text(
                                when {
                                    state.isScanningWifi || state.isScanning -> "Searching…"
                                    wifiActive -> "Connect"
                                    else -> "Scan"
                                },
                                color = Color(0xFF090D16),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    cleanStatusMessage(state.statusNote),
                    color = if (isConnected || state.connState == "Remote") InkSoft else stColor,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SubPanelBg, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )

                Spacer(Modifier.height(7.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (wifiActive) AccentAmber.copy(alpha = 0.18f) else SubPanelBg,
                                RoundedCornerShape(7.dp),
                            )
                            .border(1.dp, if (wifiActive) AccentAmber else BorderCol, RoundedCornerShape(7.dp))
                            .clickable { onSelectTransport("wifi") }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "WiFi",
                            color = if (wifiActive) AccentAmber else InkSoft,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (bleActive) InfoBlue.copy(alpha = 0.18f) else SubPanelBg,
                                RoundedCornerShape(7.dp),
                            )
                            .border(1.dp, if (bleActive) InfoBlue else BorderCol, RoundedCornerShape(7.dp))
                            .clickable { onSelectTransport("ble") }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Bluetooth",
                            color = if (bleActive) InfoBlue else InkSoft,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                if (remoteActive) GoodGreen.copy(alpha = 0.18f) else SubPanelBg,
                                RoundedCornerShape(7.dp),
                            )
                            .border(1.dp, if (remoteActive) GoodGreen else BorderCol, RoundedCornerShape(7.dp))
                            .clickable { onSelectTransport("remote") }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Remote",
                            color = if (remoteActive) GoodGreen else InkSoft,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                // Solar-Guardian-style Remote Internet Cloud Panel (powered by existing Firestore relay)
                if (remoteActive) {
                    var pinInput by remember { mutableStateOf("") }
                    val formattedPin = if (remotePin.length == 6) {
                        "${remotePin.substring(0, 3)} ${remotePin.substring(3, 6)}"
                    } else ""
                    Spacer(Modifier.height(7.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SubPanelBg, RoundedCornerShape(8.dp))
                            .border(0.9.dp, if (remoteMode == "host") GoodGreen.copy(alpha = 0.55f) else if (remoteMode == "viewer") InfoBlue.copy(alpha = 0.55f) else BorderCol, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "REMOTE INTERNET (CLOUD)",
                                color = InkMain,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp,
                            )
                            Text(
                                when (remoteMode) {
                                    "host" -> "HOSTING LIVE"
                                    "viewer" -> "VIEWING LIVE"
                                    else -> "READY"
                                },
                                color = when (remoteMode) {
                                    "host" -> GoodGreen
                                    "viewer" -> InfoBlue
                                    else -> InkMuted
                                },
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            "Monitor your inverter & JK BMS from anywhere over mobile data or WiFi. Keep one phone at home as Host, then enter its 6-digit PIN on any other phone.",
                            color = InkSoft,
                            fontSize = 10.sp,
                            lineHeight = 13.5.sp,
                        )

                        // Viewer PIN entry
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = pinInput,
                                onValueChange = { pinInput = it.trim().take(64) },
                                label = { Text("6-Digit PIN or Pairing Code", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1.6f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = InfoBlue,
                                    unfocusedBorderColor = BorderCol,
                                    focusedTextColor = InkMain,
                                    unfocusedTextColor = InkMain,
                                    focusedLabelColor = InfoBlue,
                                    unfocusedLabelColor = InkMuted,
                                    focusedContainerColor = PanelBg,
                                    unfocusedContainerColor = PanelBg,
                                ),
                            )
                            Button(
                                onClick = {
                                    val code = pinInput.trim()
                                    if (code.isNotEmpty()) onStartRemoteWatch(code)
                                },
                                enabled = pinInput.trim().length >= 6,
                                colors = ButtonDefaults.buttonColors(containerColor = InfoBlue),
                                modifier = Modifier.height(42.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(7.dp),
                            ) {
                                Text("Watch", color = Color(0xFF090D16), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        // Host controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        if (remoteMode == "host") GoodGreen.copy(alpha = 0.2f) else PanelBg,
                                        RoundedCornerShape(7.dp),
                                    )
                                    .border(0.9.dp, if (remoteMode == "host") GoodGreen else BorderCol, RoundedCornerShape(7.dp))
                                    .clickable {
                                        if (remoteMode == "host") onGeneratePin() else onStartRemoteHost()
                                    }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (remoteMode == "host") {
                                        if (formattedPin.isNotEmpty()) "PIN: $formattedPin (New)" else "Generate PIN"
                                    } else {
                                        "Host This Phone"
                                    },
                                    color = if (remoteMode == "host") GoodGreen else InkMain,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (remoteMode == "host" && remoteHostId.isNotBlank()) {
                                SmallChipButton(
                                    text = "Share",
                                    active = true,
                                    onClick = { onShareRemoteLink(remoteHostId) },
                                )
                                SmallChipButton(
                                    text = "Copy",
                                    active = false,
                                    onClick = { onCopyRemoteCode(if (remotePin.length == 6) remotePin else remoteHostId) },
                                )
                            } else {
                                SmallChipButton(
                                    text = "QR & Full Setup",
                                    active = false,
                                    onClick = onOpenRemoteTab,
                                )
                            }
                        }

                        if (remoteDiag.isNotBlank()) {
                            Text(
                                remoteDiag,
                                color = InkMuted,
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Official Solar Guardian cloud explanation + one-tap stick restore
                        if (state.detectedStickIp.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(AccentAmber.copy(alpha = 0.12f), RoundedCornerShape(7.dp))
                                    .border(0.9.dp, AccentAmber.copy(alpha = 0.55f), RoundedCornerShape(7.dp))
                                    .clickable(enabled = !state.isConfiguringStick) { onRestoreCloudMode() }
                                    .padding(vertical = 6.dp, horizontal = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (state.isConfiguringStick) "Switching stick to Solar Guardian…"
                                    else "Restore Stick to Official Solar Guardian Cloud",
                                    color = if (state.isConfiguringStick) InkMuted else AccentAmber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            "Note: EPEVER's sg.mysolarguardian.com server has no public API for third-party apps; Remote mode above uses this app's own cloud stream.",
                            color = InkMuted,
                            fontSize = 9.2.sp,
                            lineHeight = 12.5.sp,
                        )
                    }
                }

                // Out-of-the-box WiFi helpers (clean, plain-English — zero IP/TCP/port clutter)
                if (wifiActive && !isConnected && !isRemote) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    if (isListening) WarnAmber.copy(alpha = 0.2f) else SubPanelBg,
                                    RoundedCornerShape(7.dp),
                                )
                                .border(
                                    0.9.dp,
                                    if (isListening) WarnAmber else BorderCol,
                                    RoundedCornerShape(7.dp),
                                )
                                .clickable {
                                    if (isListening) onDisconnect() else onStartWifiListener()
                                }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (isListening) "Listening… (Tap to stop)" else "Listen Mode",
                                color = if (isListening) WarnAmber else InkSoft,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (state.detectedStickIp.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(AccentAmber.copy(alpha = 0.14f), RoundedCornerShape(7.dp))
                                    .border(0.9.dp, AccentAmber.copy(alpha = 0.65f), RoundedCornerShape(7.dp))
                                    .clickable { onOpenStickSetup() }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "Open Stick Setup",
                                    color = AccentAmber,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (state.detectedStickIp.isNotBlank() || state.detectedStickInfo.isNotBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            buildString {
                                if (state.detectedStickIp.isNotBlank()) append("Stick: ${state.detectedStickIp}")
                                if (state.detectedStickInfo.isNotBlank()) {
                                    if (isNotEmpty()) append(" · ")
                                    append(state.detectedStickInfo)
                                }
                            },
                            color = InkMuted,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 13.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SubPanelBg, RoundedCornerShape(6.dp))
                                .border(0.7.dp, BorderCol, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }

                    if (isListening && state.phoneWifiIp.isNotBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            "Phone IP: ${state.phoneWifiIp} · Ports 8899 / 9999",
                            color = WarnAmber,
                            fontSize = 9.8.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(WarnAmber.copy(alpha = 0.10f), RoundedCornerShape(6.dp))
                                .border(0.7.dp, WarnAmber.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }

                    if (state.detectedStickIp.isNotBlank() && state.stickModeHint in listOf("cloud", "locked")) {
                        Spacer(Modifier.height(5.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1.25f)
                                    .background(
                                        if (state.isConfiguringStick) SubPanelBg else GoodGreen.copy(alpha = 0.16f),
                                        RoundedCornerShape(7.dp),
                                    )
                                    .border(
                                        0.9.dp,
                                        if (state.isConfiguringStick) BorderCol else GoodGreen.copy(alpha = 0.65f),
                                        RoundedCornerShape(7.dp),
                                    )
                                    .clickable(enabled = !state.isConfiguringStick) {
                                        onEnableStickLocalMode(false)
                                    }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (state.isConfiguringStick) "Configuring…" else "Enable Local Mode (Port 9999)",
                                    color = if (state.isConfiguringStick) InkMuted else GoodGreen,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(0.95f)
                                    .background(
                                        if (state.isConfiguringStick) SubPanelBg else AccentAmber.copy(alpha = 0.14f),
                                        RoundedCornerShape(7.dp),
                                    )
                                    .border(
                                        0.9.dp,
                                        if (state.isConfiguringStick) BorderCol else AccentAmber.copy(alpha = 0.7f),
                                        RoundedCornerShape(7.dp),
                                    )
                                    .clickable(enabled = !state.isConfiguringStick) {
                                        onEnableStickLocalMode(true)
                                    }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "Local-Only (Port 9999)",
                                    color = if (state.isConfiguringStick) InkMuted else AccentAmber,
                                    fontSize = 9.8.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Collapsed-by-default manual address & port fallback for strict WiFi networks
                    var showManual by remember { mutableStateOf(false) }
                    var hostInput by remember(state.detectedStickIp, state.wifiHost) {
                        mutableStateOf(
                            state.detectedStickIp.ifBlank {
                                state.wifiHost.ifBlank { "10.10.100.254" }
                            },
                        )
                    }
                    var portInput by remember(state.wifiPort) {
                        mutableStateOf((if (state.wifiPort > 0) state.wifiPort else 9999).toString())
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SubPanelBg, RoundedCornerShape(7.dp))
                            .border(0.9.dp, if (showManual) InfoBlue.copy(alpha = 0.6f) else BorderCol, RoundedCornerShape(7.dp))
                            .clickable { showManual = !showManual }
                            .padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (showManual) "Hide Manual Connect" else "Manual Connect (Address & Port)",
                            color = if (showManual) InfoBlue else InkMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (showManual) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = hostInput,
                                onValueChange = { hostInput = it },
                                label = { Text("Address", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1.7f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = InfoBlue,
                                    unfocusedBorderColor = BorderCol,
                                    focusedTextColor = InkMain,
                                    unfocusedTextColor = InkMain,
                                    focusedLabelColor = InfoBlue,
                                    unfocusedLabelColor = InkMuted,
                                    focusedContainerColor = SubPanelBg,
                                    unfocusedContainerColor = SubPanelBg,
                                ),
                            )
                            OutlinedTextField(
                                value = portInput,
                                onValueChange = { v -> portInput = v.filter { it.isDigit() }.take(5) },
                                label = { Text("Port", fontSize = 10.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(0.9f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = InfoBlue,
                                    unfocusedBorderColor = BorderCol,
                                    focusedTextColor = InkMain,
                                    unfocusedTextColor = InkMain,
                                    focusedLabelColor = InfoBlue,
                                    unfocusedLabelColor = InkMuted,
                                    focusedContainerColor = SubPanelBg,
                                    unfocusedContainerColor = SubPanelBg,
                                ),
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Button(
                            onClick = {
                                val h = hostInput.trim()
                                val p = portInput.toIntOrNull()?.coerceIn(1, 65535) ?: 9999
                                if (h.isNotBlank()) onConnectWifi(h, p, "auto")
                            },
                            enabled = hostInput.trim().isNotBlank() && !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = InfoBlue),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.fillMaxWidth().height(34.dp),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text(
                                "Connect",
                                color = Color(0xFF060A12),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    // Collapsed-by-default WiFi Diagnostics & Setup Guide (raw details for troubleshooting)
                    var showDiag by remember { mutableStateOf(false) }
                    val hasDiag = state.wifiDiagLines.isNotEmpty()
                    val diagAlert = state.connState == "Failed" && hasDiag
                    Spacer(Modifier.height(5.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SubPanelBg, RoundedCornerShape(7.dp))
                            .border(
                                0.9.dp,
                                when {
                                    showDiag -> AccentAmber.copy(alpha = 0.7f)
                                    diagAlert -> WarnAmber.copy(alpha = 0.65f)
                                    else -> BorderCol
                                },
                                RoundedCornerShape(7.dp),
                            )
                            .clickable { showDiag = !showDiag }
                            .padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            when {
                                showDiag -> "Hide WiFi Diagnostics & Setup Guide"
                                diagAlert -> "WiFi Diagnostics & Setup Guide (Tap to view)"
                                else -> "WiFi Diagnostics & Setup Guide"
                            },
                            color = when {
                                showDiag -> AccentAmber
                                diagAlert -> WarnAmber
                                else -> InkMuted
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (showDiag) {
                        Spacer(Modifier.height(6.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SubPanelBg, RoundedCornerShape(7.dp))
                                .border(0.8.dp, BorderCol, RoundedCornerShape(7.dp))
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (state.stickHttpOpen && state.detectedStickIp.isNotBlank()) {
                                        "DIAGNOSTIC LOG (Web :80 Open)"
                                    } else {
                                        "DIAGNOSTIC LOG"
                                    },
                                    color = if (state.stickHttpOpen) GoodGreen else InfoBlue,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.4.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Box(
                                    modifier = Modifier
                                        .background(AccentAmber.copy(alpha = 0.16f), RoundedCornerShape(5.dp))
                                        .border(0.8.dp, AccentAmber.copy(alpha = 0.6f), RoundedCornerShape(5.dp))
                                        .clickable { onCopyWifiDiag() }
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        "Copy Report",
                                        color = AccentAmber,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            if (hasDiag) {
                                Text(
                                    state.wifiDiagLines.takeLast(14).joinToString("\n"),
                                    color = InkSoft,
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 12.5.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(BgCanvas, RoundedCornerShape(5.dp))
                                        .border(0.6.dp, BorderCol, RoundedCornerShape(5.dp))
                                        .padding(horizontal = 6.dp, vertical = 5.dp),
                                )
                            } else {
                                Text(
                                    "Tap Connect once to capture WiFi stick discovery, open ports, and AT replies.",
                                    color = InkMuted,
                                    fontSize = 9.5.sp,
                                    lineHeight = 13.sp,
                                )
                            }

                            Text(
                                "EPEVER WiFi-2.4G-RJ45-D Setup",
                                color = InkMain,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "1. Open Stick Setup (http://<ip> — default AP IPs: 10.10.100.254, 192.168.169.2, 11.11.11.254, or 192.168.4.1; hotspot HN_EP… pw 12345678; login admin/admin if asked).\n" +
                                    "2. Set Protocol = TCP-Server, Port = 9999, TCP Time Out = 0, Save, then power-cycle the stick (wait 6–12 s).\n" +
                                    "3. Keep serial baud at 115200 8N1 and close the Solar Guardian app while connecting.\n" +
                                    "4. Newer NW9272_LPT270_HuiNeng firmware may revert to cloud-only after reboot — if it reverts, use Bluetooth, an Elfin EW11 / USR-W610, or an ESP32 (ESPHome) RS-485 bridge.",
                                color = InkMuted,
                                fontSize = 9.3.sp,
                                lineHeight = 13.sp,
                            )
                        }
                    }
                }

                // Clean Bluetooth device picker (names only — no addresses or UUIDs)
                if (bleActive && !isConnected && state.scannedDevices.isNotEmpty()) {
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "NEARBY INVERTERS",
                        color = InkMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    )
                    Spacer(Modifier.height(3.dp))
                    state.scannedDevices.forEach { dev ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .background(SubPanelBg, RoundedCornerShape(6.dp))
                                .border(
                                    0.9.dp,
                                    if (dev.likelyEpever) InfoBlue.copy(alpha = 0.6f) else BorderCol,
                                    RoundedCornerShape(6.dp),
                                )
                                .clickable { onConnectBle(dev.address, dev.name) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                dev.name,
                                color = if (dev.likelyEpever) InfoBlue else InkMain,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text("Tap to connect", color = InkMuted, fontSize = 9.5.sp)
                        }
                    }
                } else if (bleActive && !isConnected && state.bleName.isNotBlank() && state.scannedDevices.isEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SubPanelBg, RoundedCornerShape(6.dp))
                            .border(0.8.dp, InfoBlue.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .clickable { onConnectBle(state.bleAddress, state.bleName) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            state.bleName,
                            color = InfoBlue,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("Reconnect", color = InkSoft, fontSize = 9.5.sp)
                    }
                }
            }
        }

        // 2) Animated Power Flow Diagram (spacious layout — zero overlap)
        item {
            PanelCard {
                SectionHeader("Power Flow", r?.chargingStage ?: "Standby")
                SolarGuardianFlowDiagram(reading = r)
            }
        }

        // 3) Quick Energy & Status Strip
        item {
            PanelCard {
                SectionHeader("Energy Summary", "Daily & Total")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    MicroTile("PV TODAY", EpeverProtocol.fmtOpt(r?.pvTodayKwh, 2, "kWh"), valueColor = AccentAmber, modifier = Modifier.weight(1f))
                    MicroTile("PV TOTAL", EpeverProtocol.fmtOpt(r?.pvTotalKwh, 1, "kWh"), valueColor = GoodGreen, modifier = Modifier.weight(1f))
                    MicroTile("LOAD TODAY", EpeverProtocol.fmtOpt(r?.loadTodayKwh, 2, "kWh"), valueColor = WarnAmber, modifier = Modifier.weight(1f))
                    MicroTile("LOAD TOTAL", EpeverProtocol.fmtOpt(r?.loadTotalKwh, 1, "kWh"), valueColor = InfoBlue, modifier = Modifier.weight(1f))
                }
            }
        }

        // 4) PV Solar Complete Details
        item {
            PanelCard {
                SectionHeader("PV Solar Details", r?.pvStatus ?: "Standby")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MicroTile("POWER", EpeverProtocol.fmtOpt(r?.pvPower, 0, " W"), valueColor = AccentAmber, modifier = Modifier.weight(1f))
                    MicroTile("VOLTAGE", EpeverProtocol.fmtOpt(r?.pvVoltage, 1, " V"), valueColor = InkMain, modifier = Modifier.weight(1f))
                    MicroTile("CURRENT", EpeverProtocol.fmtOpt(r?.pvCurrent, 2, " A"), valueColor = InkMain, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(5.dp))
                DensePairRow(
                    "Status", r?.pvStatus ?: "Standby",
                    "Power", EpeverProtocol.fmtOpt(r?.pvPower, 1, " W"),
                    c1 = statusTint(r?.pvStatus),
                    c2 = AccentAmber,
                )
                DensePairRow(
                    "Today Energy", EpeverProtocol.fmtOpt(r?.pvTodayKwh, 2, " kWh"),
                    "Total Energy", EpeverProtocol.fmtOpt(r?.pvTotalKwh, 1, " kWh"),
                    c1 = GoodGreen,
                    c2 = GoodGreen,
                )
            }
        }

        // 5) Utility / Grid Complete Details
        item {
            PanelCard {
                SectionHeader("Utility / Grid Details", r?.gridStatus ?: "Standby")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MicroTile("POWER", EpeverProtocol.fmtOpt(r?.gridPower, 0, " W"), valueColor = InfoBlue, modifier = Modifier.weight(1f))
                    MicroTile("VOLTAGE", EpeverProtocol.fmtOpt(r?.gridVoltage, 1, " V"), valueColor = InkMain, modifier = Modifier.weight(1f))
                    MicroTile("CURRENT", EpeverProtocol.fmtOpt(r?.gridCurrent, 2, " A"), valueColor = InkMain, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(5.dp))
                DensePairRow(
                    "Grid Status", r?.gridStatus ?: "Standby",
                    "Total Energy", EpeverProtocol.fmtOpt(r?.gridTotalKwh, 1, " kWh"),
                    c1 = statusTint(r?.gridStatus),
                    c2 = InfoBlue,
                )
            }
        }

        // 6) AC Load Complete Details
        item {
            PanelCard {
                SectionHeader("AC Load Details", r?.loadStatus ?: "Standby")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MicroTile("POWER", EpeverProtocol.fmtOpt(r?.loadPower, 0, " W"), valueColor = WarnAmber, modifier = Modifier.weight(1f))
                    MicroTile("VOLTAGE", EpeverProtocol.fmtOpt(r?.loadVoltage, 1, " V"), valueColor = InkMain, modifier = Modifier.weight(1f))
                    MicroTile("CURRENT", EpeverProtocol.fmtOpt(r?.loadCurrent, 2, " A"), valueColor = InkMain, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(5.dp))
                DensePairRow(
                    "Load Status", r?.loadStatus ?: "Standby",
                    "Power", EpeverProtocol.fmtOpt(r?.loadPower, 1, " W"),
                    c1 = statusTint(r?.loadStatus),
                    c2 = WarnAmber,
                )
                DensePairRow(
                    "Today Energy", EpeverProtocol.fmtOpt(r?.loadTodayKwh, 2, " kWh"),
                    "Total Energy", EpeverProtocol.fmtOpt(r?.loadTotalKwh, 1, " kWh"),
                    c1 = WarnAmber,
                    c2 = InfoBlue,
                )
            }
        }

        // 7) Battery & Inverter Complete Details
        item {
            PanelCard {
                val soc = r?.batterySocPct
                SectionHeader("Battery & Inverter Details", r?.chargingStage ?: "Standby")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    MicroTile(
                        "SOC",
                        soc?.let { "$it%" } ?: "–",
                        valueColor = if ((soc ?: 100) < 25) BadRed else GoodGreen,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile("VOLTAGE", EpeverProtocol.fmtOpt(r?.batteryVoltage, 2, " V"), valueColor = GoodGreen, modifier = Modifier.weight(1f))
                    MicroTile("CURRENT", EpeverProtocol.fmtOpt(r?.batteryCurrent, 2, " A"), valueColor = InkMain, modifier = Modifier.weight(1f))
                }
                if (soc != null) {
                    Spacer(Modifier.height(5.dp))
                    LoadBar(
                        label = "Battery Charge Level",
                        valueText = "$soc%",
                        pct = soc.toDouble(),
                        color = when {
                            soc < 20 -> BadRed
                            soc < 45 -> WarnAmber
                            else -> GoodGreen
                        },
                    )
                }
                Spacer(Modifier.height(5.dp))
                DensePairRow(
                    "Battery Power", EpeverProtocol.fmtOpt(r?.batteryPower, 1, " W"),
                    "Stage", r?.chargingStage ?: "Standby",
                    c1 = when {
                        (r?.batteryPower ?: 0.0) > 5.0 -> GoodGreen
                        (r?.batteryPower ?: 0.0) < -5.0 -> WarnAmber
                        else -> InkMain
                    },
                    c2 = AccentAmber,
                )
                DensePairRow(
                    "Today Min V", EpeverProtocol.fmtOpt(r?.todayBatMinV, 2, " V"),
                    "Today Max V", EpeverProtocol.fmtOpt(r?.todayBatMaxV, 2, " V"),
                    c1 = InfoBlue,
                    c2 = GoodGreen,
                )
                DensePairRow(
                    "Battery Temp", EpeverProtocol.fmtOpt(r?.batteryTempC, 1, "°C"),
                    "Inverter Temp", EpeverProtocol.fmtOpt(r?.inverterTempC, 1, "°C"),
                    c1 = if ((r?.batteryTempC ?: 0.0) > 45.0) BadRed else InkMain,
                    c2 = if ((r?.inverterTempC ?: 0.0) > 65.0) BadRed else InkMain,
                )
                DensePairRow(
                    "Model Family", r?.profile ?: "Waiting",
                    "Mode", if (isRemote || remoteActive) "Remote" else if (wifiActive) "WiFi" else "Bluetooth",
                    c1 = InkSoft,
                    c2 = if (isRemote) InfoBlue else InkSoft,
                )
            }
        }

        // 8) Dual Power Trend Chart
        item {
            PanelCard {
                SectionHeader("PV & Load Power Trend", "Last ${max(state.pvHistory.size, state.loadHistory.size)} pts")
                DualPowerChart(pv = state.pvHistory, load = state.loadHistory)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("— PV Solar (W)", color = GoodGreen, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                    Text("— AC Load (W)", color = WarnAmber, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 9) JK BMS vs EPEVER Settings Audit & Full Lists
        item {
            SettingsAuditCard()
        }
    }
}

@Composable
private fun SettingsAuditCard() {
    var mode by remember { mutableStateOf("issues") } // issues | compare | jk | epever
    val comps = remember { SettingsAudit.comparisons() }
    val jkList = remember { SettingsAudit.jkAllSettings() }
    val epList = remember { SettingsAudit.epeverAllSettings() }
    val crit = comps.count { it.severity == Severity.CRITICAL }
    val warn = comps.count { it.severity == Severity.WARN }
    val ok = comps.count { it.severity == Severity.OK }

    PanelCard {
        SectionHeader("JK BMS vs EPEVER Audit", "${SettingsAudit.MODEL}")
        Text(
            "$crit critical · $warn review · $ok matched (16S LFP 300Ah)",
            color = InkMuted,
            fontSize = 10.sp,
        )
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                "issues" to "Issues (${crit + warn})",
                "compare" to "Compare",
                "jk" to "JK (${jkList.size})",
                "epever" to "EPEV (${epList.size})",
            ).forEach { (id, label) ->
                val active = mode == id
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (active) AccentAmber.copy(alpha = 0.16f) else SubPanelBg,
                            RoundedCornerShape(6.dp),
                        )
                        .border(
                            0.9.dp,
                            if (active) AccentAmber else BorderCol,
                            RoundedCornerShape(6.dp),
                        )
                        .clickable { mode = id }
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (active) AccentAmber else InkSoft,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        when (mode) {
            "issues", "compare" -> {
                val list = if (mode == "issues") comps.filter { it.severity != Severity.OK } else comps
                list.forEach { c ->
                    val col = when (c.severity) {
                        Severity.CRITICAL -> BadRed
                        Severity.WARN -> WarnAmber
                        Severity.OK -> GoodGreen
                    }
                    val badge = when (c.severity) {
                        Severity.CRITICAL -> "CRIT"
                        Severity.WARN -> "WARN"
                        Severity.OK -> "OK"
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .background(SubPanelBg, RoundedCornerShape(6.dp))
                            .border(0.7.dp, col.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                c.parameter,
                                color = InkMain,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(badge, color = col, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            "JK: ${c.jkValue}  |  EP: ${c.epeverValue}  (${c.diff})",
                            color = InkSoft,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.5.sp,
                        )
                        Text(c.advice, color = InkMuted, fontSize = 9.5.sp, lineHeight = 12.sp)
                    }
                }
            }
            "jk" -> {
                jkList.forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "${item.group} · ${item.label}",
                            color = InkSoft,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            item.value,
                            color = AccentAmber,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 9.5.sp,
                        )
                    }
                }
            }
            "epever" -> {
                epList.forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "${item.group} · ${item.label}",
                            color = InkSoft,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            item.value,
                            color = InfoBlue,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 9.5.sp,
                        )
                    }
                }
            }
        }
    }
}

private fun cleanStatusMessage(raw: String): String {
    val msg = raw.trim()
    if (msg.isEmpty()) return "Tap Connect to find your inverter automatically."
    // Ensure transient technical strings stay friendly, without hiding real errors
    val lower = msg.lowercase()
    val isErrorLike = lower.contains("non-modbus") ||
        lower.contains("did not") ||
        lower.contains("could not") ||
        lower.contains("cloud-only") ||
        lower.contains("failed") ||
        lower.contains("busy") ||
        lower.contains("closed") ||
        lower.contains("reverted") ||
        lower.contains("blocks") ||
        lower.contains("unrecognized") ||
        lower.contains("not on wifi")
    if (isErrorLike) return msg
    return when {
        lower.contains("tcp open") || lower.contains("probing") -> "Connecting to inverter…"
        lower.contains("0x04") || lower.contains("modbus") -> "Reading inverter data…"
        else -> msg
    }
}

private fun statusTint(status: String?): Color = when (status?.lowercase()) {
    "generating", "normal", "active", "charging" -> GoodGreen
    "low voltage", "high voltage", "abnormal" -> WarnAmber
    "disconnected" -> BadRed
    "idle" -> AccentAmber
    else -> InkSoft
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
    val batCharging = batW > 2.0
    val batDischarging = batW < -2.0

    val infinite = rememberInfiniteTransition(label = "solar_flow")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "flow_phase",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SubPanelBg, RoundedCornerShape(8.dp))
            .border(0.8.dp, BorderCol, RoundedCornerShape(8.dp))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Top: PV Solar
        FlowNodeBox(
            label = "PV SOLAR",
            mainValue = EpeverProtocol.fmtOpt(reading?.pvPower, 0, " W"),
            subValue = "${EpeverProtocol.fmtOpt(reading?.pvVoltage, 1, "V")} · ${EpeverProtocol.fmtOpt(reading?.pvCurrent, 1, "A")}",
            accent = AccentAmber,
            modifier = Modifier.widthIn(min = 124.dp, max = 180.dp),
        )

        VerticalFlowConnector(
            active = pvFlowing,
            color = AccentAmber,
            phase = phase,
            reverse = false,
        )

        // Middle row: Utility / Grid  <--  Inverter  -->  AC Load
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlowNodeBox(
                label = "UTILITY / GRID",
                mainValue = EpeverProtocol.fmtOpt(reading?.gridPower, 0, " W"),
                subValue = EpeverProtocol.fmtOpt(reading?.gridVoltage, 1, "V"),
                accent = InfoBlue,
                modifier = Modifier.weight(1f),
            )

            HorizontalFlowConnector(
                active = gridFlowing,
                color = InfoBlue,
                phase = phase,
                modifier = Modifier.width(18.dp).height(16.dp),
            )

            Column(
                modifier = Modifier
                    .weight(1.05f)
                    .background(PanelBg, RoundedCornerShape(10.dp))
                    .border(1.3.dp, if (reading != null) AccentAmber else BorderCol, RoundedCornerShape(10.dp))
                    .padding(vertical = 8.dp, horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "INVERTER",
                    color = AccentAmber,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    reading?.profile?.take(10) ?: "EPEVER",
                    color = InkMain,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(
                    EpeverProtocol.fmtOpt(reading?.inverterTempC, 0, "°C"),
                    color = InkMuted,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }

            HorizontalFlowConnector(
                active = loadFlowing,
                color = WarnAmber,
                phase = phase,
                modifier = Modifier.width(18.dp).height(16.dp),
            )

            FlowNodeBox(
                label = "AC LOAD",
                mainValue = EpeverProtocol.fmtOpt(reading?.loadPower, 0, " W"),
                subValue = "${EpeverProtocol.fmtOpt(reading?.loadVoltage, 0, "V")} · ${EpeverProtocol.fmtOpt(reading?.loadCurrent, 1, "A")}",
                accent = WarnAmber,
                modifier = Modifier.weight(1f),
            )
        }

        VerticalFlowConnector(
            active = batCharging || batDischarging,
            color = if (batDischarging) WarnAmber else GoodGreen,
            phase = phase,
            reverse = batDischarging,
        )

        // Bottom: Battery
        FlowNodeBox(
            label = reading?.batterySocPct?.let { "BATTERY $it%" } ?: "BATTERY",
            mainValue = EpeverProtocol.fmtOpt(reading?.batteryVoltage, 2, " V"),
            subValue = "${EpeverProtocol.fmtOpt(reading?.batteryCurrent, 1, "A")} · ${EpeverProtocol.fmtOpt(reading?.batteryTempC, 0, "°C")}",
            accent = GoodGreen,
            modifier = Modifier.widthIn(min = 124.dp, max = 180.dp),
        )
    }
}

@Composable
private fun VerticalFlowConnector(
    active: Boolean,
    color: Color,
    phase: Float,
    reverse: Boolean,
) {
    Canvas(modifier = Modifier.width(16.dp).height(24.dp)) {
        val cx = size.width / 2f
        val startY = 2.dp.toPx()
        val endY = size.height - 2.dp.toPx()
        drawLine(
            color = if (active) color.copy(alpha = 0.55f) else BorderCol,
            start = Offset(cx, startY),
            end = Offset(cx, endY),
            strokeWidth = if (active) 2.4.dp.toPx() else 1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
        if (active) {
            val y = if (reverse) endY - (endY - startY) * phase else startY + (endY - startY) * phase
            drawCircle(color = color, radius = 3.8.dp.toPx(), center = Offset(cx, y))
        }
    }
}

@Composable
private fun HorizontalFlowConnector(
    active: Boolean,
    color: Color,
    phase: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val cy = size.height / 2f
        val startX = 1.dp.toPx()
        val endX = size.width - 1.dp.toPx()
        drawLine(
            color = if (active) color.copy(alpha = 0.55f) else BorderCol,
            start = Offset(startX, cy),
            end = Offset(endX, cy),
            strokeWidth = if (active) 2.4.dp.toPx() else 1.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
        if (active) {
            val x = startX + (endX - startX) * phase
            drawCircle(color = color, radius = 3.6.dp.toPx(), center = Offset(x, cy))
        }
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
            .background(PanelBg, RoundedCornerShape(8.dp))
            .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            color = accent,
            fontSize = 7.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            mainValue,
            color = InkMain,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            subValue,
            color = InkMuted,
            fontSize = 8.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
            Text("Waiting for inverter power samples…", color = InkMuted, fontSize = 10.sp)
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
