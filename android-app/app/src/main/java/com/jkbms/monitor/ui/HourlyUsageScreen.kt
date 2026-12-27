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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.BmsUiState
import com.jkbms.monitor.bms.HourlyRecord
import com.jkbms.monitor.bms.JkProtocol
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

private fun formatHourDuration(sec: Double): String {
    val s = max(0L, sec.toLong())
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val remS = s % 60L
    return when {
        h > 0L -> "${h}h ${m}m"
        m > 0L -> "${m}m ${remS}s"
        else -> "${remS}s"
    }
}

private fun formatHourDurationCompact(sec: Double): String {
    val s = max(0L, sec.toLong())
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val remS = s % 60L
    return when {
        h > 0L -> "${h}h${m}m"
        m > 0L -> "${m}m${if (remS > 0L) " ${remS}s" else ""}"
        else -> "${remS}s"
    }
}

private fun formatSignedMv(mv: Double): String =
    "${if (mv >= 0.0) "+" else ""}${JkProtocol.fmt(mv, 1)} mV"

@Composable
fun HourlyUsageTab(
    state: BmsUiState,
    onExportCsv: () -> Unit,
    onClear: () -> Unit,
) {
    val capAh = max(1.0, state.settings.capacityAh)
    val active = state.activeHourRecord
    val completed = state.completedHourRecords
    var expandLiveCells by remember { mutableStateOf(false) }
    var expandedHourStartMs by remember { mutableLongStateOf(-1L) }

    val dateFmt = remember { SimpleDateFormat("MMM d", Locale.US) }
    val clockFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
    val hasAnyRecord = (active != null && active.sampleCount > 0) || completed.isNotEmpty()

    val onBatSecNow = active?.onBatterySec ?: 0.0
    val progressFrac = (onBatSecNow / JkProtocol.TARGET_HOUR_LOAD_SEC).coerceIn(0.0, 1.0).toFloat()
    val startDateStr = if (active != null && active.hourStartMs > 0L) {
        "${dateFmt.format(Date(active.hourStartMs))} ${clockFmt.format(Date(active.hourStartMs))}"
    } else ""

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(7.dp),
        contentPadding = PaddingValues(bottom = 14.dp),
    ) {
        // Header strip: live on-battery timer status + Export/Clear
        item {
            PanelCard(borderColor = if (state.isLoadActiveNow) GoodGreen.copy(alpha = 0.55f) else BorderCol) {
                SectionHeader("1-Hour Battery Usage", "${capAh.toInt()} Ah pack")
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
                        SmallChipButton("Export CSV", active = hasAnyRecord, onClick = onExportCsv)
                        SmallChipButton("Clear", danger = true, onClick = onClear)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "1 hour completes ONLY after 60m of load drawn from the battery. Timer pauses at 0 load or charging and saves each finished 60m block with load & cell position.",
                    color = InkMuted,
                    fontSize = 10.5.sp,
                )
            }
        }

        // Card 1: Current Active 1-Hour Battery-Load Block (LIVE)
        item {
            val windowLabel = if (startDateStr.isNotEmpty()) {
                "Started $startDateStr"
            } else {
                "Waiting for battery load"
            }
            PanelCard(borderColor = AccentAmber.copy(alpha = 0.6f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "CURRENT HOUR",
                            color = AccentAmber,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            style = tightStyle(11f, 1.05f, 0.3f),
                        )
                        Text(
                            "LIVE",
                            color = GoodGreen,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            style = tightStyle(9f, 1.0f, 0.2f),
                            modifier = Modifier
                                .background(GoodGreen.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                                .border(0.7.dp, GoodGreen.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.5.dp),
                        )
                    }
                    Text(
                        windowLabel,
                        color = InkSoft,
                        fontFamily = FontFamily.Monospace,
                        style = tightStyle(10f, 1.05f, 0f),
                    )
                }

                Spacer(Modifier.height(5.dp))
                // 60-minute clock-hour progress bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(BorderCol.copy(alpha = 0.55f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progressFrac)
                                .background(if (state.isLoadActiveNow) GoodGreen else WarnAmber),
                        )
                    }
                    Text(
                        "${formatHourDuration(onBatSecNow)} / 60m",
                        color = if (state.isLoadActiveNow) GoodGreen else InkMuted,
                        fontFamily = FontFamily.Monospace,
                        style = tightStyle(9.5f, 1.0f, 0f),
                    )
                }

                Spacer(Modifier.height(6.dp))
                if (active == null || active.sampleCount == 0) {
                    Text(
                        "Timer starts automatically when load draws from the battery. At 60m 00s of battery load, the record saves below.",
                        color = InkMuted,
                        fontSize = 11.sp,
                    )
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        MicroTile(
                            "USED %",
                            "${JkProtocol.fmt(active.usedPct, 1)}%",
                            "${JkProtocol.fmt(active.ahUsed, 1)} Ah",
                            AccentAmber,
                            Modifier.weight(1f),
                        )
                        MicroTile(
                            "ENERGY",
                            "${JkProtocol.fmt(active.kwhUsed, 2)} kWh",
                            "${JkProtocol.fmt(active.whUsed, 0)} Wh",
                            InkMain,
                            Modifier.weight(1f),
                        )
                        MicroTile(
                            "LOAD AVG",
                            "${JkProtocol.fmt(active.avgLoadW, 0)} W",
                            "Pk ${JkProtocol.fmt(active.peakLoadW, 0)} W",
                            InfoBlue,
                            Modifier.weight(1f),
                        )
                        MicroTile(
                            "ON BATTERY",
                            formatHourDuration(active.onBatterySec),
                            if (state.isLoadActiveNow) "Running" else "Paused",
                            if (state.isLoadActiveNow) GoodGreen else InkSoft,
                            Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    DensePairRow(
                        "Avg Current",
                        "${JkProtocol.fmt(active.avgLoadA, 1)} A",
                        "Peak Current",
                        "${JkProtocol.fmt(active.peakLoadA, 1)} A",
                        InfoBlue,
                        InkMain,
                    )
                    DensePairRow(
                        "Min Load",
                        "${JkProtocol.fmt(active.minLoadW, 0)} W",
                        "Peak Load",
                        "${JkProtocol.fmt(active.peakLoadW, 0)} W",
                        InkSoft,
                        AccentAmber,
                    )
                    DensePairRow(
                        "Paused / Off",
                        formatHourDuration(active.idleOrOffSec),
                        "Samples",
                        "${active.sampleCount}",
                        InkMuted,
                        InkSoft,
                    )

                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(0.6.dp).background(BorderCol.copy(alpha = 0.65f)))
                    Spacer(Modifier.height(5.dp))

                    CellPositionSummary(
                        rec = active,
                        driftWarnMv = state.settings.driftWarnMv,
                        driftCritMv = state.settings.driftCritMv,
                    )

                    if (active.endCells.isNotEmpty()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            if (expandLiveCells) "▲ Hide Cell Snapshot (${active.endCells.size}S)" else "▼ Show Cell Snapshot (${active.endCells.size}S)",
                            color = InfoBlue,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            style = tightStyle(10f, 1.05f, 0f),
                            modifier = Modifier
                                .clickable { expandLiveCells = !expandLiveCells }
                                .padding(vertical = 2.dp),
                        )
                        if (expandLiveCells) {
                            Spacer(Modifier.height(4.dp))
                            CellSnapshotGrid(
                                cells = active.endCells,
                                driftWarnMv = state.settings.driftWarnMv,
                                driftCritMv = state.settings.driftCritMv,
                            )
                        }
                    }
                }
            }
        }

        // Section Header: Completed Clock-Hour Records
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "COMPLETED HOURS (${completed.size} saved)",
                    color = AccentAmber,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = tightStyle(11f, 1.05f, 0.35f),
                )
                Text(
                    "Tap hour for cells",
                    color = InkMuted,
                    fontFamily = FontFamily.Monospace,
                    style = tightStyle(9.5f, 1.05f, 0f),
                )
            }
        }

        if (completed.isEmpty()) {
            item {
                PanelCard {
                    Text(
                        "No completed hour records yet",
                        color = InkMain,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "Once 60m 00s of actual load has been drawn from the battery, the completed record will automatically save here with % drawn, load stats, paused time, and cell position.",
                        color = InkMuted,
                        fontSize = 10.5.sp,
                    )
                }
            }
        } else {
            items(completed, key = { it.hourStartMs }) { rec ->
                CompletedHourCard(
                    rec = rec,
                    expanded = expandedHourStartMs == rec.hourStartMs,
                    driftWarnMv = state.settings.driftWarnMv,
                    driftCritMv = state.settings.driftCritMv,
                    dateFmt = dateFmt,
                    clockFmt = clockFmt,
                    onToggle = {
                        expandedHourStartMs = if (expandedHourStartMs == rec.hourStartMs) -1L else rec.hourStartMs
                    },
                )
            }
        }
    }
}

