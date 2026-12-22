# Performance Baseline — Echo Music Plus 0.7.0 on Echo Music 1.4.12

Scope: reproducible build baseline, static performance analysis of the module, and the hot spots
in Echo Music 1.4.12 that the module interacts with (including Echo Mix Beta). **No on-device
measurements exist**: no phone or emulator with Echo Music + LSPosed is attached to this
environment. Numbers below are either verified build facts or static counts from source; none
are runtime measurements, and no frame-rate, latency, CPU or battery claim is made.

---

## 1. Verified build baseline (local, 2026-12-22)

| Item | Value |
| --- | --- |
| Repo state | branch `dev/0.8.0` at `28d7e74` (same tree as `main`), **no build-file changes** |
| Gradle | 8.13 (local copy at `E:\Temp\opencode\tools\gradle-8.13`, matching CI `gradle-version: "8.13"`) |
| JDK | 21 (`E:\tools\AndroidBuild\jdk21\jdk-21.0.13.1+2`) |
| Android SDK | `E:\tools\AndroidBuild\sdk`; `compileSdk`/`targetSdk` 36, build-tools 35/36 present |
| Command | `gradle-8.13.bat --no-daemon --console=plain assembleDebug` (with `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `JAVA_HOME`, `GRADLE_USER_HOME` set) |
| Result | **BUILD SUCCESSFUL in 7m 37s**, 39 actionable tasks executed (`E:\Temp\opencode\build-baseline-813.log`) |
| Artifact | `app/build/outputs/apk/debug/app-debug.apk`, 16,633,196 bytes |
| Signature | debug certificate `CN=Android Debug, O=Android, C=US`, SHA-256 `88252ac544cbd7cb8ad2dcab04862241252e8fd33bf1132ae9f067b667f0e8a6` (expected for `assembleDebug`; **not** a release artifact) |

Caveats on the baseline:

- 7m 37s is a **cold first run** including dependency downloads and SDK platform acquisition into
  the local toolchain; it is not a steady-state build time.
- Gradle 9.9.3 (pre-installed) cannot configure AGP 8.13.0: it fails on the removed
  `org.gradle.api.problems.internal.InternalProblems` API (`E:\Temp\opencode\build-baseline.log`).
  AGP 8.13 requires Gradle 8.13 as CI uses. No Gradle wrapper or `local.properties` exists in
  the repo, so the toolchain is provided by the environment/CI.
- The repo builds only `:app`; there is no benchmark/baseline-profile module and no test source
  set (`app/src/test`, `app/src/androidTest` do not exist).
- Debug builds do not enable R8 (`isMinifyEnabled = false`); the release build type also has
  minify/shrink disabled and no signing config. No release build was attempted because signing is
  blocked (see [AUDIT.md](AUDIT.md) §6).
- Build outputs live under `app/build` (git-ignored) and are not part of any commit.

---

## 2. Thread and timer inventory (module, inside Echo's process)

| Thread / source | Period | Always running? | What it does | Cost notes | Evidence |
| --- | --- | --- | --- | --- | --- |
| `EchoPlusSettings` | 1000 ms sleep | Once `start()` runs, yes | `settingsReader.read()`, `applySettings()`, test-request switch, `HookSelfTest.deliver()`, version check every 10 s (5 min log throttle), `updateTracking()` | Each pass parses keys; provider query is cached 800 ms so at most one binder/provider read per second if context exists; remote-prefs key set read each pass (`remotePrefs.all.keys`) | `EchoPlusModule.kt:123-180`, `ModuleSettings.kt:71-112,162-190` |
| `EchoPlusTracking` | 16 ms sleep (≈62.5 Hz) | Once `start()` runs, yes, **even when tracking is off** | If `activeMode != "off"`: read tracker and assign `processor.headYawDeg` | Wakes 60×/s regardless; assignment skipped when off; no allocation in the loop | `EchoPlusModule.kt:206-228` |
| `LogBridge` | 1500 ms sleep | Only in Echo process (`processName == "echo.music.iad1tya"`) | If `LogBuffer.version` changed, sends broadcast with snapshot | Snapshot building cost (see §3.5); broadcast only when logs were added | `LogBridge.kt`, `EchoPlusModule.kt:46-56` |
| Sensor callback (`HeadTracker`) | `SENSOR_DELAY_GAME` (~20 ms at 50 Hz) | While tracking mode is hardware/phone | Rotation math, smoothing | Allocates `FloatArray(9)` + `FloatArray(3)` per event (D-5) | `HeadTracker.kt:52-84,109-142` |
| `PerformanceBaselineTest` | On everyGradle run | Once per module build | Asserts DSP path constraints (no blocking calls, fixed-state sizes, allocation-free Smoothed, I/O-free telemetry) | Zero allocations per test iteration; contract enforced by code review and test failure | `app/src/test/kotlin/.../PerformanceBaselineTest.kt` |
| `HookReportReceiver` / SettingsProvider | Event-driven | No | Receives report/log broadcasts; serves provider reads | Receiver runs on main thread but only logs/saves prefs; provider is queried from Echo via binder | `receiver/HookReportReceiver.kt`, `provider/SettingsProvider.kt` |
| Dashboard Compose `LaunchedEffect` | 1500 ms | While dashboard activity is alive | Increments `revision` to re-read navbar config/prefs | Recomposes `EchoPlusApp` and its active screen every tick | `Dashboard.kt:69-78` |
| `SoundScreen` telemetry poll | 120 ms | While Sound tab is composed | Reads telemetry / updates tick state | Triggers recomposition of preview/telemetry portion | `SoundScreen.kt` |
| `SoundVisualizer` frame loop | Per frame (Compose withFrame/LaunchedEffect) | While Sound tab preview is active | Copies spectrum into new arrays and draws Canvas | New `FloatArray` per frame (`:40-57`) | `SoundVisualizer.kt:35-61` |
| `HeadTracker` update from `HookManager.updateTracking()` | Every 1 s from settings thread | Yes | Starts/stops tracker, sets yaw | Redundant with 16 ms thread for yaw writes | `HookManager.kt:143-155`, `EchoPlusModule.kt:166` |

The injected module's own class loading and hook installation happen once per Echo process
(`EchoPlusModule.start`); `onHotReloading` returns false so hooks are not reapplied in place.

---

## 3. Static hot spots in the module

### 3.1 Audio render thread — binaural processing (`SpatialAudioProcessor`)

The stage sits inside Echo's audio pipeline via the `AudioProcessor` proxy (`AudioChainHooks.kt`),
so any allocation or long block on this path is on the playback thread.

| ID | Hot spot | Trigger / frequency | Static cost | Evidence | Fix in Milestone 1 |
| --- | --- | --- | --- | --- | --- |
| D-1 | `updateOutputNorm` constructs `SpeakerDecoder(p.layout, sampleRate)` | Every `applyParams` (any settings change or yaw > 0.5° at block start) — with head tracking up to one per audio block | Allocates a decoder (filter state arrays) + uses `speakerScratch`; GC pressure on the audio thread | `SpatialAudioProcessor.kt:262-294,399-411` | Reuse a single probe/filter state or compute a cached correction table; recompute only when inputs that actually affect the norm change (layout/HRTF profile/distance/HRTF strength/yaw quantised). |
| — | `applyParams` → `binaural.forEach { update(...) }` | Same triggers as above | For 11 (5.1.4) or 13 (7.1.4) speakers: trig/exp per speaker for pan/ITD/shadow + up to 2 `Biquad.setPeaking` (each computes sin/cos/exp) for elevation | `SpatialAudioProcessor.kt:344-359`, `Hrtf.kt:109-171`, `Biquad.kt:18-30` | Reduce recomputation: only recompute the ears/terms that change; cache per-profile coefficients; quantise yaw updates (e.g. 1–2°); avoid per-update trig where possible. |
| — | `applyHeadphoneEq` | Every parameter change (even if HP profile/strength unchanged) | Up to 16 `setPeaking` calls (2 ears × 8 bands) per param change; only 1–3 bands used by current profiles | `SpatialAudioProcessor.kt:296-314,344-359` | Dirty-check `hpProfileId`/`hpEnabled`; only set coefficients for used bands. |
| — | `applyHeadphoneEq` array allocation | When `hpBands.size != 8` (initial or after reset) | Allocates `Array(8) { Biquad() }` × 2 | `SpatialAudioProcessor.kt:302-306` | Allocate once in `prepare`, not on every param change. |
| — | `rebuild` on layout / HRTF / sample-rate change | When those fields change (user action) | Allocates decoder, all `BinauralSpeaker`s, delay lines (512 × speakers), scratch arrays | `SpatialAudioProcessor.kt:233-260` | Acceptable for user changes; document that layout/profile switches can allocate on the audio thread. Could move to a pending-config swap if needed. |
| — | Per-frame render loop | Every input frame | 4-pole 280 Hz HP for 5 base feeds (20 one-pole multiplies), 1 decoder pass over virtual speakers, 11–13 speakers × 2 ear biquads (22–26 TDF-II biquads) + shadow state, room (3 early taps, 4 combs, 2 all-passes per ear) when wet > 0, up to 3 HP EQ bands per ear when enabled, limiter, energy metering | `SpatialAudioProcessor.kt:413-573`, `Layout.kt:100-177`, `RoomSimulator.kt:114-164`, `OutputLimiter.kt:88-117` | Keep allocation-free; add a JVM CPU microbenchmark for the loop; consider skipping flat elevation biquads (no elevation or strength 0) instead of running a 1 kHz flat peaking filter per speaker per frame. |
| — | `readFrameChannels` / `writeOutput` | Per block | `ShortBuffer.get(index)` per sample / `put` per sample; bounds-checked per access | `SpatialAudioProcessor.kt` (readFrame/readOutput sections) | Bulk `ShortArray`/`FloatArray` transfer for contiguous PCM16/float buffers where the host buffer is array-backed; measure first. |
| — | `setRampTargets` | Every block | Calls `Smoothed.target` for eight controls; no allocation | `SpatialAudioProcessor.kt` `render`/`setRampTargets` | No change needed beyond checking it never allocates. |
| — | `updateOutputNorm` during yaw changes | At up to one call per block while head moves | See D-1 | `SpatialAudioProcessor.kt:404-410` | Same as D-1. |

Per-frame loop allocation audit (source reading): the per-frame loop itself does not allocate;
allocations occur at block boundaries via D-1 and on rebuild. The fixed 512-frame delay lines
(`DELAY_LENGTH = 512`, mask 511) cap ITD at 96 samples and LFE delay at 0; the ring buffer is
well sized for the current max ITD.

### 3.2 Passthrough path

- When spatial is off/bypassed, `renderPassthrough` still runs per sample for every block
  (`SpatialAudioProcessor.kt:633-749`): buffer views, energy/peak metering, `limiter.prime` per
  frame, and for stereo PCM16 it performs exact copy. Buffer allocation happens only when the
  frame size grows (`ensureOutput`), so steady-state passthrough is allocation-free but not
  zero-cost. This matters for "Echo unchanged when Plus off": the audio stays bit-exact for
  stereo PCM16/float in range, but the proxy and the passthrough loop remain in the chain.
- Multi-channel passthrough folds down to stereo (not a no-op for 3–8 channels).

### 3.3 Preview and visualizer (dashboard, not Echo's audio thread)

| Hot spot | Frequency | Cost | Evidence |
| --- | --- | --- | --- |
| `PreviewEngine.runLoop` | Per 1024-frame chunk (~47/s at 48 kHz) | `ShortArray(shorts)` for output, `spectrumScratch.copyOf()` into the exposed spectrum, `targetParams()` → `SpatialParams.copy()` (both at chunk start and inside loop as written), `ShortBuffer` views, `ByteBuffer` views | `PreviewEngine.kt:113-115,153-204` |
| `TestSignals` | First use per sample | Synthesizes 6–8 s stereo PCM16 and caches in a synchronized map | `TestSignals.kt` |
| `SpectrumAnalyzer.analyze` | Per chunk | 1024-point FFT with preallocated arrays; recomputes cos/sin per stage per call (trig in routine) | `SpectrumAnalyzer.kt:42-70` |
| `SoundVisualizer` | Per animation frame | Allocates `FloatArray(cur.size)` and `floatArrayOf(...)` levels every frame; `FloatArray(0)` while inactive; Canvas drawing with glow/grid/bars/meters | `SoundVisualizer.kt:35-61` |
| `SoundScreen` | Every 120 ms while visible | Recomposition/polling | `SoundScreen.kt` |
| `PreviewEngine.spectrum()` | Caller reads shared internal array | Unsynchronized shared mutable array; safe only because caller copies before mutating | `PreviewEngine.kt:53`, `SoundVisualizer.kt:40-42` |

These are in the dashboard app, not in Echo's process, but they affect dashboard battery/jank
while the Sound tab is open. Milestone 1 will preallocate buffers and replace per-frame
allocations with in-place updates; a Compose/Android lint pass will be used, with device jank
metrics deferred until a device exists.

### 3.4 Head tracker

- Sensor callbacks at `SENSOR_DELAY_GAME` (~50 Hz): two `FloatArray` allocations per event
  (D-5) → ~100 small arrays/s while tracking is active; minor in absolute terms but avoidable
  on a 60 Hz path.
- Sensor registration: no retry after a missing sensor due to `activeMode` early return (D-5).

### 3.5 Logging and diagnostics

| Item | Behavior | Concern | Evidence |
| --- | --- | --- | --- |
| `LogBuffer` | Capacity 1500 lines, 1200 chars/line, snapshot max 400,000 chars; `SimpleDateFormat` under `@Synchronized add`; `snapshot()` uses `StringBuilder.insert(0, …)` twice per line | `insert(0)` shifts the whole buffer each line → O(n²) chars copied for a full snapshot; fine for a 1500-line cap but avoidable by iterating in reverse into `append` | `LogBuffer.kt:18-49` |
| `LogBridge` | Every 1500 ms, only when `LogBuffer.version` changed; broadcasts snapshot | Binder transaction cap 1 MB respected by 400k-char cap; no send when idle | `LogBridge.kt` |
| DSP telemetry logging | `AudioProcessorHandler.logTelemetry` logs on state change and every 300 blocks; `finishBlock` runs every block | Every 300 blocks at 1024 frames/48 kHz ≈ 6.4 s; `DspTelemetry.line()` allocates a string only in the logger call, not per block | `AudioChainHooks.kt:401-416`, `SpatialAudioProcessor.kt:21-82` |
| Hook/attach logs | `EchoPlusLog.i` on install, attach, route/action events | One-off or user interaction only; no audio-data logging | `AudioGraphHooks.kt`, `HookManager.kt` |

### 3.6 Settings polling and UI loops

- `EchoPlusSettings` reads settings every second even when nothing changed. `ModuleSettingsReader.read()`
  parses keys through provider cache (800 ms) / remote prefs and builds a new `ModuleSettings`
  and `SpatialParams`; `applySettings` assigns `processor.params` every time. `SpatialParams` is
  a data class; `applySettings` only copies when master is off / runtime override is set
  (`HookManager.kt:135-141`); equality checks in `render` (`p != lastParams`) stop work when the
  value is unchanged, but a new equal data-class instance is still created every second.
- Dashboard `revision` tick recomposes on 1.5 s intervals; `navConfig()` and `getBool` are cheap
  prefs reads but the tick runs forever while the dashboard is in the foreground. Acceptable for
  a small settings app; could be reduced with a preference-change listener or an explicit
  refresh. Tracked under P-1/U-3, not an Echo-process cost.

---

## 4. Echo Music 1.4.12 host hot spots (read-only; Echo source is not modified)

The module runs inside Echo's process and can add work to it; these are the host paths that
matter for interaction and for Echo Mix Beta. Source: `E:\Temp\opencode\echo-music-ref`
(tag `f6cc394`), `playback/src/main/kotlin/echo/music/iad1tya/playback/mix/`.

### 4.1 Playback chain context (Echo source)

- `MusicService` creates `ExoPlayer` in `createExoPlayer()` (`MusicService.kt:2419`) with a
  renderers factory (`MusicService.kt:5914+`) that builds `DefaultAudioSink` with
  `DefaultAudioProcessorChain(...)` (`:5940`) — Echo's EQ, automix duck, silence detector,
  stereo widener, spatial reverb processors are in that chain.
- For Echo Mix, it wraps the routing sink in `MixAudioSink(...)` (`:5956`) and creates
  `MixEngine(MixAudioSink.MIX_RATE)` (`:5958`, 48 kHz). Secondary `createExoPlayer()` calls at
  `:8232` and `:8312` exist for other players.
- Our injected processor sits in the same `AudioProcessor` chain; any allocation/lock we add is
  paid on every audio callback.

### 4.2 Echo Mix Beta hot spots

| Location (Echo source) | Observation | Risk |
| --- | --- | --- |
| `MixAudioSink.kt:166` `handleBuffer` | Fast path: if `!isMixFormat`, delegates to `super.handleBuffer(...)`; custom mixing path only runs in mix mode. | Normal playback unaffected; mix mode engages extra work. |
| `MixAudioSink.kt` (`handleBuffer`, lines ~173, 181, 200, 228, 261, …) | Multiple `synchronized(engine)` blocks per buffer from the audio thread, interleaved with calls into `MixEngine` (`holdingPlayer`, processing, `limitedAhead` check, etc.). | If Echo's control/UI thread holds the same monitor for long operations, the audio thread can block → jitter/underruns. Monitor contention is unmeasured. |
| `MixAudioSink.kt:176-210,507+` | `toStereoFloat(buffer, frames)` allocates `FloatArray(frames * 2)` per buffer; resampler path allocates further; a new `Resampler(inRate, MIX_RATE, 2)` is constructed on stream changes or when `abs(songUs - lastInputEndUs) > 2000`. | Per-buffer allocation/GC on the audio thread in mix mode. |
| `Resampler.kt:56-67` | `process(input, offset, frames)` returns `FloatArray(count * channels)` (allocates per call), or `input.copyOfRange(...)` when rates match. Internal buffer grows by copyOf. | Allocation per processed block; also returned arrays flow into engine methods that allocate again. |
| `MixEngine.kt:499,542,606,650,716,753,794,855` | `processOutgoing`/`fill`/`processIncoming` allocate `FloatArray(frames * channels)` (and `FloatArray(0)` on non-active paths); `src`, `result`, `raw`, `copyOf`/`copyOfRange` per call; `tapeHist`/`held`/`playerBuffer` grow by copying. | Allocation churn and copying in the mix path; GC pauses on the audio thread are a plausible underrun source (unmeasured). |
| `MixEngine.kt` nested processing (~1003-1060) | More `FloatArray(frames * ch)` results, buffer growth copies for history/pending/chunk. | Same. |
| `MixDiagLog.kt` / `AnalysisQueue.kt` / `TimeStretcher.kt` / `Varispeed.kt` | Additional mix components (analysis, time-stretch, varispeed) with their own processing; not read line-by-line here beyond file inventory. | Unknown; profiling needed when Mix Beta is in use. |
| `MixAudioSink.writeOut` (`:424`) and limiter use | Limiter engaged when engine state is in mixed states and `!engine.limitedAhead`; handover/flush logic uses synchronized engine calls and `engine.fill(MIX_RATE/100)` in some path (`:489`). | Potential blocking/extra processing at transitions; needs a trace. |

Constraints on addressing Mix Beta:

- The workspace contains only the Echo Music Plus module; Echo's source clone is read-only
  reference material and the user requirement forbids modifying the Echo repo. Therefore module
  work cannot directly rewrite `MixAudioSink`/`MixEngine`. What the module can do:
  1. keep its own injected stage strictly allocation-free and non-blocking so it never adds to
     mix-path latency;
  2. add opt-in diagnostics (e.g. log `isMixFormat`/state changes and our own queueInput timing
     only at low frequency) if a safe anchor exists — without touching Echo's prefs;
  3. if the project later adopts an explicitly approved upstream patch or an Xposed
     method-level optimization, that is a separate decision and needs user approval; no such
     hook is proposed as safe today because the mix classes are R8-renamed in the release APK
     (`packages.txt` has no `echo.music.iad1tya.playback.mix.*` names).
- Until profiled, no claim about Mix Beta latency/CPU can be made. "Optimize Echo Mix Beta" in
  this repo is therefore planned as: remove module-side interference, prove playback quality
  with and without mix mode via traces, and document host-side findings with exact source
  references for a future upstream patch.

---

## 5. Measurement plan (to run on the primary test device)

Primary device: Xiaomi 12T Pro (22081212UG, Snapdragon 8+ Gen 1, HyperOS 4 port, Android 17,
Magisk, LSPosed), Echo Music 1.4.12 (versionCode 173), Soundcore Q20 AAC headphones. Secondary:
any Android 13+ AOSP-like emulator/device for regression (Compose UI tests if an emulator is
available). All measurements must record build variant, module settings, Echo route, and
whether the graph attach succeeded.

### 5.1 Preconditions

1. Install the module build and confirm via `HookSelfTest` whether audio graph attach and player
   capture happened (without that, there is nothing to measure in Echo's audio path).
2. Take a baseline of stock Echo with the module disabled in LSPosed scope, then module enabled
   with master off, then spatial on, then mix playback.

### 5.2 Audio-thread metrics

- `adb shell dumpsys media.audio_flinger` and `adb shell dumpsys audio` before/after: underrun
  counts, sample rate, buffer size, output device.
- Perfetto trace (`atrace`/Perfetto app) of the audio thread(s) and `system_server`/Echo process
  for 60–120 s during: stereo playback (spatial off), spatial on, head tracking active (phone
  mode), Echo Mix Beta on/off, preview playback in dashboard.
- Java heap / GC: `adb shell dumpsys meminfo <pkg>`, ART GC logcat lines during the same
  windows; aim for zero GC attributable to the audio callback in spatial-on steady state.
- Thread wakeups: Perfetto `sched` trace for `EchoPlusSettings` (1 Hz), `EchoPlusTracking`
  (62.5 Hz when off is a bug to fix), `LogBridge` (1.5 s only with logs).
- Latency: compare our `DspTelemetry.latencyFrames` (144 at 48 kHz) with host-reported pipeline
  latency; verify no underruns and no audible clicks at switch boundaries.

### 5.3 UI / dashboard metrics

- `adb shell dumpsys gfxinfo dev.novacraft.echoplus framestats` while navigating tabs, while on
  Sound with preview playing (visualizer active), and while dragging the navbar bubble.
- Compose UI tests for bubble position/hit testing (if emulator available); otherwise scripted
  touch + screenshot review on the phone.
- Startup and memory of the module app are low priority; no baseline exists yet.

### 5.4 JVM tests / microbenchmarks (add in Milestone 1)

- Pure JVM JUnit tests for `EchoPlusSpatialProcessor` buffer contract, bypass bit-exactness,
  layout routing, limiter ceiling, room/HRTF sanity, telemetry (details in
  [DSP_PIPELINE.md](DSP_PIPELINE.md) §8). These run without Android and guard regressions on
  every change.
- Optional timing harness (not a CI gate): run N seconds of rendered noise/sweep and measure
  wall time and GC count with `-Xlog:gc` to detect allocation regressions in the hot path; treat
  results as relative only (desktop JVM ≠ ART on Snapdragon 8+ Gen 1).

### 5.5 Echo Mix Beta protocol

1. Identify on device whether Echo Mix Beta engages `MixAudioSink.isMixFormat` (Echo logs
   `MixDiagLog` or behavior: track transitions/mix mode).
2. Record 30–60 s Perfetto trace of Echo playback with Mix Beta on, comparing stock Echo with
   module disabled vs module loaded with spatial off (proxy passthrough only). This isolates the
   module's passthrough overhead from Echo's mix path.
3. Repeat with spatial on. Report: audio-thread CPU share, GC events, underruns, blocking
   (`sched_blocked_reason` on `synchronized(engine)` calls if visible in traces), and subjective
   continuity only as a labelled observation.
4. Because the mix code is R8-obfuscated and Echo source cannot be changed from this repo,
   record findings with source-line references for an upstream patch proposal; do not patch
   Echo's APK or bake rewritten classes into the module.

### 5.6 Exit thresholds for Milestone 1 (proposed, to be confirmed after first device run)

- Spatial processing on: no audio-thread GC allocations from the module in a 60 s trace; zero
  underruns attributable to the module; `EchoPlusTracking` does not wake when tracking is off.
- Dashboard: no per-frame `FloatArray` allocations in the visualizer; bubble interactions
  pass UI tests / scripted checks.
- Build: debug assemble green locally and in CI; all new JVM tests green.

---

## 6. What is explicitly not claimed

- No on-device performance, battery, latency, underrun, or frame-rate numbers exist yet.
- The static counts above are from source reading, not measurements; per-frame filter counts
  assume one input block per render call and 48 kHz sample rate where noted.
- Echo Mix Beta behavior under the module is completely unverified; the hot spots listed are
  visible in Echo's source, but whether they cause audible or measurable problems is unknown.
- The local cold build time (7m 37s) says nothing about CI runtime or warm incremental builds.
