package dev.novacraft.echoplus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.audio.PreviewEngine
import dev.novacraft.echoplus.audio.SpectrumAnalyzer
import kotlin.math.PI
import kotlin.math.sin

/**
 * Live spectrum visualizer. Bars rise with the real preview output (after the DSP, so you see
 * what you hear). When nothing plays, the bars breathe gently.
 */
@Composable
fun SoundVisualizer(
    modifier: Modifier = Modifier,
    active: Boolean,
    accent: Color = Accent,
) {
    val bars = remember { mutableStateOf(FloatArray(SpectrumAnalyzer.BANDS)) }
    val levels = remember { mutableStateOf(floatArrayOf(0.02f, 0.02f)) }

    LaunchedEffect(active) {
        var time = 0f
        while (true) {
            withFrameNanos { }
            time += 0.016f
            val target = PreviewEngine.spectrum()
            val cur = bars.value
            val next = FloatArray(cur.size) { i ->
                val t =
                    if (active) {
                        target.getOrElse(i) { 0f }
                    } else {
                        0.06f + 0.05f * sin(time * 1.3f + i * 0.42f) + 0.03f * sin(time * 0.7f - i * 0.2f)
                    }
                val k = if (t > cur[i]) 0.55f else 0.10f
                (cur[i] + (t - cur[i]) * k).coerceIn(0f, 1f)
            }
            bars.value = next
            val pl = if (active) PreviewEngine.peakLeft else 0.03f + 0.015f * sin(time * 1.7f)
            val pr = if (active) PreviewEngine.peakRight else 0.03f + 0.015f * sin(time * 1.9f + 1f)
            val curL = levels.value[0]
            val curR = levels.value[1]
            levels.value = floatArrayOf(
                curL + ((pl.coerceIn(0f, 1f) - curL) * 0.4f),
                curR + ((pr.coerceIn(0f, 1f) - curR) * 0.4f),
            )
        }
    }

    Canvas(modifier = modifier.fillMaxWidth().height(150.dp)) {
        val values = bars.value
        val n = values.size
        val gap = 4.dp.toPx()
        val side = 2.dp.toPx()
        val bottom = size.height - 12.dp.toPx()
        val maxHeight = bottom - 8.dp.toPx()
        val barWidth = ((size.width - side * 2 - gap * (n - 1)) / n).coerceAtLeast(2f)
        val gradient =
            Brush.verticalGradient(
                colors = listOf(AccentPink, accent, AccentViolet),
                startY = bottom - maxHeight,
                endY = bottom,
            )

        // Faint baseline grid that moves with the bars.
        for (g in 1..3) {
            val y = bottom - maxHeight * g / 4f
            drawLine(
                color = Color.White.copy(alpha = 0.05f),
                start = Offset(side, y),
                end = Offset(size.width - side, y),
                strokeWidth = 1f,
            )
        }

        values.forEachIndexed { i, v ->
            val h = (v * maxHeight).coerceAtLeast(3.dp.toPx())
            val x = side + i * (barWidth + gap)
            val top = bottom - h
            // Soft glow behind each bar.
            drawRoundRect(
                color = Accent.copy(alpha = 0.14f),
                topLeft = Offset(x - 1.5.dp.toPx(), top - 2.dp.toPx()),
                size = Size(barWidth + 3.dp.toPx(), h + 4.dp.toPx()),
                cornerRadius = CornerRadius(barWidth / 2f + 1.dp.toPx(), barWidth / 2f + 1.dp.toPx()),
            )
            drawRoundRect(
                brush = gradient,
                topLeft = Offset(x, top),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }

        // Left / right level metres at the sides.
        val meterW = 3.dp.toPx()
        val lv = levels.value
        drawRoundRect(
            color = Accent.copy(alpha = 0.18f),
            topLeft = Offset(0f, 8.dp.toPx()),
            size = Size(meterW, maxHeight),
            cornerRadius = CornerRadius(meterW / 2f),
        )
        drawRoundRect(
            color = accent,
            topLeft = Offset(0f, 8.dp.toPx() + maxHeight * (1f - lv[0])),
            size = Size(meterW, maxHeight * lv[0]),
            cornerRadius = CornerRadius(meterW / 2f),
        )
        drawRoundRect(
            color = Accent.copy(alpha = 0.18f),
            topLeft = Offset(size.width - meterW, 8.dp.toPx()),
            size = Size(meterW, maxHeight),
            cornerRadius = CornerRadius(meterW / 2f),
        )
        drawRoundRect(
            color = accent,
            topLeft = Offset(size.width - meterW, 8.dp.toPx() + maxHeight * (1f - lv[1])),
            size = Size(meterW, maxHeight * lv[1]),
            cornerRadius = CornerRadius(meterW / 2f),
        )
    }
}

/** Small pulsing equalizer glyph used as an idle decoration. */
@Suppress("unused")
private fun idleHeight(i: Int, time: Float): Float {
    val base = (sin((time * 2f + i * PI.toFloat() * 0.35f).toDouble()).toFloat() + 1f) * 0.5f
    return 0.1f + 0.25f * base
}
