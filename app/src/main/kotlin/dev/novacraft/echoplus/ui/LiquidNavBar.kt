package dev.novacraft.echoplus.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

enum class Dest(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    SOUND("Sound", Icons.Rounded.GraphicEq),
    ROOM("Room", Icons.Rounded.Tune),
    NAV("Navbar", Icons.Rounded.TouchApp),
    LOG("Log", Icons.AutoMirrored.Rounded.Notes),
    TOOLS("Tools", Icons.Rounded.Build),
}

/** Saves the selected tab across rotation and process death without relying on enum serialization. */
val DestSaver: Saver<Dest, String> =
    Saver(
        save = { it.name },
        restore = { name -> Dest.entries.firstOrNull { it.name == name } ?: Dest.HOME },
    )

enum class NavAnim(val id: String, val label: String) {
    JUMP("jump", "Jump"),
    FLIP("flip", "Flip"),
    TURN("turn", "Turn");

    companion object {
        fun from(id: String?): NavAnim = entries.firstOrNull { it.id == id } ?: JUMP
    }
}

enum class NavStyle(val id: String, val label: String) {
    AURORA("aurora", "Aurora"),
    MONO("mono", "Mono glass"),
    SUNSET("sunset", "Sunset");

    companion object {
        fun from(id: String?): NavStyle = entries.firstOrNull { it.id == id } ?: AURORA
    }
}

data class NavConfig(
    val style: NavStyle = NavStyle.AURORA,
    val anim: NavAnim = NavAnim.JUMP,
    val holdMs: Int = 180,
    val bubbleScale: Float = 1.22f,
    val haptic: Boolean = true,
    val labels: Boolean = true,
)

fun SettingsStore.navConfig(): NavConfig =
    NavConfig(
        style = NavStyle.from(getString(PrefsSchema.NAV_STYLE, NavStyle.AURORA.id)),
        anim = NavAnim.from(getString(PrefsSchema.NAV_ANIM, NavAnim.JUMP.id)),
        holdMs = getInt(PrefsSchema.NAV_HOLD_MS, 180).coerceIn(80, 600),
        bubbleScale = getFloat(PrefsSchema.NAV_BUBBLE_SCALE, 1.22f).coerceIn(1f, 1.6f),
        haptic = getBool(PrefsSchema.NAV_HAPTIC, true),
        labels = getBool(PrefsSchema.NAV_LABELS, true),
    )

private class NavPalette(val container: List<Color>, val bubble: List<Color>, val tint: Color, val glow: Color)

private fun paletteFor(style: NavStyle): NavPalette =
    when (style) {
        NavStyle.AURORA ->
            NavPalette(
                container = listOf(Color(0xF20D1A22), Color(0xF2070C12)),
                bubble =
                    listOf(
                        Color(0x59D6FFF8),
                        Color(0x2E3CD9C6),
                        Color(0x66105E5A),
                    ),
                tint = Accent,
                glow = Accent,
            )
        NavStyle.MONO ->
            NavPalette(
                container = listOf(Color(0xF2121318), Color(0xF008090C)),
                bubble =
                    listOf(
                        Color(0x7AFFFFFF),
                        Color(0x24FFFFFF),
                        Color(0x42FFFFFF),
                    ),
                tint = Color(0xFFF5F7FB),
                glow = Color(0xFF9AA4B8),
            )
        NavStyle.SUNSET ->
            NavPalette(
                container = listOf(Color(0xF2201122), Color(0xF20D0714)),
                bubble =
                    listOf(
                        Color(0x66FFD9EC),
                        Color(0x33C46BFF),
                        Color(0x66FF7EB6),
                    ),
                tint = AccentPink,
                glow = AccentViolet,
            )
    }

/**
 * Liquid glass bottom navigation bar.
 *
 * - The selected tab sits in a clear glass bubble with rim light and a soft tinted shadow.
 * - Long-press any icon: the bubble pops out at the finger, then follows it across the bar.
 *   Hovering another icon ticks with haptics; release switches to that tab.
 * - A touch outside the bar, a second finger or a cancelled gesture abandons the drag without
 *   changing the selection.
 * - Switching tabs animates the icon (Jump, Flip or Turn) and the glass bubble glides over.
 */
