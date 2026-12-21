package dev.novacraft.echoplus.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.novacraft.echoplus.audio.HrtfProfiles
import dev.novacraft.echoplus.audio.SpeakerLayout
import dev.novacraft.echoplus.data.HeadphoneProfiles
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore

@Composable
fun SoundScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    fun f(key: String, def: Float) = store.getFloat(key, def)
    fun b(key: String, def: Boolean) = store.getBool(key, def)
    fun s(key: String, def: String) = store.getString(key, def)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 20.dp, bottom = 28.dp),
    ) {
        item { ScreenHeader("Sound", "Binaural virtual room, HRTF and headphone correction.") }
        item {
            EchoCard(
                title = "Spatial audio",
                subtitle = "A switch change applies on the next track or seek.",
            ) {
                SwitchRow(
                    "Binaural spatial audio",
                    "Adds our renderer after Echo's own DSP",
                    b(PrefsSchema.SPATIAL_ENABLED, false),
                ) { store.setBool(PrefsSchema.SPATIAL_ENABLED, it); onChanged() }
                SwitchRow(
                    "Bypass",
                    "Pass the original sound through",
                    b(PrefsSchema.SPATIAL_BYPASS, false),
                ) { store.setBool(PrefsSchema.SPATIAL_BYPASS, it); onChanged() }
                Text("Speaker layout", style = MaterialTheme.typography.bodyMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SpeakerLayout.entries.forEach { layout ->
                        FilterChip(
                            selected = layout.id == s(PrefsSchema.LAYOUT, "5.1.4"),
                            onClick = {
                                store.setString(PrefsSchema.LAYOUT, layout.id)
                                onChanged()
                            },
                            label = { Text(layout.label, fontSize = 12.sp) },
                        )
                    }
                }
                ValueSlider(
                    "Listener distance",
                    f(PrefsSchema.DISTANCE_M, 2.4f),
                    1f..6f,
                    "%.1f m".format(f(PrefsSchema.DISTANCE_M, 2.4f)),
                ) { store.setFloat(PrefsSchema.DISTANCE_M, it); onChanged() }
                ValueSlider(
                    "Stereo upmix amount",
                    f(PrefsSchema.UPMIX_STRENGTH, 0.6f),
                    0f..1f,
                    percent(f(PrefsSchema.UPMIX_STRENGTH, 0.6f)),
                ) { store.setFloat(PrefsSchema.UPMIX_STRENGTH, it); onChanged() }
                ValueSlider(
                    "Center gain",
                    f(PrefsSchema.CENTER_GAIN, 0.7f),
                    0f..1f,
                    percent(f(PrefsSchema.CENTER_GAIN, 0.7f)),
                ) { store.setFloat(PrefsSchema.CENTER_GAIN, it); onChanged() }
                ValueSlider(
                    "Low bass gain",
                    f(PrefsSchema.LFE_GAIN, 0.6f),
                    0f..1.2f,
                    percent(f(PrefsSchema.LFE_GAIN, 0.6f)),
                ) { store.setFloat(PrefsSchema.LFE_GAIN, it); onChanged() }
                ValueSlider(
                    "Derived height level",
                    f(PrefsSchema.HEIGHT_DERIVE, 0.45f),
                    0f..1f,
                    percent(f(PrefsSchema.HEIGHT_DERIVE, 0.45f)),
                ) { store.setFloat(PrefsSchema.HEIGHT_DERIVE, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "HRTF profile",
                subtitle = "Every profile here is estimated from a head model. None is a measurement.",
            ) {
                val selected = s(PrefsSchema.HRTF_PROFILE, "neutral")
                ChoiceField("Profile", HrtfProfiles.all.map { it.id to it.label }, selected) {
                    store.setString(PrefsSchema.HRTF_PROFILE, it)
                    onChanged()
                }
                Text(
                    HrtfProfiles.byId(selected).description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                )
                ValueSlider(
                    "Cue strength",
                    f(PrefsSchema.HRTF_STRENGTH, 1f),
                    0f..1.5f,
                    percent(f(PrefsSchema.HRTF_STRENGTH, 1f)),
                ) { store.setFloat(PrefsSchema.HRTF_STRENGTH, it); onChanged() }
            }
        }
        item {
            EchoCard(title = "Room", subtitle = "Short reflections and a soft tail. Off by default.") {
                SwitchRow("Room simulation", null, b(PrefsSchema.ROOM_ENABLED, false)) {
                    store.setBool(PrefsSchema.ROOM_ENABLED, it); onChanged()
                }
                ValueSlider(
                    "Room size",
                    f(PrefsSchema.ROOM_SIZE, 0.5f),
                    0f..1f,
                    percent(f(PrefsSchema.ROOM_SIZE, 0.5f)),
                ) { store.setFloat(PrefsSchema.ROOM_SIZE, it); onChanged() }
                ValueSlider(
                    "Absorption",
                    f(PrefsSchema.ROOM_ABSORPTION, 0.4f),
                    0f..1f,
                    percent(f(PrefsSchema.ROOM_ABSORPTION, 0.4f)),
                ) { store.setFloat(PrefsSchema.ROOM_ABSORPTION, it); onChanged() }
                ValueSlider(
                    "Diffusion",
                    f(PrefsSchema.DIFFUSION, 0.5f),
                    0f..1f,
                    percent(f(PrefsSchema.DIFFUSION, 0.5f)),
                ) { store.setFloat(PrefsSchema.DIFFUSION, it); onChanged() }
                ValueSlider(
                    "Wet level",
                    f(PrefsSchema.ROOM_WET, 0.18f),
                    0f..0.6f,
                    percent(f(PrefsSchema.ROOM_WET, 0.18f)),
                ) { store.setFloat(PrefsSchema.ROOM_WET, it); onChanged() }
            }
        }
        item {
            EchoCard(title = "Headphone correction", subtitle = "Mild generic profiles. Pick by ear.") {
                SwitchRow("Enable correction", null, b(PrefsSchema.HP_ENABLED, false)) {
                    store.setBool(PrefsSchema.HP_ENABLED, it); onChanged()
                }
                ChoiceField(
                    "Profile",
                    HeadphoneProfiles.all.map { it.id to it.label },
                    s(PrefsSchema.HP_PROFILE, "none"),
                ) { store.setString(PrefsSchema.HP_PROFILE, it); onChanged() }
                ValueSlider(
                    "Strength",
                    f(PrefsSchema.HP_STRENGTH, 0.5f),
                    0f..1f,
                    percent(f(PrefsSchema.HP_STRENGTH, 0.5f)),
                ) { store.setFloat(PrefsSchema.HP_STRENGTH, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "Head tracking",
                subtitle = "Off is the stable default. Phone tracking is experimental.",
            ) {
                ChoiceField(
                    "Backend",
                    listOf(
                        "off" to "Off (world-locked)",
                        "hardware" to "Hardware head tracker",
                        "phone" to "Phone sensors (experimental)",
                    ),
                    s(PrefsSchema.TRACKING, "off"),
                ) { store.setString(PrefsSchema.TRACKING, it); onChanged() }
            }
        }
        item {
            EchoCard(title = "Output protection", subtitle = "Keeps peaks under control.") {
                ValueSlider(
                    "Trim",
                    f(PrefsSchema.OUTPUT_TRIM_DB, 0f),
                    -12f..3f,
                    "%.1f dB".format(f(PrefsSchema.OUTPUT_TRIM_DB, 0f)),
                ) { store.setFloat(PrefsSchema.OUTPUT_TRIM_DB, it); onChanged() }
                ValueSlider(
                    "Limiter ceiling",
                    f(PrefsSchema.LIMITER_CEILING_DB, -1f),
                    -6f..0f,
                    "%.1f dB".format(f(PrefsSchema.LIMITER_CEILING_DB, -1f)),
                ) { store.setFloat(PrefsSchema.LIMITER_CEILING_DB, it); onChanged() }
                SwitchRow("Limiter", null, b(PrefsSchema.LIMITER_ENABLED, true)) {
                    store.setBool(PrefsSchema.LIMITER_ENABLED, it); onChanged()
                }
            }
        }
    }
}