@Composable
private fun CompletedHourCard(
    rec: HourlyRecord,
    expanded: Boolean,
    driftWarnMv: Double,
    driftCritMv: Double,
    dateFmt: SimpleDateFormat,
    clockFmt: SimpleDateFormat,
    onToggle: () -> Unit,
) {
    val hasLoad = rec.ahUsed > 0.001 || rec.onBatterySec > 0.0
    val borderColor = if (expanded) InfoBlue.copy(alpha = 0.65f) else BorderCol
    val startDate = dateFmt.format(Date(rec.hourStartMs))
    val endDate = dateFmt.format(Date(rec.hourEndMs))
    val windowLabel = if (startDate == endDate) {
        "$startDate · ${clockFmt.format(Date(rec.hourStartMs))} → ${clockFmt.format(Date(rec.hourEndMs))}"
    } else {
        "$startDate ${clockFmt.format(Date(rec.hourStartMs))} → $endDate ${clockFmt.format(Date(rec.hourEndMs))}"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg, RoundedCornerShape(10.dp))
            .border(0.9.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable { onToggle() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Row 1: Battery-load session span + 60m DONE badge + % drawn
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    windowLabel,
                    color = InkMain,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = tightStyle(10.5f, 1.05f, 0f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "60m",
                    color = GoodGreen,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = tightStyle(8.5f, 1.0f, 0.15f),
                    modifier = Modifier
                        .background(GoodGreen.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                        .border(0.6.dp, GoodGreen.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            Text(
                "${JkProtocol.fmt(rec.usedPct, 1)}% drawn",
                color = if (hasLoad) AccentAmber else InkMuted,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                style = tightStyle(12f, 1.05f, 0f),
            )
        }

        // Row 2: Energy + Ah + On-battery 60m vs Paused time
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${JkProtocol.fmt(rec.kwhUsed, 2)} kWh · ${JkProtocol.fmt(rec.ahUsed, 1)} Ah",
                color = if (hasLoad) InkMain else InkMuted,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                style = tightStyle(10.5f, 1.05f, 0f),
            )
            Text(
                "On ${formatHourDurationCompact(rec.onBatterySec)} · Paused ${formatHourDurationCompact(rec.idleOrOffSec)}",
                color = if (rec.onBatterySec >= 1.0) GoodGreen else InkMuted,
                fontFamily = FontFamily.Monospace,
                style = tightStyle(10f, 1.05f, 0f),
            )
        }

        // Row 3: Load W/A summary
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (hasLoad) {
                    "Avg ${JkProtocol.fmt(rec.avgLoadW, 0)}W · Pk ${JkProtocol.fmt(rec.peakLoadW, 0)}W · Min ${JkProtocol.fmt(rec.minLoadW, 0)}W"
                } else {
                    "0 W load on battery"
                },
                color = if (hasLoad) InfoBlue else InkMuted,
                fontFamily = FontFamily.Monospace,
                style = tightStyle(9.8f, 1.05f, 0f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasLoad) {
                Text(
                    "${JkProtocol.fmt(rec.avgLoadA, 1)}A / Pk ${JkProtocol.fmt(rec.peakLoadA, 1)}A",
                    color = InkSoft,
                    fontFamily = FontFamily.Monospace,
                    style = tightStyle(9.6f, 1.05f, 0f),
                )
            }
        }

        // Row 4: Cell position summary
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(BorderCol.copy(alpha = 0.5f)))
        CellPositionSummary(
            rec = rec,
            driftWarnMv = driftWarnMv,
            driftCritMv = driftCritMv,
        )

        // Expanded end-of-hour per-cell voltage matrix
        if (expanded) {
            Spacer(Modifier.height(2.dp))
            if (rec.endCells.isNotEmpty()) {
                Text(
                    "END-OF-HOUR CELL POSITION (${rec.endCells.size}S)",
                    color = InfoBlue,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = tightStyle(9.5f, 1.0f, 0.2f),
                )
                CellSnapshotGrid(
                    cells = rec.endCells,
                    driftWarnMv = driftWarnMv,
                    driftCritMv = driftCritMv,
                )
            } else {
                Text(
                    "Per-cell snapshot not available for this migrated hour (new completed hours store every cell voltage).",
                    color = InkMuted,
                    fontSize = 10.sp,
                )
            }
        }
    }
}

