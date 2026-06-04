package com.digrobotics.repcounter.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.digrobotics.repcounter.StreamingDetector
import kotlin.math.max
import kotlin.math.min

private const val WINDOW_SEC = 6f
private const val SPEC_MAX_HZ = 10_000f

/**
 * Spectrogram: maps dB columns to a magma-ish colormap, drawn as vertical
 * strips along x. Each column is a thin rect, with y mapping freq (top = max).
 */
@Composable
fun SpectrogramView(
    spec: List<StreamingDetector.SpecColumn>,
    currentTime: Float,
    squeezeBand: Pair<Float, Float>,
    releaseBand: Pair<Float, Float>,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (spec.isEmpty()) return@Canvas

        val tEnd = max(currentTime, WINDOW_SEC)
        val tStart = tEnd - WINDOW_SEC
        val colW = w / spec.size.coerceAtLeast(1)

        for ((idx, col) in spec.withIndex()) {
            val xFrac = ((col.timeSec - tStart) / WINDOW_SEC).coerceIn(0f, 1f)
            val x = xFrac * w
            // bin height
            val nBins = col.magnitudesDb.size
            val binH = h / nBins
            for (b in 0 until nBins) {
                val v = col.magnitudesDb[b]
                // map dB to 0..1 (clip -80..-10)
                val norm = ((v + 80f) / 70f).coerceIn(0f, 1f)
                val color = magmaColor(norm)
                // y: top = high freq
                val y = h - (b + 1) * binH
                drawRect(
                    color = color,
                    topLeft = androidx.compose.ui.geometry.Offset(x, y),
                    size = androidx.compose.ui.geometry.Size(max(colW, 2f), binH + 1f),
                )
            }
        }

        // Band guide lines
        drawBandLine(squeezeBand.first, h, Color(0xFFE24B4A))
        drawBandLine(squeezeBand.second, h, Color(0xFFE24B4A))
        drawBandLine(releaseBand.first, h, Color(0xFF378ADD))
        drawBandLine(releaseBand.second, h, Color(0xFF378ADD))
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBandLine(
    hz: Float, height: Float, color: Color,
) {
    val y = height - (hz / SPEC_MAX_HZ).coerceIn(0f, 1f) * height
    drawLine(
        color = color.copy(alpha = 0.5f),
        start = androidx.compose.ui.geometry.Offset(0f, y),
        end = androidx.compose.ui.geometry.Offset(size.width, y),
        strokeWidth = 1.5f,
    )
}

/** Quick approximation of the magma colormap, t in 0..1. */
private fun magmaColor(t: Float): Color {
    // Stops sampled from matplotlib magma at 0, .25, .5, .75, 1
    val stops = arrayOf(
        intArrayOf(0, 0, 4),
        intArrayOf(81, 18, 124),
        intArrayOf(183, 55, 121),
        intArrayOf(252, 137, 97),
        intArrayOf(252, 253, 191),
    )
    val pos = (t * 4f).coerceIn(0f, 4f)
    val lo = pos.toInt().coerceAtMost(3)
    val hi = (lo + 1).coerceAtMost(4)
    val f = pos - lo
    val a = stops[lo]; val b = stops[hi]
    val r = (a[0] + (b[0] - a[0]) * f).toInt()
    val g = (a[1] + (b[1] - a[1]) * f).toInt()
    val bl = (a[2] + (b[2] - a[2]) * f).toInt()
    return Color(red = r / 255f, green = g / 255f, blue = bl / 255f)
}
