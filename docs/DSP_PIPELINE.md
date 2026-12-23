# DSP Pipeline — EchoPlusSpatialProcessor

Scope: `app/src/main/kotlin/dev/novacraft/echoplus/audio/` (SpatialAudioProcessor, Layout, Hrtf,
RoomSimulator, OutputLimiter, Biquad, HeadTracker, PreviewEngine, SpectrumAnalyzer, TestSignals)
and how it is driven from `hooks/AudioChainHooks.kt`. Everything here is derived from reading the
source; no audio measurement has been performed (no device available).

---

## 1. Contract with the host (Media3 `AudioProcessor`)

`EchoPlusSpatialProcessor` (`SpatialAudioProcessor.kt:84`) is plain Kotlin with no Media3 imports.
It is exposed to Echo's player via `java.lang.reflect.Proxy` over the host's `AudioProcessor`
interface (`AudioChainHooks.kt:333-368,389-626`). The proxy maps host calls by method descriptor
and call order (see [HOOK_ARCHITECTURE.md](HOOK_ARCHITECTURE.md) §3.3):

| Host call | Processor method | Notes |
| --- | --- | --- |
| `configure(AudioFormat) -> AudioFormat` | `configure(rate, channels, encoding)` | returns `intArrayOf(rate, outChannels, encoding)` |
| `queueInput(ByteBuffer)` | `queueInput(buffer)` | consumes input, fills `outputBuffer` |
| `getOutput()` | `getOutput()` | returns current `outputBuffer` |
| `isActive()` / `isEnded()` | `isActive()` / `isEnded()` | `active` set in `configure`; `inputEnded` via `queueEndOfStream` |
| `flush()` / `reset()` | `flush()` / `reset()` | clear DSP state / fully disable |
| `queueEndOfStream()` | `queueEndOfStream()` | sets `inputEnded = true` |
| `getDurationAfterProcessorApplied(long)` | passthrough | returns argument unchanged |

### 1.1 `configure(sampleRateHz, channels, pcmEncoding)` (:174-211)

- Resets telemetry fields.
- Supported: `ENCODING_PCM_16BIT (2)` or `ENCODING_PCM_FLOAT (4)`, 1–8 input channels,
  `sampleRate > 0`.
- Unsupported: sets `active = false` and returns the input format unchanged; `queueInput` then
  copies stereo bytes raw, or drops non-stereo input (:376-384).
- Supported: sets `active = true`, always returns **stereo** output, calls `prepare(params)`.
  The stage deliberately stays active even when spatial is off/bypass so toggles are live
  without a new `configure()` (:200-202).
- `prepare(p)` (:213-231): computes ramp length `sampleRate/100` (10 ms, min 16 samples), resets
  `wetMix`, calls `rebuild(p)`, `room.prepare(...)`, `limiter.prepare(sr, ceiling)`,
  `applyHeadphoneEq(p)`, bass-redirect one-pole coefficient for 120 Hz, zeroes bass states, snaps
  all smoothers to current targets (`snapSmoothers`), resets telemetry latency, stores
  `lastParams = p`.
- `rebuild(p)` (:233-260): stores `preparedLayout`, `preparedHrtf`, `preparedSampleRate`, creates
  a new `SpeakerDecoder(layout, sampleRate)`, creates `BinauralSpeaker` per virtual speaker and
  calls `update(profile, sampleRate, appliedYaw = headYawDeg, strength)`, calls
  `updateOutputNorm(p)`, allocates `delayLines = Array(binaural.size) { FloatArray(512) }`,
  `shadowStateL/R`, `writeIndex = 0`.

### 1.2 `queueInput(inputBuffer)` (:361-396)

```
bytesPerSample = if FLOAT 4 else 2
frameBytes = bytesPerSample * inputChannels
if remaining <= 0 -> empty output
if !active -> copy raw if stereo, else consume+empty
if remaining < frameBytes -> droppedFrames++, consume+empty
frames = remaining / frameBytes
p = params   // volatile reference, read once
if (!p.enabled || p.bypass) -> renderPassthrough(inputBuffer, frames, bytesPerSample, bypass = true); return
ensureCapacity(...); readFrameChannels(...); render(frames, p); writeOutput(...)
```

Note: the passthrough branch passes `bypass = true` regardless of whether the reason is
`enabled=false` or `bypass=true`, so telemetry `bypassActive` is true for both "spatial off" and
"spatial bypassed".

### 1.3 Passthrough (`renderPassthrough`, :633-749)

Purpose: when spatial is off or bypassed, output stereo PCM without wet DSP.

- `ensureOutput(frames * 2 * bytesPerSample)`, `wetMix = 0f`.
- Stereo:
  - PCM16 / 2ch: exact sample copy (`loS = flS; roS = frS`); `fl/fr` normalized and pushed to the
    limiter delay line (`pushDry` → `limiter.prime`) so a later switch to processing has warm
    delay lines.
  - FLOAT / 2ch: copy of floats; scope clamp is applied? `lo = l.coerceIn(-1f, 1f)` is used for
    the FLOAT path even for 2ch (unlike PCM16 exact copy) — values outside ±1 are clamped in the
    float passthrough path. Minor.
  - 1ch: duplicated to L/R (PCM16: `loS = flS` exact; FLOAT: clamp).
  - 3ch: `L + 0.7071*C`, `R + 0.7071*C` (LFE absent).
  - 4ch: `L + 0.7071*ch2`, `R + 0.7071*ch3` (surround treated as ch2/ch3).
  - 5ch: `L + 0.7071*(C + ch3)`, `R + 0.7071*(C + ch4)`.
  - >=6ch: `L + 0.7071*(C + ch4)`, `R + 0.7071*(C + ch5)`; if >=8ch also `+ 0.5*ch6` to L,
    `+ 0.5*ch7` to R.
