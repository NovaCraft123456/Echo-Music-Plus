# Echo Music Plus — Milestone 0 Audit

Date: 2026-12-22
Audit branch: `dev/0.8.0` (created from `main` at `28d7e74`)
Auditor role: lead engineer (read-only audit of `main`; no source changes in this milestone)

This document is the entry point for the Milestone 0 audit. It records what is **verified from
source and artifacts**, what is **claimed but not verified**, and what is **broken or risky**.
Companion documents:

- [HOOK_ARCHITECTURE.md](HOOK_ARCHITECTURE.md) — how the module injects into Echo Music and why
  the official 1.4.12 APK changes the picture.
- [DSP_PIPELINE.md](DSP_PIPELINE.md) — the binaural renderer, stage by stage, with root causes.
- [UI_INTEGRATION.md](UI_INTEGRATION.md) — dashboard navbar, Echo navbar/settings integration map.
- [PERFORMANCE_BASELINE.md](PERFORMANCE_BASELINE.md) — static hot spots, build baseline, and the
  measurement plan (no on-device numbers exist yet).
- [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md) — ordered milestones, exit criteria, blockers.

---

## 1. Scope and method

- Source of truth for the module: this repository (`E:\EchoMusic+`), commit `28d7e74` on `main`.
- Source of truth for the host app: upstream Echo Music clone at tag `v1.4.12`
  (`f6cc3941507b216294e01b873a33dad4f26675be`), read-only at `E:\Temp\opencode\echo-music-ref`.
- Ground truth for what actually ships to phones: official Echo Music 1.4.12 release APK
  (`EchoMusic-1.4.12.apk`, 175,106,504 bytes, from the upstream GitHub release), inspected with
  Android SDK tools; class/method dump at `E:\Temp\opencode\echo-apk\packages.txt` (19,149 classes).
- The module was **not** modified during this audit. No claim below is based on a phone run, because
  no Android device or emulator with Echo Music + LSPosed is attached to this environment.

---

## 2. Target facts verified

### 2.1 Echo Music 1.4.12 (installed app)

| Fact | Value | Evidence |
| --- | --- | --- |
| Package | `echo.music.iad1tya` | `apkanalyzer` on the release APK; Echo `app/build.gradle.kts:39` |
| versionName / versionCode | `1.4.12` / `173` | APK; Echo `app/build.gradle.kts:42-43` |
| minSdk | 26 | APK |
| Release build | R8 minify + resource shrink enabled, release signing configured upstream | Echo `app/build.gradle.kts:130,159-171` |
| Audio engine | Media3 ExoPlayer 1.7.1 (`createExoPlayer`, `MusicService.kt:2419`) | Echo source + APK |
| Player DSP chain | `DefaultAudioSink.DefaultAudioProcessorChain` with Echo EQ, automix duck, silence detector, stereo widener, spatial reverb (`MusicService.kt:5914-5941`) | Echo source |
| Echo Mix | `MixAudioSink` wrapping the routing sink, `MixEngine` at 48 kHz (`MusicService.kt:5956-5958`) | Echo source |
| Navigation | Compose Navigation `rememberNavController()` / `NavHost` (`MainActivity.kt:837,1854`), routes in `NavigationBuilder.kt` | Echo source |

### 2.2 Critical artifact finding: the release APK is R8-obfuscated

Inspecting the official release APK (`packages.txt`) shows that almost none of the class names
assumed by the module's primary hooks exist in the shipped binary:

| Name the module looks for | Present in 1.4.12 release APK? |
| --- | --- |
| `androidx.media3.common.audio.AudioProcessor` | **No** — no `androidx.media3.common.audio.*` class at all |
| `androidx.media3.exoplayer.audio.DefaultAudioSink` and `$DefaultAudioProcessorChain` | **No** — no `androidx.media3.exoplayer.audio.*` class at all |
| `androidx.media3.exoplayer.ExoPlayer` | Yes (one tiny kept class; `Player` itself lives under an obfuscated `androidx.media3.*` package) |
| `androidx.media3.exoplayer.ExoPlayer$Builder` | Not as a preserved name (obfuscated) |
| `androidx.navigation.NavController` / `NavHostController` | **No** — no `androidx.navigation.*` class at all |
| `echo.music.iad1tya.playback.MusicService` | Yes — 166 methods, all obfuscated (`A0()`, `B0()`, `D0()`, `x0(): ExoPlayer`, …) |
| `echo.music.iad1tya.playback.mix.*` | No class kept under that name |

