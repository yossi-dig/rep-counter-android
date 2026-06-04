package com.digrobotics.repcounter.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import com.digrobotics.repcounter.StreamingDetector
import kotlin.math.max

private const val WINDOW_SEC = 6f
private val SQ_COLOR = Color(0xFFE24B4A)
private val RL_COLOR = Color(0xFF378ADD)
private val GRID = Color(0xFF222222)

@Composable
fun FluxTimelineView(
    flux: List<StreamingDetector.FluxSample>,
    squeezeMarkers: List<Float>,
    releaseMarkers: List<Float>,
    currentTime: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val yMax = 1.4f
        val yMin = -0.1f

        fun yFor(v: Float): Float = h - ((v - yMin) / (yMax - yMin)).coerceIn(0f, 1f) * h
        val tEnd = max(currentTime, WINDOW_SEC)
        val tStart = tEnd - WINDOW_SEC
        fun xFor(t: Float): Float = ((t - tStart) / WINDOW_SEC).coerceIn(0f, 1f) * w

        // baseline
        drawLine(GRID, Offset(0f, yFor(0f)), Offset(w, yFor(0f)), strokeWidth = 1f)
        drawLine(GRID, Offset(0f, yFor(1f)), Offset(w, yFor(1f)), strokeWidth = 1f)

        if (flux.isNotEmpty()) {
            // squeeze flux (solid red)
            drawSeries(flux, ::xFor, ::yFor, SQ_COLOR, dashed = false) { it.sqFlux }
            // squeeze threshold (dashed red)
            drawSeries(flux, ::xFor, ::yFor, SQ_COLOR.copy(alpha = 0.6f), dashed = true) { it.sqThr }
            // release flux (solid blue)
            drawSeries(flux, ::xFor, ::yFor, RL_COLOR, dashed = false) { it.rlFlux }
            // release threshold (dashed blue)
            drawSeries(flux, ::xFor, ::yFor, RL_COLOR.copy(alpha = 0.6f), dashed = true) { it.rlThr }
        }

        // Event markers
        for (t in squeezeMarkers) {
            if (t < tStart) continue
            val x = xFor(t)
            val y = yFor(1.25f)
            val s = 7f
            drawPath(
                Path().apply {
                    moveTo(x - s, y - s); lineTo(x + s, y - s); lineTo(x, y + s); close()
                },
                color = SQ_COLOR,
            )
        }
        for (t in releaseMarkers) {
            if (t < tStart) continue
            val x = xFor(t)
            val y = yFor(-0.05f)
            val s = 6f
            drawPath(
                Path().apply {
                    moveTo(x - s, y + s); lineTo(x + s, y + s); lineTo(x, y - s); close()
                },
                color = RL_COLOR,
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSeries(
    flux: List<StreamingDetector.FluxSample>,
    xFor: (Float) -> Float,
    yFor: (Float) -> Float,
    color: Color,
    dashed: Boolean,
    pick: (StreamingDetector.FluxSample) -> Float,
) {
    val path = Path()
    var started = false
    for (s in flux) {
        val x = xFor(s.timeSec)
        val y = yFor(pick(s))
        if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
    }
    val stroke = if (dashed) {
        Stroke(width = 1.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
    } else Stroke(width = 1.6f)
    drawPath(path, color = color, style = stroke)
}
