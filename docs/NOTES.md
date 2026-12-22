# Echo Music Plus - running notes

Short, factual notes. Verified against Echo Music v1.4.12, commit
`f6cc3941507b216294e01b873a33dad4f26675be`, read in a local clone of the tag.

## Verified in the v1.4.12 source

- `app/src/main/kotlin/com/music/echo/playback/MusicService.kt`
  - `class MusicService : MediaLibraryService()` (line 265)
  - `lateinit var player: ExoPlayer` (line 725)
  - `private fun createExoPlayer()` (line ~2416) builds `ExoPlayer.Builder`.
  - `createRenderersFactory(...)` (line ~5914) builds
    `DefaultAudioSink.Builder(...).setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(arrayOf(eq, duck, silence, stereoWidener, spatialReverb), ...))`.
  - Echo's processor order: equalizer -> automix duck -> silence detector -> stereo widener ->
    spatial reverb. Our renderer is appended after that chain.
- `audio-dsp/.../SpatialReverbAudioProcessor.kt`: Echo already has a Schroeder reverb + 8D panner,
  user-controlled. Our room stage is separate and off by default; enabling both stacks two reverbs.
- Floating bar: `ui/component/FloatingNavBar.kt` (`AppFloatingNavBar`), `floatingtabbar/FloatingTabBar.kt`
  taps are `combinedClickable(onClick, onLongClick)` inside Compose. Search tab gets
  `onSearchLongClick`.
- MainActivity: `onNavItemClick` (line 1539), `AppFloatingNavBar` call (line 1612),
  `onSearchLongClick = onRailSearchLongClick` (line 1622).
- Routes: `home`, `podcasts`, `search_input`, `listen_together`, `library`, `generate`
  (`ui/screens/Screens.kt`).
- Playback module package is `echo.music.iad1tya.playback`; app code is `com.music.echo`.

## Hooks used by this module

| Hook | Purpose | Failure mode |
| --- | --- | --- |
| `androidx.media3.exoplayer.audio.DefaultAudioSink$DefaultAudioProcessorChain` constructors (first arg `AudioProcessor[]`), plus `DefaultAudioSink$Builder` chain setters matched by shape | append our renderer to Echo's chain | falls back to object-graph attach on player capture; spatial off, Echo normal |
| `echo.music.iad1tya.playback.MusicService` lifecycle methods (`onCreate`, `onStartCommand`, `onBind`, `onDestroy`) and any no-arg Player-returning factory (R8-renamed `createExoPlayer`), plus `ExoPlayer.Builder.build()` | capture the `Player` and a `Context` | player capture falls back to field scan and Builder hook; gestures that need playback do nothing only if all fail |
| `androidx.navigation.NavController.navigate(String, ...)` / `NavHostController` | multi-tap on floating bar tabs, and capture of the `NavController` | optional: missing/shrunk class logs one line and is skipped; other hooks stay installed |
| `android.app.Activity.dispatchTouchEvent(MotionEvent)` | long-press bubble menu (touch overlay) | bubbles off, bar untouched |

Note: the 1.4.12 source names the player factory `createExoPlayer()`, but R8 renames private
methods in the release APK. The module never calls `getDeclaredMethod("createExoPlayer")`; it
scans declared methods by return type / shape. The package is `echo.music.iad1tya.playback`
(manifest `.playback.MusicService`), not `com.music.echo.playback`.

## Manager notes (Vector 2.2)

Vector 2.2 is the current name of the JingMatrix LSPosed fork. It supports classic Xposed API 82
and libxposed API 101 and 102. This module targets 102, so it may not reach the legacy
`de.robv.android.xposed` API - it does not use it.

Two things follow for this module:

1. A module that is installed but not enabled, or that has no scope entry, gets no callback at all.
   Nothing is wrong with the APK in that case. The dashboard "Test hook" report shows the truth.
2. `onPackageLoaded` can run before the app's class loader is the real one. Version 0.2.0 installs
   hooks in `onPackageLoaded` and retries the missing ones in `onPackageReady` with
   `param.classLoader`. Both passes are logged with the loader name.

Module metadata: `META-INF/xposed/module.prop` (`minApiVersion=102`, `targetApiVersion=102`),
`java_init.list`, `scope.list`. They are packaged in the APK.

## Bubble menu design

Echo's bar has no injectable hook that keeps its look. The module therefore uses a touch overlay:

- `Activity.dispatchTouchEvent` is hooked. Only touches in the bottom 220 dp strip count.
- After `BUBBLE_HOLD_MS` (default 320 ms) with one finger and little movement, the module
  dispatches `ACTION_CANCEL` to the decor view, so Echo's `combinedClickable` long press never fires.
