package dev.novacraft.echoplus.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.novacraft.echoplus.audio.HrtfProfiles
import dev.novacraft.echoplus.audio.SpeakerLayout
import dev.novacraft.echoplus.data.GestureAction
import dev.novacraft.echoplus.data.HeadphoneProfiles
import dev.novacraft.echoplus.data.PrefsSchema
import dev.novacraft.echoplus.data.SettingsStore

@Composable
fun SpatialSection(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    fun f(key: String, def: Float) = store.getFloat(key, def)
    fun b(key: String, def: Boolean) = store.getBool(key, def)
    fun s(key: String, def: String) = store.getString(key, def)
    SectionCard(
        "Spatial audio",
        "Virtual loudspeaker room on headphones. Off by default. Echo's own DSP stays first in" +
            " the chain. A switch change applies on the next track or seek.",
    ) {
        ToggleRow(
            "Enable binaural spatial audio",
            "Insert the renderer after Echo's DSP chain",
            b(PrefsSchema.SPATIAL_ENABLED, false),
        ) {
            store.setBool(PrefsSchema.SPATIAL_ENABLED, it)
            onChanged()
        }
        ToggleRow(
            "Bypass (restore original Echo sound)",
            "Pass PCM through unchanged",
            b(PrefsSchema.SPATIAL_BYPASS, false),
        ) {
            store.setBool(PrefsSchema.SPATIAL_BYPASS, it)
            onChanged()
        }
        ChoiceRow(
            "Speaker layout",
            SpeakerLayout.entries.map { it.id to it.label },
            s(PrefsSchema.LAYOUT, "5.1.4"),
        ) {
            store.setString(PrefsSchema.LAYOUT, it)
            onChanged()
        }
        SliderRow(
            "Listener distance",
            f(PrefsSchema.DISTANCE_M, 2.4f),
            1f..6f,
            "%.1f m".format(f(PrefsSchema.DISTANCE_M, 2.4f)),
        ) {
            store.setFloat(PrefsSchema.DISTANCE_M, it)
            onChanged()
        }
        SliderRow(
            "Stereo upmix amount",
            f(PrefsSchema.UPMIX_STRENGTH, 0.6f),
            0f..1f,
            "%.2f".format(f(PrefsSchema.UPMIX_STRENGTH, 0.6f)),
        ) {
            store.setFloat(PrefsSchema.UPMIX_STRENGTH, it)
            onChanged()
        }
        SliderRow(
            "Center gain",
            f(PrefsSchema.CENTER_GAIN, 0.7f),
            0f..1f,
            "%.2f".format(f(PrefsSchema.CENTER_GAIN, 0.7f)),
        ) {
            store.setFloat(PrefsSchema.CENTER_GAIN, it)
            onChanged()
        }
        SliderRow(
            "LFE gain",
            f(PrefsSchema.LFE_GAIN, 0.6f),
            0f..1.2f,
            "%.2f".format(f(PrefsSchema.LFE_GAIN, 0.6f)),
        ) {
            store.setFloat(PrefsSchema.LFE_GAIN, it)
            onChanged()
        }
        SliderRow(
            "Derived height level",
            f(PrefsSchema.HEIGHT_DERIVE, 0.45f),
            0f..1f,
            "%.2f".format(f(PrefsSchema.HEIGHT_DERIVE, 0.45f)),
        ) {
            store.setFloat(PrefsSchema.HEIGHT_DERIVE, it)
            onChanged()
        }
        ToggleRow(
            "Output limiter",
            "Peak limiter and hard ceiling",
            b(PrefsSchema.LIMITER_ENABLED, true),
        ) {
            store.setBool(PrefsSchema.LIMITER_ENABLED, it)
            onChanged()
        }
        SliderRow(
            "Limiter ceiling",
            f(PrefsSchema.LIMITER_CEILING_DB, -1f),
            -6f..0f,
            "%.1f dB".format(f(PrefsSchema.LIMITER_CEILING_DB, -1f)),
        ) {
            store.setFloat(PrefsSchema.LIMITER_CEILING_DB, it)
            onChanged()
        }
        SliderRow(
            "Output trim",
            f(PrefsSchema.OUTPUT_TRIM_DB, 0f),
            -12f..3f,
            "%.1f dB".format(f(PrefsSchema.OUTPUT_TRIM_DB, 0f)),
        ) {
            store.setFloat(PrefsSchema.OUTPUT_TRIM_DB, it)
            onChanged()
        }
    }
}

