<div align="center">

# 🎧 Echo Music Plus

**A liquid-glass dashboard and a binaural sound engine for the installed Echo Music app.**

[![Release](https://img.shields.io/github/v/release/NovaCraft123456/Echo-Music-Plus?style=for-the-badge&label=release&color=6FF3DD)](https://github.com/NovaCraft123456/Echo-Music-Plus/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/NovaCraft123456/Echo-Music-Plus/build.yml?style=for-the-badge&label=build)](https://github.com/NovaCraft123456/Echo-Music-Plus/actions)
![API](https://img.shields.io/badge/libxposed-102-9C8CFF?style=for-the-badge)
![Echo Music](https://img.shields.io/badge/Echo%20Music-1.4.12-FF7EB6?style=for-the-badge)

**Not a fork. Not a patched copy.** Echo Music stays installed and untouched. The module hooks the running app, adds a virtual loudspeaker room to the audio chain, and opens its own dashboard when you tap the module icon.

</div>

---

## ✨ What is new in 0.9.4

| Area | Change |
| --- | --- |
| 🎧 **Measured HRTF** | Opt-in KEMAR / related-listener prototypes and SOFA datasets, applied per virtual speaker as real ear filters instead of gain shaping. |
| 📦 **SOFA loading** | libmysofa is vendored and built for arm64-v8a; one small test dataset ships in the APK and files imported into the module's shared data directory can be selected in the Sound tab. |
| ⚡ **Native convolver** | The measured ear filters run on the packaged `libecho_binaural.so` when it loads, with an identical Kotlin FIR fallback. |
| 🎚 **Bass redirect** | Complementary 4th-order Linkwitz-Riley crossover: lows move into the LFE path instead of being counted twice. |
| 🧊 **New controls** | Processing-mode switch (Echo Native / Enhanced / Plus Virtual Room), Spatial Room tab and tracking reference mode. |
| 🧪 **Verification** | 106 JVM tests; signed release APK published as `v0.9.4`. Native audio path still unverified on a phone. |

### 0.8.0 DSP correctness pass

| Area | Change |
| --- | --- |
| 🔊 **Channel map** | One canonical 1–8 channel map shared by the renderer and passthrough. Stereo PCM16 and float passthrough are bit-exact; 5.1/7.1 fold down when off or bypassed. |
| 🎧 **Renderer** | Decoder feeds discrete surrounds, backs and heights to the matching speakers; LFE redirect adds to a discrete LFE channel; cached probe decoder with dirty checks; output norm smoothed over 10 ms; flat elevation biquads skipped. |
| 🛡 **Limiter** | Sliding-maximum true look-ahead: 3 ms delay, 1 ms attack, 120 ms release; the exiting sample is capped at the ceiling. On/off keeps the same delay. |
| 🏠 **Room** | Buffers allocated once at the largest size, size changes retune without allocating, bypass clears the tail once, wet 0 leaves the dry signal untouched. |
| 🧭 **Head tracking** | Fixed warning text, no per-event arrays, missing or malformed sensor data retries after 1 s and logs once per mode. |
| 🧊 **Dashboard navbar** | The bubble snaps to the selected tab on first frame, long-press starts at the finger, one indicator animation, hover and selected highlights, second finger or cancel aborts, and tabs expose `Role.Tab` semantics with selected state. |
| 👆 **Echo bar gestures** | Touch-zone recognizer on Echo's own bottom bar for double/triple taps: play/pause, next, previous, shuffle and a temporary spatial toggle. Off by default; see [Known limits](#️-known-limits). |
| 🔄 **Dashboard state** | Selected tab and navbar preview survive rotation and process death; settings refresh through a preference listener instead of a global 1.5 s tick. |

### 0.7.0 DSP pass

| Area | Change |
| --- | --- |
| 🎚 **Clean gain stage** | The ten virtual speakers are normalized, so normal tracks no longer sit under the limiter. |
| 🛡 **Look-ahead limiter** | 3 ms delay, sliding-maximum true look-ahead, 1 ms attack, 120 ms release. The exiting sample is capped at the ceiling. On/off keeps the same delay. |
| 🧈 **Smooth controls** | Gain sliders, room wet and headphone blend ramp over 10 ms. HRTF profile/strength/distance and room dimensions apply at block boundaries. Turning spatial on fades dry to wet with an equal-power fade. |
| 🏠 **Equal-power room** | The room wet/dry mix keeps the direct sound steady as the wet level rises. |
| 🎯 **Better HRTF** | Centered speakers stay centered, cue strength is continuous up to 1.5x, and the ear delay uses the Woodworth model. |
| 🔊 **Cleaner bass and heights** | Bass redirect uses a 2-pole 120 Hz split. Height speakers are high-passed at 280 Hz and carry no bass. |
| 🧭 **Steadier head tracking** | 1 degree dead zone, yaw smoothing and a fallback to a fixed field when the sensor stops. |
| 📈 **DSP telemetry** | The Log tab now shows levels, peak, limiter gain reduction, latency and dropped frames. |

### 0.6.0 UI

| Area | Change |
| --- | --- |
| 🎚 **Sound preview** | Play four generated test samples through the **same renderer** that runs inside Echo Music. Hear every slider before you open a song. |
| 📊 **Visualizer** | Live spectrum bars and left/right level meters driven by the processed preview audio. |
| 🔁 **A/B compare** | Switch between **Processed** and **Original** at any time. |
| ⚡ **Live audio switch** | Spatial on/off, bypass, layout and every slider apply **mid-track** (scalar gains ramped, discrete choices at block boundaries). No more next-track wait. |
| 🧠 **Real options** | HRTF off, bass redirect, pinna height cue and early reflection level now change the sound (they were read but ignored). |
| 🧊 **Liquid glass navbar** | The active tab sits in a clear glass bubble. **Long-press** an icon, the bubble **grows** and **drags** across the bar. Let go to switch. |
| 🎬 **Icon motion** | Icons **jump**, **flip** or **turn** when you switch tabs. |
| 🎨 **Full UI rework** | Aurora glass theme, new Home overview, live navbar preview, cleaner controls, restyled Tools and Log. |
| ✨ **Polished motion** | Tabs fade and slide in, buttons press in with a spring, sliders and segments animate, the play button pulses, and the preview bar has a moving play head. |
| 🧹 **Cleaner hooks** | The old touch overlay on Echo's floating bar is removed. The navbar bubble lives in this dashboard app. |

---

## 🖼️ Preview

> These images are **small rendered design previews** of the 0.6.0 UI, made from the same layout, colors and sizes as the app. They are not phone captures: the app was built and checked in a VM without a phone. They are kept small on purpose so the page loads fast.

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/home.jpg" width="150" alt="Home tab"><br><b>🏠 Home</b><br>Status, quick actions, switches</td>
    <td align="center" width="33%"><img src="docs/screenshots/sound.jpg" width="150" alt="Sound tab"><br><b>🎚 Sound</b><br>Live preview, spectrum, presets</td>
    <td align="center" width="33%"><img src="docs/screenshots/navbar.jpg" width="150" alt="Navbar tab"><br><b>🧊 Navbar</b><br>Liquid glass bubble preview</td>
  </tr>
</table>

---

## 🎛️ Feature tour

### 🎧 Audio engine

| Feature | What it does |
| --- | --- |
| 🧊 Binaural room | Places stereo or surround input on a virtual loudspeaker layout (Stereo, 5.1.4, 7.1.4) with distance and derived height. |
| 👤 HRTF head model | Estimated from a spherical-head model: time delay (ITD), head shadow and pinna elevation notch. Can be switched off for plain panning. |
| 🎧 Measured HRTF | Opt-in KEMAR / related-listener ear-filter prototypes and SOFA datasets (libmysofa) per virtual speaker, running on the packaged native convolver when it loads. One small test SOFA file is bundled; imported files need the framework's remote-file support. |
| 🎯 Cue strength | Scales the HRTF cues from 0 (plain pan) to 1.5 (stronger cues). |
| 🔊 Bass redirect | Splits low frequencies into the LFE speaker. Audible on bass-heavy music. |
| 🏠 Room simulation | Early reflections plus a short Schroeder tail, with size, absorption, diffusion, wet level and early level. |
| 🎧 Headphone correction | Mild generic EQ profiles with adjustable strength. |
| 🛡 Output protection | Gain trim, look-ahead peak limiter and limiter ceiling. |
| 🧭 Head tracking | Off by default. Hardware head tracker (Android 13+) or phone sensors (experimental). |
| 🧩 Profiles | Save, apply, export and import every setting as JSON. |

### 🔉 Test samples (Sound tab)

| Sample | Use it to hear |
| --- | --- |
| 🎵 **Music loop** | Pad, pluck, bass and drums over four chords. The all-round test. |
| ↔️ **L-R sweep** | A tone that sweeps left and right across your head. Tests width and cue strength. |
| 🥁 **Bass pulse** | Deep 55 Hz hits. Tests bass redirect, LFE gain and the limiter. |
| 🌫 **Pink noise** | Noise that circles the room. Tests room size, wet level and reflections. |

### 🍱 Sound presets

| Preset | Character |
| --- | --- |
| 🎯 **Reference** | Balanced 5.1.4 room, neutral head model. |
| 🎬 **Cinema** | Wider stage, deeper bass, gentle room. |
| 🌌 **Wide stage** | 7.1.4 bed, strong cues, close listener. |
| 🎙 **Studio** | Near stereo with a light spatial touch. |
| 🔥 **Bass heavy** | Low end lifted and sent to the LFE. |

### 🧭 Liquid glass navbar

| Gesture | Result |
| --- | --- |
| 👆 **Tap** | Switch tab. The icon jumps, flips or turns into the new state. |
| ✊ **Long-press** | The glass bubble pops out and grows. |
| ↔️ **Drag** | The bubble follows your finger across the bar. Each icon you pass ticks with haptics. |
| 🖐 **Release** | Opens the tab under the bubble. |

Settings in the Navbar tab:

| Setting | Options |
| --- | --- |
| Glass style | Aurora · Mono glass · Sunset |
| Icon motion | Jump · Flip · Turn |
| Hold time | 80 – 600 ms |
| Bubble grow scale | 1.0x – 1.6x |
| Haptics | On / Off |
| Label in bubble | On / Off |
| Navbar style | Liquid glass / plain frosted |

### 👆 Echo Music bar gestures (experimental)

Tab gestures use a guarded touch-zone recognizer on Echo Music's own bottom bar. They are off by
default and have not been verified on a phone yet.

| Setting | Options |
| --- | --- |
| Double tap action | Off · Play / pause · Next track · Previous track · Shuffle on / off · Spatial on / off (temporary) |
| Triple tap action | Same list |

- Two or three quick taps on the same spot of Echo's bottom bar (within 340 ms) run the action.
- The first tap always reaches Echo. A repeated tap is only consumed when the action actually ran;
  otherwise Echo receives it normally.
- `Off` lets Echo handle repeated taps (for example scroll to top). Spatial on/off toggles the
  current Echo session only and resets when Echo restarts.
- Tab switching, open player, queue and scroll-to-top are **not offered**: Echo 1.4.12 R8-renames
  its navigation classes and the release build has no reliable hook for them. Long-press is not
  intercepted.

### 🖥 Dashboard tabs

| Tab | Highlights |
| --- | --- |
| 🏠 **Home** | Echo status, hook report, settings sync, quick actions, master switches, first-run checklist. |
| 🎚 **Sound** | Live preview, spectrum visualizer, presets and the full audio chain. |
| 🧊 **Navbar** | Interactive navbar preview, bubble settings and Echo bar gesture actions. |
| 📝 **Log** | Lines from Echo Music's process, with copy and refresh. |
| 🛠 **Tools** | Hook test, restart Echo, profiles, import/export, diagnostics. |

---

## 🚀 Install

1. **Download** `Echo-Music-Plus-0.8.0.apk` from the [latest release](https://github.com/NovaCraft123456/Echo-Music-Plus/releases/latest) (or the newest version there).
2. **Install** the APK. Keep the official Echo Music installed.
3. **Open Vector** (or LSPosed 1.9+), enable **Echo Music Plus**, and add **Echo Music** to its scope.
4. **Force-stop Echo Music** or reboot the phone. Then open Echo Music once.
5. Open **Echo Music Plus** from the launcher and tap **Test hook**. A report must come back.
6. Open the **Sound** tab, pick a sample and press ▶. Move the sliders and listen.

> [!NOTE]
> If no report comes back, the module is not running in Echo. Check the scope, check the Log tab, and restart Echo Music.

---

## 🔧 How it works

| Hook | Purpose | If it fails |
| --- | --- | --- |
| Media3 sink processor chain + player graph | Appends the binaural renderer after Echo's own DSP (equalizer, duck, silence detector, stereo widener, reverb). | Falls back to object-graph attach on the captured player. Echo stays normal. |
| `echo.music.iad1tya.playback.MusicService` | Captures the player and a Context. | Player actions do nothing. |
| `android.app.Application.onCreate` | Captures the real app Context and class loader. | Settings/version checks wait for it. |
| `android.app.Activity.dispatchTouchEvent` | Touch-zone recognizer for double/triple taps on Echo's bottom bar, Echo's `MainActivity` only. | Hook stays installed but inert; every touch passes through when Tab gestures is off. |

- **Settings flow:** dashboard app → framework remote preferences (`echoplus_settings`, through the Xposed service) → Echo Music's process (`getRemotePreferences`). Changes reach Echo within about one second.
- **Why live switch works:** the stage stays active for stereo formats and does a clean copy pass-through when spatial is off or bypassed. Toggling it never needs a new `configure()`.
- **Audio safety:** the input buffer is always consumed, the output buffer is only rewritten on the next `queueInput()`, layout changes rebuild state safely, and a peak limiter guards the output.
- **Log flow:** lines from Echo's process go over a broadcast to the app. Lines from other processes (the module app itself, framework processes) are dropped.

---

## ✅ What was checked

| Check | Result |
| --- | --- |
| Kotlin compile and debug APK build | ✅ Passed |
| APK manifest and metadata (package, version, provider, app class) | ✅ Checked |
| JVM unit tests (`testDebugUnitTest`) | ✅ 106 tests: bit-exact PCM16/float stereo passthrough, canonical 1–8 channel map and fold-down, decoder side/back/height routing, sliding-max limiter ceiling and look-ahead delay, room dry identity/retune/bypass, HRTF symmetry/strength/ITD/elevation, measured-HRTF FIR vs naive convolution and processor wiring, SOFA id encoding/registry/bundled resource/fallback, biquad, headphone strength 0, output-trim ramp, telemetry, decoder reuse, navbar bar geometry/slot tests, gesture tap-sequence state machine |
| Real phone with Echo Music and Vector | ⛔ Not possible in the VM. This is the first test on your phone. |
| Audio preview playback (AudioTrack) | ⛔ Not run in the VM |

---

## ⚠️ Known limits

- HRTF profiles are **estimated** from a head model by default. Measured-HRTF prototypes and SOFA datasets are opt-in; the bundled SOFA file is a small test dataset, and the SOFA reader is unverified on a phone.
- Heights in 5.1.4 / 7.1.4 are derived from the bed. Stereo music has no true height or surround channels.
- Hardware head tracking needs Android 13+ and a device that exposes `TYPE_HEAD_TRACKER`.
- Phone-sensor tracking measures the phone, not your head. It is experimental and off by default.
- Echo Music's own spatial reverb and this room stage are separate. Using both stacks two reverbs.
- Echo bar gestures use a touch-zone recognizer on Echo's bottom bar, not a navigation hook: Echo 1.4.12 R8-renames its navigation classes and does not call `navigate()` for selected-tab taps. Only player actions, shuffle and the temporary spatial toggle are available; route actions, open player, queue and scroll-to-top are not offered. Not yet verified on a phone.
- An entry inside Echo's own Settings is not implemented: the official 1.4.12 release APK keeps only structural hook points and R8-renames the settings composables. The honest fallback is the **Show in Echo Music** quick action in this dashboard, which opens the Echo package's launcher activity.
- Echo Music must be the verified 1.4.12 build. Other versions may miss hooks.

---

## 🛠 Build

```bash
# JDK 17 and Android SDK 36
gradle assembleDebug
```

GitHub Actions builds the APK (unit tests + `assembleDebug`) on every push to `main` and
`dev/0.8.0`, and uploads the debug APK as the `Echo-Music-Plus-0.8.1-debug` artifact. Version
tags do not publish a release from CI; signed releases are built locally with the release
keystore (see [`docs/RELEASE_SIGNING.md`](docs/RELEASE_SIGNING.md)).

Running notes: [`docs/NOTES.md`](docs/NOTES.md).

---

## 📄 License

GPL-3.0. Echo Music is GPL-3.0. Echo's audio chain and floating bar were read from the upstream source, which remains the property of its authors.
