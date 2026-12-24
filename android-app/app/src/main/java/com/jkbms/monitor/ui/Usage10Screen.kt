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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.Active10Window
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.ConsumptionBlock10
import com.jkbms.monitor.bms.JkProtocol
import com.jkbms.monitor.bms.USAGE_STEPS
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

@Composable
fun Usage10Tab(
    state: BmsUiState,
    onToggleNotifStep: (Int, Boolean) -> Unit,
    onTestNotifStep: (Int) -> Unit,
    onResetActiveStep: (Int) -> Unit,
    onClearHistoryStep: (Int) -> Unit,
    onExportCsvStep: (Int) -> Unit,
    onExportAllCsv: () -> Unit,
) {
    // 0 = All Steps Overview (5%..100%), otherwise specific stepPct (5, 10, 15, ... 100)
    var selectedStep by remember { mutableIntStateOf(0) }
    val df = SimpleDateFormat("MMM d, HH:mm:ss", Locale.US)
    val totalLoggedBlocks = state.usageStepBlocks.values.sumOf { it.size }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        // 0) Horizontally scrollable step picker: All | 5% | 10% | 15% ... | 100%
        item {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PanelBg, RoundedCornerShape(10.dp))
                    .border(1.dp, BorderCol, RoundedCornerShape(10.dp))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    StepChip(
                        label = "All",
                        count = totalLoggedBlocks,
                        active = selectedStep == 0,
                        notifOn = false,
                        onClick = { selectedStep = 0 },
                    )
                }
                items(USAGE_STEPS) { step ->
                    StepChip(
                        label = "$step%",
                        count = state.usageStepBlocks[step]?.size ?: 0,
                        active = selectedStep == step,
                        notifOn = state.usageStepNotifEnabled[step] ?: false,
                        onClick = { selectedStep = step },
                    )
                }
            }
        }

        if (selectedStep == 0) {
            // ALL STEPS OVERVIEW (5%..100%)
            item {
                PanelCard(borderColor = AccentAmber.copy(alpha = 0.45f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                "ALL DROP STEPS (5% – 100%)",
                                color = AccentAmber,
                                style = tightStyle(11.5f, 1.1f, 0.25f),
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Tap any step (5%, 10%, 15%…100%) to inspect timestamps, load consumed, and notification toggle.",
                                color = InkMuted,
                                style = tightStyle(10.5f, 1.2f, 0f),
                            )
                        }
                        OutlinedButton(
                            onClick = onExportAllCsv,
                            enabled = totalLoggedBlocks > 0,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text(
                                "Export All",
                                color = if (totalLoggedBlocks > 0) InfoBlue else InkMuted,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            items(USAGE_STEPS) { step ->
                val win = state.activeStepWindows[step] ?: Active10Window()
                val blocks = state.usageStepBlocks[step].orEmpty()
                val notifOn = state.usageStepNotifEnabled[step] ?: false
                OverviewStepCard(
                    stepPct = step,
                    win = win,
                    blocks = blocks,
                    notifOn = notifOn,
                    onClick = { selectedStep = step },
                )
            }
        } else {
            // SINGLE STEP DETAIL VIEW
            val win = state.activeStepWindows[selectedStep] ?: Active10Window()
            val blocks = state.usageStepBlocks[selectedStep].orEmpty()
            val notifOn = state.usageStepNotifEnabled[selectedStep] ?: false
            val usedPct = if (win.active) (win.startSocPct - win.currentSocPct).coerceIn(0, selectedStep) else 0
            val targetSoc = if (win.active) (win.startSocPct - selectedStep).coerceAtLeast(0) else 0
            val onBatSec = win.loadOnBatterySec.toLong()
            val wallElapsedSec = if (win.active && win.startTimeMs > 0L) {
                max(0L, ((win.lastSampleMs.takeIf { it > 0L } ?: System.currentTimeMillis()) - win.startTimeMs) / 1_000L)
            } else 0L
            val activeAvgW = when {
                win.loadOnBatterySec >= 1.0 -> win.consumedWh / (win.loadOnBatterySec / 3600.0)
                win.isLoadActive -> win.peakLoadW
                else -> 0.0
            }
            val avgKwh = if (blocks.isNotEmpty()) blocks.map { it.totalKwh }.average() else 0.0
            val avgDurSec = if (blocks.isNotEmpty()) blocks.map { it.loadOnBatterySec }.average() else 0.0
            val peakLoadAll = blocks.maxOfOrNull { it.peakLoadW } ?: win.peakLoadW

            item {
                PanelCard(borderColor = if (notifOn) AccentAmber.copy(alpha = 0.45f) else BorderCol) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                "$selectedStep% CONSUMPTION ALERTS",
                                color = AccentAmber,
                                style = tightStyle(11.5f, 1.1f, 0.25f),
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (notifOn) {
                                    "Push notification after every $selectedStep% drop with start/end time & total load"
                                } else {
                                    "Notifications paused (still logging every $selectedStep% block below)"
                                },
                                color = InkMuted,
                                style = tightStyle(10.5f, 1.2f, 0f),
                            )
                        }
                        Switch(
                            checked = notifOn,
                            onCheckedChange = { onToggleNotifStep(selectedStep, it) },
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
                            onClick = { onTestNotifStep(selectedStep) },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentAmber),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text("Test $selectedStep% Alert", color = BgCanvas, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { onExportCsvStep(selectedStep) },
                            enabled = blocks.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(32.dp),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text("Export $selectedStep% CSV", color = if (blocks.isNotEmpty()) InfoBlue else InkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            item {
                PanelCard(borderColor = InfoBlue.copy(alpha = 0.45f)) {
                    SectionHeader(
                        "Active $selectedStep% Window",
                        if (win.active) {
                            "${win.startSocPct}% → $targetSoc% · ${if (win.isLoadActive) "ON BAT" else "PAUSED"}"
                        } else "Waiting",
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (win.active) "$usedPct% of $selectedStep% consumed" else "Connect BMS to start tracking",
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
                        val frac = (usedPct.toFloat() / selectedStep.toFloat()).coerceIn(0f, 1f)
                        if (frac > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(frac.coerceAtLeast(0.03f))
                                    .height(8.dp)
                                    .background(
                                        when {
                                            frac >= 0.8f -> BadRed
                                            frac >= 0.5f -> AccentAmber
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
                            label = "ON BATTERY",
                            value = formatDurShort(onBatSec),
                            sub = when {
                                !win.active -> "—"
                                win.isLoadActive -> "Running"
                                else -> "Paused (0 load)"
                            },
                            valueColor = if (win.active && !win.isLoadActive) WarnAmber else InfoBlue,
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
                                "Started: ${df.format(Date(win.startTimeMs))} · Span ${formatDurShort(wallElapsedSec)}",
                                color = InkMuted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            SmallChipButton(text = "Reset", onClick = { onResetActiveStep(selectedStep) })
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MicroTile("BLOCKS", "${blocks.size}", "$selectedStep% drops", InkMain, Modifier.weight(1f))
                    MicroTile("AVG kWh", if (blocks.isNotEmpty()) JkProtocol.fmt(avgKwh, 2) else "—", "per $selectedStep%", GoodGreen, Modifier.weight(1f))
                    MicroTile("AVG TIME", if (blocks.isNotEmpty()) formatDurShort(avgDurSec.toLong()) else "—", "on battery", InfoBlue, Modifier.weight(1f))
                    MicroTile("PEAK W", if (peakLoadAll > 0.0) JkProtocol.fmt(peakLoadAll, 0) else "—", "max load", BadRed, Modifier.weight(1f))
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "COMPLETED $selectedStep% BLOCKS (${blocks.size})",
                        color = AccentAmber,
                        style = tightStyle(11f, 1.1f, 0.25f),
                        fontWeight = FontWeight.Bold,
                    )
                    if (blocks.isNotEmpty()) {
                        SmallChipButton(text = "Clear Log", danger = true, onClick = { onClearHistoryStep(selectedStep) })
                    }
                }
            }

            if (blocks.isEmpty()) {
                item {
                    PanelCard {
                        Text(
                            "No completed $selectedStep% blocks yet. Each time battery SOC drops by $selectedStep%, start time, end time, duration, and total load consumed will appear here.",
                            color = InkMuted,
                            style = tightStyle(11f, 1.3f, 0f),
                        )
                    }
                }
            } else {
                items(blocks, key = { it.id }) { block ->
                    UsageBlockCard(block = block, df = df)
                }
            }
        }
    }
}

@Composable
private fun StepChip(
    label: String,
    count: Int,
    active: Boolean,
    notifOn: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .background(if (active) AccentAmber.copy(alpha = 0.2f) else SubPanelBg, RoundedCornerShape(7.dp))
            .border(1.dp, if (active) AccentAmber else BorderCol, RoundedCornerShape(7.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = if (active) AccentAmber else InkSoft,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        if (count > 0) {
            Text(
                "$count",
                color = if (active) InkMain else GoodGreen,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
            )
        } else if (notifOn) {
            Text("•", color = InfoBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun OverviewStepCard(
    stepPct: Int,
    win: Active10Window,
    blocks: List<ConsumptionBlock10>,
    notifOn: Boolean,
    onClick: () -> Unit,
) {
    val usedPct = if (win.active) (win.startSocPct - win.currentSocPct).coerceIn(0, stepPct) else 0
    val frac = (usedPct.toFloat() / stepPct.toFloat()).coerceIn(0f, 1f)
    val onBatSec = win.loadOnBatterySec.toLong()
    val lastBlock = blocks.firstOrNull()
    val avgKwh = if (blocks.isNotEmpty()) blocks.map { it.totalKwh }.average() else 0.0
    val avgDurSec = if (blocks.isNotEmpty()) blocks.map { it.loadOnBatterySec }.average().toLong() else 0L

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg, RoundedCornerShape(10.dp))
            .border(1.dp, if (blocks.isNotEmpty()) GoodGreen.copy(alpha = 0.35f) else BorderCol, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$stepPct% Drop",
                    color = AccentAmber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (notifOn) "Alert ON" else "Log only",
                    color = if (notifOn) InfoBlue else InkMuted,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                if (blocks.isNotEmpty()) "${blocks.size} logged · ${JkProtocol.fmt(avgKwh, 2)} kWh avg"
                else "${usedPct}/${stepPct}% · ${formatDurShort(onBatSec)}${if (win.active && !win.isLoadActive) " paused" else ""}",
                color = when {
                    blocks.isNotEmpty() -> GoodGreen
                    win.active && !win.isLoadActive -> WarnAmber
                    else -> InkSoft
                },
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .background(TrackBg, RoundedCornerShape(3.dp)),
        ) {
            if (frac > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(frac.coerceAtLeast(0.03f))
                        .height(5.dp)
                        .background(
                            when {
                                frac >= 0.8f -> BadRed
                                frac >= 0.5f -> AccentAmber
                                else -> InfoBlue
                            },
                            RoundedCornerShape(3.dp),
                        ),
                )
            }
        }
        if (lastBlock != null) {
            Text(
                "Last: ${lastBlock.startSocPct}%→${lastBlock.endSocPct}% · ${JkProtocol.fmt(lastBlock.totalKwh, 2)}kWh (${JkProtocol.fmt(lastBlock.totalAh, 1)}Ah) · On bat ${formatDurShort(avgDurSec)} avg · Pk ${JkProtocol.fmt(lastBlock.peakLoadW, 0)}W",
                color = InkMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (win.active) {
            Text(
                "Active: ${JkProtocol.fmt(win.consumedWh / 1000.0, 3)}kWh (${JkProtocol.fmt(win.consumedAh, 1)}Ah) · On bat ${formatDurShort(onBatSec)}${if (win.isLoadActive) "" else " (0 load)"} · Pk ${JkProtocol.fmt(win.peakLoadW, 0)}W",
                color = InkMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun UsageBlockCard(block: ConsumptionBlock10, df: SimpleDateFormat) {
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
                "${formatDurShort(block.loadOnBatterySec)} on bat · ${block.source}",
                color = srcCol,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(5.dp))
        DensePairRow("Start", df.format(Date(block.startTimeMs)), "End", df.format(Date(block.endTimeMs)), InkSoft, InkMain)
        DensePairRow("On Battery", formatDurShort(block.loadOnBatterySec), "Total Span", formatDurShort(block.durationSec), InfoBlue, InkMuted)
        DensePairRow("Load kWh", "${JkProtocol.fmt(block.totalKwh, 3)} kWh", "Ah Used", "${JkProtocol.fmt(block.totalAh, 1)} Ah", AccentAmber, AccentAmber)
        DensePairRow("Avg Load", "${JkProtocol.fmt(block.avgLoadW, 0)} W", "Peak Load", "${JkProtocol.fmt(block.peakLoadW, 0)} W", InfoBlue, BadRed)
        DensePairRow("Min Pack", "${JkProtocol.fmt(block.minPackV, 2)} V", "Avg Temp", "${JkProtocol.fmt(block.avgTempC, 1)} °C", InkSoft, InkSoft)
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
