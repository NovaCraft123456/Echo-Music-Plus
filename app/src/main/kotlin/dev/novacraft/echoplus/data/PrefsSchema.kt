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

    // Spatial audio
    const val SPATIAL_ENABLED = "ep_spatial_enabled"
    const val SPATIAL_BYPASS = "ep_spatial_bypass"
    const val PROCESSING_MODE = "ep_processing_mode" // native | enhanced | room
    const val LAYOUT = "ep_layout" // stereo | 5.1.4 | 7.1.4
    const val HRTF_PROFILE = "ep_hrtf_profile"
    // Measured-HRTF prototype selection: "off" keeps the estimated model, otherwise a
    // MeasuredHrtfProfiles id ("kemar", "related"). No .sofa file is loaded yet.
    const val MEASURED_HRTF_PROFILE = "ep_hrtf_measured_profile"
    const val HRTF_ENABLED = "ep_hrtf_enabled"
    const val HRTF_STRENGTH = "ep_hrtf_strength"
    const val DISTANCE_M = "ep_distance_m"
    const val LISTENER_X = "ep_listener_x"
    const val UPMIX_STRENGTH = "ep_upmix_strength"
    const val CENTER_GAIN = "ep_center_gain"
    const val LFE_GAIN = "ep_lfe_gain"
    const val BASS_REDIRECT = "ep_bass_redirect"
    const val HEIGHT_DERIVE = "ep_height_derive"

    // Room
    const val ROOM_ENABLED = "ep_room_enabled"
    const val ROOM_MODE = "ep_room_mode" // natural | studio | off
    const val ROOM_SIZE = "ep_room_size"
    const val ROOM_ABSORPTION = "ep_room_absorption"
    const val ROOM_WET = "ep_room_wet"
    const val EARLY_LEVEL = "ep_early_level"
    const val DIFFUSION = "ep_diffusion"

    // Head tracking
    const val TRACKING = "ep_tracking" // off | hardware | phone
    const val TRACKING_MODE = "ep_tracking_mode" // world | head

    // Headphone correction
    const val HP_PROFILE = "ep_hp_profile"
    const val HP_STRENGTH = "ep_hp_strength"
    const val HP_ENABLED = "ep_hp_enabled"

    // Output protection
    const val LIMITER_ENABLED = "ep_limiter_enabled"
    const val LIMITER_CEILING_DB = "ep_limiter_ceiling_db"
    const val OUTPUT_TRIM_DB = "ep_output_trim_db"

    // Echo Music bottom bar gestures (touch-zone recognizer)
    const val GESTURES_ENABLED = "ep_gestures_enabled"
    const val GESTURE_DOUBLE = "ep_gesture_double"
    const val GESTURE_TRIPLE = "ep_gesture_triple"
    // Legacy keys from the removed 0.5.x overlay/bubble menu. They are no longer read or written;
    // old exported profiles may still contain them and are ignored on import.
    const val GESTURE_LONG_PRESS = "ep_gesture_long_press"
    const val BUBBLES_ENABLED = "ep_bubbles_enabled"
    const val BUBBLE_ACTIONS = "ep_bubble_actions"
    const val BUBBLE_HOLD_MS = "ep_bubble_hold_ms"
    const val BUBBLE_HAPTIC = "ep_bubble_haptic"
    const val BUBBLE_STRENGTH = "ep_bubble_strength"

    // Liquid glass navbar inside this dashboard
    const val NAV_ENABLED = "ep_nav_enabled"
    const val NAV_STYLE = "ep_nav_style" // aurora | mono | sunset
    const val NAV_ANIM = "ep_nav_anim" // jump | flip | turn
    const val NAV_HOLD_MS = "ep_nav_hold_ms"
    const val NAV_BUBBLE_SCALE = "ep_nav_bubble_scale"
    const val NAV_HAPTIC = "ep_nav_haptic"
    const val NAV_LABELS = "ep_nav_labels"

    // Sound preview sample in the Sound tab
    const val PREVIEW_SAMPLE = "ep_preview_sample"

    // Test request written by the dashboard, answered by the injected module
    const val TEST_REQUEST = "ep_test_request"
    const val HOOK_REPORT = "ep_hook_report"
    const val HOOK_REPORT_AT = "ep_hook_report_at"

    // Log viewer: time of the last log snapshot received from Echo's process
    const val LOG_UPDATED_AT = "ep_log_updated_at"

    // Experimental
    const val EXP_SOURCE_SEPARATION = "ep_exp_source_separation"
}

/** Gesture actions. Values are stable strings so old profiles keep working. */
enum class GestureAction(val id: String, val label: String, val short: String) {
    OFF("off", "Off (do nothing)", "Off"),
    DEFAULT("default", "Default (normal tab)", "Tab"),
    HOME("home", "Open Home", "Home"),
    LIBRARY("library", "Open Library", "Library"),
    SEARCH("search", "Open Search", "Search"),
    PODCAST("podcast", "Open Podcast", "Podcast"),
    LISTEN_TOGETHER("together", "Open Listen Together", "Together"),
    SCROLL_TOP("scroll_top", "Scroll current tab to top", "Top"),
    OPEN_PLAYER("open_player", "Open the full player", "Player"),
    PLAY_PAUSE("play_pause", "Play / pause", "Play"),
    NEXT("next", "Next track", "Next"),
    PREVIOUS("previous", "Previous track", "Prev"),
    SHUFFLE("shuffle", "Shuffle on / off", "Shuffle"),
    QUEUE("queue", "Open queue", "Queue"),
    SPATIAL_TOGGLE("spatial_toggle", "Spatial audio on / off", "Spatial");

    companion object {
        fun from(id: String?): GestureAction =
            entries.firstOrNull { it.id == id } ?: OFF

        /**
         * Actions the touch-zone gesture recognizer can actually run on Echo 1.4.12 today.
         * OFF and DEFAULT pass the repeated tap through to Echo (no interception).
         */
        val supportedOnEchoBar: List<GestureAction> =
            listOf(OFF, PLAY_PAUSE, NEXT, PREVIOUS, SHUFFLE, SPATIAL_TOGGLE)

        val unavailableOnEcho: List<GestureAction> =
            listOf(HOME, LIBRARY, SEARCH, PODCAST, LISTEN_TOGETHER, SCROLL_TOP, OPEN_PLAYER, QUEUE)
    }
}

/** Headphone correction profiles. Values are deliberately mild and documented in NOTES.md. */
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
