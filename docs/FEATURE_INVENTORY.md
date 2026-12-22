# Feature Inventory - Echo Music Plus

Honest status of every subsystem, using the master prompt's vocabulary:

**Complete and verified** · **Implemented but unverified** · **Partially implemented** ·
**UI only** · **Disconnected** · **Broken** · **Obsolete**

"Verified" here means JVM-tested and build-tested. Nothing is verified on a device
(no Xiaomi 12T Pro attached to the development environment), so every runtime row is
"unverified on device".

| Feature | UI exists | Implementation exists | Connected to live engine | Verified |
| --- | --- | --- | --- | --- |
| Spatial audio (binaural renderer) | Yes (Sound tab) | Yes (`SpatialAudioProcessor.kt`) | Yes, via injected audio proxy | JVM-tested; **unverified on device** |
| HRTF - estimated model | Yes (profile picker) | Yes (`Hrtf.kt`, 5 profiles) | Yes | JVM-tested; unverified on device |
| HRTF - measured (SOFA) | No | Prototype only (`MeasuredHrtf.kt`) | **No** - `measuredHrtfProfile` is always null | Not verified |
| Native binaural convolver | No | Yes (`cpp/echo_binaural.cpp`, JNI) | **No** - not yet called from the render loop | Build-tested only |
| Virtual speakers (stereo/5.1.4/7.1.4) | Yes | Yes (`Layout.kt`) | Yes | JVM-tested (routing, contracts) |
| Headphone correction | Yes (profile + strength) | Yes (RBJ peaking EQ) | Yes (params) | JVM-tested; unverified on device |
| Room simulation | Yes | Yes (`RoomSimulator.kt`) | Yes (params) | JVM-tested; unverified on device |
| Bass management | Yes (redirect switch) | Yes (Linkwitz-Riley, `BassManagement.kt`) | Yes | JVM-tested |
| Head tracking | Yes (backend + reference mode) | Yes (`HeadTracker.kt`: sensor class + state) | Yes (`HookManager`, tracking loop) | Unit-tested logic; sensors **unverified on device** |
| Output limiter | Yes | Yes (`OutputLimiter.kt`) | Yes | JVM-tested |
| Audio preview (Sound tab) | Yes | Yes (`PreviewEngine.kt`) | **Partially** - preview path is separate from live playback | JVM-tested |
| Live settings (no restart) | n/a | Yes (remote preferences) | Yes | Unverified on device |
| Navbar gestures in Echo | Yes (Navbar tab) | Yes (touch-zone recognizer) | Yes, via hooks | JVM-tested; **unverified on device** |
| Bubble inside Echo's navbar | No | **No** - only the module's own navbar preview | No | Not implemented |
| Profiles / presets | Yes | Yes (`SoundPresets.kt`) | Yes | JVM-tested |
| Processing modes (Native/Enhanced/Room) | Yes | Yes (`HookManager.applySettings`) | Yes | JVM-tested mapping; unverified on device |
| Runtime diagnostics (`AudioRuntimeStatus`) | Log line | Yes | Yes | JVM-tested |
| Release signing | n/a | Yes (outside repo) | n/a | Certificate verified with apksigner |

## Known limits

- Echo 1.4.12 is R8-obfuscated; hooks use structural discovery and must fail independently.
- Measured HRTF profiles are synthetic prototypes and are **never** applied by default.
- The native convolver is compiled for arm64-v8a and packaged, but the render loop does
  not call it yet.
- Perceptual sound quality can only be verified by listening on the target device.
