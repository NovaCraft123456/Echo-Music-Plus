package dev.novacraft.echoplus.core

/**
 * Compatibility facts verified against Echo Music v1.4.12 (tag f6cc394, release APK built with
 * R8). The release APK keeps the MusicService class name and the ExoPlayer interface, but renames
 * private helpers (createExoPlayer -> x0) and shrinks/renames Media3 audio and Navigation classes.
 * Every hook point is optional and falls back to structural lookup.
 *
 * If a hook point is missing at runtime, the module logs it, marks the feature unsupported and
 * leaves Echo unchanged. Nothing here patches or replaces Echo.
 */
object Compat {
    const val TARGET_PACKAGE = "echo.music.iad1tya"
    const val MIN_SUPPORTED_VERSION_NAME = "1.4.12"
    const val MAX_SUPPORTED_VERSION_NAME = "1.4.12"

    /** MusicService package in the 1.4.12 source and release APK. */
    const val MUSIC_SERVICE = "echo.music.iad1tya.playback.MusicService"
    const val MUSIC_SERVICE_COMPAT = "com.music.echo.playback.MusicService"
    const val AUDIO_CHAIN = "androidx.media3.exoplayer.audio.DefaultAudioSink\$DefaultAudioProcessorChain"
    const val AUDIO_SINK = "androidx.media3.exoplayer.audio.DefaultAudioSink"
    const val AUDIO_PROCESSOR = "androidx.media3.common.audio.AudioProcessor"
    const val PLAYER = "androidx.media3.common.Player"
    const val EXO_PLAYER = "androidx.media3.exoplayer.ExoPlayer"
    const val PLAYER_BUILDER = "androidx.media3.exoplayer.ExoPlayer\$Builder"
    const val NAV_CONTROLLER = "androidx.navigation.NavController"

    /**
     * MusicService class names to try, in order. Echo 1.4.12 declares the service as
     * `.playback.MusicService` in a package `echo.music.iad1tya` manifest, so the resolved class
     * is `echo.music.iad1tya.playback.MusicService`. Older builds used `com.music.echo.playback`.
     */
    fun musicServiceCandidates(): List<String> =
        listOf(
            MUSIC_SERVICE,
            MUSIC_SERVICE_COMPAT,
            "echo.music.iad1tya.MusicService",
            "com.music.echo.MusicService",
        )

    /** Media3 audio processor chain names to try, in order. */
    fun audioChainCandidates(): List<String> =
        listOf(
            AUDIO_CHAIN,
            "androidx.media3.exoplayer.audio.DefaultAudioProcessorChain",
        )

    /** Media3 audio sink wiring classes to try, in order. */
    fun audioSinkCandidates(): List<String> =
        listOf(AUDIO_SINK, "$AUDIO_SINK\$Builder")

    /** Echo DSP controller names to try, in order. */
    fun dspControllerCandidates(): List<String> =
        listOf("echo.music.dsp.controller.DspControllerImpl", "echo.music.dsp.controller.DspController")

    /** Player interface names to try, in order. */
    fun playerInterfaceCandidates(): List<String> = listOf(PLAYER, EXO_PLAYER)

    /** ExoPlayer builder names to try, in order. */
    fun playerBuilderCandidates(): List<String> =
        listOf(PLAYER_BUILDER, "androidx.media3.exoplayer.ExoPlayer\$Builder")

    /** Navigation controller names to try. A missing one is optional and skipped. */
    fun navControllerCandidates(): List<String> =
        listOf(NAV_CONTROLLER, "androidx.navigation.NavHostController")

    const val FLOATING_NAV_BAR = "echo.music.iad1tya.ui.component.FloatingNavBarKt"
    const val ACTIVITY = "android.app.Activity"

    /** Scrolls the current tab to the top through Compose's own relocation call, when present. */
    const val SCROLL_STATE = "androidx.compose.foundation.ScrollState"

    val navigationRoutes = setOf("home", "podcasts", "search_input", "library", "listen_together")

    /** Classes the module looks for. Used to report exactly which one is missing. */
    fun requiredClasses(): List<Pair<String, String>> =
        listOf(
            "Audio chain" to AUDIO_CHAIN,
            "Audio sink" to AUDIO_SINK,
            "AudioProcessor" to AUDIO_PROCESSOR,
            "Player" to PLAYER,
            "ExoPlayer" to EXO_PLAYER,
            "ExoPlayer.Builder" to PLAYER_BUILDER,
            "MusicService" to MUSIC_SERVICE,
            "NavController" to NAV_CONTROLLER,
        )

    fun isSupportedVersion(versionName: String?): Boolean =
        versionName != null &&
            (versionName == MIN_SUPPORTED_VERSION_NAME || versionName == MAX_SUPPORTED_VERSION_NAME)
}
