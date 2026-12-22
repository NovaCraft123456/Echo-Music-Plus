package dev.novacraft.echoplus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.data.GestureAction
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore

@Composable
fun NavbarScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    var preview by rememberSaveable(stateSaver = DestSaver) { mutableStateOf(Dest.NAV) }
    var dragging by remember { mutableStateOf(false) }
    val enabled = remember(revision) { store.getBool(PrefsSchema.NAV_ENABLED, true) }
    val config = remember(revision) { store.navConfig() }
    val gesturesEnabled = remember(revision) { store.getBool(PrefsSchema.GESTURES_ENABLED, false) }
    val gestureDouble =
        remember(revision) {
            GestureAction.from(store.getString(PrefsSchema.GESTURE_DOUBLE, GestureAction.OFF.id))
        }
    val gestureTriple =
        remember(revision) {
            GestureAction.from(store.getString(PrefsSchema.GESTURE_TRIPLE, GestureAction.OFF.id))
        }
    // Only actions the touch-zone recognizer can actually run are offered. Legacy DEFAULT is shown
    // as OFF because both let Echo handle the repeated tap untouched.
    fun selectedId(action: GestureAction): String =
        if (action in GestureAction.supportedOnEchoBar) action.id else GestureAction.OFF.id
    val gestureOptions =
        listOf(
            GestureAction.OFF.id to "Off (Echo handles repeated taps)",
            GestureAction.PLAY_PAUSE.id to "Play / pause",
            GestureAction.NEXT.id to "Next track",
            GestureAction.PREVIOUS.id to "Previous track",
            GestureAction.SHUFFLE.id to "Shuffle on / off",
            GestureAction.SPATIAL_TOGGLE.id to "Spatial audio on / off (temporary)",
        )

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp),
    ) {
        item {
            ScreenHeader(
                "Navbar",
                "Liquid glass bar preview. Hold an icon, the bubble grows, drag it to switch.",
                eyebrow = "Interface",
            )
        }
        item {
            EchoCard(
                title = "Dashboard navbar preview",
                subtitle = "The dashboard's own bar with the current settings. Long-press an icon, then drag the bubble. It does not change Echo Music's bar.",
                icon = Icons.Rounded.TouchApp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black.copy(alpha = 0.24f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 10.dp, vertical = 16.dp),
                ) {
                    if (enabled) {
                        LiquidGlassNavBar(
                            selected = preview,
                            onSelect = { preview = it },
                            config = config,
                            onDraggingChanged = { dragging = it },
                        )
                    } else {
                        ClassicNavBar(selected = preview, onSelect = { preview = it })
                    }
                }
                Text(
                    if (dragging) "Now drag the bubble to a tab and let go."
                    else "Selected: ${preview.label}. Hold any icon to grab the bubble.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (dragging) Accent else Ink.copy(alpha = 0.62f),
                )
                Text(
                    "Preview picks a tab in this card only. The bar at the bottom of this dashboard uses the same settings. Echo Music keeps its own bar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.5f),
                )
            }
        }
        item {
            EchoCard(
                title = "Glass bubble",
                subtitle = "Look, motion and feel of the bar.",
                icon = Icons.Rounded.BlurOn,
                accent = AccentViolet,
            ) {
                SwitchRow(
                    "Liquid glass navbar",
                    "Off shows a plain frosted bar",
                    enabled,
                ) { store.setBool(PrefsSchema.NAV_ENABLED, it); onChanged() }
                Text("Glass style", style = MaterialTheme.typography.bodyMedium, color = Ink.copy(alpha = 0.92f))
                SegmentedControl(
                    options = NavStyle.entries.map { it.id to it.label },
                    selected = config.style.id,
                ) { store.setString(PrefsSchema.NAV_STYLE, it); onChanged() }
                Text(
                    "Icon motion on switch",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink.copy(alpha = 0.92f),
                )
                SegmentedControl(
                    options = NavAnim.entries.map { it.id to it.label },
                    selected = config.anim.id,
                ) { store.setString(PrefsSchema.NAV_ANIM, it); onChanged() }
                ValueSlider(
                    "Hold time before the bubble grows",
                    config.holdMs.toFloat(),
                    80f..600f,
                    "${config.holdMs} ms",
                ) { store.setInt(PrefsSchema.NAV_HOLD_MS, it.toInt()); onChanged() }
                ValueSlider(
                    "Bubble grow scale",
                    config.bubbleScale,
                    1f..1.6f,
                    "%.2fx".format(config.bubbleScale),
                    accent = AccentViolet,
                ) { store.setFloat(PrefsSchema.NAV_BUBBLE_SCALE, it); onChanged() }
                SwitchRow(
                    "Haptic tick",
                    "A small tick on hold and on each tab you slide over",
                    config.haptic,
                ) { store.setBool(PrefsSchema.NAV_HAPTIC, it); onChanged() }
                SwitchRow(
                    "Show labels in the bubble",
                    "The selected icon and the hovered target show their name",
                    config.labels,
                ) { store.setBool(PrefsSchema.NAV_LABELS, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "Echo Music bar gestures",
                subtitle = "Double and triple taps on Echo Music's own bottom bar. Off by default.",
                icon = Icons.Rounded.TouchApp,
                accent = AccentViolet,
            ) {
                SwitchRow(
                    "Tab gestures",
                    "Module features must also be on. The recognizer stays inert while this is off.",
                    gesturesEnabled,
                ) { store.setBool(PrefsSchema.GESTURES_ENABLED, it); onChanged() }
                ChoiceField(
                    title = "Double tap on Echo's bottom bar",
                    options = gestureOptions,
                    selected = selectedId(gestureDouble),
                ) { store.setString(PrefsSchema.GESTURE_DOUBLE, it); onChanged() }
                ChoiceField(
                    title = "Triple tap on Echo's bottom bar",
                    options = gestureOptions,
                    selected = selectedId(gestureTriple),
                ) { store.setString(PrefsSchema.GESTURE_TRIPLE, it); onChanged() }
                Text(
                    "Two or three quick taps on the same spot of Echo's bottom bar (within 340 ms) " +
                        "run the action. The first tap always reaches Echo. If the action cannot run, " +
                        "for example no player is captured yet, the tap also passes through. " +
                        "Spatial on/off toggles this Echo session only and resets when Echo restarts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.72f),
                )
                Text(
                    "Not offered on Echo 1.4.12: tab switching, open player, queue and scroll to top, " +
                        "because there is no reliable hook for them. Needs on-device verification on " +
                        "Echo's classic and floating bar; long-press is not intercepted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.55f),
                )
            }
        }
        item {
            EchoCard(
                title = "How to use it",
                subtitle = "Three gestures.",
                icon = Icons.Rounded.AutoAwesome,
            ) {
                listOf(
                    "\u2022 Tap an icon: switches to that tab. The icon jumps, flips or turns.",
                    "\u2022 Long-press an icon: the glass bubble grows and pops out.",
                    "\u2022 Drag the bubble across the bar: each icon you pass ticks. Let go to open that tab.",
                ).forEach { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, color = Ink.copy(alpha = 0.82f))
                }
            }
        }
    }
}
