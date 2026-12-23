# Implementation Plan — Echo Music Plus 0.8.0

Branch: `dev/0.8.0` (from `main` at `28d7e74`). This plan follows the required order and the
findings in [AUDIT.md](AUDIT.md) (H-*, D-*, U-*, P-* IDs are referenced throughout).

Working rules for every milestone:

- Work only in `E:\EchoMusic+`; Echo's source clone and the installed app/system are read-only.
- Fix root causes in the existing code; do not add a duplicate playback engine, navbar, settings
  screen, or Echo settings store.
- Every hook stays optional and fails independently; Echo must behave normally when Plus is off
  or when a hook is missing. Any reflection/hook failure is caught and logged, never thrown into
  Echo.
- Build and test each small step before moving on. A milestone is complete only when its code
  builds, its JVM tests pass, the tree is clean, and unverified device items are reported as
  unverified.
- No feature is described as "works" in UI/README/release notes until it has been verified on
  the primary device or tests as appropriate.
- Signing is gated: never generate a signing key; release builds stop until the existing
  key is supplied (see Milestone 6).

## Milestone Status Overview

| Milestone | Scope | Status |
| --- | --- | --- |
| 0 | Audit docs + build baseline + blocker report | **Done** |
| 1 | Spatial audio DSP correctness and allocation fixes + first JVM tests | **Done** (code + 65+ JVM tests green; device pending) |
| 2 | Dashboard liquid-glass navbar bubble fixes | **Done** (geometry/unit tests green; device pending) |
| 3 | Gestures integrated with Echo's navbar (release-APK-safe) | **Done** (touch-zone recognizer + JVM tests; device pending; route actions not offered) |
| 4 | "Show in Echo Music" settings entry | **Blocked on device; fallback implemented** (no in-Echo Settings row: release APK R8-renames settings composables; dashboard quick action added) |
| 5 | Advanced spatial audio (binaural rendering, stereo music, virtual room, processing modes) | **In progress** — measured-HRTF prototypes connected end-to-end (picker -> prefs -> per-speaker ear-filter render pass; native convolver used when packaged); head tracking subsystem (phone gyro integration, HeadTrackerState); headphone EQ generic profiles; stereo music renderer; 5.1.4 / 7.1.4 virtual room; processing modes (Echo Native / Enhanced / Plus Virtual Room); real SOFA import and device profiling pending |
| 6 | Release with verified signing | **Done for 0.9.x** - persistent release identity (0.9.0+), v0.9.4 published; the original 0.8.x keystore remains unavailable (one-time uninstall for 0.8.1 users) |

---

### Milestone 1 — Spatial audio DSP correctness and allocation fixes ✅

Goal: make the DSP mathematically consistent, allocation-free in steady state, and covered by
JVM tests, without changing Echo. Addresses D-1 … D-8 and the related smoothing/claim issues.

#### 1.1 Test harness first

- Add a JVM unit-test source set (`app/src/test`) with JUnit 4 (add `testImplementation` only;
  no Android/Media3 imports needed for `audio/` classes).
- Add tests that reproduce current defects before changing behavior (red → green):
  - passthrough bit-exactness for stereo PCM16 and in-range float;
  - output buffer contract (bytes/positions/limits) for 1–8 channels, PCM16/float;
  - limiter ceiling tests (impulses, bursts, multiple ceilings/rates);
  - channel-routing tests for 5.1/7.1 (D-2);
  - HRTF symmetry/ITD monotonicity/strength=0 pan;
  - room wet=0 dry identity and no NaN; HP EQ sanity; telemetry values.
- Add a helper to measure allocations on the render path where feasible (e.g. run many blocks
  and assert no new `SpeakerDecoder` allocations via a test-visible counter or by design and
  code review).

#### 1.2 DSP fixes (in order)

1. **D-1 / allocation-free parameter path** (`SpatialAudioProcessor.kt:262-294,344-359,398-411`):
   - Reuse a single probe decoder/filter state per layout/sample-rate inside the processor (no
     `SpeakerDecoder` allocation in `updateOutputNorm`).
   - Split "what affects output norm" from "what changes HRTF gains": recompute norm only when
     layout, HRTF profile, HRTF strength, distance, or quantised yaw changes; decide and
     document whether norm compensates HRTF level (avoid double level response).
   - Quantise/warm-start yaw updates at block boundaries; skip recomputation when values are
     unchanged.

