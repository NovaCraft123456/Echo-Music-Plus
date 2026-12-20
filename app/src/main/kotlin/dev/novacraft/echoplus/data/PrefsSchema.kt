package dev.novacraft.echoplus.data

/**
 * One place that defines every module preference key. The dashboard writes these keys with
 * [PREFS_NAME]; the injected module reads them with XposedInterface.getRemotePreferences,
 * which is read-only inside Echo Music.
 *
 * Nothing here uses an Echo Music preference key. The module never writes to Echo's DataStore.
 */
object PrefsSchema {
    const val PREFS_NAME = "echoplus_settings"

    const val MASTER_ENABLED = "ep_master_enabled"

    const val SPATIAL_ENABLED = "ep_spatial_enabled"
    const val SPATIAL_BYPASS = "ep_spatial_bypass"
    const val LAYOUT = "ep_layout"
    const val HRTF_PROFILE = "ep_hrtf_profile"
    const val HRTF_ENABLED = "ep_hrtf_enabled"
    const val HRTF_STRENGTH = "ep_hrtf_strength"
    const val DISTANCE_M = "ep_distance_m"
    const val LISTENER_X = "ep_listener_x"
    const val UPMIX_STRENGTH = "ep_upmix_strength"
    const val CENTER_GAIN = "ep_center_gain"
    const val LFE_GAIN = "ep_lfe_gain"
    const val BASS_REDIRECT = "ep_bass_redirect"
    const val HEIGHT_DERIVE = "ep_height_derive"

    const val ROOM_ENABLED = "ep_room_enabled"
    const val ROOM_MODE = "ep_room_mode"
    const val ROOM_SIZE = "ep_room_size"
    const val ROOM_ABSORPTION = "ep_room_absorption"
    const val ROOM_WET = "ep_room_wet"
    const val EARLY_LEVEL = "ep_early_level"
    const val DIFFUSION = "ep_diffusion"

    const val TRACKING = "ep_tracking"

    const val HP_PROFILE = "ep_hp_profile"
    const val HP_STRENGTH = "ep_hp_strength"
    const val HP_ENABLED = "ep_hp_enabled"

    const val LIMITER_ENABLED = "ep_limiter_enabled"
    const val LIMITER_CEILING_DB = "ep_limiter_ceiling_db"
    const val OUTPUT_TRIM_DB = "ep_output_trim_db"

    const val GESTURES_ENABLED = "ep_gestures_enabled"
    const val GESTURE_DOUBLE = "ep_gesture_double"
    const val GESTURE_TRIPLE = "ep_gesture_triple"
    const val GESTURE_LONG_PRESS = "ep_gesture_long_press"

    const val EXP_SOURCE_SEPARATION = "ep_exp_source_separation"
}

/** Gesture actions. Values are stable strings so old profiles keep working. */
enum class GestureAction(val id: String, val label: String) {
    OFF("off", "Off (do nothing)"),
    DEFAULT("default", "Default (normal tab)"),
    HOME("home", "Open Home"),
    LIBRARY("library", "Open Library"),
    SEARCH("search", "Open Search"),
    PODCAST("podcast", "Open Podcast"),
    LISTEN_TOGETHER("together", "Open Listen Together"),
    SCROLL_TOP("scroll_top", "Scroll current tab to top"),
    OPEN_PLAYER("open_player", "Open the full player"),
    PLAY_PAUSE("play_pause", "Play / pause"),
    NEXT("next", "Next track"),
    PREVIOUS("previous", "Previous track"),
    SHUFFLE("shuffle", "Shuffle"),
    QUEUE("queue", "Open queue");

    companion object {
        fun from(id: String?): GestureAction = entries.firstOrNull { it.id == id } ?: OFF
    }
}

/** Headphone correction profiles. Values are mild and documented in NOTES.md. */
object HeadphoneProfiles {
    data class Profile(val id: String, val label: String, val bands: List<EqBand>)

    data class EqBand(val freqHz: Float, val gainDb: Float, val q: Float)

    val all: List<Profile> =
        listOf(
            Profile("none", "None (flat)", emptyList()),
            Profile(
                "soft_warm",
                "Generic warm (mild bass lift)",
                listOf(EqBand(70f, 2.5f, 0.7f), EqBand(300f, -0.8f, 1.0f), EqBand(3500f, 0.8f, 0.9f)),
            ),
            Profile(
                "bright_fix",
                "Generic bright (tame treble)",
                listOf(EqBand(6000f, -2.5f, 1.2f), EqBand(9000f, -1.5f, 1.0f)),
            ),
            Profile(
                "earbuds_mid",
                "Generic earbuds (mid dip fix)",
                listOf(EqBand(250f, -1.0f, 1.0f), EqBand(1800f, 1.2f, 1.0f), EqBand(7000f, -1.5f, 1.2f)),
            ),
            Profile(
                "anc_bass",
                "Generic ANC headset (bass trim)",
                listOf(EqBand(60f, -2.0f, 0.7f), EqBand(200f, 1.0f, 1.0f), EqBand(5000f, 0.6f, 1.0f)),
            ),
        )

    fun byId(id: String?): Profile = all.firstOrNull { it.id == id } ?: all.first()
}
