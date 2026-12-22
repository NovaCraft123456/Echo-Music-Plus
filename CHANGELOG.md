# Changelog

## 0.9.4 (2026-12-22)

### Fixed
- **Bass redirect duplicated low-frequency energy**: it added a low-passed copy of the bed on
  top of the untouched full-range signal. It now uses a complementary 4th-order Linkwitz-Riley
  crossover (`audio/BassManagement.kt`): the low band is moved into the LFE path and subtracted
  from the bed, so lows are not counted twice and there is no phase discontinuity at the split.
  Covered by `BassManagementTest` (band selection, all-pass recombination, stability).
- **Measured-HRTF FIR convolution mask bug**: the circular-buffer wrap mask was derived from the
  tap count (assuming a power of two). Real measured filters are e.g. 34 taps long, which produced
  wrong indexing and could read out of bounds. The mask now comes from the ring-buffer length.
- **Double distance gain** in `updateBinauralWithMeasuredHrtf`: the pan base already includes the
  distance gain, and it was multiplied in a second time, skewing the level of the binaural gains.

### Not included (still open)
- Real SOFA HRTF loading (libmysofa / obr native integration).
- Full Liquid Glass UI redesign and navbar overhaul.
- Device-verified audio path validation (needs the Xiaomi 12T Pro).

### Verification
- JVM unit tests pass; debug and signed release APKs build with Gradle 8.13 / JDK 21.

## 0.9.3 (2026-12-22)

### Added
- **Processing mode** switch (Sound tab): `Echo Native` (bit-exact passthrough - Plus adds nothing),
  `Echo Enhanced` (level protection + headphone correction, no spatial cues or room), and
  `Plus Virtual Room` (full binaural renderer). Wired through prefs -> module settings -> DSP.
- Header redesign: the eyebrow is now a glass chip, and a gradient rule underlines the title block.

### Notes
- If the spatial sound seems worse than plain Echo playback, selecting **Echo Native** gives a
  guaranteed clean signal, and **Enhanced** adds only protection.

### Verification
- 78 JVM unit tests pass; debug and signed release APKs build with Gradle 8.13 / JDK 21.
- Subjective sound quality remains unverified on device.

## 0.9.2 (2026-12-22)

### Added
- Liquid Glass **design-token system** (`ui/theme/LiquidGlass.kt`): spacing scale, radii, glass
  elevation levels (inset / card / elevated), motion constants, reusable `liquidGlass` modifier and
  an animation-scale check that respects the system "remove animations" setting.
- Cards now use the layered glass surface with a bottom inner shade in addition to the top
  specular highlight.

### Fixed
- **Headphone peaking EQ used incorrect coefficients.** Replaced with the RBJ Audio EQ
  Cookbook peaking biquad (proper `A = 10^(gain/40)`, `alpha = sin(w0)/(2Q)`), so correction
  bands now actually shape the intended frequencies instead of arbitrary coloration.

### Verification
- 78 JVM unit tests pass; debug and signed release APKs build with Gradle 8.13 / JDK 21.
- Runtime sound quality remains unverified on device.

## 0.9.1 (2026-12-22)

### Added
- **Spatial Room screen** (new "Room" tab): a top-down polar map drawn from the real
  `SpeakerLayout` definitions (bed, height and LFE speakers), plus layout selection, room
  simulation toggle, room size / wet level / listener distance controls and a live
  configuration summary.
- **Reference mode control** in the Head tracking card: world-locked vs head-locked.

### Verification
- 78 JVM unit tests pass; debug and signed release APKs build with Gradle 8.13 / JDK 21.

## 0.9.0 (2026-12-22)

### Added
- Head-tracking **world-locked / head-locked** modes (`ep_tracking_mode`: `world` | `head`), wired through
  `PrefsSchema` -> `ModuleSettings` -> `SpatialParams` -> `HookManager` / tracking loop.
- Yaw smoothing and a 0.5 degree dead zone in `HeadTracker` to suppress sensor jitter.
- New persistent release signing identity (0.9.0). Keystore and credentials are stored outside the
  repository in `E:\tools\AndroidBuild\keystore\` (see `docs/RELEASE_SIGNING.md`).
- Signed release APK published as `v0.9.0`.

### Fixed
- `SpatialAudioProcessor.rebuild()` was syntactically corrupted; restored.
- `BinauralSpeaker` now has the referenced `measuredHrtfProfile` field and public
  `setElevationCue` / `clearElevationCue` API.
- Implemented the missing `HeadTracker` class (rotation-vector sensor; `TYPE_HEAD_TRACKER` on API 33+;
  reports unavailability honestly and never crashes the host).
- `MeasuredHrtf` / `HeadphoneProfiles` / `HeadTrackerState` compile errors (missing imports, undefined
  `Tuple4`, invalid `when`, missing return).
- XML resource errors: typed resources for colors/dimens/integers, valid animation attributes,
  removed styles whose parents were not available.

### Status / not included in this build
- Full Liquid Glass UI redesign and screen-by-screen navigation: not implemented.
- Bubble integration inside Echo's original navbar: not implemented.
- Live "Show in Echo Music" settings row: not implemented (fallback quick action only).
- Mix Beta optimization: documented only; no device profiling possible in this environment.
- Runtime behaviour on the Xiaomi 12T Pro: **unverified on device**.

### Verification
- 78 JVM unit tests pass.
- Debug and signed release APKs build with Gradle 8.13 / JDK 21 / Android SDK 36.
