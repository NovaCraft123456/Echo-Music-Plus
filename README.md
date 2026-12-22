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

## ✨ What is new in 0.7.0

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

### 🖥 Dashboard tabs

| Tab | Highlights |
| --- | --- |
| 🏠 **Home** | Echo status, hook report, settings sync, quick actions, master switches, first-run checklist. |
| 🎚 **Sound** | Live preview, spectrum visualizer, presets and the full audio chain. |
| 🧊 **Navbar** | Interactive navbar preview and bubble settings. |
| 📝 **Log** | Lines from Echo Music's process, with copy and refresh. |
| 🛠 **Tools** | Hook test, restart Echo, profiles, import/export, diagnostics. |

---

## 🚀 Install

1. **Download** `Echo-Music-Plus-0.7.0.apk` from the [latest release](https://github.com/NovaCraft123456/Echo-Music-Plus/releases/latest) (or the newest version there).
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
| `Navigation` (optional) | Tab gestures where a NavController exists. | Skipped with one log line in Echo 1.4.12. |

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
| JVM unit tests (`testDebugUnitTest`) | ✅ 36 tests: bit-exact PCM16/float stereo passthrough, canonical 1–8 channel map and fold-down, decoder side/back/height routing, sliding-max limiter ceiling and look-ahead delay, room dry identity/retune/bypass, HRTF symmetry/strength/ITD/elevation, biquad, headphone strength 0, output-trim ramp, telemetry, decoder reuse |
| Real phone with Echo Music and Vector | ⛔ Not possible in the VM. This is the first test on your phone. |
| Audio preview playback (AudioTrack) | ⛔ Not run in the VM |

---

## ⚠️ Known limits

- HRTF profiles are **estimated** from a head model. None is a measured set. SOFA import is not done.
- Heights in 5.1.4 / 7.1.4 are derived from the bed. Stereo music has no true height or surround channels.
- Hardware head tracking needs Android 13+ and a device that exposes `TYPE_HEAD_TRACKER`.
- Phone-sensor tracking measures the phone, not your head. It is experimental and off by default.
- Echo Music's own spatial reverb and this room stage are separate. Using both stacks two reverbs.
- Navigation gestures depend on a `NavController` hook, which Echo 1.4.12 hides from the module. Tab gestures stay off unless a hook point exists.
- Echo Music must be the verified 1.4.12 build. Other versions may miss hooks.

---

## 🛠 Build

```bash
# JDK 17 and Android SDK 36
gradle assembleDebug
```

GitHub Actions builds the APK on every push to `main`. A push of a version tag `v*` (for example `v0.7.0`) publishes the GitHub release with the APK and its SHA-256.

Running notes: [`docs/NOTES.md`](docs/NOTES.md).

---

## 📄 License

GPL-3.0. Echo Music is GPL-3.0. Echo's audio chain and floating bar were read from the upstream source, which remains the property of its authors.
