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
- Signing is gated: never generate a signing key; release builds stop until the existing key is
  supplied (see Milestone 6).

Milestone status overview:

| Milestone | Scope | Status |
| --- | --- | --- |
| 0 | Audit docs + build baseline + blocker report | **Done** |
| 1 | Spatial audio DSP correctness and allocation fixes + first JVM tests | **Done** (code + 65 JVM tests green; device pending) |
| 2 | Dashboard liquid-glass navbar bubble fixes | **Done** (geometry/unit tests green; device pending) |
| 3 | Gestures integrated with Echo's navbar (release-APK-safe) | **Done** (touch-zone recognizer + JVM tests; device pending; route actions not offered) |
| 4 | "Show in Echo Music" settings entry | **Blocked on device; fallback implemented** (no in-Echo Settings row: release APK R8-renames settings composables; dashboard quick action added) |
| 5 | Echo Mix Beta optimization within module constraints | **Code constraints documented** (`docs/MIX_BETA_PROFILE.md`); device profiling pending |
| 6 | Release with verified signing | **Blocked** (missing original keystore) |

---

## Milestone 0 — Audit (complete)

Deliverables (all in `docs/`):

- `AUDIT.md` — target facts, R8 evidence, inventory, findings register, signing blocker, build
  baseline.
- `HOOK_ARCHITECTURE.md` — lifecycle, loaders, hook table, proxy contract, failure modes,
  diagnostics.
- `DSP_PIPELINE.md` — signal path, channel layouts, HRTF/room/limiter/head tracker/preview
  analysis, root causes.
- `UI_INTEGRATION.md` — dashboard navbar state machine and defects, Echo navbar/settings map,
  gesture and settings-entry design options.
- `PERFORMANCE_BASELINE.md` — verified local build baseline, static hot spots, thread
  inventory, measurement plan.
- `IMPLEMENTATION_PLAN.md` — this file.

Verified baseline: Gradle 8.13 + JDK 21 + SDK 36 `assembleDebug` succeeded on `28d7e74`
(7m 37s cold, APK 16,633,196 bytes, debug cert `CN=Android Debug`). CI uses Gradle 8.13/JDK 17.

Blockers carried forward:

1. Original release keystore for `dev.novacraft.echoplus` is not in the repo/workspace → no
   release can be signed until provided.
2. No Android device/emulator with Echo + LSPosed is attached to this environment → runtime
   behavior on the Xiaomi 12T Pro cannot be verified here.
3. The official 1.4.12 release APK R8-renames Media3 audio classes, `androidx.navigation`, and
   Echo's composables → only structural hooks or Activity-level hooks are viable.

---

## Milestone 1 — Spatial audio fixes

Goal: make the DSP mathematically consistent, allocation-free in steady state, and covered by
JVM tests, without changing Echo. Addresses D-1 … D-8 and the related smoothing/claim issues.

### 1.1 Test harness first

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

### 1.2 DSP fixes (in order)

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
   - Include redirected bass in the LFE feed when a discrete LFE channel exists (previously
     discarded), or make the control's behavior explicit and tested.
   - Keep `renderPassthrough` folding consistent with the same channel map.
3. **D-3 / limiter** (`OutputLimiter.kt`):
   - Implement true look-ahead gain from a sliding maximum over the look-ahead window so the
     reduction is in place before the peak reaches the delayed output; keep attack/release
     finite/smooth.
   - Preserve delay length regardless of enable state and keep `prime()` continuity.
   - Guarantee output peak ≤ ceiling by construction (with the final clamp as a safety net) and
     test it across sample rates and ceilings.
4. **D-4 / room** (`RoomSimulator.kt`):
   - Make room size/absorption/diffusion/early level audible and consistent without audio-thread
     allocations: either preallocate comb/allpass buffers to the maximum length and vary the
     active delay length on `retune`, or defer a rebuild to a safe swap point; document the
     chosen approach.
   - Feed/decay room lines deterministically when enabling mid-stream (no stale/empty tail
     surprise, no NaN/denormal growth).
   - Remove per-frame modulo where cheap (wrap index compare).
5. **D-5 / head tracker** (`HeadTracker.kt`):
   - Fix escaped `$` log strings (`:72`, `:83`, `:112`).
   - Set `activeMode` consistently when a sensor is unavailable (so settings poll retries) and
     log once, not every second; handle sensor disappearing/reappearing.
   - Preallocate `rotationMatrix`/`orientation` arrays; reuse them in `onSensorChanged`.
