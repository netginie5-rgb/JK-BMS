package com.jkbms.monitor.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.JkProtocol
import com.jkbms.monitor.bms.NotifySettings
import com.jkbms.monitor.bms.Severity
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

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
                SectionHeader("Recent log samples (60s interval)", "${state.logSamples.size} pts")
                if (state.logSamples.isEmpty()) {
                    Text("No samples saved yet. Readings are recorded automatically every 60 seconds (Excel CSV ready).", color = InkMuted, fontSize = 12.sp)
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
fun SettingsTab() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PanelCard {
            SectionHeader("ABOUT:")
            KvRow("Owner", "Qaiser Niazi")
            KvRow("Email", "netginie1@gmail.com", AccentAmber)
        }
    }
}

private val AOD_SHIFT_OFFSETS = listOf(
    0 to 0,
    -24 to -44,
    24 to -28,
    -26 to 28,
    24 to 40,
    0 to -52,
    -18 to -16,
    26 to 10,
    -16 to 48,
    18 to -46,
)

@Composable
fun AodOverlay(state: BmsUiState, onDismiss: () -> Unit) {
    val r = state.reading
    val col = sevColor(state.severity)
    var shiftIdx by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000L)
            shiftIdx = (shiftIdx + 1) % AOD_SHIFT_OFFSETS.size
        }
    }
    val (targetX, targetY) = AOD_SHIFT_OFFSETS[shiftIdx]
    val offsetX by animateDpAsState(targetValue = targetX.dp, animationSpec = tween(900), label = "aodX")
    val offsetY by animateDpAsState(targetValue = targetY.dp, animationSpec = tween(900), label = "aodY")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { onDismiss() }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        val contentMod = Modifier.offset(x = offsetX, y = offsetY)
        if (r == null) {
            Text(
                "Waiting for JK BMS…\nShift every 10s · Tap anywhere to exit",
                color = InkMuted,
                fontSize = 16.sp,
                modifier = contentMod,
            )
        } else {
            Column(
                modifier = contentMod,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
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
                val cellCount = max(1, state.settings.cellCount)
                val vPct = JkProtocol.estimateSocPctFromCellV(r.packV / cellCount, state.settings.uvp, state.settings.ovp)
                val curveLbl = if (state.settings.ovp < 3.8) "LFP curve" else "NMC"
                Text(
                    "${signedVal(r.powerW, 0)} W  ·  Δ${JkProtocol.fmt(r.spreadMv / 1000.0, 3)} V  ·  ${JkProtocol.fmt(r.maxTempC, 1)} °C",
                    color = InkSoft,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp,
                )
                Text(
                    "Volt % ($curveLbl): ${JkProtocol.fmt(vPct, 0)}% · ${JkProtocol.fmt(r.lowV, 3)}–${JkProtocol.fmt(r.highV, 3)}V",
                    color = InfoBlue,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.5.sp,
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
                Text("Anti-burn-in shift every 10s · Tap to exit", color = InkMuted.copy(alpha = 0.6f), fontSize = 11.sp)
            }
        }
    }
}