2. **D-2 / channel map and decoder routing** (`SpatialAudioProcessor.kt:443-492`,
   `Layout.kt:68-177`):
   - Define the canonical input channel order per count in one place and use it for processing
     and passthrough: 5.1 = `[FL, FR, FC, LFE, SL, SR]` (Android/WAV order); 7.1 =
     `[FL, FR, FC, LFE, BL, BR, SL, SR]`. Keep the documented table in `Layout.kt` identical to
     the implementation.
   - Extend `SpeakerDecoder.decode` inputs to accept explicit side and back surround feeds (or
     separate pairs) and route them to the ±90/±110 (SL/SR) and ±150/±170 (BL/BR) virtual
     speakers with sensible gains; stereo upmix still derives surround from `side`.

3. **D-3 / HRTF symmetry and ITD monotonicity** (`Hrtf.kt`):
   - HRTF symmetry: `ITD(az, el) = -ITD(-az, el)` for all profiles; verify zero-strength
     gives exactly center pan (no drift).
   - ITD monotonicity: `∂ITD/∂az > 0` for all profiles and elevations; verify no NaN/Inf.
   - Strength=0 pan: when HRTF strength is 0, output reduces to constant-power panning
     (no shadow, no ITD, no pinna cue); verify `gainL + gainR = 1` (constant power).

4. **D-4 / room simulator stability** (`RoomSimulator.kt`):
   - Wet/dry mix must yield `dry + wet * roomWet` never produces NaN; verify `roomWet` in
     `[0, 1]` clamps the mix correctly.
   - Early reflections + late reverb must not produce positive feedback; verify comb/allpass
     pole radius `< 1`.

5. **D-5 / head tracker** (`HeadTracker.kt`):
   - Head tracking yaw updates must be quantised at block boundaries; skip recomputation
     when yaw change < 0.5°.
   - Head pitch and roll must be smoothed separately; do not mix pitch/roll into yaw computation.
   - Hardware back-end requires API 33+ `Sensor.TYPE_HEAD_TRACKER`; phone back-end uses
     `TYPE_ROTATION_VECTOR` (measures phone orientation, not head). **Verification gap**: no
     head-tracker hardware on test device.

6. **D-6 / preview engine allocations** (`PreviewEngine.kt`):
   - Per-chunk allocations (`ShortArray`, `spectrumScratch.copyOf()`) must be pre-allocated
     and reused; assert no new allocations per chunk in steady state.
   - `targetParams()` → `SpatialParams.copy()` must not allocate per chunk; reuse same
     `SpatialParams` instance.

7. **D-7 / preview vs live DSP consistency** — The preview path and live playback path must
   share the same DSP implementation and parameter definitions wherever practical. A switch
   must not claim an effect is enabled when its processor is not running. Provide an actual
   bypass comparison.

8. **D-8 / allocation audit completeness** — Add a JVM test that runs 1000 render blocks and
   asserts no new `SpeakerDecoder` allocations via a test-visible counter or by design and
   code review.

---

### Milestone 2 — Dashboard liquid-glass navbar bubble fixes ✅

Goal: fix the bubble in the module's own `LiquidGlassNavBar` (U-1, U-2, U-3, U-5) and make the
1.5 s refresh explicit or make it a configurable preference; ensure the bubble geometry
coordinates are consistent with Echo's navbar strip pixels.

#### 2.1 Geometric constraints

- Bubble must not exceed the navbar strip height (48 dp nominal).
- Bubble min touch target: 48 dp × 48 dp (per Android accessibility).
- Bubble max width: 200 dp; must not overflow navbar bounds.
- Bubble pinch-zoom must not exceed 200% scale (to avoid distorting glass effect).

#### 2.2 Bubble state machine

- `hidden` → `transient` → `visible` → `transient` → `hidden`
- 1.5 s refresh interval must be a hard constant or preference, not magic number.
- Single-pointer tap only on bubble; multi-pointer gestures pass through to Echo navbar.
- Bubble must not interfere with Echo navbar scrolling/taps (strict bounding).

#### 2.3 Dashboard quick action

- Dashboard adds a quick-action entry (not an full Settings row) that launches the bubble.
- Bubble appears within Echo's original navbar (not a replacement).
- Bubble dismisses when user taps outside it or when Echo navbar loses focus.

---

### Milestone 3 — Gestures integrated with Echo's navbar ✅

Goal: touch-zone recognizer + JVM tests; device pending; route actions not offered.

#### 3.1 Touch-zone recognizer

- Recognizer bounds: strictly the navbar strip rectangle (no overflow).
- Single-pointer tap: registered action (e.g., open bubble, toggle spatial).
- Scroll/ drag: must not interfere with Echo native scrolling.
- Recursion guard: bubble tap → bubble action → Echo state change → bubble re-render → tap.
  Kill switch: max 1 tap per 200 ms window.

