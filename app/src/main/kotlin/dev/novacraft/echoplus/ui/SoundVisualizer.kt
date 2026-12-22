package dev.novacraft.echoplus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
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
import kotlin.math.sin

/**
 * Live spectrum visualizer. Bars rise with the real preview output (after the DSP, so you see
 * what you hear). When nothing plays, the bars breathe gently.
 *
 * The level arrays are allocated once and mutated in place; a frame counter state invalidates the
 * Canvas draw, so the animation loop does not allocate per frame.
 */
@Composable
fun SoundVisualizer(
    modifier: Modifier = Modifier,
    active: Boolean,
    accent: Color = Accent,
) {
    val bars = remember { FloatArray(SpectrumAnalyzer.BANDS) }
    val levels = remember { FloatArray(2) }
    val frameTick = remember { mutableIntStateOf(0) }
    val gradientColors = remember(accent) { listOf(AccentPink, accent, AccentViolet) }

    LaunchedEffect(active) {
        var time = 0f
        while (true) {
            withFrameNanos { }
            time += 0.016f
            val target = if (active) PreviewEngine.spectrum() else null
            for (i in bars.indices) {
                val t =
                    if (target != null) {
                        if (i < target.size) target[i] else 0f
                    } else {
                        0.06f + 0.05f * sin(time * 1.3f + i * 0.42f) + 0.03f * sin(time * 0.7f - i * 0.2f)
                    }
                val k = if (t > bars[i]) 0.55f else 0.10f
                bars[i] = (bars[i] + (t - bars[i]) * k).coerceIn(0f, 1f)
            }
            val pl = if (active) PreviewEngine.peakLeft else 0.03f + 0.015f * sin(time * 1.7f)
            val pr = if (active) PreviewEngine.peakRight else 0.03f + 0.015f * sin(time * 1.9f + 1f)
            levels[0] += (pl.coerceIn(0f, 1f) - levels[0]) * 0.4f
            levels[1] += (pr.coerceIn(0f, 1f) - levels[1]) * 0.4f
            frameTick.intValue++
        }
    }

    Canvas(modifier = modifier.fillMaxWidth().height(160.dp)) {
        // Read the frame counter so the draw scope is invalidated every animation frame.
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick.intValue
        val n = bars.size
        val gap = 4.dp.toPx()
        val side = 4.dp.toPx()
        val bottom = size.height - 12.dp.toPx()
        val maxHeight = bottom - 8.dp.toPx()
        val barWidth = ((size.width - side * 2 - gap * (n - 1)) / n).coerceAtLeast(2f)
        val gradient =
            Brush.verticalGradient(
                colors = gradientColors,
                startY = bottom - maxHeight,
                endY = bottom,
            )

        // Soft glow under the bars.
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.16f), Color.Transparent),
                center = Offset(size.width / 2f, bottom + 6.dp.toPx()),
                radius = size.width * 0.55f,
            ),
            topLeft = Offset(size.width * 0.08f, bottom - 14.dp.toPx()),
            size = Size(size.width * 0.84f, 30.dp.toPx()),
        )

        // Faint baseline grid that moves with the bars.
        for (g in 1..3) {
            val y = bottom - maxHeight * g / 4f
            drawLine(
                color = Color.White.copy(alpha = 0.05f),
                start = Offset(side * 2, y),
                end = Offset(size.width - side * 2, y),
                strokeWidth = 1f,
            )
        }

        for (i in 0 until n) {
            val v = bars[i]
            val h = (v * maxHeight).coerceAtLeast(3.dp.toPx())
            val x = side + i * (barWidth + gap)
            val top = bottom - h
            // Soft glow behind each bar.
            drawRoundRect(
                color = accent.copy(alpha = 0.12f),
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
            // Bright cap on top of each bar.
            drawCircle(
                color = Color.White.copy(alpha = 0.72f),
                radius = (barWidth * 0.22f).coerceIn(0.8f, 2.2f),
                center = Offset(x + barWidth / 2f, top + barWidth * 0.3f),
            )
        }

        // Left / right level metres at the sides.
        val meterW = 3.dp.toPx()
        val meterTop = 8.dp.toPx()
        for (ch in 0..1) {
            val x = if (ch == 0) 0f else size.width - meterW
            drawRoundRect(
                color = accent.copy(alpha = 0.16f),
                topLeft = Offset(x, meterTop),
                size = Size(meterW, maxHeight),
                cornerRadius = CornerRadius(meterW / 2f),
            )
            val level = levels[ch] * maxHeight
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(AccentPink, accent),
                    startY = meterTop + maxHeight - level,
                    endY = meterTop + maxHeight,
                ),
                topLeft = Offset(x, meterTop + maxHeight - level),
                size = Size(meterW, level),
                cornerRadius = CornerRadius(meterW / 2f),
            )
        }
    }
}