Consequences (details in [HOOK_ARCHITECTURE.md](HOOK_ARCHITECTURE.md)):

1. The **named audio-chain hook** (`Compat.audioChainCandidates()`, `AudioChainHooks.kt`) cannot
   fire in the official APK. The **object-graph attach** (`AudioGraphHooks.kt`) is the only path
   that can still append the binaural processor, and it only runs once a player is captured.
2. The **navigation hook** (`NavigationHooks.kt:18-26`) is skipped with a logged
   "NavController not visible in any loader" line. Therefore tab gestures, `navController`
   capture and any `navController.navigate(...)` action are dead in the official APK until a
   structural/Compose-level approach is implemented.
3. `AudioGraphHooks` and `MusicServiceHooks` were written with this in mind (structural matching
   of method shapes, BFS over fields), but that path is **unverified on a device**.

---

## 3. Repository inventory

Single Gradle module `:app`, root project `EchoMusicPlus`.

| Item | Value | Source |
| --- | --- | --- |
| Module app id / namespace | `dev.novacraft.echoplus` | `app/build.gradle.kts:9-13` |
| Module version | versionCode 10, versionName `0.7.0` | `app/build.gradle.kts:12-13` |
| SDKs | minSdk 26, compile/target 36 | `app/build.gradle.kts:10,11` |
| Toolchain | AGP 8.13.0, Kotlin 2.1.20, Compose BOM 2024.10.01, JDK 17 target | `build.gradle.kts`, `app/build.gradle.kts` |
| Dependencies | libxposed api 102.0.0 (compileOnly), libxposed service 101.0.0, media3-exoplayer/common 1.7.1 (compileOnly), core-ktx, activity-compose, Compose Material3 + icons | `app/build.gradle.kts:58-88` |
| Xposed metadata | `minApiVersion=102`, `targetApiVersion=102`, `scope.list` = `echo.music.iad1tya`, init = `dev.novacraft.echoplus.EchoPlusModule` | `app/src/main/resources/META-INF/xposed/*` |
| Manifest | launcher activity, exported `SettingsProvider` (`dev.novacraft.echoplus.settings`), exported `HookReportReceiver` for `HOOK_REPORT` and `LOG_LINES` | `app/src/main/AndroidManifest.xml` |
| Release build type | `isMinifyEnabled = false`, `isShrinkResources = false`, **no `signingConfigs`** | `app/build.gradle.kts:18-27` |
| Tests | **none** (`src/test`, `src/androidTest` do not exist) | filesystem |
| Gradle wrapper | **none** in repo (`gradlew`, `gradle/wrapper` absent); CI installs Gradle 8.13 | repo root |
| CI | `.github/workflows/build.yml`: builds **debug** APK only, publishes it under the tag name even for `v*` tags; notes "Signed with a CI debug key" | workflow lines 30-97 |

There are 41 Kotlin source files: audio (11), core (6), data (4), hooks (8), provider (1),
receiver (1), ui (9), plus `EchoPlusApp.kt` and `EchoPlusModule.kt`.

### 3.1 Runtime data/control flow

```
Dashboard app (dev.novacraft.echoplus)                Echo Music process (echo.music.iad1tya)
────────────────────────────────────────              ──────────────────────────────────────
SettingsStore ──► SharedPreferences "echoplus_settings"
     │                    │
     │                    └─► RemotePrefsBridge (libxposed service) ─► framework remote prefs
     │                                                                        │
     │                                              EchoPlusModule (XposedModule, API 102)
     │                                                ├─ HookManager (loaders, hooks, settings)
     │                                                ├─ settings poll thread (1 s)
     │                                                ├─ tracking thread (16 ms)
     │                                                ├─ HookSelfTest / LogBridge broadcasts
     │                                                ├─ EchoPlusSpatialProcessor (plain Kotlin DSP)
     │                                                └─ dynamic Proxy over host AudioProcessor
     │                                                                        │
     └─ HookReportReceiver / SettingsProvider  ◄──── explicit broadcasts & provider fallback ──┘
```