- Clamp to ±1; PCM16 fold uses `* 32767` (1 LSB asymmetry vs the `/32768` input scaling, standard
  but note it).
- Telemetry via `finishBlock(..., processing = false, bypass = true)`; latched `latencyFrames = 0`.
- **"Echo unchanged when Plus off" caveat:** stereo PCM16 is bit-exact (and stereo float is exact
  except out-of-range clamping); multichannel / mono passthrough is folded to stereo, so it is not
  a byte-exact no-op. Also the host still routes audio through the proxy even with everything off.

---

## 2. Processing path (`render(frames, p)`, :398-592)

### 2.1 Parameter update at block boundaries (:399-411)

```
if (p != lastParams) {
    applyParams(p); lastParams = p
} else if (abs(headYawDeg - appliedYaw) > 0.5f) {
    profile = HrtfProfiles.byId(p.hrtfId)
    appliedYaw = headYawDeg
    strength = if (p.hrtfEnabled) p.hrtfStrength else 0f
    binaural.forEach { it.update(profile, sampleRate, appliedYaw, strength) }
    updateOutputNorm(p)          // allocates a SpeakerDecoder (see §5)
}
```

`applyParams(p)` (:344-359):

- If layout / HRTF id / sample rate changed → `rebuild(p)` (allocates decoder, all BinauralSpeaker,
  delay lines, norm probe).
- Else: `appliedYaw = headYawDeg`; update every `BinauralSpeaker` (biquad coefficients, gains,
  delays, shadow); **`updateOutputNorm(p)` allocates a new `SpeakerDecoder` probe every time**.
- Then `applyHeadphoneEq(p)` (sets 8+8 biquad coefficients), `limiter.enabled = p.limiterEnabled`,
  `limiter.setCeiling(p.limiterCeilingDb)`, `room.retune(...)`, telemetry flag.
- Comment says "Allocation-free except a rare layout/profile rebuild" — **not true**: see §5/§6.

Note: `applyParams` runs on the **audio thread** inside `render`, because the settings thread only
assigns `processor.params` (`HookManager.kt:138-140`). `binaural.update` executes
`setPeaking()` (trig/exp math) 2× per speaker (20–24 biquads) per param change/yaw step, and
`updateOutputNorm` allocates; with head tracking at sensor rate (~50 Hz with `SENSOR_DELAY_GAME`)
this happens up to once per audio block while the head moves (and on every settings poll that
changes parameters), not only on user interaction.

### 2.2 Per-frame pipeline (:413-573)

For each frame `i`:

1. **Channel unpack** from `bedScratch` (deinterleaved in `readFrameChannels`):
   - 1ch: `fl = fr = in[0]`
   - 2ch: `fl, fr`
   - 3ch: `fl, fr, fc=in[2]`, `hasCenter`
   - 4ch: `fl, fr, sl=in[2], sr=in[3]`, `hasSurround`
   - 5ch: `fl, fr, fc=in[2], sl=in[3], sr=in[4]`, center+surround
   - >=6ch: `fl, fr, fc=in[2], lfe=in[3], sl=in[4], sr=in[5]`, center+LFE+surround; if >=8ch:
     `sl = 0.6*in[4] + 0.4*in[6]`, `sr = 0.6*in[5] + 0.4*in[7]` (channels 6/7 are folded into
     the surround pair at 0.4 and never mapped to separate back speakers).
   - `inEnergy += fl² + fr²` (only L/R are metered for input RMS).
2. **Smoothed controls** (linear ramp over 10 ms): `upmix`, `centerGain`, `lfeGain`,
   `heightGain`, redirect (0/1), `trim` (dB→linear), room wet target, HP blend. `Smoothed`
   (:848-877): `target(new, rampSamples)` sets step = delta/remaining and decrements to target;
   `next()` returns value then advances by step. All ramp values are snapped in `prepare` so the
   first block starts at target.
3. **Bass split / LFE input**:
   - `monoIn = (fl+fr)*0.5`; two-pole 120 Hz low-pass (one coefficient, two states: `bassLp1 +=
     (monoIn-bassLp1)*bassCoef; bassLp2 += (bassLp1-bassLp2)*bassCoef`). This is actually a
     cascade of two one-pole stages, not a resonant biquad; the "2-pole 120 Hz split" claim is
     this.
   - if `hasLfe`: `lfeIn = lfe` (discrete LFE only; bass redirect does not add into a real LFE
     channel — the redirected bass is discarded in that case because `hasLfe = true` is passed to
     `decoder.decode`; only the discrete LFE is used, multiplied later by `lfeGain`).
   - else: `lfeIn = monoIn * 0.35 * upmix + bassLp2 * 2.6 * redirect`.
4. **Speaker decode** `decoder.decode(...)` writes per-speaker bed feeds into `speakerScratch`
   (see §3). Note `hasLfe = true` is always passed, `hasCenter`/`hasSurround` per format.