@Composable
fun RoomSection(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    fun f(key: String, def: Float) = store.getFloat(key, def)
    fun b(key: String, def: Boolean) = store.getBool(key, def)
    SectionCard(
        "Room acoustics",
        "Early reflections and a short late tail. Independent from HRTF.",
    ) {
        ToggleRow("Enable room simulation", "Reflections and reverb", b(PrefsSchema.ROOM_ENABLED, false)) {
            store.setBool(PrefsSchema.ROOM_ENABLED, it)
            onChanged()
        }
        SliderRow("Room size", f(PrefsSchema.ROOM_SIZE, 0.5f), 0f..1f, "%.2f".format(f(PrefsSchema.ROOM_SIZE, 0.5f))) {
            store.setFloat(PrefsSchema.ROOM_SIZE, it)
            onChanged()
        }
        SliderRow("Absorption", f(PrefsSchema.ROOM_ABSORPTION, 0.4f), 0f..1f, "%.2f".format(f(PrefsSchema.ROOM_ABSORPTION, 0.4f))) {
            store.setFloat(PrefsSchema.ROOM_ABSORPTION, it)
            onChanged()
        }
        SliderRow("Diffusion", f(PrefsSchema.DIFFUSION, 0.5f), 0f..1f, "%.2f".format(f(PrefsSchema.DIFFUSION, 0.5f))) {
            store.setFloat(PrefsSchema.DIFFUSION, it)
            onChanged()
        }
        SliderRow("Wet level", f(PrefsSchema.ROOM_WET, 0.18f), 0f..0.6f, "%.2f".format(f(PrefsSchema.ROOM_WET, 0.18f))) {
            store.setFloat(PrefsSchema.ROOM_WET, it)
            onChanged()
        }
    }
}

@Composable
fun HrtfSection(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    val selected = store.getString(PrefsSchema.HRTF_PROFILE, "neutral")
    SectionCard(
        "HRTF profiles",
        "All built-in profiles are synthesized from a head model. They are estimates, not" +
            " measured HRTF sets. Switching applies on the next audio block.",
    ) {
        ChoiceRow("Profile", HrtfProfiles.all.map { it.id to it.label }, selected) {
            store.setString(PrefsSchema.HRTF_PROFILE, it)
            onChanged()
        }
        Text(HrtfProfiles.byId(selected).description, style = MaterialTheme.typography.bodySmall)
        SliderRow(
            "Cue strength",
            store.getFloat(PrefsSchema.HRTF_STRENGTH, 1f),
            0f..1.5f,
            "%.2f".format(store.getFloat(PrefsSchema.HRTF_STRENGTH, 1f)),
        ) {
            store.setFloat(PrefsSchema.HRTF_STRENGTH, it)
            onChanged()
        }
    }
}

@Composable
fun TrackingSection(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    SectionCard(
        "Head tracking",
        "Off is the stable default. Hardware needs Sensor.TYPE_HEAD_TRACKER. Phone tracking is" +
            " experimental and does not measure your head unless the phone is on it.",
    ) {
        ChoiceRow(
            "Backend",
            listOf(
                "off" to "Off (world-locked, stable)",
                "hardware" to "Hardware head tracker",
                "phone" to "Experimental: phone sensors",
            ),
            store.getString(PrefsSchema.TRACKING, "off"),
        ) {
            store.setString(PrefsSchema.TRACKING, it)
            onChanged()
        }
        Text(
            "Status is written to logcat tag EchoMusicPlus.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun HeadphoneSection(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    SectionCard(
        "Headphone correction",
        "Mild generic profiles. A Bluetooth name does not give a measured response, so pick by ear.",
    ) {
        ToggleRow("Enable correction", "Biquad EQ after the renderer", store.getBool(PrefsSchema.HP_ENABLED, false)) {
            store.setBool(PrefsSchema.HP_ENABLED, it)
            onChanged()
        }
        ChoiceRow(
            "Correction profile",
            HeadphoneProfiles.all.map { it.id to it.label },
            store.getString(PrefsSchema.HP_PROFILE, "none"),
        ) {
            store.setString(PrefsSchema.HP_PROFILE, it)
            onChanged()
        }
        SliderRow(
            "Strength",
            store.getFloat(PrefsSchema.HP_STRENGTH, 0.5f),
            0f..1f,
            "%.2f".format(store.getFloat(PrefsSchema.HP_STRENGTH, 0.5f)),
        ) {
            store.setFloat(PrefsSchema.HP_STRENGTH, it)
            onChanged()
        }
    }
}

@Composable
fun GestureSection(store: SettingsStore, revision: Int, onChanged: () -> Unit) {
    SectionCard(
        "Floating bar gestures",
        "Off by default. First tap navigates as usual. A second or third tap on the same tab" +
            " within 0.34 s runs the action instead of navigating again.",
    ) {
        ToggleRow("Enable tab gestures", null, store.getBool(PrefsSchema.GESTURES_ENABLED, false)) {
            store.setBool(PrefsSchema.GESTURES_ENABLED, it)
            onChanged()
        }
        val options = GestureAction.entries.map { it.id to it.label }
        ChoiceRow("Double tap", options, store.getString(PrefsSchema.GESTURE_DOUBLE, "off")) {
            store.setString(PrefsSchema.GESTURE_DOUBLE, it)
            onChanged()
        }
        ChoiceRow("Triple tap", options, store.getString(PrefsSchema.GESTURE_TRIPLE, "off")) {
            store.setString(PrefsSchema.GESTURE_TRIPLE, it)
            onChanged()
        }
    }
}
