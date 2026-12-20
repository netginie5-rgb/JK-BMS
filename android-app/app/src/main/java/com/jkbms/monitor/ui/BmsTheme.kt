package com.jkbms.monitor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jkbms.monitor.bms.JkProtocol
import com.jkbms.monitor.bms.Severity
import kotlin.math.abs
import kotlin.math.max

// Graphite Carbon & Electric Amber high-contrast instrument palette
val BgCanvas = Color(0xFF0A0B0E)
val PanelBg = Color(0xFF13161C)
val SubPanelBg = Color(0xFF191D26)
val TrackBg = Color(0xFF252B37)
val BorderCol = Color(0xFF272D3B)
val InkMain = Color(0xFFF3F4F6)
val InkSoft = Color(0xFFCBD5E1)
val InkMuted = Color(0xFF8A94A6)
val AccentAmber = Color(0xFFF59E0B)
val AccentTeal = AccentAmber // Alias kept for shared screen compatibility
val GoodGreen = Color(0xFF22C55E)
val WarnAmber = Color(0xFFFB923C)
val BadRed = Color(0xFFEF4444)
val InfoBlue = Color(0xFF38BDF8)

fun sevColor(sev: Severity): Color = when (sev) {
    Severity.CRITICAL -> BadRed
    Severity.WARN -> WarnAmber
    Severity.OK -> GoodGreen
}

fun sevLabel(sev: Severity): String = when (sev) {
    Severity.CRITICAL -> "ALERT"
    Severity.WARN -> "WATCH"
    Severity.OK -> "OK"
}

@Composable
fun PanelCard(
    borderColor: Color = BorderCol,
    bgColor: Color = PanelBg,
    compact: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor, RoundedCornerShape(9.dp))
            .border(1.dp, borderColor, RoundedCornerShape(9.dp))
            .padding(horizontal = if (compact) 9.dp else 12.dp, vertical = if (compact) 7.dp else 10.dp),
        content = content,
    )
}

@Composable
fun SectionHeader(title: String, meta: String = "") {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title.uppercase(),
            color = AccentAmber,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (meta.isNotBlank()) {
            Text(
                meta,
                color = InkMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun KvRow(label: String, value: String, valueColor: Color = InkMain) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = InkMuted,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 6.dp),
        )
        Text(
            value,
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(BorderCol.copy(alpha = 0.5f)),
    )
}

@Composable
fun DensePairRow(
    l1: String,
    v1: String,
    l2: String,
    v2: String,
    c1: Color = InkMain,
    c2: Color = InkMain,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(l1, color = InkMuted, fontSize = 10.sp, maxLines = 1)
            Text(v1, color = c1, fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        Box(modifier = Modifier.size(width = 0.5.dp, height = 13.dp).background(BorderCol))
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(l2, color = InkMuted, fontSize = 10.sp, maxLines = 1)
            Text(v2, color = c2, fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
fun MicroTile(
    label: String,
    value: String,
    sub: String = "",
    valueColor: Color = InkMain,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(SubPanelBg, RoundedCornerShape(7.dp))
            .border(0.8.dp, BorderCol, RoundedCornerShape(7.dp))
            .padding(horizontal = 6.dp, vertical = 5.dp),
    ) {
        Text(label, color = InkMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            value,
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (sub.isNotBlank()) {
            Text(sub, color = InkMuted.copy(alpha = 0.85f), fontSize = 8.5.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun LoadBar(label: String, valueText: String, pct: Double, color: Color) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = InkMuted, fontSize = 10.sp)
            Text(valueText, color = color, fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(2.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).background(TrackBg, RoundedCornerShape(2.dp))) {
            Box(
                Modifier
                    .fillMaxWidth((pct / 100.0).coerceIn(0.02, 1.0).toFloat())
                    .height(4.dp)
                    .background(color, RoundedCornerShape(2.dp)),
            )
        }
    }
}

@Composable
fun SmallChipButton(
    text: String,
    active: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val border = when {
        danger -> BadRed.copy(alpha = 0.6f)
        active -> AccentAmber
        else -> BorderCol
    }
    val bg = when {
        danger -> BadRed.copy(alpha = 0.14f)
        active -> AccentAmber.copy(alpha = 0.18f)
        else -> SubPanelBg
    }
    val fg = when {
        danger -> BadRed
        active -> AccentAmber
        else -> InkSoft
    }
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(6.dp))
            .border(0.9.dp, border, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.5.dp),
    ) {
        Text(text, color = fg, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun SocRingGauge(
    socPct: Int,
    remAh: Double,
    nomAh: Double,
    ringColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.size(78.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 7.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(
                color = TrackBg,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            val sweep = (socPct.coerceIn(0, 100) / 100f) * 360f
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "$socPct%",
                color = InkMain,
                fontFamily = FontFamily.Monospace,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "${remAh.toInt()}/${nomAh.toInt()}Ah",
                color = InkMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 8.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun PowerTrendChart(history: List<Double>, modifier: Modifier = Modifier) {
    if (history.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(68.dp)
                .background(SubPanelBg, RoundedCornerShape(6.dp))
                .border(0.8.dp, BorderCol, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("Waiting for power samples…", color = InkMuted, fontSize = 10.sp)
        }
        return
    }
    val mxAbs = max(100.0, history.maxOfOrNull { abs(it) } ?: 100.0)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(74.dp)
            .background(SubPanelBg, RoundedCornerShape(6.dp))
            .border(0.8.dp, BorderCol, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        val w = size.width
        val h = size.height
        val midY = h / 2f
        drawLine(
            color = BorderCol,
            start = Offset(0f, midY),
            end = Offset(w, midY),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = BorderCol.copy(alpha = 0.4f),
            start = Offset(0f, h * 0.15f),
            end = Offset(w, h * 0.15f),
            strokeWidth = 0.6.dp.toPx(),
        )
        drawLine(
            color = BorderCol.copy(alpha = 0.4f),
            start = Offset(0f, h * 0.85f),
            end = Offset(w, h * 0.85f),
            strokeWidth = 0.6.dp.toPx(),
        )
        val path = Path()
        history.forEachIndexed { idx, p ->
            val x = (idx.toFloat() / max(1, history.size - 1)) * w
            val ratio = (p / mxAbs).coerceIn(-1.0, 1.0).toFloat()
            val y = midY - ratio * (h * 0.44f)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val latest = history.last()
        val lineCol = when {
            latest > 5 -> GoodGreen
            latest < -5 -> BadRed
            else -> AccentAmber
        }
        drawPath(
            path = path,
            color = lineCol,
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

fun formatHours(sec: Double): String =
    if (sec >= 3600) "${(sec / 3600).toInt()}h" else "${(sec / 60).toInt()}m"

fun formatDaysHours(sec: Long): String = "${sec / 86400}d ${(sec % 86400) / 3600}h"

fun formatEnergyPair(kwh: Double, ah: Double): String =
    "${JkProtocol.fmt(kwh, if (kwh >= 100) 1 else 2)}kWh/${JkProtocol.fmt(ah, if (ah >= 100) 0 else 1)}Ah"

fun signedVal(v: Double, dec: Int = 1): String =
    "${if (v >= 0) "+" else ""}${JkProtocol.fmt(v, dec)}"