5. **Binaural rendering** per speaker `s`:
   - `line[writeIndex] = v`
   - `posL = (writeIndex - delayLeft) & 511`, `posR = (writeIndex - delayRight) & 511` (ring
     buffer of 512 frames; max ITD 96 samples, LFE delay 0).
   - One-pole shadow state per ear: `shadowState += (x - shadowState) * 0.35`; mix direct and
     shadowed by `shadowLeft/Right` (far ear only).
   - Elevation biquad per ear (`spk.elevationFilterLeft/Right.process(x)`) then multiply by
     `gainLeft/Right` (constant-power pan × distance gain × shadow/near-ear gains). For speakers
     with no elevation or strength 0, the biquad is set to flat peaking at 1 kHz (but still runs
     two biquads per speaker per frame).
   - `accL/accR` sum over all speakers; `writeIndex` advances (mask 511).
6. **Output norm**: `norm = outputNorm`; `outL = accL*norm`, `outR = accR*norm`; `monoOut =
   (accL+accR)*0.5*norm`.
7. **Room** `room.processFrame(monoOut, wet, outL, outR, 0)` (see §4.2).
8. `trim` gain; optional headphone EQ chain: if `hpBandCount > 0`, runs `hpBands[0..count)` on L
   and `hpBandsR[0..count)` on R; then blends processed with dry by `hpBlend` (smoothed 0..1).
9. **Limiter** `limiter.process(yl, yr, frameScratch, i*2)` writes the delayed/limited stereo pair
   into `frameScratch`.
10. **Turn-on crossfade** (`wetMix` 0→1 linear over 10 ms per `prepare`, equal-power
    `cos/sin(wetMix*π/2)` between dry input `fl/fr` and processed `frameScratch`); once `wetMix`
    reaches 1, output is `frameScratch` clamped to ±1.
11. Energy/peak metering on final outputs.
12. After the loop: `limiter.endBlock()`, `finishBlock(inEnergy, outEnergy, peakOut, frames,
    processing = true)` → telemetry (`rmsIn/Out` smoothed with 0.35 factor, `peakOut`,
    `limiterGrDb`, `latencyFrames = limiter.lookaheadFrames`).

**Latency:** fixed at `lookaheadFrames` (144 at 48 kHz; `(sr*0.003).coerceIn(16,1024)`) while
processing, 0 in passthrough. Switching spatial off→on jumps the reported latency from 0 to 144
frames and resets `wetMix` to 0 (ramp over 10 ms) so the wet path fades in.

---

## 3. Virtual layouts and channel decoding (`Layout.kt`)

### 3.1 Layouts (`SpeakerLayout`, :19-66)

| id | Speakers |
| --- | --- |
| `stereo` | L(-30°,0), R(+30°,0) |
| `5.1.4` | FL(-30,0), FR(30,0), C(0,0), LFE(0,-20,isLfe), SL(-110,0), SR(110,0), TFL(-45,45), TFR(45,45), TRL(-135,45), TRR(135,45) |
| `7.1.4` | FL, FR, C, LFE, SL(-90,0), SR(90,0), BL(-150,0), BR(150,0), TFL, TFR, TRL(-135,45), TRR(135,45) |

Convention: azimuth 0 front, positive right, negative left, ±180 behind; elevation + above.

### 3.2 Documented vs implemented input channel order

`Layout.kt:68-76` documents:

- mono `[M]`; stereo `[L, R]`; 5.1 `[FL, FR, FC, LFE, BL, BR]`; 7.1 `[FL, FR, FC, LFE, BL, BR, SL, SR]`.

`SpatialAudioProcessor.kt:443-492` implements:

- 5.1 (6ch): `[FL, FR, FC, LFE, ch4, ch5]` (ch4/ch5 called `sl/sr` in code).
- 7.1 (8ch): treats ch4/ch5 as the primary surround pair and mixes ch6/ch7 at 0.4 into them;
  there is no separate routing of channels 6/7 to SL/SR vs BL/BR speakers.

Android/WAV convention for 5.1 is `[FL, FR, FC, LFE, SL, SR]` (or `BL, BR` depending on
speaker mask); Android's 7.1 is `[FL, FR, FC, LFE, BL, BR, SL, SR]`. So the 8-channel handling
does not match the documented order and collapses side/back into one pair.

### 3.3 SpeakerDecoder (`Layout.kt:78-179`)

- `decode(...)` inputs: `inputL, inputR, inputCenter, inputLfe, inputSurroundL, inputSurroundR,
  hasCenter, hasLfe, hasSurround, upmix, centerGain, lfeGain, heightGain, out: FloatArray`.
- `mono = (L+R)/2`, `side = (L-R)/2`.
- `center = if (hasCenter) inputCenter else mono*upmix`.
- `surroundL = if (hasSurround) inputSurroundL else side * -upmix`;
  `surroundR = if (hasSurround) inputSurroundR else side * upmix` (derived surrounds are
  phase-inverted/positive L-R).
- `lfe = if (hasLfe) inputLfe else mono*0.35*upmix`.
- **Height derivation:** 4-pole 280 Hz high-pass (cascade of four one-pole stages) per base
  signal `[L, R, center, surroundL, surroundR]`; height feed mixes 0.60/0.25/0.15/0.08 from
  surround/front/center/opposite then ×`heightGain`; rear heights use the surround HP as the
  dominant term.
- **Speaker routing (`for i in speakers`)**:
  - `isLfe` → `lfe * lfeGain`.
  - `isHeight` → HP mix × `heightGain`.
  - `|az| <= 5` → `center * centerGain`.
  - `az < 0`: `w = 0.85` if `az > -60` else `0.55`; output `L*w + (surroundL*0.7 if az < -120) +
    center*(1-w)*0.4`.
  - `az > 0`: symmetric with R/surroundR.
