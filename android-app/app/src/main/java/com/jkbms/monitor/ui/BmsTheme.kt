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
import kotlin.math.min

val BgCanvas = Color(0xFF090D12)
val PanelBg = Color(0xFF111720)
val SubPanelBg = Color(0xFF0B1017)
val TrackBg = Color(0xFF1D2633)
val BorderCol = Color(0xFF222D3D)
val InkMain = Color(0xFFE6ECF2)
val InkSoft = Color(0xFFC6D0DC)
val InkMuted = Color(0xFF8B99AB)
val AccentTeal = Color(0xFF14B8A6)
val GoodGreen = Color(0xFF34D399)
val WarnAmber = Color(0xFFFBBF24)
val BadRed = Color(0xFFF87171)
val InfoBlue = Color(0xFF38BDF8)

fun sevColor(sev: Severity): Color = when (sev) {
    Severity.CRITICAL -> BadRed
    Severity.WARN -> WarnAmber
    Severity.OK -> GoodGreen
}

fun sevLabel(sev: Severity): String = when (sev) {
    Severity.CRITICAL -> "Alert"
    Severity.WARN -> "Watch"
    Severity.OK -> "Healthy"
}

@Composable
fun PanelCard(
    borderColor: Color = BorderCol,
    bgColor: Color = PanelBg,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor, RoundedCornerShape(12.dp))
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(14.dp),
        content = content,
    )
}

@Composable
fun SectionHeader(title: String, meta: String = "") {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = InkMain,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (meta.isNotBlank()) {
            Text(
                meta,
                color = InkMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun KvRow(label: String, value: String, valueColor: Color = InkMain) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                label,
                color = InkMuted,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f).padding(end = 10.dp),
            )
            Text(
                value,
                color = valueColor,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(BorderCol.copy(alpha = 0.6f)),
        )
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    sub: String,
    valueColor: Color = InkMain,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(PanelBg, RoundedCornerShape(10.dp))
            .border(1.dp, BorderCol, RoundedCornerShape(10.dp))
            .padding(11.dp),
    ) {
        Text(label, color = InkMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        Text(
            value,
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(sub, color = InkMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        danger -> BadRed.copy(alpha = 0.55f)
        active -> AccentTeal
        else -> BorderCol
    }
    val bg = when {
        danger -> BadRed.copy(alpha = 0.12f)
        active -> AccentTeal.copy(alpha = 0.18f)
        else -> Color(0xFF161E29)
    }
    val fg = when {
        danger -> BadRed
        active -> AccentTeal
        else -> InkSoft
    }
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(8.dp))
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 7.dp),
    ) {
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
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
    Box(modifier = modifier.size(104.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 9.dp.toPx()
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
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "${remAh.toInt()}/${nomAh.toInt()} Ah",
                color = InkMuted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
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
                .height(110.dp)
                .background(SubPanelBg, RoundedCornerShape(8.dp))
                .border(1.dp, BorderCol, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("Collecting live power samples…", color = InkMuted, fontSize = 12.sp)
        }
        return
    }
    val mxAbs = max(100.0, history.maxOfOrNull { abs(it) } ?: 100.0)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(124.dp)
            .background(SubPanelBg, RoundedCornerShape(8.dp))
            .border(1.dp, BorderCol, RoundedCornerShape(8.dp))
            .padding(10.dp),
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
            else -> AccentTeal
        }
        drawPath(
            path = path,
            color = lineCol,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

fun formatHours(sec: Double): String =
    if (sec >= 3600) "${(sec / 3600).toInt()} h" else "${(sec / 60).toInt()} min"

fun formatDaysHours(sec: Long): String = "${sec / 86400}d ${(sec % 86400) / 3600}h"

fun formatEnergyPair(kwh: Double, ah: Double): String =
    "${JkProtocol.fmt(kwh, if (kwh >= 100) 1 else 2)} kWh (${JkProtocol.fmt(ah, if (ah >= 100) 0 else 1)} Ah)"

fun signedVal(v: Double, dec: Int = 1): String =
    "${if (v >= 0) "+" else ""}${JkProtocol.fmt(v, dec)}"
