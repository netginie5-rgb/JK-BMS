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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.HOURLY_WINDOWS
import com.jkbms.monitor.bms.HourlySample
import com.jkbms.monitor.bms.HourlyWindowSummary
import com.jkbms.monitor.bms.JkProtocol
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private fun formatOnBatDuration(sec: Long): String {
    val s = max(0L, sec)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val remS = s % 60L
    return when {
        h > 0L -> "${h}h ${m}m"
        m > 0L -> "${m}m ${remS}s"
        else -> "${remS}s"
    }
}

private data class HourBinSlice(
    val hourIndex: Int, // 1 = most recent hour, 2 = 1-2h ago, ...
    val startMs: Long,
    val endMs: Long,
    val hasData: Boolean,
    val usedPct: Double,
    val kwhUsed: Double,
    val ahUsed: Double,
    val avgLoadW: Double,
    val peakLoadW: Double,
    val onBatterySec: Long,
)

private fun sliceHourBins(
    samples: List<HourlySample>,
    hours: Int,
    nowMs: Long,
    capacityAh: Double,
): List<HourBinSlice> {
    val safeCapAh = max(1.0, capacityAh)
    return (1..hours).map { bin ->
        val endMs = nowMs - (bin - 1) * 3_600_000L
        val startMs = nowMs - bin * 3_600_000L
        val inBin = samples.filter { it.timestampMs in startMs..endMs }
        if (inBin.isEmpty()) {
            HourBinSlice(bin, startMs, endMs, false, 0.0, 0.0, 0.0, 0.0, 0.0, 0L)
        } else {
            val wh = inBin.sumOf { it.whUsed }.coerceAtLeast(0.0)
            val ah = inBin.sumOf { it.ahUsed }.coerceAtLeast(0.0)
            val batSec = inBin.sumOf { it.onBatterySec }.coerceAtLeast(0.0)
            val usedPct = (ah / safeCapAh) * 100.0
            val activeDis = inBin.filter { it.currentA < -0.15 && it.powerW < -1.0 }
            val avgW = when {
                batSec >= 1.0 && wh > 0.0 -> wh / (batSec / 3600.0)
                activeDis.isNotEmpty() -> activeDis.map { -it.powerW }.average()
                else -> 0.0
            }
            val pkW = max(
                inBin.maxOfOrNull { it.peakLoadW } ?: 0.0,
                activeDis.maxOfOrNull { -it.powerW } ?: 0.0,
            )
            HourBinSlice(
                hourIndex = bin,
                startMs = startMs,
                endMs = endMs,
                hasData = true,
                usedPct = usedPct,
                kwhUsed = wh / 1000.0,
                ahUsed = ah,
                avgLoadW = avgW,
                peakLoadW = pkW,
                onBatterySec = batSec.toLong().coerceAtLeast(0L),
            )
        }
    }
}

