package dev.novacraft.echoplus.data

import dev.novacraft.echoplus.audio.SpatialParams
import dev.novacraft.echoplus.audio.SpeakerLayout

/** Reads the same settings the injected module reads, so the preview matches Echo. */
fun SettingsStore.readSpatial(): SpatialParams {
    fun f(key: String, def: Float) = getFloat(key, def)
    fun b(key: String, def: Boolean) = getBool(key, def)
    fun s(key: String, def: String) = getString(key, def)
    return SpatialParams(
        enabled = b(PrefsSchema.SPATIAL_ENABLED, false),
        bypass = b(PrefsSchema.SPATIAL_BYPASS, false),
        layout = SpeakerLayout.from(s(PrefsSchema.LAYOUT, "5.1.4")),
        hrtfId = s(PrefsSchema.HRTF_PROFILE, "neutral"),
        measuredHrtfId = s(PrefsSchema.MEASURED_HRTF_PROFILE, "off"),
        hrtfEnabled = b(PrefsSchema.HRTF_ENABLED, true),
        hrtfStrength = f(PrefsSchema.HRTF_STRENGTH, 1f),
        distanceM = f(PrefsSchema.DISTANCE_M, 2.4f),
        upmix = f(PrefsSchema.UPMIX_STRENGTH, 0.6f),
        centerGain = f(PrefsSchema.CENTER_GAIN, 0.7f),
        lfeGain = f(PrefsSchema.LFE_GAIN, 0.6f),
        heightGain = f(PrefsSchema.HEIGHT_DERIVE, 0.45f),
        bassRedirect = b(PrefsSchema.BASS_REDIRECT, false),
        roomEnabled = b(PrefsSchema.ROOM_ENABLED, false),
        roomSize = f(PrefsSchema.ROOM_SIZE, 0.5f),
        roomAbsorption = f(PrefsSchema.ROOM_ABSORPTION, 0.4f),
        roomWet = f(PrefsSchema.ROOM_WET, 0.18f),
        diffusion = f(PrefsSchema.DIFFUSION, 0.5f),
        earlyLevel = f(PrefsSchema.EARLY_LEVEL, 1f),
        hpProfileId = s(PrefsSchema.HP_PROFILE, "none"),
        hpStrength = f(PrefsSchema.HP_STRENGTH, 0.5f),
        hpEnabled = b(PrefsSchema.HP_ENABLED, false),
        limiterEnabled = b(PrefsSchema.LIMITER_ENABLED, true),
        limiterCeilingDb = f(PrefsSchema.LIMITER_CEILING_DB, -1f),
        outputTrimDb = f(PrefsSchema.OUTPUT_TRIM_DB, 0f),
        tracking = s(PrefsSchema.TRACKING, "off"),
        trackingMode = s(PrefsSchema.TRACKING_MODE, "world"),
        processingMode = s(PrefsSchema.PROCESSING_MODE, "room"),
    )
}

/** One-tap sound presets. Each one writes the sound keys and turns spatial audio on. */
enum class SoundPreset(val id: String, val label: String, val hint: String) {
    REFERENCE("reference", "Reference", "Balanced 5.1.4 room, neutral head model."),
    CINEMA("cinema", "Cinema", "Wider stage, deeper bass, gentle room."),
    WIDE("wide", "Wide stage", "7.1.4 bed, strong cues, close listener."),
    STUDIO("studio", "Studio", "Near stereo, light spatial touch."),
    BASS("bass", "Bass heavy", "Low end lifted and sent to the LFE.");

