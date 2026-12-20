package dev.novacraft.echoplus.core

/**
 * Compatibility facts verified against Echo Music v1.4.12, commit
 * f6cc3941507b216294e01b873a33dad4f26675be. Every hook point below was read in that source.
 *
 * If a hook point is missing at runtime, the module logs it, marks the feature unsupported and
 * leaves Echo unchanged.
 */
object Compat {
    const val TARGET_PACKAGE = "echo.music.iad1tya"
    const val MIN_SUPPORTED_VERSION_NAME = "1.4.12"
    const val MAX_SUPPORTED_VERSION_NAME = "1.4.12"

    const val MUSIC_SERVICE = "com.music.echo.playback.MusicService"
    const val AUDIO_CHAIN = "androidx.media3.exoplayer.audio.DefaultAudioSink\$DefaultAudioProcessorChain"
    const val NAV_CONTROLLER = "androidx.navigation.NavController"
    const val FLOATING_NAV_BAR = "echo.music.iad1tya.ui.component.FloatingNavBarKt"

    val navigationRoutes = setOf("home", "podcasts", "search_input", "library", "listen_together")

    fun isSupportedVersion(versionName: String?): Boolean =
        versionName != null &&
            (versionName == MIN_SUPPORTED_VERSION_NAME || versionName == MAX_SUPPORTED_VERSION_NAME)
}