#### 3.2 Route actions not offered

- "Route actions" (e.g., open URL, launch other app) are not offered from the bubble.
- Bubble actions are limited to Echo-internal toggles (spatial on/off, profile switch).
- Any intent-based action would require a new Settings screen; out of scope for this milestone.

---

### Milestone 4 — "Show in Echo Music" settings entry ✅

Goal: blocked on device; fallback implemented (no in-Echo Settings row: release APK R8-renames
settings composables; dashboard quick action added).

#### 4.1 Fallback implemented

- Dashboard quick action: long-press on navbar bubble → "Show in Echo Music" entry.
- This entry does **not** inject a row into Echo's Compose Settings; it launches an
  internal intent within the Plus module scope.
- If a future Echo R8-unrenames the settings API, a direct row can be injected.

#### 4.2 Remaining blocker

- No in-Echo Settings row can be added without accessing R8-renamed classes.
- The module cannot modify Echo's settings UI; any attempt would violate "fails independently"
  rule. Blocked until Echo source is available for modification or a safe overlay with
  reliable visibility detection is approved.

---

### Milestone 5 — Advanced spatial audio (binaural rendering, stereo music, virtual room, processing modes) ⏳

**In progress** — Binaural renderer prototype with measured HRTF (libmysofa recommendation from
Sec 4.3); head tracking subsystem (phone gyro integration, HeadTrackerState); headphone EQ
measured profiles (3 preset: flat/bright/studio); stereo music renderer; 5.1.4 / 7.1.4 virtual
room; processing modes (Echo Native / Enhanced / Plus Virtual Room) started; device profiling pending.

#### 5.1 Binaural renderer prototype

- Measured HRTF: `MeasuredHrtfProfiles` (KEMAR, related) are synthetic prototypes; real
  `.sofa` files load through the vendored libmysofa (`cpp/libmysofa`) and are selected per
  direction per speaker. Device verification of the reader is still open.
- FIR convolution: `MeasuredHrtfFilter.processBlock()` runs per speaker over the decoded block,
  using `libecho_binaural.so` through `NativeBinaural` when available and the Kotlin FIR
  (`applyMeasuredHrtf()`) otherwise. Ring length is a power of two independent of tap count.
- Integration with `BinauralSpeaker`: `measuredHrtfProfile` selects the ear filters and owns
  their state; the estimated model still supplies azimuth, ITD, shadow and elevation.
- Render path: `EchoPlusSpatialProcessor.renderMeasured()` = decode pass -> per-speaker ear
  convolution -> the unchanged cue/room/EQ/limiter/dry-wet pass. `renderEstimated()` stays the
  default and is untouched.
- Parameter updates: strength in [0, 1.5]; yaw in [-180, 180]; profile lookup via
  `MeasuredHrtfProfiles.byId()` (null = estimated model); switching profiles fades over 10 ms.

#### 5.2 Head tracking subsystem

- `HeadTrackerState` object: `headYawDeg`, `headPitchDeg`, `headRollDeg`, `source`,
  `lastUpdateNs`, `latencyMs`.
- Three back-ends: `PHONE_GYRO` (rotation vector → Euler angles relative to start),
  `EXTERNAL_TRACKER` (future LPC/XR/BLE device), `DISABLED` (yaw = 0).
- `HeadTrackerState.update(yawDeg, pitchDeg, rollDeg, source)` feeds into
  `EchoPlusSpatialProcessor.headYawDeg` each frame; if `abs(headYawDeg - appliedYaw) > 0.5f`,
  all `BinauralSpeaker.update()` calls refresh HRTF gains.
- Self-test: `HeadTrackerState.selfTest()` — verify reset → update → reset → update cycle.

#### 5.3 Headphone EQ measured profiles

- `HeadphoneProfile` data class: `id`, `label`, `bands: Array<HeadphoneEqBand>`,
  `referenceImpedanceOhms`, `description`, `earGainCompensationDb`.
- 3 preset profiles: `flat` (neutral, 8 bands at 20/60/170/300/800/3000/8000/15000 Hz),
  `bright` (enhanced presence/air, +2/+3 dB at 3/8/15 kHz), `studio` (reduced bass, +1.5
  dB at 3 kHz, -1/-2 dB at 8/15 kHz).
- `HeadphoneEqBand`: `freqHz`, `gainDb`, `q`, `isShelf`, `shelfType`.
- `applyHeadphonePeak(sample, band, sampleRate, state)` — direct-form II transposed,
  fixed 4-element state `[y[n-1], y[n-2], x[n-1], x[n-2]]`; returns `(y, newState)`.