@Composable
private fun CellPositionSummary(
    rec: HourlyRecord,
    driftWarnMv: Double,
    driftCritMv: Double,
) {
    val packSpan = if (rec.startPackV > 0.0 || rec.endPackV > 0.0) {
        "${JkProtocol.fmt(rec.startPackV, 2)} → ${JkProtocol.fmt(rec.endPackV, 2)} V"
    } else "–"
    val minPackTxt = if (rec.minPackV > 0.0) "Min ${JkProtocol.fmt(rec.minPackV, 2)} V" else "–"
    val spreadCells = if (rec.spreadHighCellIdx >= 0 && rec.spreadLowCellIdx >= 0) {
        "C${rec.spreadHighCellIdx + 1}↔C${rec.spreadLowCellIdx + 1}"
    } else ""
    val spreadColor = when {
        rec.maxSpreadMv >= driftCritMv -> BadRed
        rec.maxSpreadMv >= driftWarnMv -> WarnAmber
        else -> GoodGreen
    }
    val driftColor = when {
        abs(rec.maxDriftMv) >= driftCritMv -> BadRed
        abs(rec.maxDriftMv) >= driftWarnMv -> WarnAmber
        else -> InkSoft
    }
    val driftTxt = if (rec.mostDriftedCellIdx >= 0) {
        "C${rec.mostDriftedCellIdx + 1} ${formatSignedMv(rec.maxDriftMv)}"
    } else "–"

    val validEnd = rec.endCells.filter { it > 0.0 }
    val endRangeTxt = if (validEnd.isNotEmpty()) {
        "${JkProtocol.fmt(validEnd.minOrNull() ?: 0.0, 3)}–${JkProtocol.fmt(validEnd.maxOrNull() ?: 0.0, 3)} V"
    } else if (rec.spreadLowV > 0.0 && rec.spreadHighV > 0.0) {
        "${JkProtocol.fmt(rec.spreadLowV, 3)}–${JkProtocol.fmt(rec.spreadHighV, 3)} V"
    } else "–"

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        DensePairRow(
            "Pack V",
            packSpan,
            "Min Pack",
            minPackTxt,
            InkMain,
            InkSoft,
        )
        DensePairRow(
            "Max Spread",
            "${JkProtocol.fmt(rec.maxSpreadMv, 1)} mV${if (spreadCells.isNotEmpty()) " ($spreadCells)" else ""}",
            "Most Drifted",
            driftTxt,
            spreadColor,
            driftColor,
        )
        DensePairRow(
            "Cell Range",
            endRangeTxt,
            "End SOC (ref)",
            if (rec.endSocPct > 0) "${rec.startSocPct}% → ${rec.endSocPct}%" else "–",
            InkSoft,
            InkMuted,
        )
    }
}