@Composable
fun LiquidGlassNavBar(
    selected: Dest,
    onSelect: (Dest) -> Unit,
    config: NavConfig,
    modifier: Modifier = Modifier,
    onDraggingChanged: (Boolean) -> Unit = {},
) {
    val items = Dest.entries
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val palette = paletteFor(config.style)
    val tint = palette.tint

    val barHeight = 72.dp
    val bubbleHeight = 58.dp
    val barShape = RoundedCornerShape(barHeight / 2)
    val bubbleShape = RoundedCornerShape(bubbleHeight / 2)
    val padDp = 6.dp
    val padPx = with(density) { padDp.toPx() }
    val barHeightPx = with(density) { barHeight.toPx() }
    val bubbleHeightPx = with(density) { bubbleHeight.toPx() }
    val bubbleExtraPx = with(density) { 6.dp.toPx() }

    var containerWidthPx by remember { mutableStateOf(0f) }
    var bubbleActive by remember { mutableStateOf(false) }
    var hoverIndex by remember { mutableIntStateOf(-1) }
    var dragCenterX by remember { mutableFloatStateOf(0f) }
    var indicatorPlaced by remember { mutableStateOf(false) }
    // Set on release before onSelect() reaches the parent, so the bubble and icon highlight
    // settle on the target tab instead of briefly animating back to the old selection.
    var pendingIndex by remember { mutableIntStateOf(-1) }

    val activeIndex = items.indexOf(selected).coerceAtLeast(0)
    val effectiveIndex = if (pendingIndex in items.indices) pendingIndex else activeIndex
    LaunchedEffect(activeIndex) {
        if (pendingIndex == activeIndex) pendingIndex = -1
    }
    // The gesture handler lives for a long time. Read the newest values through state,
    // so a tab switch never leaves the handler with an old selection.
    val latestSelected by rememberUpdatedState(selected)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnDragging by rememberUpdatedState(onDraggingChanged)
    val itemWidthPx = NavGeometry.itemWidth(containerWidthPx, padPx, items.size)
    val bubbleWidthPx = NavGeometry.bubbleWidth(containerWidthPx, padPx, items.size, bubbleExtraPx)
    val bubbleWidthDp = with(density) { bubbleWidthPx.toDp() }
    val selectedCenterX = NavGeometry.centerOf(effectiveIndex, containerWidthPx, padPx, items.size)

    val indicatorX = remember { Animatable(0f) }
    // Single source of truth for the indicator: the finger while dragging, the selected tab
    // otherwise. On first layout it snaps (no fly-in from x=0); after a release it glides from
    // the last drag position to the new selected tab.
    LaunchedEffect(itemWidthPx, bubbleActive, dragCenterX, selectedCenterX) {
        if (itemWidthPx <= 0f) return@LaunchedEffect
        if (!indicatorPlaced) {
            indicatorX.snapTo(if (bubbleActive) dragCenterX else selectedCenterX)
            indicatorPlaced = true
        } else if (bubbleActive) {
            indicatorX.snapTo(dragCenterX)
        } else {
            indicatorX.animateTo(
                targetValue = selectedCenterX,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
            )
        }
    }

    val bubbleScale by animateFloatAsState(
        targetValue = if (bubbleActive) config.bubbleScale else 1f,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 420f),
        label = "navBubbleScale",
    )
    val barLift by animateFloatAsState(
        targetValue = if (bubbleActive) 1.04f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 340f),
        label = "navBarLift",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .graphicsLayer {
                scaleX = barLift
                scaleY = barLift
            }
            .onSizeChanged { containerWidthPx = it.width.toFloat() }
            .pointerInput(config.holdMs, config.haptic, containerWidthPx, padPx, barHeightPx, items.size) {
                if (containerWidthPx <= 0f) return@pointerInput
                val width = containerWidthPx
                val height = barHeightPx
                val count = items.size
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Touches outside the bar interior are ignored completely.
                    val downIndex =
                        NavGeometry.hitIndexInBar(down.position.x, down.position.y, width, height, padPx, count)
                            ?: return@awaitEachGesture
                    var released = false
                    var movedAway = false
                    var cancelled = false
                    val finished =
                        withTimeoutOrNull(config.holdMs.toLong().coerceAtLeast(60)) {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null) {
                                    cancelled = true
                                    break
                                }
                                if (event.changes.any { it.id != down.id && it.pressed }) {
                                    // Second finger: abandon this gesture, no selection.
                                    cancelled = true
                                    break
                                }
                                if (!change.pressed) {
                                    released = true
                                    break
                                }
                                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    movedAway = true
                                    break
                                }
                            }
                            true
                        }
                    if (finished == null) {
                        // Long press: the bubble grows at the finger and follows it.
                        if (config.haptic) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        val startX = NavGeometry.clampCenter(down.position.x, width, padPx, count)
                        bubbleActive = true
                        dragCenterX = startX
                        hoverIndex = downIndex
                        latestOnDragging(true)
                        var targetIndex = -1
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (event.changes.any { it.id != down.id && it.pressed }) {
                                    // Second finger cancels the drag without switching tabs.
                                    cancelled = true
                                    break
                                }
                                if (!change.pressed) {
                                    targetIndex =
                                        NavGeometry.hitIndex(
                                            change.position.x,
                                            width,
                                            padPx,
                                            count,
                                        ) ?: hoverIndex
                                    change.consume()
                                    released = true
                                    break
                                }
                                val x = change.position.x
                                dragCenterX = NavGeometry.clampCenter(x, width, padPx, count)
                                val newHover =
                                    NavGeometry.hitIndex(x, width, padPx, count)
                                        ?: NavGeometry.hitIndex(dragCenterX, width, padPx, count)
                                        ?: hoverIndex
                                if (newHover != hoverIndex) {
                                    hoverIndex = newHover
                                    if (config.haptic) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                                change.consume()
                            }
                        } finally {
                            bubbleActive = false
                            hoverIndex = -1
                            latestOnDragging(false)
                        }
                        if (released && !cancelled && targetIndex >= 0) {
                            if (config.haptic) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            if (targetIndex != items.indexOf(latestSelected)) {
                                pendingIndex = targetIndex
                                latestOnSelect(items[targetIndex])
                            }
                        }
                    } else if (released && !movedAway && !cancelled) {
                        if (downIndex != items.indexOf(latestSelected)) {
                            pendingIndex = downIndex
                            latestOnSelect(items[downIndex])
                        }
                    }
                }
            }
            .shadow(
                26.dp,
                barShape,
                clip = false,
                ambientColor = palette.glow.copy(alpha = 0.35f),
                spotColor = palette.glow.copy(alpha = 0.35f),
            )
            .clip(barShape)
            .background(Brush.verticalGradient(palette.container))
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.34f),
                        Color.White.copy(alpha = 0.06f),
                        Color.White.copy(alpha = 0.16f),
                    ),
                ),
                barShape,
            ),
    ) {
        if (itemWidthPx > 0f && indicatorPlaced) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset {
                        IntOffset(
                            NavGeometry.bubbleLeft(indicatorX.value, bubbleWidthPx).roundToInt(),
                            ((barHeightPx - bubbleHeightPx) / 2f).roundToInt(),
                        )
                    }
                    .graphicsLayer {
                        scaleX = bubbleScale
                        scaleY = bubbleScale
                    }
                    .size(bubbleWidthDp, bubbleHeight)
                    .shadow(
                        10.dp,
                        bubbleShape,
                        clip = false,
                        ambientColor = tint.copy(alpha = 0.65f),
                        spotColor = tint.copy(alpha = 0.65f),
                    )
                    .clip(bubbleShape)
                    .background(Brush.verticalGradient(palette.bubble))
                    .border(
                        1.2.dp,
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.88f),
                                Color.White.copy(alpha = 0.10f),
                                Color.White.copy(alpha = 0.42f),
                            ),
                        ),
                        bubbleShape,
                    ),
            ) {
                // Specular rim light at the top and bottom, like a drop of glass.
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.42f),
                        topLeft = Offset(w * 0.17f, 2.2.dp.toPx()),
                        size = Size(w * 0.66f, 4.6.dp.toPx()),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.20f),
                        topLeft = Offset(w * 0.24f, h - 6.4.dp.toPx()),
                        size = Size(w * 0.52f, 3.6.dp.toPx()),
                        cornerRadius = CornerRadius(2.dp.toPx()),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = padDp).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val isSelected = index == effectiveIndex
                val hovered = bubbleActive && index == hoverIndex
                // Keep the selected icon lit while dragging, and light the hovered tab as a target.
                val highlighted = isSelected || hovered
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics(mergeDescendants = true) {
                            this.role = Role.Tab
                            this.selected = isSelected
                            contentDescription = NavGeometry.tabLabel(item.label, isSelected)
                            stateDescription = if (isSelected) "Selected" else "Not selected"
                            onClick(label = "Open ${item.label}") {
                                if (!isSelected) {
                                    pendingIndex = index
                                    latestOnSelect(item)
                                }
                                true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    NavItem(
                        item = item,
                        highlighted = highlighted,
                        selected = isSelected,
                        hovered = hovered,
                        anim = config.anim,
                        labels = config.labels,
                        tint = tint,
                    )
                }
            }
        }
    }
}

