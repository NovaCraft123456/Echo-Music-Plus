# Echo Music Plus - running notes

Verified against Echo Music v1.4.12, commit `f6cc3941507b216294e01b873a33dad4f26675be`, read in a
local clone of the tag.

## Verified in the v1.4.12 source

- `app/src/main/kotlin/com/music/echo/playback/MusicService.kt`
  - `class MusicService : MediaLibraryService()` (line 265)
  - `lateinit var player: ExoPlayer` (line 725)
  - `private fun createExoPlayer()` builds `ExoPlayer.Builder` (line ~2416)
  - `createRenderersFactory(...)` (line ~5914) builds
    `DefaultAudioSink.Builder(...).setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(arrayOf(eq, duck, silence, stereoWidener, spatialReverb), ...))`
  - Echo processor order: equalizer -> automix duck -> silence detector -> stereo widener -> spatial
    reverb. Our renderer is appended after that chain.
- `audio-dsp/.../SpatialReverbAudioProcessor.kt`: Echo already has a Schroeder reverb and an 8D
  panner. Our room stage is separate and off by default. Enabling both stacks two reverbs.
- Floating bar: `ui/component/FloatingNavBar.kt` (`AppFloatingNavBar`), `floatingtabbar/FloatingTabBar.kt`.
  Taps use `combinedClickable(onClick, onLongClick)` inside Compose. The search tab gets
  `onSearchLongClick`.
- MainActivity: `onNavItemClick` (line 1539), `AppFloatingNavBar` call (line 1612),
  `onSearchLongClick = onRailSearchLongClick` (line 1622).
- Routes: `home`, `podcasts`, `search_input`, `listen_together`, `library`, `generate`
  (`ui/screens/Screens.kt`).

## Hooks used by this module

| Hook | Purpose | Failure mode |
| --- | --- | --- |
| `DefaultAudioSink$DefaultAudioProcessorChain` constructors with `AudioProcessor[]` | append our renderer | no hook: spatial off, Echo normal |
| `com.music.echo.playback.MusicService.createExoPlayer()` | capture `Player` and a `Context` | playback gestures do nothing |
| `androidx.navigation.NavController.navigate(String...)` | multi-tap on bar tabs | gestures off, navigation normal |

## Gaps and limits (0.1.0)

- Spatial on/off is decided at `configure()`. A toggle during playback applies on the next track or
  seek. Bypass is applied immediately.
- The Apple Music style long-press bubble menu is not implemented. Compose `combinedClickable` lives
  inside the bar composition; there is no injectable hook that keeps the bar's look. It needs a
  source-level change or a touch overlay that cancels the Compose gesture. Not shipped.
- Gesture behaviour: the first tap navigates (normal). A repeat tap on the same tab within 340 ms
  runs the configured action instead of navigating again.
- `open_player`, `scroll_top` and `queue` have no safe hook point in this version. They are logged
  and ignored.
- Heights in 5.1.4 and 7.1.4 are derived from the bed. Stereo music has no real height or surround
  information.
- HRTF profiles are synthetic (spherical head plus pinna notch), not measured. No SOFA import yet.
- `Sensor.TYPE_HEAD_TRACKER` values are treated as a rotation vector. Not verified on a real
  head-tracker device. Phone tracking is experimental and off by default.
- Offline source separation is not implemented.
- Settings flow: dashboard app -> Xposed remote preferences (`echoplus_settings`) -> Echo process.
  Fallback: read-only provider `dev.novacraft.echoplus.settings`.
- Echo version check: `versionName` must be `1.4.12`. Other versions log a warning.
