package dev.novacraft.echoplus.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.novacraft.echoplus.ui.theme.GlassLevel
import dev.novacraft.echoplus.ui.theme.LiquidTokens
import dev.novacraft.echoplus.ui.theme.liquidGlass
import kotlin.math.roundToInt

val Accent = Color(0xFF6FF3DD)
val AccentViolet = Color(0xFF9C8CFF)
val AccentPink = Color(0xFFFF7EB6)
val Good = Color(0xFF7BF0A5)
val Warn = Color(0xFFFFC66B)
val Bad = Color(0xFFFF8A80)
val Ink = Color(0xFFF2F4FA)
val Night = Color(0xFF05070C)

val GlassCardShape = RoundedCornerShape(28.dp)

/** Soft aurora glow behind the whole dashboard. Drawn once; no images, no blur cost. */
@Composable
fun AuroraBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier.fillMaxSize().background(Night)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun glow(cx: Float, cy: Float, radius: Float, color: Color) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(color, Color.Transparent),
                        center = Offset(cx, cy),
                        radius = radius,
                    ),
                    radius = radius,
                    center = Offset(cx, cy),
                )
            }
            glow(w * 0.12f, h * 0.04f, w * 0.95f, Color(0x4036E0CC))
            glow(w * 0.98f, h * 0.28f, w * 0.85f, Color(0x368E7BFF))
            glow(w * 0.30f, h * 0.92f, w * 0.90f, Color(0x26FF7EB6))
        }
        content()
    }
}

/** Screen title block. It fades and rises once when the tab opens. */
@Composable
fun ScreenHeader(title: String, subtitle: String, eyebrow: String? = null) {
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enter.animateTo(1f, tween(durationMillis = 420, easing = FastOutSlowInEasing))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = LiquidTokens.Space3, bottom = LiquidTokens.Space1)
            .graphicsLayer {
                alpha = enter.value.coerceIn(0f, 1f)
                translationY = (1f - enter.value.coerceIn(0f, 1f)) * 18.dp.toPx()
            },
    ) {
        if (eyebrow != null) {
            // Glass chip instead of plain text: part of the Liquid Glass identity.
            Box(
                modifier = Modifier
                    .padding(bottom = LiquidTokens.Space2)
                    .liquidGlass(
                        GlassLevel.INSET,
                        LiquidTokens.RadiusPill,
                        tint = Accent.copy(alpha = 0.5f),
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    eyebrow.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Accent,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            color = Ink,
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = Ink.copy(alpha = 0.62f),
            modifier = Modifier.padding(top = 4.dp),
        )
        // Gradient rule under the title block.
        Canvas(modifier = Modifier.fillMaxWidth().height(1.dp).padding(top = LiquidTokens.Space3)) {
            drawRect(
                brush = Brush.horizontalGradient(
                    listOf(Accent.copy(alpha = 0.45f), AccentViolet.copy(alpha = 0.20f), Color.Transparent),
                ),
            )
        }
    }
}

/** Frosted glass card with a light border and a soft top highlight. */
@Composable
fun EchoCard(
    title: String? = null,
    subtitle: String? = null,
    icon: ImageVector? = null,
    accent: Color = Accent,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(GlassLevel.CARD, LiquidTokens.RadiusLarge),
    ) {
        // Specular highlight across the top edge, and a soft inner shade along the bottom,
        // so the surface reads as a sheet of glass rather than a flat rounded rectangle.
        Canvas(modifier = Modifier.fillMaxWidth().height(22.dp)) {
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    listOf(
                        Color.White.copy(alpha = 0f),
                        Color.White.copy(alpha = 0.30f),
                        Color.White.copy(alpha = 0f),
                    ),
                ),
                topLeft = Offset(size.width * 0.12f, 0f),
                size = androidx.compose.ui.geometry.Size(size.width * 0.76f, 1.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()),
            )
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    listOf(
                        Color.Black.copy(alpha = 0f),
                        Color.Black.copy(alpha = 0.18f),
                        Color.Black.copy(alpha = 0f),
                    ),
                ),
                topLeft = Offset(size.width * 0.18f, size.height - 1.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width * 0.64f, 1.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()),
            )
        }
        Column(
            modifier = Modifier.padding(
                start = LiquidTokens.Space5,
                end = LiquidTokens.Space5,
                top = LiquidTokens.Space3,
                bottom = LiquidTokens.Space5,
            ),
            verticalArrangement = Arrangement.spacedBy(LiquidTokens.Space3 + 2.dp),
        ) {
            if (title != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (icon != null) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(accent.copy(alpha = 0.34f), accent.copy(alpha = 0.10f)),
                                    ),
                                )
                                .border(1.dp, accent.copy(alpha = 0.42f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Ink,
                        )
                        if (subtitle != null) {
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = Ink.copy(alpha = 0.6f),
                            )
                        }
                    }
                }
            }
            content()
        }
    }
}