- Settings are **never** written to Echo's DataStore (`PrefsSchema.kt:3-9`). In Echo's process
  `ModuleSettingsReader.read()` checks the module app's read-only `SettingsProvider` first
  (cached for 800 ms) and uses the Xposed remote prefs (`getRemotePreferences`) for keys the
  provider did not return; when the provider query is blocked/empty the remote prefs are the
  only source (`ModuleSettings.kt:71-112,162-190`). Note the two comments disagree about which
  path is primary (H-7).
- The injected module is loaded in its own class loader; it must not link Media3/navigation types
  at class-load time (see `docs/NOTES.md` 0.4.0 and `AudioChainHooks.kt` header). Audio work is
  done in plain Kotlin and exposed to the host through `java.lang.reflect.Proxy`.

---

## 4. What is verified vs. what is unverified

### Verified from source / artifacts

- Compiles and assembles against its declared dependencies (verified local debug baseline,
  section 5).
- DSP renderer is pure Kotlin with no Media3 imports; host `AudioProcessor` contract is bridged
  by reflection (`AudioChainHooks.kt:333-430`, `AudioGraphHooks.kt`).
- Echo 1.4.12 source facts used by hooks and docs (package, service class, player field, processor
  chain, Mix sink, settings routes, floating bar presence).
- Official APK contents: which class names survive R8 (section 2.2).
- All root-cause defects listed below are visible in the current source.

### Not verified (and must be labelled as such in UI/docs/release notes)

- Any runtime behavior on the Xiaomi 12T Pro (HyperOS 4 port / Android 17 / Magisk / LSPosed):
  module loading, hook installation, audio output, head tracking, gestures, bubble, Mix Beta.
- That `AudioGraphHooks` actually finds the processor array in the R8-shrunk 1.4.12 player graph.
- That the appended `AudioProcessor` proxy is accepted by the shrunk `DefaultAudioSink` and
  produces correct output (interface method names of `AudioProcessor` are preserved because the
  interface is host-compiled, but the array may be copied/held elsewhere; **unproven**).
- Any audio quality / distortion / latency / CPU claim. The README `0.7.0` table and 0.6.0 table
  make strong claims ("hard ceiling", "no longer sit under the limiter", "every slider ramps over
  10 ms"), some of which the code does not support (D-2, D-3, D-4; only eight scalar controls are
  ramped — HRTF strength/profile, distance, room size/absorption/diffusion/early level and the
  limiter ceiling are applied without a ramp) and none of which are measured.
- Head tracking with `Soundcore Q20` (these are ordinary AAC headphones; they have no
  `TYPE_HEAD_TRACKER` sensor, so only the experimental phone mode could ever be active, and it
  measures phone rotation, not head rotation).
- Echo Mix Beta behavior under the module.
- Update compatibility of any existing release APK (see section 6).

---

## 5. Build baseline