    fun apply(store: SettingsStore) {
        val e = store.raw.edit()
        e.putBoolean(PrefsSchema.MASTER_ENABLED, true)
        e.putBoolean(PrefsSchema.SPATIAL_ENABLED, true)
        e.putBoolean(PrefsSchema.SPATIAL_BYPASS, false)
        e.putString(PrefsSchema.HRTF_PROFILE, "neutral")
        e.putString(PrefsSchema.MEASURED_HRTF_PROFILE, "off")
        e.putBoolean(PrefsSchema.HRTF_ENABLED, true)
        e.putBoolean(PrefsSchema.ROOM_ENABLED, false)
        e.putBoolean(PrefsSchema.BASS_REDIRECT, false)
        e.putBoolean(PrefsSchema.HP_ENABLED, false)
        e.putBoolean(PrefsSchema.LIMITER_ENABLED, true)
        e.putFloat(PrefsSchema.OUTPUT_TRIM_DB, 0f)
        e.putFloat(PrefsSchema.LIMITER_CEILING_DB, -1f)
        when (this) {
            REFERENCE -> {
                e.putString(PrefsSchema.LAYOUT, "5.1.4")
                e.putFloat(PrefsSchema.HRTF_STRENGTH, 1f)
                e.putFloat(PrefsSchema.DISTANCE_M, 2.2f)
                e.putFloat(PrefsSchema.UPMIX_STRENGTH, 0.6f)
                e.putFloat(PrefsSchema.CENTER_GAIN, 0.7f)
                e.putFloat(PrefsSchema.LFE_GAIN, 0.6f)
                e.putFloat(PrefsSchema.HEIGHT_DERIVE, 0.45f)
                e.putFloat(PrefsSchema.EARLY_LEVEL, 1f)
            }
            CINEMA -> {
                e.putString(PrefsSchema.LAYOUT, "5.1.4")
                e.putFloat(PrefsSchema.HRTF_STRENGTH, 1.1f)
                e.putFloat(PrefsSchema.DISTANCE_M, 3.0f)
                e.putFloat(PrefsSchema.UPMIX_STRENGTH, 7f / 10f)
                e.putFloat(PrefsSchema.CENTER_GAIN, 0.8f)
                e.putFloat(PrefsSchema.LFE_GAIN, 0.78f)
                e.putFloat(PrefsSchema.HEIGHT_DERIVE, 0.5f)
                e.putBoolean(PrefsSchema.BASS_REDIRECT, true)
                e.putBoolean(PrefsSchema.ROOM_ENABLED, true)
                e.putFloat(PrefsSchema.ROOM_SIZE, 0.6f)
                e.putFloat(PrefsSchema.ROOM_ABSORPTION, 0.45f)
                e.putFloat(PrefsSchema.ROOM_WET, 0.16f)
                e.putFloat(PrefsSchema.DIFFUSION, 0.55f)
                e.putFloat(PrefsSchema.EARLY_LEVEL, 1.1f)
            }
            WIDE -> {
                e.putString(PrefsSchema.LAYOUT, "7.1.4")
                e.putString(PrefsSchema.HRTF_PROFILE, "strong_cues")
                e.putFloat(PrefsSchema.HRTF_STRENGTH, 1.1f)
                e.putFloat(PrefsSchema.DISTANCE_M, 2.0f)
                e.putFloat(PrefsSchema.UPMIX_STRENGTH, 0.85f)
                e.putFloat(PrefsSchema.CENTER_GAIN, 0.5f)
                e.putFloat(PrefsSchema.LFE_GAIN, 0.6f)
                e.putFloat(PrefsSchema.HEIGHT_DERIVE, 0.65f)
                e.putFloat(PrefsSchema.EARLY_LEVEL, 1f)
            }
            STUDIO -> {
                e.putString(PrefsSchema.LAYOUT, "stereo")
                e.putString(PrefsSchema.HRTF_PROFILE, "neutral")
                e.putFloat(PrefsSchema.HRTF_STRENGTH, 0.6f)
                e.putFloat(PrefsSchema.DISTANCE_M, 1.4f)
                e.putFloat(PrefsSchema.UPMIX_STRENGTH, 0.3f)
                e.putFloat(PrefsSchema.CENTER_GAIN, 0.6f)
                e.putFloat(PrefsSchema.LFE_GAIN, 0.4f)
                e.putFloat(PrefsSchema.HEIGHT_DERIVE, 0.2f)
                e.putFloat(PrefsSchema.EARLY_LEVEL, 1f)
            }
            BASS -> {
                e.putString(PrefsSchema.LAYOUT, "5.1.4")
                e.putFloat(PrefsSchema.HRTF_STRENGTH, 1f)
                e.putFloat(PrefsSchema.DISTANCE_M, 2.0f)
                e.putFloat(PrefsSchema.UPMIX_STRENGTH, 0.6f)
                e.putFloat(PrefsSchema.CENTER_GAIN, 0.7f)
                e.putFloat(PrefsSchema.LFE_GAIN, 1f)
                e.putFloat(PrefsSchema.HEIGHT_DERIVE, 0.45f)
                e.putBoolean(PrefsSchema.BASS_REDIRECT, true)
                e.putFloat(PrefsSchema.EARLY_LEVEL, 1f)
            }
        }
        e.apply()
    }
}
