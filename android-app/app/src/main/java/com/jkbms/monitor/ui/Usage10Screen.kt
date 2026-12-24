package com.jkbms.monitor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.ConsumptionBlock10
import com.jkbms.monitor.bms.JkProtocol
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

@Composable
fun Usage10Tab(
    state: BmsUiState,
    onToggleNotif: (Boolean) -> Unit,
    onTestNotif: () -> Unit,
    onResetActive: () -> Unit,
    onClearHistory: () -> Unit,
    onExportCsv: () -> Unit,
) {
    val win = state.active10Window
    val blocks = state.usage10Blocks
    val df = SimpleDateFormat("MMM d, HH:mm:ss", Locale.US)

    val usedPct = if (win.active) (win.startSocPct - win.currentSocPct).coerceIn(0, 10) else 0
    val targetSoc = if (win.active) (win.startSocPct - 10).coerceAtLeast(0) else 0
    val elapsedSec = if (win.active && win.startTimeMs > 0L) {
        max(0L, ((win.lastSampleMs.takeIf { it > 0L } ?: System.currentTimeMillis()) - win.startTimeMs) / 1_000L)
    } else 0L
    val activeAvgW = if (win.active && win.loadSamples > 0) win.loadSumW / win.loadSamples else 0.0

    val avgKwh = if (blocks.isNotEmpty()) blocks.map { it.totalKwh }.average() else 0.0
    val avgDurSec = if (blocks.isNotEmpty()) blocks.map { it.durationSec }.average() else 0.0
    val peakLoadAll = blocks.maxOfOrNull { it.peakLoadW } ?: win.peakLoadW

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        // 1) Alert Toggle Header
        item {
            PanelCard(borderColor = if (state.usage10NotifEnabled) AccentAmber.copy(alpha = 0.45f) else BorderCol) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            "10% CONSUMPTION ALERTS",
                            color = AccentAmber,
                            style = tightStyle(11.5f, 1.1f, 0.25f),
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (state.usage10NotifEnabled) {
                                "Push notification after every 10% drop with start/end time & total load"
                            } else {
                                "Notifications paused (still logging every 10% block below)"
                            },
                            color = InkMuted,
                            style = tightStyle(10.5f, 1.2f, 0f),
                        )
                    }
                    Switch(
                        checked = state.usage10NotifEnabled,
                        onCheckedChange = onToggleNotif,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = BgCanvas,
                            checkedTrackColor = AccentAmber,
                            uncheckedThumbColor = InkMuted,
                            uncheckedTrackColor = TrackBg,
                        ),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = onTestNotif,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(32.dp),
                        shape = RoundedCornerShape(7.dp),
                    ) {
                        Text("Test Alert", color = BgCanvas, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onExportCsv,
                        enabled = blocks.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(32.dp),
                        shape = RoundedCornerShape(7.dp),
                    ) {
                        Text("Export CSV", color = if (blocks.isNotEmpty()) InfoBlue else InkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 2) Active 10% Window Progress
        item {
            PanelCard(borderColor = InfoBlue.copy(alpha = 0.45f)) {
                SectionHeader(
                    "Active 10% Window",
                    if (win.active) "${win.startSocPct}% → $targetSoc%" else "Waiting",
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (win.active) "$usedPct% of 10% consumed" else "Connect BMS to start tracking",
                        color = InkMain,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (win.active) "Now ${win.currentSocPct}%" else "—",
                        color = InfoBlue,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .background(TrackBg, RoundedCornerShape(4.dp)),
                ) {
                    val frac = (usedPct / 10f).coerceIn(0f, 1f)
                    if (frac > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac.coerceAtLeast(0.03f))
                                .height(8.dp)
                                .background(
                                    when {
                                        usedPct >= 8 -> BadRed
                                        usedPct >= 5 -> AccentAmber
                                        else -> GoodGreen
                                    },
                                    RoundedCornerShape(4.dp),
                                ),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MicroTile(
                        label = "CONSUMED",
                        value = "${JkProtocol.fmt(win.consumedWh / 1000.0, 3)}kWh",
                        sub = "${JkProtocol.fmt(win.consumedAh, 1)} Ah",
                        valueColor = AccentAmber,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile(
                        label = "ELAPSED",
                        value = formatDurShort(elapsedSec),
                        sub = if (win.active) win.source else "—",
                        valueColor = InfoBlue,
                        modifier = Modifier.weight(1f),
                    )
                    MicroTile(
                        label = "AVG / PEAK",
                        value = "${JkProtocol.fmt(activeAvgW, 0)}W",
                        sub = "pk ${JkProtocol.fmt(win.peakLoadW, 0)}W",
                        valueColor = InkMain,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (win.active && win.startTimeMs > 0L) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Started: ${df.format(Date(win.startTimeMs))}",
                            color = InkMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        SmallChipButton(text = "Reset", onClick = onResetActive)
                    }
                }
            }
        }

        // 3) Summary Tiles
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MicroTile(
                    label = "BLOCKS",
                    value = "${blocks.size}",
                    sub = "10% drops",
                    valueColor = InkMain,
                    modifier = Modifier.weight(1f),
                )
                MicroTile(
                    label = "AVG kWh",
                    value = if (blocks.isNotEmpty()) JkProtocol.fmt(avgKwh, 2) else "—",
                    sub = "per 10%",
                    valueColor = GoodGreen,
                    modifier = Modifier.weight(1f),
                )
                MicroTile(
                    label = "AVG TIME",
                    value = if (blocks.isNotEmpty()) formatDurShort(avgDurSec.toLong()) else "—",
                    sub = "per 10%",
                    valueColor = InfoBlue,
                    modifier = Modifier.weight(1f),
                )
                MicroTile(
                    label = "PEAK W",
                    value = if (peakLoadAll > 0.0) JkProtocol.fmt(peakLoadAll, 0) else "—",
                    sub = "max load",
                    valueColor = BadRed,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 4) History Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "COMPLETED 10% BLOCKS (${blocks.size})",
                    color = AccentAmber,
                    style = tightStyle(11f, 1.1f, 0.25f),
                    fontWeight = FontWeight.Bold,
                )
                if (blocks.isNotEmpty()) {
                    SmallChipButton(text = "Clear Log", danger = true, onClick = onClearHistory)
                }
            }
        }

        if (blocks.isEmpty()) {
            item {
                PanelCard {
                    Text(
                        "No completed 10% blocks yet. Each time battery SOC drops by 10%, start time, end time, duration, and total load consumed will appear here and trigger a notification.",
                        color = InkMuted,
                        style = tightStyle(11f, 1.3f, 0f),
                    )
                }
            }
        } else {
            items(blocks, key = { it.id }) { block ->
                Usage10BlockCard(block = block, df = df)
            }
        }
    }
}

