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
import kotlin.math.abs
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
    val samples: Int,
    val kwhUsed: Double,
    val ahUsed: Double,
    val avgLoadW: Double,
    val peakLoadW: Double,
    val onBatterySec: Long,
    val driftedCellIdx: Int,
    val driftedMv: Double,
)

private fun sliceHourBins(samples: List<HourlySample>, hours: Int, nowMs: Long): List<HourBinSlice> {
    return (1..hours).map { bin ->
        val endMs = nowMs - (bin - 1) * 3_600_000L
        val startMs = nowMs - bin * 3_600_000L
        val inBin = samples.filter { it.timestampMs in startMs..endMs }
        if (inBin.isEmpty()) {
            HourBinSlice(bin, startMs, endMs, 0, 0.0, 0.0, 0.0, 0.0, 0L, -1, 0.0)
        } else {
            val wh = inBin.sumOf { it.whUsed }
            val ah = inBin.sumOf { it.ahUsed }
            val batSec = inBin.sumOf { it.onBatterySec }
            val dis = inBin.filter { it.currentA < -0.15 || it.ahUsed > 0.0 }
            val avgW = when {
                batSec >= 1.0 && wh > 0.0 -> wh / (batSec / 3600.0)
                dis.isNotEmpty() -> dis.map { max(0.0, -it.powerW) }.average()
                else -> 0.0
            }
            val pkW = max(
                inBin.maxOfOrNull { it.peakLoadW } ?: 0.0,
                dis.maxOfOrNull { max(0.0, -it.powerW) } ?: 0.0,
            )
            val driftPeak = inBin.maxByOrNull { abs(it.driftedMv) }
            HourBinSlice(
                hourIndex = bin,
                startMs = startMs,
                endMs = endMs,
                samples = inBin.size,
                kwhUsed = wh / 1000.0,
                ahUsed = ah,
                avgLoadW = avgW,
                peakLoadW = pkW,
                onBatterySec = batSec.toLong().coerceAtLeast(0L),
                driftedCellIdx = driftPeak?.driftedCellIdx ?: -1,
                driftedMv = driftPeak?.driftedMv ?: 0.0,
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
    val summaries = remember(state.hourlySummaries, state.hourlySamples) {
        if (state.hourlySummaries.size == 24) state.hourlySummaries
        else JkProtocol.computeHourlySummaries(state.hourlySamples)
    }
    val nowMs = state.hourlySamples.lastOrNull()?.timestampMs ?: System.currentTimeMillis()
    val spanHours = remember(state.hourlySamples) {
        if (state.hourlySamples.size < 2) 0.0
        else (state.hourlySamples.last().timestampMs - state.hourlySamples.first().timestampMs) / 3_600_000.0
    }
    val timeFmt = remember { SimpleDateFormat("MMM d HH:mm", Locale.US) }
    val clockFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 14.dp),
    ) {
        // Header strip: live on-battery timer status + sample span + Export/Clear
        item {
            PanelCard(borderColor = if (state.isLoadActiveNow) GoodGreen.copy(alpha = 0.55f) else BorderCol) {
                SectionHeader(
                    "Hourly Usage (1h – 24h)",
                    "${state.hourlySamples.size} pts · ${JkProtocol.fmt(spanHours, 1)}h span",
                )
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
                    "Rolling 1–24 hour battery used, load stats, on-battery timer (stops at 0 load), and which cell drifted most.",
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
                            "Collecting hourly samples…",
                            color = AccentAmber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "Connect your JK BMS (or Remote stream). Each minute of telemetry updates 1h through 24h battery consumption, load W/A, on-battery time, and drifted cell #.",
                            color = InkMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
            } else {
                items(summaries, key = { it.hours }) { w ->
                    HourlyOverviewRow(
                        w = w,
                        driftWarnMv = state.settings.driftWarnMv,
                        driftCritMv = state.settings.driftCritMv,
                        onClick = { selectedHours = w.hours },
                    )
                }
            }
        } else {
            val w = summaries.firstOrNull { it.hours == selectedHours } ?: HourlyWindowSummary(hours = selectedHours)
            item {
                val rangeMeta = if (w.startTimeMs > 0L && w.endTimeMs > 0L) {
                    "${timeFmt.format(Date(w.startTimeMs))} → ${clockFmt.format(Date(w.endTimeMs))}"
                } else "No samples yet"
                PanelCard(borderColor = AccentAmber.copy(alpha = 0.55f)) {
                    SectionHeader("Last ${w.hours} Hour${if (w.hours == 1) "" else "s"}", rangeMeta)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        MicroTile(
                            "USED",
                            "${JkProtocol.fmt(w.kwhUsed, 2)} kWh",
                            "${JkProtocol.fmt(w.ahUsed, 1)} Ah",
                            AccentAmber,
                            Modifier.weight(1f),
                        )
                        MicroTile(
                            "SOC",
                            "${if (w.socDropPct > 0) "-${w.socDropPct}" else if (w.socDropPct < 0) "+${-w.socDropPct}" else "0"}%",
                            "${w.socStartPct}%→${w.socEndPct}%",
                            if (w.socDropPct > 0) WarnAmber else GoodGreen,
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
                        "Charged",
                        "${JkProtocol.fmt(w.kwhCharged, 2)} kWh (${JkProtocol.fmt(w.ahCharged, 1)} Ah)",
                        "Current",
                        "Avg ${JkProtocol.fmt(w.avgLoadA, 1)}A · Pk ${JkProtocol.fmt(w.peakLoadA, 1)}A",
                        GoodGreen,
                        InkMain,
                    )
                    DensePairRow(
                        "Min Load",
                        "${JkProtocol.fmt(w.minLoadW, 0)} W",
                        "Max Temp",
                        "${JkProtocol.fmt(w.maxTempC, 1)} °C",
                        InkSoft,
                        if (w.maxTempC >= state.settings.highTempC - 5) WarnAmber else InkMain,
                    )
                    DensePairRow(
                        "Samples",
                        "${w.sampleCount} buckets",
                        "Spread",
                        "${JkProtocol.fmt(w.maxSpreadMv, 0)} mV",
                        InkSoft,
                        if (w.maxSpreadMv >= state.settings.driftCritMv) BadRed else if (w.maxSpreadMv >= state.settings.driftWarnMv) WarnAmber else GoodGreen,
                    )
                }
            }

            // Highlighted Most Drifted Cell card
            item {
                val driftAbs = abs(w.maxDriftMv)
                val driftCol = when {
                    w.mostDriftedCellIdx < 0 -> InkMuted
                    driftAbs >= state.settings.driftCritMv -> BadRed
                    driftAbs >= state.settings.driftWarnMv -> WarnAmber
                    else -> GoodGreen
                }
                PanelCard(borderColor = if (driftAbs >= state.settings.driftWarnMv) driftCol.copy(alpha = 0.65f) else BorderCol) {
                    SectionHeader(
                        "Most Drifted Cell (${w.hours}h)",
                        if (w.mostDriftedCellIdx >= 0) "C${w.mostDriftedCellIdx + 1}" else "None",
                    )
                    if (w.mostDriftedCellIdx < 0) {
                        Text("No cell drift recorded in this window yet.", color = InkMuted, fontSize = 11.sp)
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    "Cell C${w.mostDriftedCellIdx + 1}",
                                    color = driftCol,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(22f, 1.05f, -0.2f),
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "Peak drift from average cell voltage",
                                    color = InkMuted,
                                    fontSize = 10.5.sp,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "${signedVal(w.maxDriftMv, 1)} mV",
                                    color = driftCol,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(19f, 1.05f, -0.2f),
                                    fontWeight = FontWeight.Bold,
                                )
                                val spreadPair = if (w.spreadHighCellIdx >= 0 && w.spreadLowCellIdx >= 0) {
                                    "Δ${JkProtocol.fmt(w.maxSpreadMv, 0)}mV (C${w.spreadHighCellIdx + 1}↔C${w.spreadLowCellIdx + 1})"
                                } else "Δ${JkProtocol.fmt(w.maxSpreadMv, 0)}mV"
                                Text(spreadPair, color = InkSoft, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                            }
                        }

                        if (w.topDriftedCells.isNotEmpty()) {
                            Spacer(Modifier.height(7.dp))
                            Box(Modifier.fillMaxWidth().height(1.dp).background(BorderCol))
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "TOP DRIFTED CELLS",
                                color = InfoBlue,
                                style = tightStyle(9.5f, 1.05f, 0.2f),
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(4.dp))
                            val maxBar = max(1.0, w.topDriftedCells.maxOf { it.maxAbsDriftMv })
                            w.topDriftedCells.forEach { rank ->
                                val rCol = when {
                                    rank.maxAbsDriftMv >= state.settings.driftCritMv -> BadRed
                                    rank.maxAbsDriftMv >= state.settings.driftWarnMv -> WarnAmber
                                    else -> InfoBlue
                                }
                                LoadBar(
                                    "C${rank.cellIndex + 1} (${rank.driftHits}x peak)",
                                    "${signedVal(rank.signedDriftMv, 1)} mV",
                                    (rank.maxAbsDriftMv / maxBar) * 100.0,
                                    rCol,
                                )
                            }
                        }
                    }
                }
            }

            // Hour-by-hour breakdown inside the selected window (when > 1h)
            if (selectedHours > 1) {
                val bins = sliceHourBins(state.hourlySamples, selectedHours, nowMs)
                item {
                    PanelCard {
                        SectionHeader("Hour-by-Hour Breakdown", "1h bins")
                        bins.forEach { b ->
                            val binDriftCol = when {
                                b.driftedCellIdx < 0 -> InkMuted
                                abs(b.driftedMv) >= state.settings.driftCritMv -> BadRed
                                abs(b.driftedMv) >= state.settings.driftWarnMv -> WarnAmber
                                else -> InkSoft
                            }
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
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                                Text(
                                    clockFmt.format(Date(b.startMs)),
                                    color = InkMuted,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(10f, 1.05f, 0f),
                                    modifier = Modifier.weight(0.9f),
                                )
                                Text(
                                    if (b.samples == 0) "–" else "${JkProtocol.fmt(b.kwhUsed, 2)}kWh",
                                    color = InkMain,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(10.5f, 1.05f, 0f),
                                    modifier = Modifier.weight(1.05f),
                                )
                                Text(
                                    if (b.samples == 0) "–" else "${JkProtocol.fmt(b.avgLoadW, 0)}W",
                                    color = InfoBlue,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(10.5f, 1.05f, 0f),
                                    modifier = Modifier.weight(0.85f),
                                )
                                Text(
                                    if (b.driftedCellIdx >= 0) "C${b.driftedCellIdx + 1} ${signedVal(b.driftedMv, 0)}mV" else "–",
                                    color = binDriftCol,
                                    fontFamily = FontFamily.Monospace,
                                    style = tightStyle(10f, 1.05f, 0f),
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
private fun HourlyOverviewRow(
    w: HourlyWindowSummary,
    driftWarnMv: Double,
    driftCritMv: Double,
    onClick: () -> Unit,
) {
    val hasData = w.sampleCount > 0
    val driftAbs = abs(w.maxDriftMv)
    val driftCol = when {
        !hasData || w.mostDriftedCellIdx < 0 -> InkMuted
        driftAbs >= driftCritMv -> BadRed
        driftAbs >= driftWarnMv -> WarnAmber
        else -> GoodGreen
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg, RoundedCornerShape(10.dp))
            .border(
                0.9.dp,
                if (hasData && driftAbs >= driftCritMv) BadRed.copy(alpha = 0.55f) else BorderCol,
                RoundedCornerShape(10.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${w.hours}h",
                    color = AccentAmber,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = tightStyle(14f, 1.05f, 0f),
                )
                Text(
                    if (hasData) "${JkProtocol.fmt(w.kwhUsed, 2)} kWh · ${JkProtocol.fmt(w.ahUsed, 1)} Ah" else "No data yet",
                    color = if (hasData) InkMain else InkMuted,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    style = tightStyle(12f, 1.05f, -0.1f),
                )
            }
            Text(
                if (hasData && w.mostDriftedCellIdx >= 0) "C${w.mostDriftedCellIdx + 1} ${signedVal(w.maxDriftMv, 0)}mV" else "–",
                color = driftCol,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                style = tightStyle(11.5f, 1.05f, 0f),
            )
        }
        if (hasData) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val socTxt = "${w.socStartPct}%→${w.socEndPct}% (${if (w.socDropPct > 0) "-${w.socDropPct}" else if (w.socDropPct < 0) "+${-w.socDropPct}" else "0"}%)"
                Text(
                    "SOC $socTxt",
                    color = InkSoft,
                    fontFamily = FontFamily.Monospace,
                    style = tightStyle(10f, 1.05f, 0f),
                    maxLines = 1,
                )
                Text(
                    "Avg ${JkProtocol.fmt(w.avgLoadW, 0)}W · Pk ${JkProtocol.fmt(w.peakLoadW, 0)}W · Bat ${formatOnBatDuration(w.onBatterySec)}",
                    color = InfoBlue,
                    fontFamily = FontFamily.Monospace,
                    style = tightStyle(10f, 1.05f, 0f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
