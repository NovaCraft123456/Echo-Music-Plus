package dev.novacraft.echoplus.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.novacraft.echoplus.audio.HrtfProfiles
import dev.novacraft.echoplus.audio.MeasuredHrtfProfiles
import dev.novacraft.echoplus.audio.PreviewEngine
import dev.novacraft.echoplus.audio.SofaHrtf
import dev.novacraft.echoplus.audio.SpeakerLayout
import dev.novacraft.echoplus.audio.TestSample
import dev.novacraft.echoplus.core.SofaFiles
import dev.novacraft.echoplus.data.HeadphoneProfiles
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore
import dev.novacraft.echoplus.data.SoundPreset
import dev.novacraft.echoplus.data.readSpatial
import java.io.File
import kotlinx.coroutines.delay

@Composable
fun SoundScreen(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    val spatial = remember(revision) { store.readSpatial() }
    val sample = remember(revision) { TestSample.from(store.getString(PrefsSchema.PREVIEW_SAMPLE, TestSample.MUSIC.id)) }
    var processed by remember { mutableStateOf(true) }
    var appliedPreset by remember { mutableStateOf<String?>(null) }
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

    // SOFA datasets visible to the preview: bundled test file plus imported files.
    val context = LocalContext.current
    var sofaIds by remember { mutableStateOf(SofaFiles.ids()) }
    LaunchedEffect(revision) {
        SofaFiles.loadBundled()
        SofaFiles.loadDirectory(context.filesDir)
        sofaIds = SofaFiles.ids()
    }
    val importSofa =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val display =
                    runCatching {
                        context.contentResolver
                            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    }.getOrNull()
                val base = (display ?: "imported.sofa").substringAfterLast('/').substringAfterLast('\\')
                val safe = if (base.endsWith(".sofa", ignoreCase = true)) base else "$base.sofa"
                val copied =
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            File(context.filesDir, safe).outputStream().use { output ->
                                input.copyTo(output)
                            }
                            true
                        } ?: false
                    }.getOrDefault(false)
                if (copied) {
                    SofaFiles.loadDirectory(context.filesDir)
                    sofaIds = SofaFiles.ids()
                    store.setString(PrefsSchema.MEASURED_HRTF_PROFILE, SofaHrtf.idOf(safe))
                }
                onChanged()
            }
        }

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
                    active = isPlaying,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.26f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    PlayOrb(
                        playing = isPlaying,
                        onClick = {
                            PreviewEngine.setParams(store.readSpatial())
                            PreviewEngine.setProcessed(processed)
                            PreviewEngine.toggle()
                            tick++
                        },
                    )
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
                        val fraction by animateFloatAsState(
                            targetValue =
                                if (totalMs > 0) (positionMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f,
                            animationSpec = tween(140),
                            label = "previewProgress",
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp, end = 5.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction.coerceAtLeast(0.001f))
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(Brush.horizontalGradient(listOf(Accent, AccentViolet))),
                            ) {
                                // Small glow knob at the play head.
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .offset(x = 4.dp)
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(Ink)
                                        .border(2.dp, Accent.copy(alpha = 0.75f), CircleShape),
                                )
                            }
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
                                appliedPreset = preset.label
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
                    appliedPreset?.let { "$it applied. Hit play above and listen." }
                        ?: "Tip: play the preview above, then tap presets to hear each one.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (appliedPreset != null) Accent else Ink.copy(alpha = 0.55f),
                )
            }
        }
        item {
            EchoCard(
                title = "Processing mode",
                subtitle = "What Plus adds on top of Echo's own DSP.",
                icon = Icons.Rounded.Tune,
            ) {
                ChoiceField(
                    "Mode",
                    listOf(
                        "native" to "Echo Native (Plus passthrough)",
                        "enhanced" to "Echo Enhanced (protection only)",
                        "room" to "Plus Virtual Room (full)",
                    ),
                    spatial.processingMode,
                ) { store.setString(PrefsSchema.PROCESSING_MODE, it); onChanged() }
                Text(
                    "Echo Native is a bit-exact passthrough: nothing is added. " +
                        "Enhanced keeps level protection and headphone correction without spatial cues. " +
                        "Virtual Room is the full binaural renderer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.copy(alpha = 0.6f),
                )
            }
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
                subtitle = "Estimated head models, plus opt-in measured-HRTF prototypes.",
                icon = Icons.Rounded.Headphones,
            ) {
                SwitchRow(
                    "Use HRTF cues",
                    "Off: plain left/right pan. No delay, shadow or pinna cue.",
                    spatial.hrtfEnabled,
                ) { store.setBool(PrefsSchema.HRTF_ENABLED, it); onChanged() }
                ChoiceField(
                    "Estimated profile",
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
                ChoiceField(
                    "Measured profile",
                    listOf("off" to "Off (estimated model)") +
                        MeasuredHrtfProfiles.all.map { it.id to it.label } +
                        sofaIds.map { SofaHrtf.idOf(it) to "SOFA: $it" },
                    spatial.measuredHrtfId,
                ) {
                    store.setString(PrefsSchema.MEASURED_HRTF_PROFILE, it)
                    onChanged()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = false,
                        onClick = { importSofa.launch(arrayOf("*/*")) },
                        label = { Text("Import SOFA…", fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color.White.copy(alpha = 0.05f),
                            labelColor = Ink.copy(alpha = 0.75f),
                        ),
                    )
                }
                val measured = MeasuredHrtfProfiles.byId(spatial.measuredHrtfId)
                val sofaFile = SofaHrtf.fileOf(spatial.measuredHrtfId)
                Text(
                    when {
                        measured != null ->
                            measured.description + " Adds measured ear filters while HRTF cues are on."
                        sofaFile != null ->
                            "SOFA dataset $sofaFile: read with libmysofa, interpolated per speaker direction."
                        else -> "No measured profile: the estimated model above is used."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (measured != null || sofaFile != null) Accent else Ink.copy(alpha = 0.6f),
                )
                if (sofaFile != null && !SofaHrtf.available) {
                    Text(
                        "The SOFA reader native library is not loaded here; the estimated model is used.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Bad,
                    )
                }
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
                ChoiceField(
                    "Reference mode",
                    listOf(
                        "world" to "World-locked (room stays fixed)",
                        "head" to "Head-locked (audio follows head)",
                    ),
                    spatial.trackingMode,
                ) { store.setString(PrefsSchema.TRACKING_MODE, it); onChanged() }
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

/** Round play button with a soft pulse ring while the preview plays. */
@Composable
private fun PlayOrb(playing: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 700f),
        label = "playPress",
    )
    val pulse by rememberInfiniteTransition(label = "playPulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)),
        label = "playPulseValue",
    )
    Box(modifier = Modifier.size(74.dp), contentAlignment = Alignment.Center) {
        if (playing) {
            Canvas(modifier = Modifier.size(74.dp)) {
                val r = size.minDimension / 2f
                drawCircle(
                    color = Accent.copy(alpha = 0.38f * (1f - pulse)),
                    radius = r * (0.72f + 0.26f * pulse),
                    style = Stroke(width = 1.6.dp.toPx()),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(56.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(
                    14.dp,
                    CircleShape,
                    clip = false,
                    ambientColor = Accent.copy(alpha = 0.55f),
                    spotColor = AccentViolet.copy(alpha = 0.45f),
                )
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Accent, AccentViolet)))
                .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = playing,
                transitionSpec = {
                    (fadeIn(tween(160)) + scaleIn(tween(200), initialScale = 0.6f))
                        .togetherWith(fadeOut(tween(110)) + scaleOut(tween(140), targetScale = 0.6f))
                },
                label = "playIcon",
            ) { isPlaying ->
                Icon(
                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause preview" else "Play preview",
                    tint = Color(0xFF06231F),
                    modifier = Modifier.size(30.dp),
                )
            }
        }
    }
}