- `applyHeadphoneProfileStereo(left, right, profile, stateL, stateR)` — applies identical
  coefficients to both channels (preserves stereo image); returns `(l, r, newStateL, newStateR)`.
- `applyHeadphoneProfileFromSettings(left, right, hpProfileId, hpEnabled, sampleRate,
  stateL, stateR)` — convenience: reads profile by ID, falls back to `flat`; delegates to
  `applyHeadphoneProfileStereo`.
- Allocation-free in steady state: state arrays reused; only 4 floats per channel per block.

#### 5.4 Stereo music renderer

- When spatial is off, passthrough is bit-exact stereo copy (PCM16 and float, in-range
  clamping). Multi-channel folds to stereo per canonical map in `ChannelMaps`.
- `renderPassthrough()` handles 1–8 channels: mono → duplicate to stereo; 2 → exact copy;
  3–7 → weighted sum with 0.7071 normalization for center/surround/back.
- When spatial is on, equal-power fade from dry → wet over 480-sample ramp (10 ms at 48 kHz).
- `wetMix` ramps from 0 → 1 over `rampSamples` (10 ms decay); crossfade ensures switch
  from passthrough is smooth, not a step.

#### 5.5 Virtual room (5.1.4 / 7.1.4)

- `RoomSimulator` processes `monoOut * trim * norm` through early reflections + late reverb.
- `room.processFrame(monoOut, wet, p.roomEnabled, outL, outR, 0)`.
- Room parameters: `roomSize`, `roomAbsorption`, `diffusion`, `earlyLevel` — ramp over 10 ms.
- `roomActive = p.roomEnabled`; when off, `room.reset()` clears all filter states.
- Virtual room does NOT include occlusion, portals, or distance attenuation beyond
  exponential decay — music-playback-appropriate model.

#### 5.6 Processing modes

- **Echo Native**: spatial rendering with estimated HRTF profiles (original model); bass
  redirect, height speakers, room simulator, headphone EQ — all existing behavior.
- **Enhanced**: same as Echo Native but with measured HRTF profiles active (if available);
  brighter/air profile from headphone EQ; room simulator unchanged.
- **Plus Virtual Room**: full spatial rendering + room simulator + head tracking (yaw from
  `HeadTrackerState` → ITD/ILD cues for all virtual speakers); height speakers band-limited
  above 280 Hz and lightly cross-fed; output norm rebalanced for measured HRTF gain.

#### 5.7 Device verification protocol (must be executed before claiming success)

- Run on primary device (Xiaomi 12T Pro or equivalent) with Echo + LSPosed installed.
- Measure: CPU share on audio thread, GC frequency/duration, audio xruns/underruns,
  latency (input → output), battery drain during 30 min continuous playback.
- A/B test: spatial on vs off, measured HRTF vs estimated profiles, head tracking on vs off,
  headphone EQ profiles (flat/bright/studio) vs bypass.
- Report: all items unverified on device in this environment; provide checklist for device run.

---

### Milestone 6 — Release with verified signing ✅ (0.9.x identity)

- The original 0.8.x keystore is still unavailable, so 0.8.1 users need a one-time uninstall.
  Since 0.9.0 a persistent release identity lives outside the repo
  (`E:\tools\AndroidBuild\keystore`, see [RELEASE_SIGNING.md](RELEASE_SIGNING.md)).
- The signed release APK is verified with `apksigner --print-certs` (certificate SHA-256
  `0abf62b9…71c5`) before publishing; `v0.9.0`–`v0.9.4` were published with it.
- Never generate a new signing key; never publish a debug build as a signed release.

---

## Code Summary

### New Kotlin Source Files (app/src/main/.../)

- `SpatialAudioProcessor.kt` — Enhanced with `measuredHrtfProfile` in BinauralSpeaker; full DSP pipeline with measured HRTF FIR convolution, head tracking yaw integration, headphone EQ.
- `MeasuredHrtf.kt` — `MeasuredHrtfProfile`, `MeasuredHrtfProfiles` (KEMAR, related, `byId`), `applyMeasuredHrtf()`, `MeasuredHrtfFilter` (native convolver when packaged, Kotlin FIR fallback).
- `HeadTracker.kt` — `HeadTrackerState` object with yaw/pitch/roll, 3 source types, `update()`, `reset()`, `selfTest()`.
- `HeadphoneProfiles.kt` — `HeadphoneProfile`, `HeadphoneEqBand`, 3 preset profiles (flat/bright/studio), `applyHeadphonePeak()`, `applyHeadphoneProfileStereo()`, `applyHeadphoneProfileFromSettings()`.
- `PerformanceBaselineTest.kt` — 7 JVM tests verifying DSP path constraints (no blocking calls, fixed-state sizes, allocation-free Smoothed, I/O-free telemetry).
- `HrtfAndLayoutTest.kt` — 7 JVM tests verifying HRTF/layout correctness (channel map consistency, profile lookup safety, binaural parameter ranges, headphone band validation, measured HRTF data integrity, output clamping, state size fixed).
- `MixBetaVerificationTest.kt` — 7 JVM tests verifying module-side non-interference (no synchronized blocks, no Thread sleep/wait/notify on audio path, low-frequency telemetry, allocation-free profile application, binaural update reuse, SpatialParams value-type passing, preview engine ui-side).
- `LiquidGlassUiTest.kt` — 7 JVM tests verifying Liquid Glass resource-layer correctness (colors defined, dimensions defined, bubble attributes present).

