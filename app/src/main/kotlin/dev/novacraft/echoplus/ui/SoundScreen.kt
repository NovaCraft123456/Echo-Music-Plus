package dev.novacraft.echoplus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.novacraft.echoplus.audio.HrtfProfiles
import dev.novacraft.echoplus.audio.PreviewEngine
import dev.novacraft.echoplus.audio.SpeakerLayout
import dev.novacraft.echoplus.audio.TestSample
import dev.novacraft.echoplus.data.HeadphoneProfiles
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore
import dev.novacraft.echoplus.data.SoundPreset
import dev.novacraft.echoplus.data.readSpatial
import kotlinx.coroutines.delay

@Composable
fun SoundScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    val spatial = remember(revision) { store.readSpatial() }
    val sample = remember(revision) { TestSample.from(store.getString(PrefsSchema.PREVIEW_SAMPLE, TestSample.MUSIC.id)) }
    var processed by remember { mutableStateOf(true) }
    var tick by remember { mutableIntStateOf(0) }

    DisposableEffect(Unit) { onDispose { PreviewEngine.stop() } }
    LaunchedEffect(revision, processed) {
        PreviewEngine.setParams(store.readSpatial())
        PreviewEngine.setProcessed(processed)
        PreviewEngine.selectSample(TestSample.from(store.getString(PrefsSchema.PREVIEW_SAMPLE, TestSample.MUSIC.id)))
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(120)
            tick++
        }
    }
    val isPlaying = remember(tick) { PreviewEngine.playing }
    val positionMs = remember(tick) { PreviewEngine.positionMs }
    val totalMs = remember(tick) { PreviewEngine.totalMs }
    val error = remember(tick) { PreviewEngine.error }

    fun b(key: String, def: Boolean) = store.getBool(key, def)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp),
    ) {
        item {
            ScreenHeader(
                "Sound",
                "Hear every change live, then see it on the spectrum.",
                eyebrow = "Audio engine",
            )
        }
        item {
            EchoCard(
                title = "Live preview",
                subtitle = "Plays through the same renderer that runs in Echo Music.",
                icon = Icons.Rounded.GraphicEq,
            ) {
                SoundVisualizer(
                    active = isPlaying && processed,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.24f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Accent, AccentViolet)))
                            .clickable {
                                PreviewEngine.setParams(store.readSpatial())
                                PreviewEngine.setProcessed(processed)
                                PreviewEngine.toggle()
                                tick++
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pause preview" else "Play preview",
                            tint = Color(0xFF06231F),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (isPlaying) sample.label else "Tap play: ${sample.label}",
                            style = MaterialTheme.typography.titleMedium,
                            color = Ink,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (processed) "${sample.hint} Processed by your current settings."
                            else "${sample.hint} Original, dry signal for A/B.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Ink.copy(alpha = 0.6f),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f)),
                        ) {
                            val fraction =
                                if (totalMs > 0) (positionMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction.coerceAtLeast(0.001f))
                                    .height(4.dp)
                                    .background(Brush.horizontalGradient(listOf(Accent, AccentViolet))),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TestSample.entries.forEach { option ->
                        FilterChip(
                            selected = option == sample,
                            onClick = {
                                store.setString(PrefsSchema.PREVIEW_SAMPLE, option.id)
                                PreviewEngine.selectSample(option)
                                onChanged()
                            },
                            label = { Text(option.label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Color.White.copy(alpha = 0.05f),
                                labelColor = Ink.copy(alpha = 0.75f),
                                selectedContainerColor = Accent.copy(alpha = 0.20f),
                                selectedLabelColor = Accent,
                            ),
                        )
                    }
                }
                SegmentedControl(
                    options = listOf("processed" to "Processed", "dry" to "Original"),
                    selected = if (processed) "processed" else "dry",
                ) { choice ->
                    processed = choice == "processed"
                    PreviewEngine.setProcessed(processed)
                    tick++
                }
                Text(
                    if (spatial.enabled) {
                        "Spatial is ON: ${spatial.layout.label}. Switch to Original to compare."
                    } else {
                        "Spatial is OFF in Echo. The preview still applies your sound settings."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (spatial.enabled) Accent else Ink.copy(alpha = 0.55f),
                )
                error?.let {
                    Text("Preview error: $it", style = MaterialTheme.typography.bodySmall, color = Bad)
                }
            }
        }
        item {
            EchoCard(
                title = "Presets",
                subtitle = "One tap sets the whole chain. Every preset turns spatial on.",
                icon = Icons.Rounded.AutoAwesome,
                accent = AccentViolet,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SoundPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                preset.apply(store)
                                onChanged()
                            },
                            label = { Text(preset.label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = AccentViolet.copy(alpha = 0.12f),
                                labelColor = Ink.copy(alpha = 0.9f),
                            ),
                        )
                    }
                }
                Text(
                    "Tip: play the preview above, then tap presets to hear each one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.55f),
                )
            }
        }
        item {
            EchoCard(
                title = "Spatial",
                subtitle = "Applies live, mid-track. No restart, no next-track wait.",
                icon = Icons.Rounded.SurroundSound,
            ) {
                SwitchRow(
                    "Binaural spatial audio",
                    "Adds the virtual room after Echo's own DSP",
                    b(PrefsSchema.SPATIAL_ENABLED, false),
                ) { store.setBool(PrefsSchema.SPATIAL_ENABLED, it); onChanged() }
                SwitchRow(
                    "Bypass",
                    "Pass the original sound through while the switch stays on",
                    b(PrefsSchema.SPATIAL_BYPASS, false),
                ) { store.setBool(PrefsSchema.SPATIAL_BYPASS, it); onChanged() }
                Text("Speaker layout", style = MaterialTheme.typography.bodyMedium, color = Ink.copy(alpha = 0.92f))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SpeakerLayout.entries.forEach { layout ->
                        FilterChip(
                            selected = layout.id == spatial.layout.id,
                            onClick = {
                                store.setString(PrefsSchema.LAYOUT, layout.id)
                                onChanged()
                            },
                            label = { Text(layout.label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = Color.White.copy(alpha = 0.05f),
                                labelColor = Ink.copy(alpha = 0.75f),
                                selectedContainerColor = Accent.copy(alpha = 0.20f),
                                selectedLabelColor = Accent,
                            ),
                        )
                    }
                }
                ValueSlider(
                    "Listener distance",
                    spatial.distanceM,
                    1f..6f,
                    "%.1f m".format(spatial.distanceM),
                ) { store.setFloat(PrefsSchema.DISTANCE_M, it); onChanged() }
                ValueSlider(
                    "Stereo upmix amount",
                    spatial.upmix,
                    0f..1f,
                    percent(spatial.upmix),
                ) { store.setFloat(PrefsSchema.UPMIX_STRENGTH, it); onChanged() }
                ValueSlider(
                    "Center gain",
                    spatial.centerGain,
                    0f..1f,
                    percent(spatial.centerGain),
                ) { store.setFloat(PrefsSchema.CENTER_GAIN, it); onChanged() }
                ValueSlider(
                    "Low bass gain",
                    spatial.lfeGain,
                    0f..1.2f,
                    percent(spatial.lfeGain),
                ) { store.setFloat(PrefsSchema.LFE_GAIN, it); onChanged() }
                ValueSlider(
                    "Derived height level",
                    spatial.heightGain,
                    0f..0.8f,
                    percent(spatial.heightGain),
                ) { store.setFloat(PrefsSchema.HEIGHT_DERIVE, it); onChanged() }
                SwitchRow(
                    "Bass redirect (LFE split)",
                    "Sends low frequencies to the bass speaker",
                    b(PrefsSchema.BASS_REDIRECT, false),
                ) { store.setBool(PrefsSchema.BASS_REDIRECT, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "Head model (HRTF)",
                subtitle = "Every profile here is estimated from a head model. None is a measurement.",
                icon = Icons.Rounded.Headphones,
            ) {
                SwitchRow(
                    "Use HRTF cues",
                    "Off: plain left/right pan. No delay, shadow or pinna cue.",
                    spatial.hrtfEnabled,
                ) { store.setBool(PrefsSchema.HRTF_ENABLED, it); onChanged() }
                ChoiceField(
                    "Profile",
                    HrtfProfiles.all.map { it.id to it.label },
                    spatial.hrtfId,
                ) {
                    store.setString(PrefsSchema.HRTF_PROFILE, it)
                    onChanged()
                }
                Text(
                    HrtfProfiles.byId(spatial.hrtfId).description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.6f),
                )
                ValueSlider(
                    "Cue strength",
                    spatial.hrtfStrength,
                    0f..1.5f,
                    percent(spatial.hrtfStrength),
                ) { store.setFloat(PrefsSchema.HRTF_STRENGTH, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "Room",
                subtitle = "Short reflections and a soft tail. Off by default.",
                icon = Icons.Rounded.Layers,
            ) {
                SwitchRow("Room simulation", null, spatial.roomEnabled) {
                    store.setBool(PrefsSchema.ROOM_ENABLED, it); onChanged()
                }
                ValueSlider(
                    "Room size",
                    spatial.roomSize,
                    0f..1f,
                    percent(spatial.roomSize),
                ) { store.setFloat(PrefsSchema.ROOM_SIZE, it); onChanged() }
                ValueSlider(
                    "Absorption",
                    spatial.roomAbsorption,
                    0f..1f,
                    percent(spatial.roomAbsorption),
                ) { store.setFloat(PrefsSchema.ROOM_ABSORPTION, it); onChanged() }
                ValueSlider(
                    "Diffusion",
                    spatial.diffusion,
                    0f..1f,
                    percent(spatial.diffusion),
                ) { store.setFloat(PrefsSchema.DIFFUSION, it); onChanged() }
                ValueSlider(
                    "Wet level",
                    spatial.roomWet,
                    0f..0.6f,
                    percent(spatial.roomWet / 0.6f),
                ) { store.setFloat(PrefsSchema.ROOM_WET, it); onChanged() }
                ValueSlider(
                    "Early reflections",
                    spatial.earlyLevel,
                    0f..2f,
                    percent(spatial.earlyLevel / 2f),
                ) { store.setFloat(PrefsSchema.EARLY_LEVEL, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "Headphone correction",
                subtitle = "Mild generic profiles. Pick by ear with the preview.",
                icon = Icons.Rounded.Speaker,
            ) {
                SwitchRow("Enable correction", null, spatial.hpEnabled) {
                    store.setBool(PrefsSchema.HP_ENABLED, it); onChanged()
                }
                ChoiceField(
                    "Profile",
                    HeadphoneProfiles.all.map { it.id to it.label },
                    spatial.hpProfileId,
                ) {
                    store.setString(PrefsSchema.HP_PROFILE, it); onChanged()
                }
                ValueSlider(
                    "Strength",
                    spatial.hpStrength,
                    0f..1f,
                    percent(spatial.hpStrength),
                ) { store.setFloat(PrefsSchema.HP_STRENGTH, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "Head tracking",
                subtitle = "Off is the stable default. Phone sensors are experimental.",
                icon = Icons.Rounded.Science,
            ) {
                ChoiceField(
                    "Backend",
                    listOf(
                        "off" to "Off (world-locked)",
                        "hardware" to "Hardware head tracker",
                        "phone" to "Phone sensors (experimental)",
                    ),
                    spatial.tracking,
                ) { store.setString(PrefsSchema.TRACKING, it); onChanged() }
            }
        }
        item {
            EchoCard(
                title = "Output protection",
                subtitle = "Keeps peaks under control.",
                icon = Icons.Rounded.Tune,
            ) {
                ValueSlider(
                    "Trim",
                    spatial.outputTrimDb,
                    -12f..3f,
                    "%.1f dB".format(spatial.outputTrimDb),
                ) { store.setFloat(PrefsSchema.OUTPUT_TRIM_DB, it); onChanged() }
                ValueSlider(
                    "Limiter ceiling",
                    spatial.limiterCeilingDb,
                    -6f..0f,
                    "%.1f dB".format(spatial.limiterCeilingDb),
                ) { store.setFloat(PrefsSchema.LIMITER_CEILING_DB, it); onChanged() }
                SwitchRow("Limiter", null, spatial.limiterEnabled) {
                    store.setBool(PrefsSchema.LIMITER_ENABLED, it); onChanged()
                }
            }
        }
    }
}
