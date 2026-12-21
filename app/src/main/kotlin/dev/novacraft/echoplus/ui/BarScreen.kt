package dev.novacraft.echoplus.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.novacraft.echoplus.data.GestureAction
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore

@Composable
fun BarScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    var editSlot by remember { mutableStateOf(-1) }
    val actions =
        remember(revision) {
            GestureAction.fromIds(
                store.getString(PrefsSchema.BUBBLE_ACTIONS, PrefsSchema.DEFAULT_BUBBLES),
            )
        }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 20.dp, bottom = 28.dp),
    ) {
        item {
            ScreenHeader(
                "Floating bar",
                "Long-press menu and tab gestures. The bar keeps its own look.",
            )
        }
        item {
            EchoCard(
                title = "Bubble menu",
                subtitle =
                    "Hold the bar, then swipe to a bubble. The menu is drawn by the module on top " +
                        "of the window.",
            ) {
                SwitchRow(
                    "Enable bubble menu",
                    null,
                    store.getBool(PrefsSchema.BUBBLES_ENABLED, false),
                ) { store.setBool(PrefsSchema.BUBBLES_ENABLED, it); onChanged() }
                ValueSlider(
                    "Hold time",
                    store.getInt(PrefsSchema.BUBBLE_HOLD_MS, 320).toFloat(),
                    200f..900f,
                    "${store.getInt(PrefsSchema.BUBBLE_HOLD_MS, 320)} ms",
                ) { store.setInt(PrefsSchema.BUBBLE_HOLD_MS, it.toInt()); onChanged() }
                ValueSlider(
                    "Bubble size",
                    store.getFloat(PrefsSchema.BUBBLE_STRENGTH, 1f),
                    0.7f..1.4f,
                    percent(store.getFloat(PrefsSchema.BUBBLE_STRENGTH, 1f) / 1.4f),
                ) { store.setFloat(PrefsSchema.BUBBLE_STRENGTH, it); onChanged() }
                SwitchRow("Haptic tick", null, store.getBool(PrefsSchema.BUBBLE_HAPTIC, true)) {
                    store.setBool(PrefsSchema.BUBBLE_HAPTIC, it); onChanged()
                }
                Text(
                    "Six bubbles, left to right. Tap one to change it.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    actions.forEachIndexed { index, action ->
                        BubbleSlot(index, action) { editSlot = index }
                    }
                }
            }
        }
        item {
            EchoCard(
                title = "Tab gestures",
                subtitle =
                    "First tap opens the tab. A second or third tap on the same tab within 0.34 s " +
                        "runs an action.",
            ) {
                SwitchRow(
                    "Enable tab gestures",
                    null,
                    store.getBool(PrefsSchema.GESTURES_ENABLED, false),
                ) { store.setBool(PrefsSchema.GESTURES_ENABLED, it); onChanged() }
                ChoiceField(
                    "Double tap",
                    GestureAction.entries.map { it.id to it.label },
                    store.getString(PrefsSchema.GESTURE_DOUBLE, "off"),
                ) { store.setString(PrefsSchema.GESTURE_DOUBLE, it); onChanged() }
                ChoiceField(
                    "Triple tap",
                    GestureAction.entries.map { it.id to it.label },
                    store.getString(PrefsSchema.GESTURE_TRIPLE, "off"),
                ) { store.setString(PrefsSchema.GESTURE_TRIPLE, it); onChanged() }
                Text(
                    "Scroll to top, open player and open queue have no safe hook point in Echo " +
                        "1.4.12. They are logged and do nothing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
                OutlinedButton(
                    onClick = {
                        Toast.makeText(
                            context,
                            "Hold the bar, then swipe to a bubble",
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                ) { Text("How it feels") }
            }
        }
    }

    if (editSlot >= 0) {
        AlertDialog(
            onDismissRequest = { editSlot = -1 },
            title = { Text("Bubble ${editSlot + 1}") },
            text = {
                Column {
                    GestureAction.bubbleChoices.forEach { choice ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val updated = actions.toMutableList()
                                    if (editSlot < updated.size) updated[editSlot] = choice
                                    store.setString(
                                        PrefsSchema.BUBBLE_ACTIONS,
                                        updated.joinToString(",") { it.id },
                                    )
                                    editSlot = -1
                                    onChanged()
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = actions.getOrNull(editSlot) == choice,
                                onClick = null,
                            )
                            Text(choice.label, modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editSlot = -1 }) { Text("Close") } },
        )
    }
}