- **Defect D-2 confirmed:** `surroundL/R` (whether discrete or upmixed) contributes **only** to
  speakers with `az < -120` / `az > 120` (the back speakers in 7.1.4). In 5.1.4 the side/back
  speakers SL/SR at ±110° receive only `0.55*L/R + center*0.18`; discrete surround channels in
  5.1/7.1 therefore reach only the heights (via hpSL/hpSR in TRL/TRR) and the 7.1.4 back
  speakers, not the ±90/±110 side speakers. Upmixed stereo surround is likewise mostly missing
  from the side speakers.
- Height feeds get no bass (4-pole HP at 280 Hz): claimed attenuation ">50 dB at 60 Hz" is
  plausible for a 4-pole; only the code path is verified, not the numeric attenuation.
- LFE: in `render`, when input has a discrete LFE channel (`hasLfe`), `lfeIn = lfe`, so the bass
  redirect term (`bassLp2 * 2.6 * redirect`) is not added at all; the "Bass redirect" option has
  no effect on a 6/8-channel input that carries LFE. When there is no LFE channel, `hasLfe =
  true` is passed to `decode` with the computed `lfeIn` (so the decoder's own `hasLfe=false`
  fallback is never used from `render`).

### 3.4 Output normalisation (`updateOutputNorm`, :262-294)

- If `binaural` is empty → `outputNorm = 1`.
- Ensures `speakerScratch` size ≥ speakers.
- **Allocates `val probe = SpeakerDecoder(p.layout, sampleRate)` on every call.**
- Decodes a unit mono probe with fixed neutral controls (`upmix 0.6, centerGain 0.7, lfeGain 0.6,
  heightGain 0.45`, no center/LFE/surround) using the **current** decoder? No — a fresh probe
  decoder with zero filter state, so HP filters start from zero (transient of the probe depends
  on its zero state; steady-state differs slightly for the first samples? Only one frame decoded,
  so the HP output is the first-sample step response, which is not steady state; small effect).
- `feed = abs(speakerScratch[i])`; sums `feed * binaural[i].gainLeft/Right`.
- `peak = max(sumL, sumR)`; `outputNorm = if (peak > 1) 1/peak else 1`.
- Called from `rebuild`, every `applyParams` (non-rebuild branch), and every head yaw update
  >0.5° in `render` (audio thread).
- Effect: normalisation depends on the current yaw (because `binaural[i].gainLeft/Right` are
  recomputed with yaw) and on HRTF profile/distance/strength (via gains), but **not** on the
  user's upmix/center/LFE/height sliders (probe uses fixed neutral values). This is documented
  as intentional ("Slider moves do not change the norm"), but the doc comment says "one control
  does not change the level of the others", yet changing HRTF strength/profile/head yaw *does*
  change outputNorm in addition to the HRTF cues (double effect on level).
- `outputNorm` is not latched after yaw update if peak ≤ 1 → resets to 1.

---

## 4. HRTF, room, headphone EQ, limiter

### 4.1 BinauralSpeaker / HRTF model (`Hrtf.kt`)

- Profiles (all estimated, not measured): `neutral`, `small_head`, `large_head`, `flat_itd`,
  `strong_cues` (parameters: head radius 0.0775–0.0975 m, shadow 0–0.75, pinna notch 3600–5000 Hz
  + span 0–6000 Hz, pinna depth 0..−7.5 dB, near-ear boost 0..2.5 dB).
- `update(profile, sampleRate, yawDeg, strength)` (:109-170):
  - `az = ((azimuth - yaw + 540) % 360) - 180` (yaw rotates the field; positive yaw ≡ turning
    head right? sign convention defined only by the formula).
  - LFE: no delay/shadow, gain 0.9×distanceGain L and R, elevation biquad flat.
  - Other speakers: `lateral = sin(az)*cos(el)`; `side = |lateral|`; `distGain =
    (1.15/distance.coerceIn(0.6,12)).coerceIn(0.22,1.05)`; `s = strength.coerceIn(0,1.5)`.
  - Constant-power pan: `panAngle = (0.5+0.5*lateral) * π/2`; `baseL = cos(panAngle)*distGain`,
    `baseR = sin(panAngle)*distGain`.
  - Shadow `= (shadowStrength * s * side).coerceIn(0,1)`; `farGain = 1 - 0.45*shadow`;
    `nearGain = 1 + (nearEarBoostDb/20)*s*side`; far ear gets `farGain`, near ear `nearGain`.
  - ITD (Woodworth): `itdSeconds = (headRadius/343) * (|azRad| + side)`;
    `itdSamples = (itdSeconds*sampleRate*s + 0.5).toInt().coerceIn(0,96)`; left-lateral → delay
    applied to right ear and vice versa (delayed ear is the far ear).
  - Elevation pinna notch: when `pinnaDepthDb != 0 && |el|/90 > 0.02 && s > 0.001`:
    `notch = base + span*elAbs`, `depth = pinnaDepthDb*elAbs*s`; `setPeaking(notch, depth, 2.2,
    sr)` for L and `setPeaking(notch*1.03, depth, 2.2, sr)` for R; else flat 1 kHz peaking.
  - Note: `setPeaking` coefficients change **without resetting the biquad state**, so on update
    there can be a small transient in the filter state (TDF-II state is preserved across
    coefficient changes — usually intended to avoid clicks, but can pop on large changes).
- `Biquad` (`Biquad.kt`): peaking EQ only (`setPeaking`), TDF-II, `process`, `reset`. States are
  not reset on coefficient change.