- The module adds `BubbleArcView` to the decor view, draws a scrim, a label pill and six bubbles in
  an arc, and takes MOVE/UP from the same gesture. Release over a bubble runs its action.
- The view removes itself on release, cancel or 9 s timeout. Echo's bar code and look are unchanged.

Limits: the art is ours, not Echo's; the strip height is an estimate; the cancel handoff is not
tested on a phone yet. The first gesture after Echo starts may open a track's search long-press if
Echo already consumed the DOWN; if that happens, increase the hold time.

## Test hook

Dashboard writes `ep_test_request` (timestamp). The injected process sees the change on its 1 s
poll, builds a report (framework, api, loader classes, each hook, player, settings), writes it to
logcat and the manager log, logs one ERROR line with the summary, and broadcasts the report to
`dev.novacraft.echoplus.HOOK_REPORT`. The app's `HookReportReceiver` stores it and the dashboard
shows it. The manifest declares `KILL_BACKGROUND_PROCESSES` for the restart path.

## Log viewer (0.3.0)

A normal app cannot read another app's logcat, and Echo's process cannot write this app's files. So:

- `EchoPlusLog` mirrors every line into `LogBuffer` (300 lines, in memory, inside Echo).
- `LogBridge` sends a snapshot to `dev.novacraft.echoplus.LOG_LINES` when the buffer changes
  (at most every 1.5 s). The receiver writes it to `echo-music-plus.log` in the app's files dir.
- `dashboard.log` holds short notes from the app (restart, test request, report received).
- The Log tab shows both, with Copy, Refresh and Clear.

An empty log means the module never ran in Echo: not enabled, no scope entry, or the process was
not restarted. That is the fastest way to tell "module off" apart from "hook failed".

## Restart and the running check

Root path: `su -c am force-stop echo.music.iad1tya`, then the launcher intent. Without root
Android does not let one app stop another; the app then only opens Echo again and says the process
was not killed. That is a platform limit, not a bug.

0.2.0 showed "not open" while Echo was open because `ActivityManager.getRunningAppProcesses`
returns only the calling app's own processes since Android 5. 0.3.0 returns `null` ("cannot tell")
instead of a false answer, and "Check if Echo Music is open" in Tools uses `su -c pidof` when root
is granted. It runs only from that button, so the su prompt does not repeat.

## Gaps and limits (v0.3.0)

- Spatial on/off is decided at `configure()` time. Toggling while a track plays applies on the next
  track or seek. Bypass is applied immediately for PCM 16-bit/float.
- Gesture behaviour: first tap navigates (normal), a repeat tap on the same tab within 340 ms runs
  the configured action instead of navigating again.
- Actions `open_player`, `scroll_top`, `queue` have no safe hook point in this version. They are
  logged and ignored.
- Heights in 5.1.4/7.1.4 are derived from the bed. Stereo music has no real height or surround
  information.
- HRTF profiles are synthetic (spherical head + pinna notch), not measured. No SOFA import yet.
- Head tracking: `Sensor.TYPE_HEAD_TRACKER` values are treated as a rotation vector. Not verified on
  a real head-tracker device. Phone tracking is experimental and off by default.
- Offline source separation is not implemented. The switch is a placeholder, documented as
  experimental.
- Settings flow: dashboard app -> LSPosed remote preferences (`echoplus_settings`) -> Echo process.
  Fallback: read-only content provider `dev.novacraft.echoplus.settings`.
- Echo version check: `versionName` must be `1.4.12`. Other versions log a warning, hooks still try.
- Nothing in 0.3.0 has been executed on a phone. The build and the APK contents are verified; hooks,
  bubbles, the restart path, the log bridge and the log viewer are not.

## 0.4.0: why the hooks never installed, and the fix

Root causes found in the 0.3.0 code:

1. `HookManager` imported Media3 types (`Player`, `AudioProcessor`) and
   `EchoPlusSpatialProcessor` implemented Media3's `AudioProcessor`. Under Vector/LSPosed the
   module runs in its own class loader that delegates to the boot class loader and the framework,
   not to Echo's class loader. Loading `HookManager` therefore threw `NoClassDefFoundError`
   inside `start()` (outside the try/catch), before any hook was installed. No class or method
   name was wrong; the module linked Echo's classes directly.
   Fix: `player` is kept as `Any?` and called through the host `Player` interface by reflection.
   The audio stage is attached as a `java.lang.reflect.Proxy` over the host `AudioProcessor`
   interface. `EchoPlusSpatialProcessor` has no Media3 imports. Verified in the compiled bytecode:
   zero `androidx.media3` / `androidx.navigation` references in `audio/` and `hooks/` classes.
   Echo's class loader is never the parent of the module loader; the framework loader chain is
   reported by `HookManager.describeLoader()`.