6. **D-6 / preview** (`PreviewEngine.kt`):
   - Preallocate chunk/output/spectrum-copy buffers; only copy params when changed; avoid
     per-chunk `SpatialParams.copy` when the effective params equal.
   - Keep the UI `spectrum()` contract safe (return stable buffer or copy only at edge).
7. **D-7/D-8 / telemetry and formats**:
   - Make latency reporting agree with actual delay in passthrough/processing/limiter-disabled
     states, or report raw values with clear fields.
   - Define unsupported-format behavior; stereo passthrough must be bit-exact (including float
     stereo without clamping in-range data); document mono/multichannel fold-down.
8. **Smoothing / claims**:
   - Either ramp HRTF strength/profile/distance, room size/absorption/diffusion/early level and
     limiter ceiling over 10 ms at block boundaries, or correct README/UI text so "every slider
     ramps" is true or removed. Prefer ramping scalar controls that can change mid-playback;
     layout/profile rebuilds are discrete and documented.
   - Dirty-check headphone EQ coefficients; only compute bands in use.
   - Skip running flat elevation biquads (no elevation or strength 0) in the per-frame loop if
     it preserves output bit-exactly (verify with tests).

### 1.3 Diagnostics and hook robustness (small, independent)

- Add proxy call counters in `AudioProcessorHandler` (configure/queueInput/flush counts, last
  format) and surface a `graph attach` / `proxy activity` line in `HookSelfTest` so the next
  device test proves whether the processor actually runs in Echo's chain (H-1/H-6).
- Fix `AudioGraphHooks` log message/status clarity if needed while touching diagnostics; do not
  expand scope into a full hook rewrite here.
- Resolve or at least align the settings-source comment/precedence ambiguity (H-7): choose one
  documented precedence and log it in self-test; do not write Echo prefs.

### 1.4 Exit criteria

- [ ] JVM tests for §1.1 pass locally via Gradle 8.13 (`testDebugUnitTest`).
- [ ] D-1…D-8 addressed or explicitly reclassified with evidence; no audio-thread allocations in
      steady-state spatial processing (code review + allocation test).
- [ ] `assembleDebug` succeeds; diff reviewed; no unrelated files changed.
- [ ] README/docs claims corrected to match implementation; on-device audio quality still marked
      unverified until device run.
- [ ] Commit(s) grouped logically, tree clean, branch pushed.

Verification note: audio output quality, latency, clicks on the Xiaomi 12T Pro with Soundcore
Q20 cannot be verified in this environment and must be listed as pending device testing in the
Milestone 1 report.

---

## Milestone 2 — Dashboard liquid-glass navbar bubble fixes

Goal: fix the bubble in the module's own `LiquidGlassNavBar` (U-1, U-2, U-3, U-5) and make the
interaction testable. This does **not** put a navbar inside Echo; that is Milestone 3.

### Steps

1. Extract geometry (`indexAt`, clamping, center calculation, hit testing) into a pure Kotlin
   helper (`NavGeometry`) and unit-test edges, item widths, and scaled bounds.
2. Fix U-1: initial bubble position snaps to the selected tab once width is known (no fly-in
   from x=0); remove or correctly compute the inactive palette flag (U-1b).
3. Fix U-2 drag/long-press state machine:
   - start a long-press bubble at the finger's clamped x (not the tab centre or an in-flight
     animation);
   - single source of truth for indicator position while dragging; no snap/animate race on
     release; settle to the newly selected tab;
   - keep selected icon highlighted while dragging; highlight hovered tab; preview target;
   - clamp hit testing to the bar interior; ignore downs outside the bar; verify `barLift`
     scale coordinate behavior with a Compose UI test or on-device;
   - consume/reject multi-touch and pointer cancellation cleanly.
4. Accessibility: add `selectable` semantics/role/stateDescription and content descriptions for
   the five items; keep the drag gesture additive.
5. State: `rememberSaveable` for `dest` and preview state; make the 1.5 s refresh explicit or
   lighter (prefs change listener or user-action driven) without breaking live config updates.
6. Copy: update `NavbarScreen` text (preview vs real dashboard bar, Echo integration status) and
   `Dashboard` feature claims to be accurate.