- The doc claims "front/back cues" come from pinna notch (elevation only) — front/back ambiguity
  for a pure sine is not resolved by ITD/shadow alone; strong_cues describes it as "helps" — do
  not overclaim in UI/docs.

### 4.2 RoomSimulator (`RoomSimulator.kt`)

- `prepare(sampleRate, roomSize, dampingAmount, diffusionAmount, earlyLevel)`: allocates 4096
  sample early lines L/R; early taps at 11/20/29 ms scaled by `scale = 0.65+0.7*size` clamped
  64..4000; 4 combs per channel with `combBase*[1557,1617,1491,1422] * sr/44100 * scale` (min
  64); 2 all-passes per channel `[556,441] * sr/44100 * (0.8+0.4*size)` (min 32); clears all.
- `retune(roomSize, absorption, diffusion, earlyLevel)`: updates the four scalars and the three
  early tap delays only. Comb/allpass lengths stay as allocated in `prepare`, so late-tail mode
  frequencies/decay times do not follow room size until the next `configure`. Feedback
  (`0.68+0.27*size` capped 0.95), damping (`0.2+0.6*(1-damping)`), diffusion and earlyLevel are
  read live in `processFrame`.
- `processFrame(mono, wetMix, outL, outR, frame)`:
  - If `mix <= 0.0001` or early lines empty → return (dry unchanged; note the lines are not
    updated, so turning the room on starts with empty lines and the tail builds up from zero).
  - Writes mono to both early lines; early taps: L taps at `write - earlyDelay[t]` with sign
    alternating +/− and level `(0.6 - 0.12*t) * diffusion * earlyLevel`; R taps offset by an
    extra −7 samples and positive sign.
  - Combs: reads `comb[i]`, one-pole damping state, writes `mono + state*feedback` (R gets slight
    `1+0.02*c` input tilt), advances index mod length; sums outputs into `lateL/R`.
  - All-passes: `g = 0.5`; updates line with `late + delayed*g`; output `late = delayed - late*g`.
  - Equal-power mix: `angle = mix*π/2`, `out = dry*cos(angle) + (early*0.5 + late*0.22)*sin(angle)`
    — overwrites `outL/outR` in place. Note `outL/outR` here are `outL[0]/outR[0]` scratch slots
    reused per frame (`SpatialAudioProcessor.render` calls `room.processFrame(..., outL, outR,
    0)`; the dry component is the already-normalised speaker sum). Equal-power dry/wet means
    when wetMix is 0.18 (default) the dry level is 0.96 and wet 0.27 — okay.
  - Per-frame divisions/modulo: `combIdx % size`, allpass `% size` — modulo on audio thread.

### 4.3 Headphone correction (`applyHeadphoneEq`, :296-314)

- `HeadphoneProfiles` (PrefsSchema.kt:160-191): generic mild EQ profiles: `none` (flat),
  `soft_warm`, `bright_fix`, `earbuds_mid`, `anc_bass`; each ≤3 bands.
- Up to `MAX_HP_BANDS = 8`; allocates `hpBandsR`/`hpBands` only when array size != 8; sets
  peaking coefficients on all bands each time `applyParams` runs (even if the selected profile did
  not change) — 16 `setPeaking` calls per param change with trig/exp on the audio thread.
- The strength slider is a smoothed wet/dry blend between unprocessed and fully filtered signal
  (`hpBlend`), not coefficient scaling; filter state stays warm.
- If `hpBandCount == 0` the chain is skipped in `render`.

### 4.4 OutputLimiter (`OutputLimiter.kt`)

- `prepare(sr, ceilingDb)`: delay length `len = (sr*0.003).toInt().coerceIn(16, 1024)` (144 at
  48 kHz); allocates delay lines if length changed; attack coefficient `1-exp(-1/(0.001*sr))`
  (~1 ms τ), release `1-exp(-1/(0.120*sr))` (~120 ms τ); `setCeiling`; `reset`. `setCeiling`
  maps dB to linear clamped 0.05..0.99 (so ceiling -1 dB → 0.891; 0 dB is clamped to 0.99).
- `reset`: clears delay/state, gain 1.
- `beginBlock/endBlock`: track min gain → `gainReductionDb` telemetry.
- `prime(l, r)`: writes dry samples into the delay line and advances the index without touching
  gain; used during passthrough so the line is warm.
- `process(l, r, out, index)`:
  1. Read delayed `dl, dr` at `delayIdx`, write current `l, r` into the line, advance index.
  2. If `!enabled`: gain = 1, minGain = 1, output `dl/dr` clamped to ±1 (ignores ceiling).
  3. `peak = max(|l|, |r|)` (current input); `target = ceiling/peak` if `peak > ceiling` else 1.
  4. `gain += (target - gain) * (attack if target < gain else release)` (one-pole); track
     `minGain`.
  5. `out = dl * gain`, `dr * gain`, then clamp both to ±ceiling.
- Correct analysis of the look-ahead: a transient sample entering at time `n` is delayed by
  144 samples (3 ms) before reaching the output, while the gain begins moving toward `target` at
  time `n`. With τ = 1 ms, after 3 ms the gain has covered `1 - e^-3 ≈ 95%` of the distance from
  its previous value to target; the remaining residual is handled by the final clamp. So the
  output never exceeds `ceiling` (because of the clamp), but the gain reduction is not a
  sliding-maximum look-ahead and the clamp can do part of the limiting on very fast transients.
  Also, the gain is computed from the *instantaneous* input sample, not from a peak envelope over
  the look-ahead window; a peak that is immediately followed by silence still causes the gain to
  fall while quiet delayed samples are output, and release is slow (120 ms), so quiet passages
  right after a transient are attenuated.