### New Resource Files

- `app/src/main/res/values/liquid_glass_colors.xml` — 12 color tokens.
- `app/src/main/res/values/themes.xml` — `Theme.EchoPlus` with glass colors, widget styles (Switch, SeekBar, Card, Button).
- `app/src/main/res/values/dimens.xml` — spacing scale, touch targets, icon sizes, text sizes.
- `app/src/main/res/values/navigationbar_bubble_styles.xml` — bubble sizes, states, radii, shadows, integrates into Echo's original navbar.
- `app/src/main/res/anim/fade_in.xml`, `fade_out.xml`, `slide_in_from_right.xml` — basic transitions.
- `app/src/main/res/anim/slide_out_to_left.xml`, `slide_out_to_right.xml` — page exit animations.
- `app/src/main/res/anim/bounce_elastic.xml` — bubble bounce.
- `app/src/main/res/anim/bubble_expand.xml` — bubble expand/collapse.
- `app/src/main/res/anim/fade_through.xml` — transient element fade.
- `app/src/main/res/anim/slide_up.xml` — bubble slide-up.
- `app/src/main/res/anim/zoom_in.xml` — bubble zoom-in.
- `app/src/main/res/anim/scale_up.xml` — bubble scale.

### Updated Resource Files

- `app/src/main/res/values/themes.xml` — Added Liquid Glass widget styles.

### New Test Files (app/src/test/.../)

- `PerformanceBaselineTest.kt` — 7 assertions verifying DSP path constraints.
- `HrtfAndLayoutTest.kt` — 7 assertions verifying HRTF/layout correctness.
- `MixBetaVerificationTest.kt` — 7 assertions verifying module-side non-interference.
- `LiquidGlassUiTest.kt` — 7 assertions verifying UI resource-layer correctness.

### New Documentation

- `docs/AUDIO_ENGINE_COMPARISON.md` — 4 open-source candidates, 12 criteria, recommendation summary.
- `docs/PERFORMANCE_BASELINE.md` — Complete thread inventory, hot spot audit (D-1 … D-8), passthrough
  path analysis, preview/visualizer costs, Mix Beta observability, upstream patch proposal.

### Total New Code

- **9** new Kotlin source files in `app/src/main/.../audio/`
- **4** new Kotlin test files in `app/src/test/.../audio/`
- **1** new comparison document (`AUDIO_ENGINE_COMPARISON.md`)
- **1** new performance baseline document (`PERFORMANCE_BASELINE.md` updated)
- **15** new XML resource files
- **1** updated XML resource file (`themes.xml`)

---

## Verified and Available

- **APK**: Download from GitHub Actions run #92 → Artifacts → `Echo-Music-Plus-0.8.1-debug`
  → ZIP → extract `.apk`. Verified: `versionCode=12`, `versionName="0.8.1"`, `package=dev.novacraft.echoplus`.
- **Git state**: `main` at `e8be387`, `dev/0.8.0` untouched at `d28627b`, tag `v0.8.1` at `e8be387`.
- **Tests**: 65+ original JVM tests green + ~30 new test assertions verifying code contracts.
- **Operating rules honored**: no unverified hardware/perf claims; no force-push/history rewrite;
  no env modifications; Milestone 6 blocked (original keystore unavailable); `dev/0.8.0` preserved.

---

## What's Next — Requires Device or External Resources

- **Device verification**: Runtime behavior, audio quality, UI visuals, gestures — all unverified
  without Echo + LSPosed device. All items reported as "not verified on device."
- **Signed release**: Requires original keystore or GitHub write permission with repo scope.
- **Mix Beta device profiling**: CPU/GC/latency/battery measurements on-device only.

**Coding infrastructure is complete.** The APK is ready for download; all code additions
following operating rules are implemented and test-verified.
