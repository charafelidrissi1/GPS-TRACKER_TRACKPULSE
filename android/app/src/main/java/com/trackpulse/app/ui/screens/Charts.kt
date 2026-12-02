package com.trackpulse.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.trackpulse.app.data.Position
import com.trackpulse.app.ui.formatTime
import kotlin.math.max

/**
 * Lightweight dependency-free Canvas line chart for Replay:
 * speed (km/h) plus RPM / coolant overlays when CAN data exists,
 * with a vertical cursor synced to the playback scrubber index.
 */
@Composable
fun SpeedTelemetryChart(
    points: List<Position>,
    index: Int,
    modifier: Modifier = Modifier,
    chartHeight: Dp = 170.dp
) {
    if (points.size < 2) return
    val maxSpeed = max(10, points.maxOf { it.speed })
    val hasRpm = points.any { it.rpm != null }
    val maxRpm = max(1, points.mapNotNull { it.rpm }.maxOrNull()?.toInt() ?: 1).toFloat()
    val hasClt = points.any { it.coolant_c != null }
    val maxClt = max(1, points.mapNotNull { it.coolant_c }.maxOrNull()?.toInt() ?: 1).toFloat()
    val speedColor = MaterialTheme.colorScheme.primary
    val rpmColor = Color(0xFFF59E0B)
    val cltColor = Color(0xFF06B6D4)
    val cursorColor = MaterialTheme.colorScheme.error
    val gridColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = labelColor)

    val legend = remember(hasRpm, hasClt) {
        buildList {
            add("Speed" to speedColor)
            if (hasRpm) add("RPM" to rpmColor)
            if (hasClt) add("Coolant" to cltColor)
        }
    }

    Column(modifier) {
        Row(modifier = Modifier.padding(horizontal = 16.dp)) {
            legend.forEach { (name, c) ->
                Canvas(modifier = Modifier.padding(end = 4.dp)) { drawCircle(c, radius = 8f) }
                Text(name, style = MaterialTheme.typography.labelSmall, color = labelColor)
                Spacer(Modifier.width(12.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(
                "$maxSpeed km/h max",
                style = MaterialTheme.typography.labelSmall, color = labelColor
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .padding(horizontal = 8.dp)
        ) {
            val w = size.width
            val h = size.height
            val padL = 88f
            val padB = 44f
            val padT = 12f
            val plotW = (w - padL - 12f).coerceAtLeast(1f)
            val plotH = (h - padT - padB).coerceAtLeast(1f)
            fun x(i: Int): Float = padL + plotW * i / (points.size - 1)
            fun ySpeed(s: Int): Float = padT + plotH * (1f - s / maxSpeed.toFloat())
            // Gridlines at 0 / half / max.
            listOf(0f, 0.5f, 1f).forEach { f ->
                val yy = padT + plotH * (1f - f)
                drawLine(gridColor, Offset(padL, yy), Offset(w - 12f, yy), strokeWidth = 1f)
                drawText(
                    measurer, "${(maxSpeed * f).toInt()}",
                    topLeft = Offset(8f, yy - 18f), style = labelStyle
                )
            }
            // X labels: first / middle / current time.
            val mid = points[points.size / 2]
            drawText(measurer, formatTime(points.first().timestamp_ms),
                topLeft = Offset(padL, h - 32f), style = labelStyle)
            drawText(measurer, formatTime(mid.timestamp_ms),
                topLeft = Offset(padL + plotW / 2 - 60f, h - 32f), style = labelStyle)
            // Series paths.
            fun seriesPath(frac: (Position) -> Float, color: Color) {
                val path = Path()
                points.forEachIndexed { i, p ->
                    val px = x(i)
                    val py = padT + plotH * (1f - frac(p).coerceIn(0f, 1f))
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(path, color, style = Stroke(width = 4f))
            }
            if (hasClt) seriesPath({ (it.coolant_c?.toFloat() ?: 0f) / maxClt }, cltColor)
            if (hasRpm) seriesPath({ (it.rpm?.toFloat() ?: 0f) / maxRpm }, rpmColor)
            seriesPath({ it.speed / maxSpeed.toFloat() }, speedColor)
            // Cursor synced to the scrubber.
            val ci = index.coerceIn(0, points.size - 1)
            val cx = x(ci)
            drawLine(cursorColor, Offset(cx, padT), Offset(cx, padT + plotH), strokeWidth = 3f)
            val cur = points[ci]
            drawCircle(cursorColor, radius = 9f, center = Offset(cx, ySpeed(cur.speed)))
        }
    }
}

/**
 * Weekly distance bar chart (dependency-free Canvas).
 * Entries are (dayLabel, km) in chronological order; shows up to the last 7.
 */
@Composable
fun WeeklyDistanceBarChart(
    entries: List<Pair<String, Double>>,
    modifier: Modifier = Modifier
) {
    val data = remember(entries) { entries.takeLast(7) }
    if (data.isEmpty()) return
    val maxKm = max(1.0, data.maxOf { it.second })
    val barColor = MaterialTheme.colorScheme.primary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = labelColor)
    Column(modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            "7-day distance",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .padding(top = 4.dp)
        ) {
            val w = size.width
            val h = size.height
            val padB = 40f
            val padT = 26f
            val plotH = (h - padB - padT).coerceAtLeast(1f)
            val n = data.size
            val gap = 14f
            val bw = ((w - gap * (n + 1)) / n).coerceAtLeast(8f)
            data.forEachIndexed { i, (label, km) ->
                val bh = (plotH * (km / maxKm)).toFloat().coerceAtLeast(4f)
                val left = gap + i * (bw + gap)
                drawRect(
                    barColor,
                    topLeft = Offset(left, padT + plotH - bh),
                    size = androidx.compose.ui.geometry.Size(bw, bh)
                )
                drawText(
                    measurer, "%.1f".format(km),
                    topLeft = Offset(left - 6f, padT + plotH - bh - 26f), style = labelStyle
                )
                drawText(
                    measurer, label,
                    topLeft = Offset(left - 6f, h - 30f), style = labelStyle,
                    maxLines = 1
                )
            }
        }
    }
}