- Test invariants to add (Milestone 1): output peak ≤ ceiling for impulse trains; gain is
  applied before the delayed peak exits; no clicks when toggling `enabled` or changing ceiling;
  `persistence of gain across blocks`; `prime`/`process` index continuity; `gainReductionDb`
  matches actual gain.
- When limiter is disabled while spatial processing is active, the delay line still runs
  (same latency), confirming README "limiter on/off keeps the same delay".

### 4.5 `DspTelemetry` (:21-82)

Fields: sampleRate, inputChannels, outputChannels, encoding, bufferFrames, active, processing,
bypassActive, limiterEnabled, latencyFrames, rmsInDb, rmsOutDb, peakOutDb, limiterGrDb, blocks,
droppedFrames. `line()` formats them. `finishBlock` updates RMS with a 0.35 smoothing factor;
latency = lookaheadFrames only when processing. Logging: `AudioProcessorHandler.logTelemetry`
(`AudioChainHooks.kt:401-416`) logs on state change and every 300 blocks (~ every 5 s at 1024
frames / 48 kHz: 300*21.3ms ≈ 6.4 s). `EchoPlusLog` writes to logcat + framework log +
`LogBuffer`; `LogBridge` ships to dashboard.

---

## 5. Head tracking (`HeadTracker.kt`, `HookManager.updateTracking`, `EchoPlusModule` loop)

- Backends: `HARDWARE` → `Sensor.TYPE_HEAD_TRACKER` (API 33+); `PHONE` → `TYPE_ROTATION_VECTOR`
  (experimental, measures phone orientation not head). `start(mode)` (:52-84): if `mode ==
  activeMode` return; `stop()`; `activeMode = mode`; if mode invalid return; acquires
  `SensorManager`; for hardware on API < 33 or missing sensor logs and sets `available=false` and
  returns — **but `activeMode` stays `"hardware"`/`"phone"`**, and `stop()` is not called, so a
  later `start(mode)` with the same mode returns at the first line and never retries. The settings
  loop calls `tracker.start(mode)` every second, so a sensor that appears later (e.g. user
  connects a head-tracker device) would not be picked up until mode changes or process restart.
- **String-escaping bug:** line 72 `"… for mode \$mode"`, line 83 `"… mode=\$mode
  sensor=\${target.name}"`, line 112 `"… reported \${values.size} values…"` — Kotlin raw `\$` is
  an escaped dollar, so these strings log the literal text `$mode` / `${target.name}` /
  `${values.size}` instead of values.
- `onSensorChanged`: requires ≥4 values else logs and sets available=false; allocates
  `FloatArray(9)` rotation matrix and `FloatArray(3)` orientation **on every sensor event**
  (SENSOR_DELAY_GAME ≈ 20 ms → 50/s → 2 arrays/event); computes yaw via
  `getRotationMatrixFromVector` + `getOrientation`; yaw baseline latched on first sample;
  dead zone 1.0°; smoothing `yawDeg += wrap(driven - yawDeg)*0.35`; updates `lastEventNs`; tracks
  `updateHz` over 1 s windows.
- `isStale()`: true when `available && (lastEventNs == 0 || now - lastEventNs > 1.5 s)`.
- `recenter()`: `baselineYaw = latestYaw; yawDeg = 0`.
- `stop()`: unregister, clears sensor/manager/yaw/available/updateHz/activeMode = "off".
- `HookManager.updateTracking()` (settings thread every 1 s): if mode == "off" stop + yaw 0; else
  `tracker.start(mode)` and set `processor.headYawDeg = if (available && !stale) yaw else 0`.
- `EchoPlusTracking` thread (16 ms): same assignment while `activeMode != "off"`.
- `SpatialAudioProcessor.render` picks yaw changes >0.5° at block boundaries and re-runs
  `binaural.update` for all speakers + `updateOutputNorm` (allocation, §3.4).
- Verification gap: no head-tracker hardware exists on the primary test device/headphones;
  `TYPE_HEAD_TRACKER` semantics are taken from Android docs (rotation vector). Only phone-mode
  can be exercised there, and it is not head tracking.

---

## 6. Preview engine & test signals (`PreviewEngine.kt`, `TestSignals.kt`, `SpectrumAnalyzer.kt`)

- `TestSignals` renders four 48 kHz stereo PCM16 samples in code and caches them (MUSIC 8 s, SWEEP
  6 s, PULSE 6 s, NOISE 6 s); cache synchronized; `render()` is run off the main thread
  (PreviewEngine starts a thread before calling).