7. Add Compose UI tests if an emulator is available; otherwise write pure tests for geometry and
   document that visual/interaction verification on device is pending.

### Exit criteria

- [ ] Geometry tests pass; bubble initial frame, long-press, drag, release, and edge cases are
      fixed in code.
- [ ] `assembleDebug` succeeds; README/UI wording matches reality.
- [ ] On-device visual verification (or honest "not yet verified on device" note) in report.

---

## Milestone 3 — Gestures integrated with Echo's navbar

Goal: make the existing gesture settings (double/triple tap, long-press if kept) work with
Echo's own navbar on the release APK, without adding another navbar or touching Echo's code.
Addresses H-1, H-2, and the design in `UI_INTEGRATION.md` §3.

### Step 0 — Timeboxed spike

- Confirm on device what the self-test says about the current nav hook (expected skipped) and
  capture Echo's layout metrics: classic bottom bar vs `UseFloatingNavBar` (default false),
  bar height, insets, rail/tablet behavior, PiP/split-screen.
- Evaluate whether the navigation implementation can be found structurally in the loaded
  classes on the device (cheap read-only scan) to see if an option A hook is realistic. Timebox
  this; default to option B (touch-zone recognizer) from the audit.

### Implementation (default: guarded touch-zone recognizer)

1. Replace the dead `NavigationHooks` name-based path dependency with a `NavGestureController`
   owned by `HookManager`:
   - installed only when `masterEnabled && gesturesEnabled`;
   - hooks `Activity.dispatchTouchEvent` (or Echo's Compose root view dispatch) and only acts
     when the activity is Echo's `MainActivity`;
   - inspects single-pointer `DOWN`/`UP`/`CANCEL` in the navbar strip only; rejects long
     presses/drags/multi-touch/outside regions; never consumes the first tap;
   - resolves item slots from x using geometry that matches Echo's bar (including floating bar
     margins/round shape); handles width/insets from the window rather than hard-coded pixels;
   - counts repeated taps on the same slot within 340 ms; runs the configured double/triple
     action and consumes the repeated tap only if the action executed;
   - guards against player sheet expanded, dialogs, non-main routes, split-screen/PiP, and
     Echo not foreground.
2. Action support matrix (only advertise what works):
   - player actions (`PLAY_PAUSE`, `NEXT`, `PREVIOUS`, `SHUFFLE`): via captured host player if
     present; if no player captured, action returns handled=false and lets Echo process the tap;
   - `SPATIAL_TOGGLE`: toggles spatial; persist or expose the override in the dashboard so
     state is visible and survives restarts (fix H-4), or explicitly make it temporary and show
     it as such;
   - route actions (`HOME`, `LIBRARY`, `SEARCH`, `PODCAST`, `LISTEN_TOGETHER`): only if a
     reliable mechanism is verified (e.g. guarded synthesized tap on the target navbar slot,
     with recursion guard); otherwise mark as unavailable in the UI instead of failing silently;
   - `OPEN_PLAYER`, `SCROLL_TOP`, `QUEUE`: implement only with a verified safe hook; otherwise
     remove from selectable actions or label as not available on this Echo version;
   - `OFF` semantics and `gestureLongPress`: implement clearly or remove dead pref usage;
     document what `OFF` does on repeated taps.
3. Settings/reporting: self-test reports gesture controller installed/enabled/reason, last
   recognized tap sequence and last action result; `EchoPlusSettings` 1 s poll enables/disables
   the controller without restarting Echo.
4. UI copy: update Home switch subtitle and any gesture settings labels to describe actual
   verified behavior; keep "unverified on your device" honesty until device run.
5. Device verification protocol (must be executed before claiming success):
   - single taps and scrolling unchanged on Home/Library/Search/Podcasts/Listen Together;
   - double/triple tap on each tab runs configured action; repeated tap on the currently
     selected tab works (the case the old `navigate` hook could not see);
   - both classic bottom bar and floating navbar (if user uses it) behave; keyboard/accessibility
     unaffected;
   - toggling gestures off restores stock behavior immediately; force-stop/restart, rotation,
     player sheet open/close, PiP no crashes;
   - logcat has no exceptions from the hook.

### Exit criteria

- [ ] Controller implemented with kill switch and guardrails; self-test diagnostics included.
- [ ] JVM tests for tap-sequence state machine (pure class) pass; build succeeds.
- [ ] On-device verification results recorded (or explicitly reported as not run here).
- [ ] No gesture claims for unsupported actions; README/UI updated.

