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
| `android.app.Activity.dispatchTouchEvent(MotionEvent)` (Echo `MainActivity` only; gated by master switch and Tab gestures) | double/triple taps on Echo's bottom bar | inert unless the gesture toggle is on; every touch passes through otherwise |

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

## 0.8.0: DSP correctness pass

- Canonical input channel map in `ChannelMaps` (Android/WAV order): 1 `[M]`, 2 `[FL,FR]`,
  3 `[FL,FR,FC]`, 4 quad `[FL,FR,SL,SR]`, 5 `[FL,FR,FC,SL,SR]`, 6 `[FL,FR,FC,LFE,SL,SR]`,
  6.1 `[FL,FR,FC,LFE,BC,SL,SR]`, 7.1 `[FL,FR,FC,LFE,BL,BR,SL,SR]`. The renderer and the
  passthrough fold-down use the same map.
- Decoder routing: discrete surround feeds SL/SR, discrete back surrounds feed BL/BR (6.1 BC
  feeds both), each with light cross-feed. Height feeds come from the high-passed bed.
- Bass redirect is added on top of a discrete LFE channel (it is no longer ignored when LFE is
  present).
- Passthrough: PCM16 and float stereo are copied bit for bit without rescaling or clamping;
  mono is duplicated; multichannel folds down per the canonical map (center/surround 0.7071,
  back 0.5, LFE omitted). Unsupported encodings and channel counts are copied raw.
- Limiter: sliding-maximum window over the look-ahead delay drives the gain target; attack
  ramps before the peak exits, and the exiting sample is capped at `ceiling / peak` so output
  stays at or below the ceiling (final clamp kept for rounding). Disabled keeps the same delay
  and unity gain, and tracks the window so re-enabling is smooth.
- Output norm is smoothed over 10 ms; it is recomputed only when the binaural gains actually
  change (yaw, HRTF, distance, profile), using a cached probe decoder and scratch buffer.
- Headphone EQ coefficients are recomputed only when profile/enabled/sample rate change, and
  only for bands in use. Biquad state is reset on profile switch or enable.
- Room: comb/allpass buffers are allocated once at the maximum tuning; size changes retune active
  lengths without allocating. Disabling clears the tail once and skips processing; wet 0 leaves
  the output untouched while the room keeps running so there is no start-up gap.
- Head tracking: warning strings are real interpolations; rotation matrix/orientation arrays are
  reused per event; missing sensor/API sets mode back to off so the 1 s poll retries, and logs
  once per unavailable mode; malformed events also allow a retry.
- Flat elevation biquads are skipped in the render loop.
- UI allocation cleanup: preview and visualizer avoid per-chunk/per-frame arrays.
- Self-test now prints proxy activity (`configure`, `queueInput`, `getOutput`, `flush`, last
  input format). Settings precedence is documented as provider-first per key with remote prefs
  as fallback/Android 11+ path and is printed as `precedence=provider>remote`.
- Scalar ramps (10 ms): upmix, center, LFE, height, bass redirect, output trim, room wet,
  headphone strength and output norm. HRTF profile/strength/distance and room dimensions apply
  at block boundaries; the previous "every slider ramps" copy was corrected.
- JVM unit tests in `app/src/test` (65 tests) cover passthrough exactness, channel map and
  decoder routing, limiter ceiling/look-ahead, room identity/retune/bypass, HRTF cues, biquad,
  output trim ramp, telemetry and decoder reuse, plus navbar bar geometry/slot tests and the
  gesture tap-sequence state machine.
- Dashboard navbar (Milestone 2): bar geometry extracted to `NavGeometry` (`itemWidth`, `centerOf`,
  `hitIndex`, `hitIndexInBar`, `clampCenter`, `bubbleLeft`, `bubbleWidth`, `tabLabel`) with 7 JVM
  tests; the bubble snaps to the selected tab on the first frame instead of flying in from x=0;
  long-press starts at the finger and one indicator animation drives drag/release; selected and
  hovered icons stay highlighted; second finger, cancel, movement beyond touch slop and taps
  outside the bar abort the drag; tabs expose `Role.Tab` semantics with selected state and a click
  action. `dest` and the navbar preview survive rotation via `rememberSaveable`.
- Dashboard state refresh (Milestone 2): the global 1.5 s tick is gone. A
  SharedPreferences change listener bumps the revision for every settings/log write, and only the
  Home tab keeps a 3 s refresh for live process state.