- Repo has no wrapper and no `local.properties`.
- The `main` build was attempted locally with the pre-installed toolchain
  (`E:\tools\AndroidBuild`, JDK 21, SDK platforms 35/37, Gradle 9.9.3): **fails before compiling**
  because AGP 8.13.0 uses the Gradle `InternalProblems` API removed in Gradle 9.6.0
  (`build-baseline.log`: "Plugin 'com.android.internal.application' relies on
  'org.gradle.api.problems.internal.InternalProblems', a Gradle internal API that was removed in
  Gradle 9.6.0 … use Gradle 9.5"). AGP 8.13 requires Gradle 8.13, not 9.9.3.
- CI uses Gradle 8.13 + JDK 17 and installs `platforms;android-36` and `build-tools;35.0.0`.
- **Verified local baseline (Gradle 8.13 + JDK 21 + Android SDK 36):**
  `gradle-8.13.bat --no-daemon --console=plain assembleDebug` on commit `28d7e74` finished
  **BUILD SUCCESSFUL in 7m 37s** (39 tasks), producing
  `app/build/outputs/apk/debug/app-debug.apk` (16,633,196 bytes). The first run downloaded the
  missing dependencies and the `android-36` platform into the local SDK (`E:\tools\AndroidBuild`,
  not the repo); no repository build files were changed (no wrapper added). `apksigner verify
  --print-certs` reports a debug certificate `CN=Android Debug, O=Android, C=US`
  (SHA-256 `88252ac544cbd7cb8ad2dcab04862241252e8fd33bf1132ae9f067b667f0e8a6`) — expected for
  `assembleDebug`, not a release artifact. Details in
  [PERFORMANCE_BASELINE.md](PERFORMANCE_BASELINE.md) §5.

---

## 6. Signing and release status (blocker)

The master requirements make verified signing mandatory before any build is called releasable:

1. Reuse the **existing key/certificate and applicationId**; never auto-generate a new key.
2. If the original key is inaccessible, **stop release and report the blocker**.
3. Verify certificate, package, versionCode, and update compatibility before declaring a build
   ready.

Current state:

- `app/build.gradle.kts` has **no `signingConfigs`** block; `release` has no signing config, so
  `assembleRelease` would produce an unsigned APK.
- CI only builds `assembleDebug` and copies the **debug-signed** APK to the GitHub release asset
  (`build.yml:44-66,83-95`). It even says "Signed with a CI debug key."
- No keystore, certificate, or signing metadata is present in the repository (searched all
  tracked files; `.gitignore` excludes build outputs).
- The originally installed Echo Music Plus APK on the user's device was not available for
  certificate comparison, and its signing key is not in this workspace.

**Blocker statement:** the original release signing key for `dev.novacraft.echoplus` is not
available in the repository or workspace. Until the user supplies the existing keystore (kept
outside source control) with alias and passwords, release builds cannot reuse the original key,
and update compatibility with the installed app cannot be verified. No new key will be generated.
Debug builds can continue for development, but they are not update-compatible with a release
signed by a different key.

---

## 7. Findings register

Severity: **Blocker** (cannot proceed / violates hard requirement), **High** (feature broken or
misleading claim), **Medium** (correctness/perf defect with workaround), **Low** (hygiene/docs).

### Hooks and integration

| ID | Sev | Finding | Evidence |
| --- | --- | --- | --- |
| H-1 | Blocker | Official 1.4.12 release APK R8-renames Media3 audio classes and androidx.navigation. Named chain hook and navigation hook cannot fire; only structural graph attach remains, and it is unverified on device. | `Compat.kt:20-26`, `AudioChainHooks.kt:17-19`, `NavigationHooks.kt:18-26`, `packages.txt` |
| H-2 | High | Echo in-app gestures ("double/triple tap on Echo's nav") depend on `navHookInstalled`. With H-1 the hook is skipped, so gestures never activate; `OPEN_PLAYER`, `SCROLL_TOP`, `QUEUE` are unimplemented stubs; `gestureLongPress` is read but never used. | `NavigationHooks.kt:54-88`, `HookManager.kt:323-407`, `ModuleSettings.kt:18` |
| H-3 | High | "Show in Echo Music" settings entry does not exist anywhere in code. Echo's settings row and NavHost live in Compose and are also R8-obfuscated in the release APK, so this needs a structural/Compose hook. | `SettingsScreen.kt` (Echo), `NavigationBuilder.kt:321`, no entry in module |
| H-4 | Medium | `runtimeSpatialOff` (bubble/gesture spatial toggle) is memory-only: it does survive the 1 s settings polls within the process (`applySettings` re-applies it), but it is lost on process restart/module reload and the dashboard still shows spatial as enabled, so the switch state and the actual state diverge. | `HookManager.kt:132-141,387-392`, `EchoPlusModule.kt:130-136` |
| H-5 | Medium | `HookManager.kt:516` and `HookSelfTest.kt` still mention `touchHookInstalled`, but the touch overlay was removed in 0.6.0; `docs/NOTES.md` still describes the removed `BubbleArcView` design as current. | `HookManager.kt:516`, `HookSelfTest.kt`, `docs/NOTES.md` "Bubble menu design" |
| H-6 | Medium | `AudioGraphHooks` mutates the processor array **field** on the sink; if the sink copied the array into a `final`/derived field or is already configured, the new processor may not be picked up. No verification of `queueInput` call on our proxy exists. | `AudioGraphHooks.kt:40-80`, `AudioChainHooks.kt:344-430` |
| H-7 | Low | Settings source precedence is ambiguous: `RemotePrefsBridge` says the provider is unreliable on Android 11+ and remote prefs are the bridge, while `ModuleSettingsReader.read()` prefers provider values per key (cache 800 ms) and only falls back to remote prefs; comments in the two files contradict each other. Functional risk if a stale provider read shadows a newer remote value. | `RemotePrefsBridge.kt:9-15`, `ModuleSettings.kt:31-44,71-112,162-190` |

### DSP

| ID | Sev | Finding | Evidence |
| --- | --- | --- | --- |
| D-1 | High | `updateOutputNorm` allocates a new `SpeakerDecoder` on every call and is called on every yaw change > 0.5° from the audio thread (`render`), i.e. up to once per audio block while head tracking moves, plus on every parameter change. This can allocate/GC on the audio render path. | `SpatialAudioProcessor.kt:262-294,398-411` |
| D-2 | High | Discrete surround channels are not routed to the side surround speakers: `SpeakerDecoder` only uses `inputSurroundL/R` for speakers with azimuth beyond ±120°, so 5.1.4 SL/SR (±110°) and 7.1.4 SL/SR (±90°) receive only bed L/R + center. The 8-channel input mapping also contradicts `Layout.kt`'s documented channel order. | `Layout.kt:68-76,163-172`, `SpatialAudioProcessor.kt:466-492` |
| D-3 | Medium | `OutputLimiter` derives the gain target from only the current input peak and applies a one-pole-smoothed gain to the delayed output. With 3 ms look-ahead and a 1 ms attack time constant, the gain reaches roughly 95% of the required reduction when a transient leaves the delay, so the "hard ceiling" is actually enforced by the final clamp (which can clip the residual). Switching the limiter on/off is sample-continuous, but behavior on fast transients is unmeasured and needs tests. | `OutputLimiter.kt:88-117` |
| D-4 | Medium | `RoomSimulator.retune` only moves the early-reflection taps and updates live scalars (feedback, damping, diffusion, early level); comb/all-pass delay-line **lengths** are fixed at `prepare()` time, so changing room size does not retune the late-tail modes until the next `configure()`. `processFrame` returns early when `wetMix <= 0.0001`, so the lines are not fed while room wet is 0 (enabling the room mid-track starts from empty lines). | `RoomSimulator.kt:38-92,114-122,133-164` |
| D-5 | Medium | `HeadTracker`: log lines contain literal `\$mode` / `\${target.name}` (string-escaping bug); a missing sensor leaves `activeMode` set so `start(mode)` returns early forever (no retry); two `FloatArray` allocations per sensor event. | `HeadTracker.kt:52-84,109-121` |
| D-6 | Medium | `PreviewEngine.runLoop` allocates a `ShortArray` and copies the spectrum each 1024-frame chunk (~47×/s while previewing) and re-assigns `processor.params` every chunk. | `PreviewEngine.kt:118-231` |
| D-7 | Low | `DspTelemetry.latencyFrames` is only non-zero while processing; toggling spatial bypass changes reported latency between 144 and 0 frames while the limiter delay line still runs, so the telemetry is misleading around switches. | `SpatialAudioProcessor.kt:686,781-800` |
| D-8 | Low | `configure` accepts 1–8 channels but only PCM16/PCM_FLOAT; other encodings return `active=false` and only pass stereo bytes through (`copyRaw`); 1-channel passthrough is folded, unsupported non-stereo formats output zero bytes while consuming input. | `SpatialAudioProcessor.kt:174-211,361-390` |

### UI

| ID | Sev | Finding | Evidence |
| --- | --- | --- | --- |
| U-1 | High | Dashboard `LiquidGlassNavBar`: `indicatorX` starts at `0f`, so on first composition the bubble animates in from the left edge (off-bar); the active-highlight palette flag is hard-coded `true` so the inactive palette branches are dead. | `LiquidNavBar.kt:190,219-231` |
| U-2 | Medium | While dragging, the outer bar is scaled by `barLift` (1.04) but pointer positions are compared against unscaled layout coordinates (`indexAt`, `center`), causing slight hit-test drift at the edges; long-press on the selected tab seeds `dragCenterX` from a possibly mid-animation `indicatorX.value`. | `LiquidNavBar.kt:242-262,289-295,350-363` |
| U-3 | Medium | `EchoPlusApp` holds `dest` in plain `remember` (lost on configuration change/process death) and polls the store every 1.5 s forever just to refresh config; `NavbarScreen` preview state is also plain `remember`. | `Dashboard.kt:69-78`, `NavbarScreen.kt:33-36` |
| U-4 | Low | Dashboard text claims features that are not wired or not verified ("Tab gestures: double and triple tap on Echo's nav, where a nav hook exists" — it does not exist in the release APK; "Spatial audio switches live, mid-track" is true only if the graph attach works). | `Dashboard.kt:314-318,328-336` |
| U-5 | Low | `SoundVisualizer` allocates new `FloatArray`s every frame (`next`, `floatArrayOf` levels, empty `FloatArray(0)` when inactive); the spectrum array is shared mutable state from `PreviewEngine.spectrum()`. | `SoundVisualizer.kt:35-61`, `PreviewEngine.kt:53` |

### Performance / process

| ID | Sev | Finding | Evidence |
| --- | --- | --- | --- |
| P-1 | Medium | `EchoPlusTracking` wakes every 16 ms forever once started, even when tracking is off (the loop still runs; it only skips the assignment). `EchoPlusSettings` reads provider/remote prefs every 1 s forever and calls `updateTracking()` each time. | `EchoPlusModule.kt:123-180,206-228`, `ModuleSettings.kt:162-190` |
| P-2 | Medium | No unit tests or harness in the repository; `NOTES.md` refers to "A JVM DSP harness (not in the repo)", so nothing guards the DSP invariants it lists. | repo filesystem, `docs/NOTES.md` |
| P-3 | Low | `LogBuffer.snapshot()` builds the snapshot with repeated `StringBuilder.insert(0, …)`; `LogBuffer.add` formats a `Date` under a lock for every log line; acceptable at current volume but worth bounding. | `LogBuffer.kt:30-49` |
| P-4 | Low | `EchoPlusSettings` calls `hookManager.updateTracking()` every second and also writes `processor.headYawDeg` from the 16 ms loop. Two writers to the same volatile field; benign but redundant. | `EchoPlusModule.kt:166,206-228`, `HookManager.kt:143-155` |

---

## 8. Documentation drift found

`README.md` and `docs/NOTES.md` do not match the code in several places:

- `NOTES.md` "Log viewer (0.3.0)" says `LogBuffer` has 300 lines; the code has 1500
  (`LogBuffer.kt:18`).
- `NOTES.md` "Gaps and limits (v0.3.0)" says spatial on/off is decided at `configure()` time; the
  0.7.0 code keeps the stage active and switches live in `queueInput` (`SpatialAudioProcessor.kt:200-209,383-386`).
- `NOTES.md` "Bubble menu design" describes the `Activity.dispatchTouchEvent` + `BubbleArcView`
  overlay as current; 0.6.0 replaced it with the in-dashboard liquid navbar (README 0.6.0 table),
  and `HookSelfTest` says "off (removed in 0.6.0)". The hook itself no longer exists.
- README/CI release text claims "look-ahead limiter … hard ceiling" and "every slider ramps over
  10 ms" — the ceiling is enforced by the final clamp and only eight scalar controls are ramped
  (`setRampTargets` does not ramp layout/HRTF strength/profile/distance/room size/absorption/
  diffusion/early level/limiter ceiling), so these claims must be corrected or the code fixed
  first.
- README calls the 0.6.0/0.7.0 screenshots "rendered design previews … not phone captures". The
  three referenced files exist (`docs/screenshots/home.jpg`, `sound.jpg`, `navbar.jpg`, ~3.5 KB
  each) — but they are design previews, not captures of a running build, so the UI shown in them
  is not evidence that the UI or hooks work on a device.

---

## 9. Milestone 0 exit criteria

- [x] Target package/version identified from both upstream source and shipped APK.
- [x] R8/obfuscation reality recorded with evidence.
- [x] Every hook point mapped to its failure mode.
- [x] DSP pipeline read line-by-line; defects D-1…D-8 identified with line references.
- [x] UI/navbar state machine and Echo integration points mapped.
- [x] Performance hot spots identified statically; measurement plan written (no hardware claims).
- [x] Build baseline attempted and its exact result recorded.
- [x] Signing blocker reported honestly.
- [x] Implementation plan split into small, independently verifiable milestones.

Next milestone (see [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md)): Milestone 1 — spatial DSP
correctness and allocation fixes, dashboard liquid navbar bubble fixes, first JVM tests, verified
build. Gesture integration into Echo's navbar and the settings entry follow once the DSP/navbar
foundation is stable.