@Composable
private fun Usage10BlockCard(block: ConsumptionBlock10, df: SimpleDateFormat) {
    val srcCol = if (block.source == "Remote") InfoBlue else GoodGreen
    PanelCard(borderColor = BorderCol) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .background(BadRed.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                        .border(0.8.dp, BadRed.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        "${block.startSocPct}% → ${block.endSocPct}%",
                        color = BadRed,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    "-${block.socDropPct}%",
                    color = InkSoft,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                "${formatDurShort(block.durationSec)} · ${block.source}",
                color = srcCol,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(5.dp))
        DensePairRow(
            l1 = "Start",
            v1 = df.format(Date(block.startTimeMs)),
            l2 = "End",
            v2 = df.format(Date(block.endTimeMs)),
            c1 = InkSoft,
            c2 = InkMain,
        )
        DensePairRow(
            l1 = "Load kWh",
            v1 = "${JkProtocol.fmt(block.totalKwh, 3)} kWh",
            l2 = "Ah Used",
            v2 = "${JkProtocol.fmt(block.totalAh, 1)} Ah",
            c1 = AccentAmber,
            c2 = AccentAmber,
        )
        DensePairRow(
            l1 = "Avg Load",
            v1 = "${JkProtocol.fmt(block.avgLoadW, 0)} W",
            l2 = "Peak Load",
            v2 = "${JkProtocol.fmt(block.peakLoadW, 0)} W",
            c1 = InfoBlue,
            c2 = BadRed,
        )
        DensePairRow(
            l1 = "Min Pack",
            v1 = "${JkProtocol.fmt(block.minPackV, 2)} V",
            l2 = "Avg Temp",
            v2 = "${JkProtocol.fmt(block.avgTempC, 1)} °C",
            c1 = InkSoft,
            c2 = InkSoft,
        )
    }
}

private fun formatDurShort(sec: Long): String {
    if (sec <= 0L) return "0m"
    val h = sec / 3600L
    val m = (sec % 3600L) / 60L
    val s = sec % 60L
    return when {
        h >= 24L -> "${h / 24L}d ${h % 24L}h"
        h > 0L -> "${h}h ${m}m"
        m > 0L -> "${m}m ${s}s"
        else -> "${s}s"
    }
}