- `PreviewEngine` (object):
  - State: `playing`, `positionMs`, `totalMs`, `error`, `spectrum: FloatArray(32)` (returned
    directly by `spectrum()` — shared mutable array), `peakLeft`, `peakRight`.
  - `setParams(p)` stores `params`; `setProcessed(value)`; `selectSample(...)`; `toggle/play/stop`.
  - `startLocked()`: builds `EchoPlusSpatialProcessor` (fresh per playback?), configures 48 kHz
    stereo PCM16, resets, starts thread.
  - `runLoop(gen)` (:118-231): chunk = 1024 frames; `targetParams()` = `params.copy(enabled=true,
    bypass=false)` if processed else `params.copy(enabled=false, bypass=false)`; each chunk:
    sets `processor.params = targetParams()`, allocates `ShortArray(shorts)` and
    `outArr`/`spectrumScratch.copyOf()` (per chunk), converts input shorts → byte buffer, calls
    `queueInput`, reads output buffer, writes PCM to an `AudioTrack` (16-bit 48k stereo), runs
    `SpectrumAnalyzer.analyze(...)` into spectrum + peak meters, updates `positionMs`, sleeps /
    blocks on `track.write`; stops when `gen` changes; resets processor in `finally`.
  - Allocations per 1024-frame chunk at 48 kHz = 21.3 ms → ~47 chunks/s; two ShortArray/FloatArray
    allocations per chunk (plus copies) → ~100+ allocations/s while previewing.
  - **Live preview with `processed=false`:** processor `enabled=false, bypass=false` →
    `queueInput` uses passthrough. Because `PreviewEngine` calls `configure` then sets
    `processor.params` per chunk and passes `enabled=false`, the wet crossfade `wetMix` stays 0
    (renderPassthrough sets `wetMix = 0`), so no fade-in when switching Original→Processed
    mid-preview (the change is a hard switch on the next chunk; the render path resets wetMix=0
    and fades in over 10 ms when processing begins — a short fade in, no fade out when switching
    back to Original? Switching to Original goes straight to passthrough — a possible click if
    there is residual wet/dry state; only testable by ear/measurement).
  - `SpectrumAnalyzer`: 1024-point radix-2 FFT, Hann window, 32 log bands 30 Hz–16 kHz,
    `sqrt`-shaped 0..1 output; `analyze(samples, frames, out)` mutates `re/im` arrays (not
    thread-safe if called concurrently; only preview thread calls it).
- Dashboard `SoundVisualizer` consumes `PreviewEngine.spectrum()` each frame and allocates
  `next`, `floatArrayOf(...)`, and `FloatArray(0)` per frame when inactive (see performance doc).

---

## 7. Root-cause list and Milestone 1 fix plan (DSP)

| ID | Root cause | Fix direction | Verification |
| --- | --- | --- | --- |
| D-1 | `updateOutputNorm` allocates `SpeakerDecoder` every call; called on audio thread per yaw step and param change | Compute norm without allocation: cache one probe decoder per layout/sample-rate (reuse on rebuild), or compute the norm from cached per-speaker base bed response; only recompute norm when layout/profile/distance/HRTF strength or quantised yaw changes; keep outputNorm update outside per-block audio critical path where possible. | JVM test: repeated yaw updates allocate nothing on the render path (track allocations via a counting loop / no `new` in hot functions); norm values within tolerance of old algorithm. |
| D-2 | Surround channels routed only to rear speakers (`|az|>120°`); 8-ch order inconsistent with `Layout.kt` docs; 5.1.4 side speakers get no discrete surround | Define one canonical channel map per input channel count (follow Android/WAV order: 5.1 = FL,FR,FC,LFE,SL,SR; 7.1 = FL,FR,FC,LFE,BL,BR,SL,SR) and pass explicit SL/SR and BL/BR (or a single surround pair if layout has only one pair) into `SpeakerDecoder`; route surround to SL/SR at ±90/±110 and BL/BR at ±150 with sensible weights; document any deviation; keep passthrough fold-down consistent. | JVM tests: per-channel identity for 5.1 and 7.1 (each discrete channel drives the expected virtual speaker(s)); stereo upmix still symmetric; fold-down RMS checks. |
| D-3 | Limiter gain driven by instantaneous input, 1 ms attack vs 3 ms delay; final clamp does residual limiting; unmeasured transients | Keep look-ahead structure but verify/strengthen: compute target from a short sliding maximum over the look-ahead window so gain is already reduced before the peak exits the delay (standard true-look-ahead), or keep current algorithm only after tests show ceiling compliance and acceptable distortion. Do not claim "hard ceiling" beyond tested limits. | JVM test: full-scale impulse/step/burst at several ceilings (e.g. −1, −3, −6 dB) never exceeds ceiling; gain reduction starts `lookaheadFrames` before peak; no discontinuity on enable/disable/ceiling change. |
| D-4 | Room comb/allpass lengths fixed at prepare; retune doesn't resize; lines not fed while wet=0 | Either rebuild room lines on size change at a safe block boundary (allocation on param change only while spatial on — document), or approximate size change via feedback + early taps only and rename/document the control honestly. Feed the room lines only while enabled (`wetMix > 0`) so enabling mid-stream is intentional (document ramp). | JVM test: changing room size audibly/measurably alters tail RT60/modal spacing; enabling room mid-stream produces no NaN/denormal; allocation-free `processFrame`. |
| D-5 | HeadTracker log escaping, no retry on missing sensor, per-event allocations | Use `$mode` / `${target.name}` / `${values.size}` (or `%s` formatting); when sensor missing set `activeMode = "off"` (or track `sensorAvailable` and retry without relying on mode equality); preallocate `rotationMatrix = FloatArray(9)` and `orientation = FloatArray(3)` fields and reuse; optionally batch sensor rate. | Unit test (JVM, fake SensorEvent hard → test the string formatting helper and retry state machine via extraction); code review that `onSensorChanged` has no allocations. |
| D-6 | PreviewEngine allocates ShortArray/outArr/copyOf per chunk | Preallocate byte/short buffers for CHUNK_FRAMES, reuse `spectrumScratch`/`outArr`, write FFT output into the existing shared `spectrum` buffer directly; avoid `params.copy()` per chunk unless params dirty. | JVM harness: render N chunks, assert no per-chunk allocations in steady state (e.g. via `-Xint`/JFR or design inspection); output bit-identical to old path on fixed input. |
| D-7 | Telemetry latency switches 0/144 across passthrough | Report latency as the configured look-ahead when active and (processing or limiter enabled), or explicitly as "0 (passthrough)/144 (spatial)"; document. | Test telemetry values in both modes. |
| D-8 | Unsupported formats / mono folding / passthrough inconsistency | Make `configure` handle only the intended formats and pass through everything else bit-exact where channel count unchanged; define mono fold-down behavior; align float clamp in passthrough with PCM16 exactness (do not clamp float stereo passthrough). | JVM tests for 1/2/3/4/5/6/8 channels in PCM16/FLOAT passthrough and processing. |