@Composable
private fun NavItem(
    item: Dest,
    highlighted: Boolean,
    selected: Boolean,
    hovered: Boolean,
    anim: NavAnim,
    labels: Boolean,
    tint: Color,
) {
    val progress = remember { Animatable(1f) }
    LaunchedEffect(selected) {
        if (selected) {
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.5f, stiffness = 360f),
            )
        }
    }
    val p = progress.value
    val iconTint by animateColorAsState(
        targetValue = if (highlighted) tint else Ink.copy(alpha = 0.58f),
        animationSpec = tween(220),
        label = "navTint",
    )
    val hoverScale by animateFloatAsState(
        targetValue = if (hovered && !selected) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 460f),
        label = "navHover",
    )
    val appearScale =
        when {
            hovered && !selected -> hoverScale
            highlighted -> 0.88f + 0.12f * p.coerceIn(0f, 1.18f)
            else -> 1f
        }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.graphicsLayer {
            scaleX = appearScale
            scaleY = appearScale
            when (anim) {
                NavAnim.JUMP -> {
                    if (highlighted) {
                        translationY = -(sin(p.coerceIn(0f, 1.25f) * PI).toFloat()) * 7.dp.toPx()
                    }
                }
                NavAnim.FLIP -> {
                    rotationY = if (highlighted) 360f * p.coerceIn(0f, 1f) else 0f
                    cameraDistance = 8f * density
                }
                NavAnim.TURN -> {
                    rotationZ = if (highlighted) 360f * p.coerceIn(0f, 1f) else 0f
                }
            }
        },
    ) {
        Icon(
            item.icon,
            // The parent tab carries the accessible label and selection state.
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(23.dp),
        )
        AnimatedVisibility(
            visible = highlighted && labels,
            enter = fadeIn(tween(160)) + expandVertically(tween(180)),
            exit = fadeOut(tween(90)) + shrinkVertically(tween(140)),
        ) {
            Text(
                item.label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 11.sp),
                color = Ink.copy(alpha = 0.95f),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/** Plain frosted fallback bar, used when the liquid glass navbar is switched off. */
@Composable
fun ClassicNavBar(selected: Dest, onSelect: (Dest) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(26.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xEE0C1017))
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .padding(horizontal = 6.dp, vertical = 10.dp)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dest.entries.forEach { item ->
            val active = item == selected
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (active) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                    .selectable(
                        selected = active,
                        role = Role.Tab,
                        onClick = { if (!active) onSelect(item) },
                    )
                    .semantics {
                        contentDescription = NavGeometry.tabLabel(item.label, active)
                        stateDescription = if (active) "Selected" else "Not selected"
                    }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    item.icon,
                    contentDescription = null,
                    tint = if (active) Accent else Ink.copy(alpha = 0.55f),
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    item.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) Accent else Ink.copy(alpha = 0.55f),
                    maxLines = 1,
                )
            }
        }
    }
}