- Echo bar gestures (Milestone 3): replaced the dead `NavigationHooks`/`NavController.navigate`
  path with a touch-zone recognizer installed on `Activity.dispatchTouchEvent`, active only for
  Echo's `MainActivity` (class name confirmed in the 1.4.12 manifest) and only while master
  switch and Tab gestures are on. Bar bounds are the union of Echo's classic floating toolbar
  (72 dp, 16 dp margins, max 480 dp, bottom padding inset+12 dp) and optional floating bar
  (inset+8 dp) layouts. Single-pointer taps inside the bar, movement < touch slop, duration
  < 260 ms, down and up in the same slot count; repeats within 340 ms on the same slot run the
  double/triple action. First tap always passes through; the repeat is consumed only when the
  action ran, and a synthetic ACTION_CANCEL then cancels Echo's pressed state.
- Supported gesture actions on Echo 1.4.12: play/pause, next, previous, shuffle (via captured
  player) and the spatial on/off toggle (temporary until Echo restarts). Off and Default pass
  through. Tab switching, open player, queue and scroll-to-top are not available on 1.4.12
  (no reliable hook); route actions are therefore unavailable. `runAction` now distinguishes
  "method exists and ran" from "method not reachable", so player actions never claim success
  without a player. Legacy dead prefs (gesture long-press, bubble menu) were removed from the
  settings reader and the action list; old exported profiles keep their keys but are ignored.
- Self-test now reports the gesture hook (installed, gated, last event and last action result),
  the spatial runtime override and the MainActivity presence in the class list.
- Not yet verified on a phone (gestures, bar geometry, visual navbar).

## 0.9.4: measured HRTF end-to-end and the native convolver

- New preference `ep_hrtf_measured_profile` (`off` | `kemar` | `related`, default `off`), read by
  `ModuleSettingsReader` and by the dashboard preview (`readSpatial`). The Sound tab's Head model
  card has a measured-profile picker next to the estimated one.
- `SpatialParams.measuredHrtfId` flows to the renderer. `MeasuredHrtfProfiles.byId()` returns
  null for `off`/unknown, so the estimated model stays the default; `BinauralSpeaker` keeps the
  FIR state and releases it when the profile changes or the speaker is discarded.
- Measured mode is a separate render pass in `EchoPlusSpatialProcessor.renderMeasured()`:
  1. decode the input into per-speaker block buffers (same unpack, bass split and decoder as
     the estimated path),
  2. FIR each speaker feed with its left/right measured ear filters (`MeasuredHrtfFilter`),
  3. run the existing per-ear delay, shadow, elevation, gain, room, headphone EQ, limiter and
     dry/wet stages on the convolved signals.
  The estimated path is untouched and remains the default.
- `MeasuredHrtfFilter` calls the packaged `libecho_binaural.so` through `NativeBinaural` when it
  loads (one block call per speaker), otherwise it runs the same FIR in Kotlin. Telemetry adds
  `measured_hrtf=<id|off>` and `measured_native=<bool>`.
- Switching measured profiles resets the right-ear delay history and restarts the 10 ms dry/wet
  fade so the change does not click.
- Real SOFA loading (libmysofa):
  - `cpp/libmysofa` is a vendored copy of libmysofa at commit `648eed03` (BSD-3, sources only;
    see its README). It is built as a static NDK library with zlib from the sysroot.
  - `sofa_loader.cpp` opens a SOFA file from memory (`mysofa_open_data`), keeps the HDF5 input
    buffer alive for the handle, interpolates a direction (`mysofa_getfilter_float`, no
    allocation) and closes it. `SofaHrtf.kt` converts our azimuth/elevation to SOFA's
    +x front / +y left / +z up coordinates and caches one handle per (file, sample rate).
  - Data sources: the bundled `app/src/main/resources/hrtf/testfile.sofa` (a small SOFA test
    dataset) is loaded through the class loader in both processes. Imported `.sofa` files are
    copied to the dashboard's files dir and read in Echo's process through
    `XposedModule.listRemoteFiles()` / `openRemoteFile()` (API 102, requires the framework's
    remote-file capability). The dashboard lists the bundled file plus its own files dir.
  - The Sound tab measured picker accepts `sofa:<file>` values. Per speaker, the SOFA HRIR is
    re-interpolated when the direction moves by 2 degrees or more; taps update in place
    (`NativeBinaural.setTaps`, C++ `nativeSetTaps`) so the convolution history is kept.
  - Unverified on device: SOFA parsing, the remote-file path and the interpolation cost on
    the audio thread. JVM tests cover id encoding, the registry, the bundled resource, and
    fallback when the native reader is absent (106 tests in total with the rest of the suite).
- The native branch only runs on arm64-v8a. Opening a SOFA file happens on the audio thread
  the first time it is selected, so the first block can glitch; subsequent updates reuse the
  cached handle.

## Build

GitHub Actions, Ubuntu runner, JDK 17, Android SDK 36, `gradle assembleDebug`. The APK is signed
with the CI debug key and attached to a GitHub release.
