package dev.novacraft.echoplus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.novacraft.echoplus.audio.SpeakerLayout
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Virtual listening room: a top-down map of the active speaker layout plus the room controls.
 * The map is drawn from the real [SpeakerLayout] definitions used by the DSP, so it always
 * reflects the actual renderer configuration - it is not a decorative mock.
 */
@Composable
fun RoomScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    val layout = remember(revision) {
        SpeakerLayout.from(store.getString(PrefsSchema.LAYOUT, "5.1.4"))
    }
    val roomEnabled = remember(revision) { store.getBool(PrefsSchema.ROOM_ENABLED, false) }
    val roomSize = remember(revision) { store.getFloat(PrefsSchema.ROOM_SIZE, 0.5f) }
    val roomWet = remember(revision) { store.getFloat(PrefsSchema.ROOM_WET, 0.18f) }
    val distance = remember(revision) { store.getFloat(PrefsSchema.DISTANCE_M, 2.4f) }

    val speakers = layout.speakers
    val heightCount = speakers.count { it.isHeight }
    val bedCount = speakers.count { !it.isHeight && !it.isLfe }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            ScreenHeader(
                "Spatial Room",
                "The virtual speakers and the acoustic space the renderer actually uses.",
                eyebrow = "Spatial",
            )
        }
        item {
            EchoCard(
                title = layout.label,
                subtitle = "$bedCount bed + $heightCount height speakers",
                icon = Icons.Rounded.GraphicEq,
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(260.dp)) {
                    RoomMap(speakers = speakers)
                }
                Spacer(Modifier.height(8.dp))
                Legend()
            }
        }
        item {
            EchoCard(
                title = "Layout",
                subtitle = "The virtual speaker set fed by the decoder.",
                icon = Icons.Rounded.Tune,
            ) {
                ChoiceField(
                    "Speakers",
                    SpeakerLayout.entries.map { it.id to it.label },
                    layout.id,
                ) { store.setString(PrefsSchema.LAYOUT, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "Room acoustics",
                subtitle = "Early reflections and late reverb of the virtual room.",
                icon = Icons.Rounded.GraphicEq,
            ) {
                SwitchRow("Room simulation", null, roomEnabled) {
                    store.setBool(PrefsSchema.ROOM_ENABLED, it); onChanged()
                }
                ValueSlider("Room size", roomSize, 0f..1f, "%.0f%%".format(roomSize * 100)) {
                    store.setFloat(PrefsSchema.ROOM_SIZE, it); onChanged()
                }
                ValueSlider("Wet level", roomWet, 0f..1f, "%.0f%%".format(roomWet * 100)) {
                    store.setFloat(PrefsSchema.ROOM_WET, it); onChanged()
                }
                ValueSlider("Listener distance", distance, 0.6f..6f, "%.1f m".format(distance)) {
                    store.setFloat(PrefsSchema.DISTANCE_M, it); onChanged()
                }
            }
        }
        item {
            EchoCard(
                title = "Current configuration",
                subtitle = "Values read back from the module settings.",
                icon = Icons.Rounded.GraphicEq,
            ) {
                InfoRow("Layout", layout.label)
                InfoRow("Bed speakers", bedCount.toString())
                InfoRow("Height speakers", heightCount.toString())
                InfoRow("LFE", if (speakers.any { it.isLfe }) "yes" else "no")
                InfoRow("Room", if (roomEnabled) "on" else "off")
                InfoRow("Distance", "%.1f m".format(distance))
            }
        }
    }
}

/** Top-down polar map: front is up, listener at the center. */
@Composable
private fun RoomMap(speakers: List<dev.novacraft.echoplus.audio.VirtualSpeaker>) {
    Canvas(modifier = Modifier.fillMaxWidth().height(260.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = min(size.width, size.height) * 0.42f

        // Room boundary and reference rings.
        drawCircle(color = Ink.copy(alpha = 0.10f), radius = radius, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
        drawCircle(color = Ink.copy(alpha = 0.06f), radius = radius * 0.55f, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
        // Front reference line.
        drawLine(
            color = Accent.copy(alpha = 0.25f),
            start = Offset(center.x, center.y - radius),
            end = Offset(center.x, center.y + radius),
            strokeWidth = 1f,
        )

        // Listener.
        drawCircle(color = Ink, radius = 5.dp.toPx(), center = center)
        drawCircle(color = Accent.copy(alpha = 0.35f), radius = 12.dp.toPx(), center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))

        for (sp in speakers) {
            val az = Math.toRadians(sp.azimuthDeg.toDouble())
            val el = Math.toRadians(sp.elevationDeg.toDouble())
            val proj = cos(el).toFloat()
            val pos = Offset(
                center.x + (sin(az).toFloat() * proj) * radius,
                center.y - (cos(az).toFloat() * proj) * radius,
            )
            val color = when {
                sp.isLfe -> Warn
                sp.isHeight -> AccentViolet
                else -> Accent
            }
            // Connection from listener to speaker.
            drawLine(color = color.copy(alpha = 0.18f), start = center, end = pos, strokeWidth = 1f)
            drawCircle(color = color, radius = if (sp.isHeight) 4.dp.toPx() else 5.5.dp.toPx(), center = pos)
            if (sp.isHeight) {
                drawCircle(color = color.copy(alpha = 0.35f), radius = 8.dp.toPx(), center = pos, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
            }
        }
    }
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendDot("Bed", Accent)
        LegendDot("Height", AccentViolet)
        LegendDot("LFE", Warn)
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(modifier = Modifier.size(8.dp)) { drawCircle(color = color, radius = size.minDimension / 2f) }
        Text(label, fontSize = 12.sp, color = Ink.copy(alpha = 0.7f))
    }
}

