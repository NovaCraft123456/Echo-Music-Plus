# Echo Music Plus

An LSPosed module that adds a binaural virtual loudspeaker room, headphone correction and floating
bar gestures to the **installed** Echo Music 1.4.12 (`echo.music.iad1tya`).

It is not a fork and not a patched copy. Echo Music stays installed and unmodified.

- Module package: `dev.novacraft.echoplus`
- The APK also contains the dashboard app (open it from the launcher)
- Xposed API: libxposed 102 (`minApiVersion=102`)
- Scope: `echo.music.iad1tya`

## Install

1. Download `Echo-Music-Plus-0.1.0.apk` from the latest release.
2. Install it. Keep the official Echo Music installed.
3. Open LSPosed, enable **Echo Music Plus**, and make sure the scope contains **Echo Music**.
4. Reboot, then open **Echo Music Plus** from the launcher.
5. Play a track in Echo Music.

## What works in 0.1.0

- Module foundation: LSPosed entry, version check, remote settings, diagnostics screen.
- Audio hook: the renderer is appended after Echo's own DSP chain (equalizer, duck, silence
  detector, stereo widener, spatial reverb). Echo's chain is untouched.
- Binaural renderer: 5.1.4 and 7.1.4 layouts, synthetic HRTF profiles, distance, room simulation
  (early reflections and a short late tail), headphone correction EQ, output limiter, bypass.
- Floating bar gestures: double and triple tap actions through the navigation callback.
- Profiles, import and export by clipboard.

## Known gaps

See [docs/NOTES.md](docs/NOTES.md). The long-press bubble menu, SOFA import, offline source
separation and verified hardware head tracking are not done yet.

## Build

GitHub Actions builds the APK on every push to `main` and attaches it to the `v0.1.0` release.

Local build: `gradle assembleDebug` with JDK 17 and Android SDK 36.

## License

GPL-3.0. Echo Music is GPL-3.0 by its authors. See [LICENSE](LICENSE).