/** Shared spring scale for pressed controls. */
@Composable
private fun pressScale(interaction: MutableInteractionSource, pressedScale: Float = 0.955f): Float {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "pressScale",
    )
    return scale
}

/** Pill button: primary has the teal-to-violet gradient, secondary is frosted glass. */
@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val shape = RoundedCornerShape(18.dp)
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction)
    val alpha = if (enabled) 1f else 0.4f
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .then(
                if (primary) {
                    Modifier.shadow(
                        14.dp,
                        shape,
                        clip = false,
                        ambientColor = Accent.copy(alpha = 0.35f),
                        spotColor = AccentViolet.copy(alpha = 0.30f),
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .then(
                if (primary) {
                    Modifier.background(Brush.horizontalGradient(listOf(Accent, AccentViolet)))
                } else {
                    Modifier
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.05f)),
                            ),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.20f), shape)
                },
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (primary) Color(0xFF06231F) else Ink,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) Color(0xFF06231F) else Ink,
                maxLines = 1,
            )
        }
    }
}

/** Compact glass pill button for rows and tools. Width follows the content. */
@Composable
fun GlassPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction, pressedScale = 0.94f)
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clip(shape)
            .then(
                if (primary) {
                    Modifier.background(Brush.horizontalGradient(listOf(Accent, AccentViolet)))
                } else {
                    Modifier
                        .background(Color.White.copy(alpha = 0.07f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
                },
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (primary) Color(0xFF06231F) else Ink,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) Color(0xFF06231F) else Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Ink)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.55f),
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF06231F),
                checkedTrackColor = Accent,
                checkedBorderColor = Accent.copy(alpha = 0.6f),
                uncheckedThumbColor = Ink.copy(alpha = 0.8f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.10f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.24f),
            ),
        )
    }
}

@Composable
fun ValueSlider(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    accent: Color = Accent,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Ink.copy(alpha = 0.92f))
            Text(
                valueLabel,
                style = MaterialTheme.typography.labelLarge,
                color = accent,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.12f),
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )
    }
}

/** Segmented glass control. Options are id to label pairs. The active pill animates. */
@Composable
fun SegmentedControl(
    options: List<Pair<String, String>>,
    selected: String,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.28f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (id, label) ->
            val active = id == selected
            val fill by animateFloatAsState(
                targetValue = if (active) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.8f, stiffness = 520f),
                label = "segFill",
            )
            val tint by animateColorAsState(
                targetValue = if (active) Accent else Ink.copy(alpha = 0.62f),
                animationSpec = tween(220),
                label = "segTint",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .then(
                        if (fill > 0.01f) {
                            Modifier
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.White.copy(alpha = 0.20f * fill),
                                            Color.White.copy(alpha = 0.08f * fill),
                                        ),
                                    ),
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.25f * fill), RoundedCornerShape(12.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onSelect(id) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun ChipGroup(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (id, label) ->
            FilterChip(
                selected = id == selected,
                onClick = { onSelect(id) },
                label = { Text(label, fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = Color.White.copy(alpha = 0.05f),
                    labelColor = Ink.copy(alpha = 0.75f),
                    selectedContainerColor = Accent.copy(alpha = 0.20f),
                    selectedLabelColor = Accent,
                ),
            )
        }
    }
}

@Composable
fun ChoiceField(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    var dialog by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == selected }?.second ?: selected
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = Ink.copy(alpha = 0.92f))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                .clickable { dialog = true }
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = Ink)
                Text("\u25BE", color = Accent)
            }
        }
    }
    if (dialog) {
        AlertDialog(
            onDismissRequest = { dialog = false },
            containerColor = Color(0xFF11161F),
            titleContentColor = Ink,
            textContentColor = Ink,
            title = { Text(title) },
            text = {
                Column {
                    options.forEach { (id, text) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    dialog = false
                                    onSelect(id)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = id == selected,
                                onClick = null,
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = Accent,
                                    unselectedColor = Ink.copy(alpha = 0.55f),
                                ),
                            )
                            Text(text, modifier = Modifier.padding(start = 12.dp), color = Ink)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = false }) { Text("Close", color = Accent) } },
        )
    }
}

@Composable
fun StatusPill(text: String, color: Color) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(text, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun InfoRow(label: String, value: String, mono: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = Ink.copy(alpha = 0.55f),
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = Ink,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.4f),
        )
    }
}

@Composable
fun KeyValueBadge(label: String, value: String, accent: Color = Accent) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Ink.copy(alpha = 0.55f))
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = accent, fontWeight = FontWeight.SemiBold)
    }
}

/** Small frosted panel for logs and reports. */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black.copy(alpha = 0.26f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
            .padding(12.dp),
    ) {
        content()
    }
}

fun percent(value: Float): String = "${(value * 100).roundToInt()}%"
