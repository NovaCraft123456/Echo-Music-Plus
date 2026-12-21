package dev.novacraft.echoplus.core

/**
 * Compatibility facts verified against Echo Music v1.4.12, commit
 * f6cc3941507b216294e01b873a33dad4f26675be. Every hook point below was read in that source.
 *
 * If a hook point is missing at runtime, the module logs it, marks the feature unsupported and
 * leaves Echo unchanged. Nothing here patches or replaces Echo.
 */
object Compat {
    const val TARGET_PACKAGE = "echo.music.iad1tya"
    const val MIN_SUPPORTED_VERSION_NAME = "1.4.12"
    const val MAX_SUPPORTED_VERSION_NAME = "1.4.12"

    const val MUSIC_SERVICE = "com.music.echo.playback.MusicService"
    const val AUDIO_CHAIN = "androidx.media3.exoplayer.audio.DefaultAudioSink\$DefaultAudioProcessorChain"
    const val AUDIO_SINK = "androidx.media3.exoplayer.audio.DefaultAudioSink"
    const val AUDIO_PROCESSOR = "androidx.media3.common.audio.AudioProcessor"
    const val PLAYER = "androidx.media3.common.Player"
    const val NAV_CONTROLLER = "androidx.navigation.NavController"

    /**
     * MusicService class names to try, in order. The first one is verified in the Echo 1.4.12 source;
     * the second is a fallback for builds that ship the playback module under the app package.
     * TODO: decompiled-verify the fallback against other Echo releases.
     */
    fun musicServiceCandidates(): List<String> =
        listOf(MUSIC_SERVICE, "echo.music.iad1tya.playback.MusicService")
    const val FLOATING_NAV_BAR = "echo.music.iad1tya.ui.component.FloatingNavBarKt"
    const val ACTIVITY = "android.app.Activity"

    /** Scrolls the current tab to the top through Compose's own relocation call, when present. */
    const val SCROLL_STATE = "androidx.compose.foundation.ScrollState"

    val navigationRoutes = setOf("home", "podcasts", "search_input", "library", "listen_together")

    /** Classes the module needs. Used to report exactly which one is missing. */
    fun requiredClasses(): List<Pair<String, String>> =
        listOf(
            "Audio chain" to AUDIO_CHAIN,
            "Audio sink" to AUDIO_SINK,
            "AudioProcessor" to AUDIO_PROCESSOR,
            "Player" to PLAYER,
            "MusicService" to MUSIC_SERVICE,
            "NavController" to NAV_CONTROLLER,
        )

    fun isSupportedVersion(versionName: String?): Boolean =
        versionName != null &&
            (versionName == MIN_SUPPORTED_VERSION_NAME || versionName == MAX_SUPPORTED_VERSION_NAME)
}