2. The `LogBridge` broadcast used action `LOG_LINES`, but `HookReportReceiver`'s manifest filter
   only declared `HOOK_REPORT`. Android drops an intent that matches no filter, so the Log tab
   stayed empty even when the module was running. Fix: the filter now declares `LOG_LINES`, and
   both the log and the report broadcasts name
   `dev.novacraft.echoplus.receiver.HookReportReceiver` explicitly.
3. The self-test report was dropped when Echo's Context was not ready yet. Fix: `HookSelfTest`
   keeps a pending report and resends it from the poll loop once a Context appears.

Logging additions in 0.4.0:

- Every lifecycle callback logs process, PID, UID, SDK, framework name/version/versionCode/API,
  and the full class loader chain. All callbacks are wrapped; errors go to the module log.
- Each class lookup logs the loaders tried and where the class was found, or all loaders tried
  when it was not found. Hook install pass logs constructors found and each hook result.
- `LogBuffer`: 1500 lines, 1200 chars per line, millisecond timestamps, thread name, exception
  class + cause + first 8 stack frames. Snapshots are trimmed to 400 000 chars for the binder.
- `LogBridge` keeps its own notes (sent lines, waiting for Context, send errors) and does not
  write them into `LogBuffer` (that would retrigger sends forever).
- New `Application.onCreate` hook captures the Echo Context early, for the log bridge, the
  settings provider fallback and head tracking.
- The self-test report lists: module version, time, process/PID/UID, Android version, runtime
  framework name/version/versionCode/API, Echo version, Context state, Echo loader chain,
  settings source (remote prefs vs content provider, all keys, test request value), player
  implementation class, fresh class lookup results, every hook flag, hook detail, errors, log
  bridge status and last report delivery.
- `onHotReloading` is declined with a log line so hooks and the audio proxy stay in one code
  generation; force-stop Echo after installing a new module build.

## 0.7.0: DSP pass

- Look-ahead limiter: 3 ms look-ahead delay, about 1 ms attack, 120 ms release, hard ceiling. The
  limiter on/off switch keeps the same delay.
- Output stage latency is fixed at `lookaheadFrames` (144 at 48 kHz) while spatial is on. Bypass
  is a hard gate with no wet math and no delay.
- All scalar controls (upmix, center, LFE, height, bass redirect, trim, room wet, headphone
  strength) ramp over 10 ms per sample. Turning spatial on crossfades dry to wet with an
  equal-power fade, so slider moves and switches do not click.
- Gain stage: the speaker sum is normalized from a unit-mono probe with neutral controls. A
  full-scale mid signal lands near full scale, so the limiter is idle on normal tracks.
- Room: equal-power dry/wet mix instead of a plain wet add.
- HRTF: signed lateral pan (center stays centered), continuous cue strength (ITD, shadow,
  near-ear boost and pinna notch all scale with it), Woodworth inter-ear delay.
- Heights: 4-pole 280 Hz high-pass and light cross-feed. No sub-bass in the height feed.
- Bass redirect: 2-pole 120 Hz low-pass split.
- Bypass and off fold 5.1 / 7.1 down to stereo (center and surrounds at -3 dB) instead of
  dropping channels.
- Head tracking: 1 degree dead zone, yaw low-pass, stale sensor fallback to yaw 0 after 1.5 s,
  recenter.
- Telemetry: `DspTelemetry` and `telemetryLine()` are logged at each state change and about
  every 5 s: sample rate, channels, block frames, active, processing, bypass, limiter, latency,
  RMS in/out, output peak, limiter gain reduction, dropped frames, block count.
- A JVM DSP harness (not in the repo) checks: control state, bypass null for PCM16 and float,
  impulse toggles for HRTF / room / headphone EQ / limiter, cue-strength continuity, stereo
  balance, low bass / center / height band shifts, equal-power room, clipping at -1 dBFS,
  constant latency, 10 ms smoothing, 5.1 fold-down and the limiter ceiling.
- Not verified on a phone.

## Build

GitHub Actions, Ubuntu runner, JDK 17, Android SDK 36, `gradle assembleDebug`. The APK is signed
with the CI debug key and attached to a GitHub release.
