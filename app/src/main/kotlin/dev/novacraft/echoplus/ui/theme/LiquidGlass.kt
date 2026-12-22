package dev.novacraft.echoplus.ui.theme

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Liquid Glass design tokens.
 *
 * One source of truth for spacing, radii, glass layers and motion. Screens and
 * components consume these instead of hard-coded values so the system stays
 * consistent as the UI grows.
 */
object LiquidTokens {
    // Spacing scale (4 dp base).
    val Space1: Dp = 4.dp
    val Space2: Dp = 8.dp
    val Space3: Dp = 12.dp
    val Space4: Dp = 16.dp
    val Space5: Dp = 20.dp
    val Space6: Dp = 24.dp
    val Space8: Dp = 32.dp

    // Corner radii.
    val RadiusSmall: Dp = 12.dp
    val RadiusMedium: Dp = 20.dp
    val RadiusLarge: Dp = 28.dp
    val RadiusPill: Dp = 999.dp

    // Touch targets.
    val TouchTarget: Dp = 48.dp

    // Motion (milliseconds).
    const val MotionFast = 150
    const val MotionMedium = 250
    const val MotionSlow = 400
}

/** Glass elevation levels. Higher levels sit closer to the viewer. */
enum class GlassLevel(val shadow: Dp, val topAlpha: Float, val bottomAlpha: Float, val borderAlpha: Float) {
    /** Inset wells: sliders, lists, read-only panels. */
    INSET(0.dp, 0.03f, 0.01f, 0.06f),

    /** Standard cards. */
    CARD(22.dp, 0.14f, 0.03f, 0.36f),

    /** Elevated sheets / dialogs / navbar. */
    ELEVATED(30.dp, 0.20f, 0.05f, 0.45f),
}

/** Rounded glass shape for a level. */
fun glassShape(radius: Dp = LiquidTokens.RadiusLarge): Shape = RoundedCornerShape(radius)

/**
 * Layered Liquid Glass surface: soft shadow, vertical translucency gradient,
 * thin light border and a top-edge specular highlight.
 *
 * Drawn with plain draw calls (no blur, no bitmap capture), so it is cheap
 * enough for long lists and does not allocate per frame.
 */
fun Modifier.liquidGlass(
    level: GlassLevel = GlassLevel.CARD,
    radius: Dp = LiquidTokens.RadiusLarge,
    tint: Color = Color.White,
): Modifier {
    val shape = glassShape(radius)
    return this
        .shadow(
            elevation = level.shadow,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.55f),
            spotColor = Color.Black.copy(alpha = 0.55f),
        )
        .clip(shape)
        .background(
            Brush.verticalGradient(
                listOf(
                    tint.copy(alpha = level.topAlpha),
                    tint.copy(alpha = (level.topAlpha + level.bottomAlpha) / 2f),
                    tint.copy(alpha = level.bottomAlpha),
                ),
            ),
        )
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = level.borderAlpha),
                    Color.White.copy(alpha = level.borderAlpha * 0.30f),
                    Color.White.copy(alpha = level.borderAlpha * 0.12f),
                ),
            ),
            shape = shape,
        )
}

/** True when the system animation scale is non-zero (respects "remove animations"). */
@Composable
fun rememberAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f) != 0f
    }
}

/** Specular highlight offset for a top-left light source. */
val GlassLightOrigin: Offset = Offset(0.18f, 0f)