Additional correctness items found:

- HRTF strength/profile/distance changes are applied instantly (no ramp) at block boundaries and
  alter `outputNorm` simultaneously → possible level jump; consider ramping `outputNorm` or
  excluding HRTF from norm.
- `bassRedirect` is ignored when a discrete LFE channel is present (`hasLfe` branch); document
  or add redirect into LFE when input has LFE.
- `applyHeadphoneEq` recomputes coefficients on every `applyParams`, even when hp profile/strength
  didn't change; could dirty-check and skip trig.
- `Biquad` state isn't reset on coefficient updates; acceptable for smooth changes but can click
  on layout/profile switches (block-boundary discontinuity).
- Check for NaN/denormal protection in room/limiter filters (room comb feedback capped 0.95).
- `readFrameChannels` for PCM16 reads via `ShortBuffer.get(index)` per sample (bounds checks) —
  performance only; could use bulk `get(ShortArray)`.

---

## 8. What must be tested before claiming the DSP "works"

All items to be implemented as JVM unit tests (no Android dependencies) in `app/src/test` (or a
pure-Kotlin test source set) in Milestone 1, plus on-device verification later:

1. **Buffer contract:** output byte count == frames × 2ch × bytesPerSample for every supported
   input format; output position/limit correct; input fully consumed; incomplete-frame drop counts
   telemetry.
2. **Bypass/off:** stereo PCM16 output is bit-identical to input; float stereo exact for in-range
   values; 1–8ch formats do not crash; when spatial is off, no wet processing or latency added.
3. **Layouts:** stereo, 5.1.4, 7.1.4 decode per-channel and upmix symmetry; D-2 regression test.
4. **HRTF:** strength 0 = plain pan (no ITD/shadow); centre speaker stays centred; ±azimuth
   symmetry; ITD monotonic with azimuth; yaw rotation shifts field consistently.
5. **Room:** dry path unchanged at wet=0; equal-power power sum vs wet; no NaN; retune effects.
6. **Headphone EQ:** profile bands alter only expected frequencies (FFT check tolerance).
7. **Limiter:** ceiling compliance across impulses/sine bursts, delay equals `lookaheadFrames`,
   enable/disable continuity, telemetry GR.
8. **Normalisation:** unit mono output level close to old algorithm; allocation-free hot path
   (design review + test).
9. **Smooth controls:** step change in upmix/center/etc. is monotonic over 10 ms (no sample jump
   > expected step); switches between off/bypass/on over 10 ms fade.
10. **Telemetry:** values sane (dB ranges, block count, dropped frames).

Until these exist and pass, README/release claims must be limited to "implemented" rather than
"verified/working".

---

## 9. 0.9.4 addendum - measured-HRTF renderer

Sections 1-8 describe the 0.8 signal path. The measured-HRTF mode added in 0.9.4 changes only
the speaker rendering stage, and only while a measured profile is selected; the estimated path
is unchanged and remains the default.

- `EchoPlusSpatialProcessor.render()` now splits into `renderEstimated()` (the original
  single-pass loop) and `renderMeasured()`.
- `renderMeasured()` runs three passes per block:
  1. **decode**: the same channel unpack, bass split and `SpeakerDecoder` as the estimated
     path, writing each speaker feed into per-speaker block buffers;
  2. **ear convolution**: per speaker, the feed runs through `MeasuredHrtfFilter.processBlock`
     once with the left-ear taps and once with the right-ear taps - `libecho_binaural.so`
     through JNI when it loads, an identical Kotlin FIR otherwise;
  3. **cue/output**: per ear the existing delay line, one-pole shadow, pinna biquad and speaker
     gain, then the unchanged output norm, room, headphone EQ, limiter and dry/wet crossfade.
- `MeasuredHrtfFilter` keeps one power-of-two ring per ear sized from the maximum tap count
  (the ring length, not the tap count, defines the wrap mask). New taps can be installed in
  place (`setTaps`, native `nativeSetTaps`) without dropping history.
- Tap sources:
  - built-in prototypes (`MeasuredHrtfProfiles`, synthetic taps);
  - SOFA datasets through `SofaHrtf` (vendored libmysofa, see `cpp/libmysofa`). The HRIR is
    interpolated per speaker direction and skipped below 2 degrees of change; our azimuth
    (positive right) / elevation maps to SOFA's `+x` front, `+y` left, `+z` up.
- SOFA data reaches Echo's process from the bundled Java resource and from the module's shared
  data directory (`listRemoteFiles` / `openRemoteFile`); the dashboard preview reads its own
  files directory.
- Cost and limits: one FIR pass per speaker per block (tap count x speakers x frames). The
  mode is optional and off by default. Opening a SOFA file happens on the audio thread the
  first time it is selected, so the first block can glitch. Native branches are build-tested
  only in this environment.
