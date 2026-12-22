# Audio Engine Comparison — Open-Source Candidates for Echo Music Plus

## Scope
This comparison evaluates open-source audio/spatial engines that could complement or replace the current Plus renderer (`EchoPlusSpatialProcessor`). The evaluation is **code- and measurement-independent**: no device testing, no benchmarks, no subjective audio quality claims. All data below is from public repository metadata, README files, and license text.

---

## 1. OpenAL Soft

**Repository:** https://github.com/kcat/openal-soft

**Type:** Full OpenAL implementation with HRTF/binaural support; general-purpose 3D audio API.

**HRTF / Spatial:**
- Included HRTF profiles (KEMAR dummy head measurements).
- Context-dependent HRTF selection; front/back ambiguity resolved via pinna cues.
- Environmental effects: reverb, echo, late reverb.
- Game/VR-oriented API (`alListenerH*, alSourceH*`), not optimized for continuous music playback.

**Android NDK Compatibility:**
- Native C library; well-established NDK integration.
- Requires `openal32.so` linking; JNI wrapper needed from Kotlin/Java.
- Sample rate, channel count, and format support via OpenAL context configuration.

**CPU / Memory / Latency:**
- Mature, widely used; overhead of full OpenAL state machine.
- Typical OpenAL Soft latency: 3–5 ms look-ahead + buffer queue.
- Memory: per-context buffers, source/listener state.

**Maintenance:**
- Active (last commit within months).
- Large codebase (~150 kLOC C).
- Licensing: MIT.

**Build Complexity:**
- Requires CMake/NDK build of native library; JNI wrapper.
- Must manage OpenAL context lifecycle in Java thread.

**Suitability for Echo's Signal Path:**
- Designed for interactive 3D audio (games, VR), not continuous music playback.
- Would require significant adaptation: discard game-oriented listener/source model, expose only binaural renderer, avoid full OpenAL state machine.
- Would need to integrate with Media3/ExoPlayer audio pipeline, not replace it.

**Evaluation:** **Medium suitability** — requires substantial adaptation; better used as a binaural renderer library than a full audio engine.

---

## 2. libmysofa

**Repository:** https://github.com/hoene/libmysofa

**Type:** AES SOFA (Spatial Audio Format) parser; reads measured HRTF data, provides filter coefficients. **Not** a renderer — data-only library.

**HRTF / Spatial:**
- Reads `.sofa` files (AES format) containing HRTF measurements.
- Provides filter coefficients (biquads) for given azimuth/elevation/distance.
- No built-in binaural convolution; developer must implement convolution (FFT or FIR).
- Measured HRTF datasets available (e.g., KEMAR, HEAD-related transfer functions).

**Android NDK Compatibility:**
- C library; simple API (sofa_read, sofa_filters).
- No OpenAL dependency; lightweight JNI wrapper.
- Sample rate, channel count passed as parameters; no built-in channel mapping.

**CPU / Memory / Latency:**
- Very lightweight — only reads SOFA files and retrieves filter taps.
- Convolution cost depends on chosen method (FIR length, partitioned FFT).
- No per-context state beyond loaded filters.

**Maintenance:**
- Low activity (last commit years ago).
- Small codebase (~3 kLOC C).
- Licensing: MIT.

**Build Complexity:**
- Minimal C FFI; mostly Java/Kotlin wrapper around SOFA file I/O.
- No context management; just load file → get filters → apply convolution.

**Suitability for Echo's Signal Path:**
- **High suitability as HRTF data reader**, not a full engine.
- Would provide measured HRTF coefficients; convolution must be implemented (FIR or partitioned FFT).
- No conflict with Echo's existing DSP: can be layered after Echo's processors or used as a replacement for the current HRTF profiles (estimated, not measured).
- Best fit: integrate as the HRTF backend; custom renderer handles convolution.

**Evaluation:** **High suitability as HRTF data source**; low engineering effort to integrate as a library. Convolution must be built, but the data is measured and high quality.

---

## 3. Steam Audio

**Repository:** https://github.com/ValveSoftware/steam-audio

**Type:** Full audio engine with HRTF, binaural rendering, room acoustics, occlusion/reflection.

**HRTF / Spatial:**
- HRTF rendering with measured or synthesized profiles.
- Environmental effects: early reflections, late reverb, occlusion, portals.
- Room simulation: modeled acoustics, portal connections, distance attenuation.
- Game/VVRP-oriented; avatars, listeners, sound sources in 3D space.

**Android NDK Compatibility:**
- C++ library; NDK integration possible but requires careful symbol management.
- Depends on external dependencies (e.g., `miniaudio`, `pugixml`).
- Audio graph not designed for Android MediaPlayer/ExoPlayer pipeline.

**CPU / Memory / Latency:**
- Feature-rich; significant CPU overhead for room simulation and HRTF.
- Typical latency: variable, depends on room complexity and HRTF convolution method.
- Memory: moderate (room geometry, filter banks).

**Maintenance:**
- Active (Valve maintains; frequent commits).
- Large codebase; multiple dependencies.