@Composable
fun HourlyUsageTab(
    state: BmsUiState,
    onExportCsv: () -> Unit,
    onClear: () -> Unit,
) {
    // 0 = All (1-24h), 1..24 = focused hour window
    var selectedHours by remember { mutableIntStateOf(0) }
    val capAh = max(1.0, state.settings.capacityAh)
    val summaries = remember(state.hourlySummaries, state.hourlySamples, capAh) {
        if (state.hourlySummaries.size == 24) state.hourlySummaries
        else JkProtocol.computeHourlySummaries(state.hourlySamples, capacityAh = capAh)
    }
    val nowMs = state.hourlySamples.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
    val timeFmt = remember { SimpleDateFormat("MMM d HH:mm", Locale.US) }
    val clockFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 14.dp),
    ) {
        // Header strip: live on-battery timer status + Export/Clear
        item {
            PanelCard(borderColor = if (state.isLoadActiveNow) GoodGreen.copy(alpha = 0.55f) else BorderCol) {
                SectionHeader("Battery Load Usage (1h – 24h)", "${capAh.toInt()} Ah pack")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .background(
                                (if (state.isLoadActiveNow) GoodGreen else WarnAmber).copy(alpha = 0.14f),
                                RoundedCornerShape(6.dp),
                            )
                            .border(
                                0.8.dp,
                                (if (state.isLoadActiveNow) GoodGreen else WarnAmber).copy(alpha = 0.55f),
                                RoundedCornerShape(6.dp),
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (state.isLoadActiveNow) "● ON BATTERY" else "❚❚ PAUSED · 0 LOAD",
                            color = if (state.isLoadActiveNow) GoodGreen else WarnAmber,
                            fontFamily = FontFamily.Monospace,
                            style = tightStyle(10f, 1.0f, 0.1f),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallChipButton("Export CSV", active = state.hourlySamples.isNotEmpty(), onClick = onExportCsv)
                        SmallChipButton("Clear", danger = true, onClick = onClear)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Load drawn from battery only (charging excluded). % used = Ah drawn ÷ pack Ah. Timer pauses at 0 load.",
                    color = InkMuted,
                    fontSize = 10.5.sp,
                )
            }
        }

        // Scrollable selector chips: All (1–24h), 1h, 2h, ... 24h
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                SmallChipButton("All (1–24h)", active = selectedHours == 0) { selectedHours = 0 }
                HOURLY_WINDOWS.forEach { h ->
                    SmallChipButton("${h}h", active = selectedHours == h) { selectedHours = h }
                }
            }
        }

        if (selectedHours == 0) {
            if (state.hourlySamples.isEmpty()) {
                item {
                    PanelCard {
                        Text(
                            "Waiting for battery load…",
                            color = AccentAmber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "Connect your JK BMS (or Remote stream) to track hourly battery usage %, kWh, Ah, average/peak load, and on-battery time.",
                            color = InkMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
            } else {
                items(summaries, key = { it.hours }) { w ->
                    HourlyLoadRow(w = w, onClick = { selectedHours = w.hours })
                }
            }
        } else {
            val w = summaries.firstOrNull { it.hours == selectedHours } ?: HourlyWindowSummary(hours = selectedHours)
            item {
                val rangeMeta = if (w.startTimeMs > 0L && w.endTimeMs > 0L) {
                    "${timeFmt.format(Date(w.startTimeMs))} → ${clockFmt.format(Date(w.endTimeMs))}"
                } else "No load yet"
                PanelCard(borderColor = AccentAmber.copy(alpha = 0.55f)) {
                    SectionHeader("Last ${w.hours} Hour${if (w.hours == 1) "" else "s"} Load", rangeMeta)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        MicroTile(
                            "USED %",
                            "${JkProtocol.fmt(w.usedPct, 1)}%",
                            "${JkProtocol.fmt(w.ahUsed, 1)} Ah",
                            AccentAmber,
                            Modifier.weight(1f),
                        )
                        MicroTile(
                            "ENERGY",
                            "${JkProtocol.fmt(w.kwhUsed, 2)} kWh",
                            "${JkProtocol.fmt(w.whUsed, 0)} Wh",
                            InkMain,
                            Modifier.weight(1f),
                        )
                        MicroTile(
                            "LOAD AVG",
                            "${JkProtocol.fmt(w.avgLoadW, 0)} W",
                            "Pk ${JkProtocol.fmt(w.peakLoadW, 0)} W",
                            InfoBlue,
                            Modifier.weight(1f),
                        )
                        MicroTile(
                            "ON BATTERY",
                            formatOnBatDuration(w.onBatterySec),
                            if (state.isLoadActiveNow) "Running" else "Paused",
                            if (state.isLoadActiveNow) GoodGreen else InkSoft,
                            Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    DensePairRow(
                        "Avg Current",
                        "${JkProtocol.fmt(w.avgLoadA, 1)} A",
                        "Peak Current",
                        "${JkProtocol.fmt(w.peakLoadA, 1)} A",
                        InfoBlue,
                        InkMain,
                    )
                    DensePairRow(
                        "Min Load",
                        "${JkProtocol.fmt(w.minLoadW, 0)} W",
                        "Peak Load",
                        "${JkProtocol.fmt(w.peakLoadW, 0)} W",
                        InkSoft,
                        AccentAmber,
                    )
                }
            }

            // Hour-by-hour battery load breakdown inside the selected window (when > 1h)
            if (selectedHours > 1) {
                val bins = sliceHourBins(state.hourlySamples, selectedHours, nowMs, capAh)
                item {
                    PanelCard {
                        SectionHeader("Hour-by-Hour Load Breakdown", "1h bins")
                        bins.forEach { b ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "H-${b.hourIndex}",
                                    color = AccentAmber,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    style = tightStyle(11f, 1.05f, 0f),
                                    modifier = Modifier.padding(end = 5.dp),
                                )
                                Text(
                                    clockFmt.format(Date(b.startMs)),
                                    color = InkMuted,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(10f, 1.05f, 0f),
                                    modifier = Modifier.weight(0.75f),
                                )
                                Text(
                                    if (!b.hasData) "–" else "${JkProtocol.fmt(b.usedPct, 1)}%",
                                    color = AccentAmber,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    style = tightStyle(10.5f, 1.05f, 0f),
                                    modifier = Modifier.weight(0.75f),
                                )
                                Text(
                                    if (!b.hasData) "–" else "${JkProtocol.fmt(b.kwhUsed, 2)}kWh",
                                    color = InkMain,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(10.5f, 1.05f, 0f),
                                    modifier = Modifier.weight(0.95f),
                                )
                                Text(
                                    if (!b.hasData) "–" else "${JkProtocol.fmt(b.avgLoadW, 0)}W",
                                    color = InfoBlue,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(10.5f, 1.05f, 0f),
                                    modifier = Modifier.weight(0.75f),
                                )
                                Text(
                                    if (!b.hasData) "–" else formatOnBatDuration(b.onBatterySec),
                                    color = InkSoft,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(9.5f, 1.05f, 0f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box(Modifier.fillMaxWidth().height(0.5.dp).background(BorderCol.copy(alpha = 0.5f)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HourlyLoadRow(
    w: HourlyWindowSummary,
    onClick: () -> Unit,
) {
    val hasData = w.sampleCount > 0
    val hasLoad = w.ahUsed > 0.001 || w.onBatterySec > 0L
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg, RoundedCornerShape(10.dp))
            .border(0.9.dp, BorderCol, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${w.hours}h",
                    color = AccentAmber,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = tightStyle(14f, 1.05f, 0f),
                )
                Text(
                    when {
                        !hasData -> "No data yet"
                        !hasLoad -> "0.00 kWh · 0.0 Ah"
                        else -> "${JkProtocol.fmt(w.kwhUsed, 2)} kWh · ${JkProtocol.fmt(w.ahUsed, 1)} Ah"
                    },
                    color = if (hasLoad) InkMain else InkMuted,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    style = tightStyle(12f, 1.05f, -0.1f),
                )
            }
            Text(
                if (hasData) "${JkProtocol.fmt(w.usedPct, 1)}% drawn" else "–",
                color = if (hasLoad) AccentAmber else InkMuted,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                style = tightStyle(12f, 1.05f, 0f),
            )
        }
        if (hasData) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Avg ${JkProtocol.fmt(w.avgLoadW, 0)}W · Pk ${JkProtocol.fmt(w.peakLoadW, 0)}W · ${JkProtocol.fmt(w.avgLoadA, 1)}A",
                    color = InfoBlue,
                    fontFamily = FontFamily.Monospace,
                    style = tightStyle(10f, 1.05f, 0f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "On bat ${formatOnBatDuration(w.onBatterySec)}",
                    color = if (w.onBatterySec > 0L) GoodGreen else InkMuted,
                    fontFamily = FontFamily.Monospace,
                    style = tightStyle(10f, 1.05f, 0f),
                    maxLines = 1,
                )
            }
        }
    }
}