@Composable
private fun CellSnapshotGrid(
    cells: List<Double>,
    driftWarnMv: Double,
    driftCritMv: Double,
) {
    val valid = cells.filter { it > 0.0 }
    val avg = if (valid.isNotEmpty()) valid.average() else 0.0
    val rows = cells.indices.chunked(4)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        rows.forEach { rowIdxs ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                rowIdxs.forEach { idx ->
                    val v = cells[idx]
                    val devMv = if (v > 0.0 && avg > 0.0) (v - avg) * 1000.0 else 0.0
                    val absDev = abs(devMv)
                    val tone = when {
                        absDev >= driftCritMv -> BadRed
                        absDev >= driftWarnMv -> WarnAmber
                        else -> GoodGreen
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(tone.copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                            .border(0.6.dp, tone.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                    ) {
                        Text(
                            "C${idx + 1}",
                            color = InkMuted,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            style = tightStyle(8.5f, 1.0f, 0f),
                        )
                        Text(
                            if (v > 0.0) JkProtocol.fmt(v, 3) else "–",
                            color = InkMain,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            style = tightStyle(9.8f, 1.05f, -0.1f),
                        )
                        Text(
                            if (v > 0.0) "${if (devMv >= 0) "+" else ""}${JkProtocol.fmt(devMv, 0)}mV" else "–",
                            color = tone,
                            fontFamily = FontFamily.Monospace,
                            style = tightStyle(8.2f, 1.0f, 0f),
                        )
                    }
                }
                // Pad partial final row so widths align neatly
                repeat(4 - rowIdxs.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