---

## Milestone 4 — "Show in Echo Music" settings entry

Goal: add one discoverable entry for Echo Music Plus inside Echo's Settings, opening the existing
dashboard, without duplicating settings or touching Echo's prefs. Addresses H-3 and
`UI_INTEGRATION.md` §4.

### Step 0 — Spike and decision

- Try the least invasive viable anchor on the release APK:
  1. **Overlay entry inside Echo's window:** hook `MainActivity` lifecycle/`onResume`, attach
     one small Compose-free view (`TextView`/image button styled as an Echo settings row) only
     when the settings surface can be identified safely. Detection of "settings visible" is the
     hard part (no `androidx.navigation` names; nav bar hidden on settings routes). Explore
     whether activity window insets/focus or Compose semantics/accessibility events can give a
     reliable signal on device; if not reliable, do not ship a flickering/incorrect overlay.
  2. **Structural Compose hook:** timeboxed investigation of whether the compiled settings
     composable can be located and augmented; expected to be brittle, do not rely on it.
  3. **Fallback:** if (1)/(2) cannot be made safe and reliable, ship the entry from the
     dashboard side (Home quick action "Open Echo Music", already planned wording "Show in Echo
     Music" for opening Echo) and report the in-Echo settings row as blocked by Echo's closed,
     R8-obfuscated Compose UI. Do not fake an entry that does not appear in Echo Settings.
- Whichever approach is chosen: single entry, opens `dev.novacraft.echoplus` dashboard via
  explicit intent (`FLAG_ACTIVITY_NEW_TASK`), no writes to Echo prefs, gated by master switch,
  no-op for unsupported Echo versions, never intercepts touches outside its bounds, robust to
  activity recreation.

### Steps

1. Implement the approved anchor in a new small hook file (optional, fails independently,
   logged in self-test).
2. Add a "Show in Echo Music" quick action in the dashboard if not already present, so the
   round trip is discoverable even if Echo-side entry is pending.
3. Update self-test report with entry installed/visible state; update README feature list
   honestly.
4. Device verification: entry appears once in Echo Settings (if in-Echo path), opens dashboard,
   does not appear on player/full-screen/other routes, toggling module off restores stock
   settings UI, no crashes.

### Exit criteria

- [ ] One entry implemented and tested (or blocker reported with evidence if Echo-side entry is
      not feasible safely).
- [ ] Build green; README/UI accurate; device verification recorded or pending explicitly.

---

## Milestone 5 — Echo Mix Beta optimization (module-scoped)

Goal: ensure Echo Music Plus does not degrade Echo Mix Beta and produce a measured diagnosis of
Echo's mix path, within the constraint that Echo's source/APK is not modified from this repo.
The code-constraints summary and upstream patch proposal live in
[docs/MIX_BETA_PROFILE.md](MIX_BETA_PROFILE.md).

### Steps

1. **Module-side non-interference (code):**
   - guarantee the injected processor is allocation-free and lock-free in steady state
     (Milestone 1 exit criteria);
   - avoid adding logs or monitoring on the audio path; any optional mix telemetry must be
     low-frequency and off by default;
   - confirm passthrough cost is minimal and there is no added buffer copy beyond contract.
2. **Observability without host changes:**
   - document how to collect Perfetto/`dumpsys media.audio_flinger`/GC/logcat while Mix Beta is
     active; add a diagnostics checklist in `docs/` (no Echo modifications);
   - if a safe structural hook point can observe Echo mix state/format without interfering, add
     it as opt-in diagnostic only; it must fail independently. Do not hook R8-renamed mix classes
     by name (they are absent from `packages.txt`).
3. **Device profiling protocol (from PERFORMANCE_BASELINE §5.5):**
   - stock Echo vs module (spatial off) vs module (spatial on), Mix Beta on/off;
   - record audio-thread CPU, GC, underruns, blocked reasons (synchronized(engine) contention),
     memory;
   - summarize host-side hot spots found in `MixAudioSink`/`MixEngine`/`Resampler` with source
     references and quantify which matter.
4. **Upstream patch proposal (not applied here):** prepare a source-level description (or patch
   file under `docs/` only) for Echo maintainers if host-side allocations/locks are confirmed,
   e.g. reusable buffers and moving `synchronized(engine)` off the audio critical path. Applying
   it to Echo requires the user's explicit approval outside this repo's constraints.

### Exit criteria

- [ ] Module hot path proven allocation-free/lock-free by tests/code review.
- [ ] Profiling protocol and report template committed; on-device results recorded if a device
      run is possible, otherwise explicitly listed as pending.
- [ ] No Echo source/APK modified; no unverified performance claims.

---

## Milestone 6 — Release with verified signing (blocked)

**Current blocker (must be resolved by the user):** the original keystore/certificate for
`dev.novacraft.echoplus` is not in the repo/workspace, and the installed app's signing
certificate was not available for comparison. No key will be generated.

Required from the user (outside source control, e.g. environment variables or local properties
that are git-ignored):

- existing keystore file (or secure path) for Echo Music Plus;
- keystore alias, store password, key password;
- confirmation of the `applicationId` (`dev.novacraft.echoplus`) and the installed APK's
  certificate (e.g. `adb shell dumpsys package dev.novacraft.echoplus | grep -A3 signatures`
  or `apksigner verify --print-certs` output) so update compatibility can be checked.

Release steps once unblocked:

1. Wire `signingConfigs` in `app/build.gradle.kts` reading credentials from environment
   variables/ignored local properties (no secrets or keystore in git); do not change
   `applicationId`; bump `versionCode`/`versionName` appropriately.
2. Build `assembleRelease` with Gradle 8.13 (CI currently only assembles debug; add a release
   job or local signed build path that uses the keystore secrets and **never** publishes a
   debug-signed APK as the release asset).
3. Verify: `apksigner verify --print-certs` shows the original cert SHA-256; package id,
   `versionCode`, `versionName` match expectations; `adb install -r` over an existing
   compatible signed install (or confirm signature match) proves update compatibility.
4. Run final regression: JVM tests, debug assemble, self-test on device if available, read
   README/claims, ensure release notes only state verified behavior.
5. Commit (no artifacts/secrets), tag per project convention, push, publish artifacts and checksums.
   If original key remains inaccessible: **stop** and report the blocker; debug builds may
   continue for development but must not be called releases or update-compatible.

### Exit criteria

- [ ] Original keystore used; cert/package/versionCode verified; update compatibility checked.
- [ ] Release built and tested with evidence; clean tree; no secrets committed.
- [ ] Release notes accurately separate verified vs unverified items.

---

## Cross-milestone risk register

| Risk | Impact | Mitigation |
| --- | --- | --- |
| Release APK R8 changes hook targets | Audio graph attach / player capture / gestures may fail on device | Structural matching with diagnostics; fail independently; self-test proves proxy activity; do not hard-code missing class names; verify on device every milestone. |
| No device in this environment | Runtime behavior, audio quality, UI visuals, gestures unverified | Keep code-level tests, report unverified items explicitly, provide device verification checklists; never claim tested on phone. |
| Audio-thread allocation/locking via reflection proxy | GC/underruns in Echo playback | Allocation-free hot path tests; no blocking calls; no logs in audio path; profile on device. |
| Gesture touch-zone hook interferes with Echo UI | Broken scrolling/taps, crashes | Strict bounding to navbar strip, single-pointer tap only, master/gesture switches, recursion guards, kill switch, device testing on classic + floating bar + PiP. |
| Settings entry cannot be injected cleanly into R8 Compose settings | Requirement not met or fragile overlay | Timeboxed spike, prefer safe overlay only with reliable visibility detection; fallback + honest blocker report rather than fake/broken entry. |
| Mix Beta optimization limited to host code we may not modify | Performance issue cannot be fully fixed here | Module-side non-interference + measured diagnosis + upstream patch proposal only with approval. |
| Signing key unavailable | No releasable build; debug APK not update-compatible | Stop release, request keystore via secure channel, never auto-generate, never publish debug as release. |
| Echo version drift (future updates) | Hooks break | Keep hooks optional and version-aware; self-test reports missing targets; maintain per-version notes. |

---

## Commit plan

- Milestone 0: one commit adding the six `docs/*.md` files, no source changes.
- Each later milestone: small commits per logical change (tests first where practical, then
  implementation, then docs/claims), with descriptive messages, built and tested before moving
  on; push `dev/0.8.0` at checkpoints after reviewing `git status`/`git diff`. Never force-push,
  reset, or commit `app/build` output or secrets.