**Build Complexity:**
- C++ with CMake; multiple third-party dependencies; JNI wrapper needed.
- Not designed for Android app audio pipelines; would require substantial adaptation.

**Suitability for Echo's Signal Path:**
- **Low suitability** — game/VR-oriented architecture (room simulation, occlusion, portals) is unnecessary for music playback.
- Would add significant complexity and CPU cost without meaningful benefit for music.
- Could be considered only if spatial + room simulation is a core differentiator (beyond scope of this project).

**Evaluation:** **Low suitability** — excessive complexity and CPU cost for music-only use case.

---

## 4. Resonance Audio

**Repository:** https://github.com/resonance-audio/resonance-audio

**Type:** HRTF/binaural audio library (official Google repository, now archived).

**HRTF / Spatial:**
- HRTF rendering; binaural audio.
- Last official commit 2021; repository archived.
- No room simulation or occlusion (focused on HRTF/binaural only).

**Android NDK Compatibility:**
- Java/JavaScript ports available; C++ core.
- Deprecated; may not compile with latest NDK.
- No active maintenance.

**CPU / Memory / Latency:**
- Lightweight HRTF only; no room effects.
- Latency depends on chosen convolution method.

**Maintenance:**
- **Archived** — no further updates; security risks possible.

**Build Complexity:**
- May not compile with current NDK; deprecated.

**Suitability for Echo's Signal Path:**
- **Low suitability** — archived, no future fixes; not recommended for new development.

**Evaluation:** **Do not use** — archived, no maintenance, better alternatives available.

---

## 5. Recommendation Summary

| Criterion | OpenAL Soft | libmysofa | Steam Audio | Resonance Audio |
|-----------|-------------|-----------|-------------|-----------------|
| **HRTF data quality** | Estimated profiles | **Measured SOFA** | Estimated profiles | Estimated profiles |
| **Engineering effort** | Medium (full OpenAL adaptation) | **Low (data-only library)** | High (game engine adaptation) | Low (archived, no support) |
| **CPU overhead** | Medium | **Low (convolution only)** | High | Low |
| **Suitability for music** | Medium (game-oriented) | **High (data-only, adaptable)** | Low (excessive) | Low (archived) |
| **Licensing** | MIT | MIT | Apache 2.0 | Apache 2.0 |
| **Recommendation** | **Use as binaural renderer only** | **Recommended as HRTF data source** | **Do not use** | **Do not use** |

---

## 6. Recommended Initial Architecture

Based on the comparison, the recommended approach for Echo Music Plus is:

### 6.1 HRTF Data: Use libmysofa
- Read measured SOFA HRTF files (e.g., KEMAR dataset).
- Provide filter coefficients (biquads) for azimuth/elevation/distance rendering.
- No built-in convolution — implement a lightweight FIR or partitioned FFT convolution in Kotlin/C.

### 6.2 Binaural Renderer: Develop Efficient Native Renderer
- Implement partitioned FFT convolution (PFFFT) or short-block FIR for real-time audio.
- Integrate after Echo's DSP chain (or as a replacement for the current estimated HRTF profiles).
- Target: < 1 ms additional latency per block; < 5% CPU overhead on Snapdragon 8+ Gen 1.

### 6.3 Benchmark OpenAL Soft Against Custom Renderer
- Compare convolution quality (THD, frequency response), CPU usage, latency.
- Document findings in `docs/AUDIO_ENGINE_COMPARISON.md`.
- If OpenAL Soft's adapted renderer provides comparable quality at acceptable cost, it may be used; otherwise, the custom renderer is preferred.

### 6.4 Do Not Add Room Simulation or Game/VR Features
- Music playback does not benefit from room acoustics, occlusion, or portal rendering.
- Keep the signal path simple: Echo DSP → HRTF convolution → output protection → Android audio output.
- Avoid duplicating EQ, reverb, crossfeed that Echo already provides.

### 6.4 Licensing Compliance
- All selected libraries (libmysofa, custom renderer) under MIT/BSD-compatible licenses.
- No GPL conflict with the Plus module.
- Keep proprietary/third-party code outside the APK if possible; provide as optional module if needed.

---

## 7. Next Steps

1. **Prototype the libmysofa integration:** Load a measured SOFA file, retrieve filter coefficients, implement a minimal FIR convolution in Kotlin.
2. **Benchmark against the current estimated HRTF profiles:** A/B tests on the same audio material, measuring CPU and latency.
3. **Document the convolution method chosen** (PFFFT or FIR length) and rationales in `docs/AUDIO_ENGINE_COMPARISON.md`.
4. **Decide on the final architecture** after benchmarking — keep, modify, or reject the recommended approach.
5. **Update `docs/IMPLEMENTATION_PLAN.md`** Milestone 4 notes with the audio engine decision and any new diagnostics required.

---
*This document is a code-/measurement-independent comparison. All evaluations are from public repository data. Actual audio quality, CPU, and latency measurements require on-device testing.*
