# Echo Music Plus

An LSPosed / Vector module that adds a binaural virtual loudspeaker room, headphone correction,
a long-press bubble menu on the floating bar and a dashboard to the **installed** Echo Music
1.4.12 (`echo.music.iad1tya`).

It is not a fork and not a patched copy. Echo Music stays installed and unmodified.

- Module package: `dev.novacraft.echoplus`
- Xposed API: libxposed 102 (`minApiVersion=102`, `targetApiVersion=102`)
- Scope: `echo.music.iad1tya`
- Tested manager: Vector 2.2 (the current name of the LSPosed fork). LSPosed 1.9+ also works.

## Install

1. Download `Echo-Music-Plus-0.5.2.apk` from the latest release.
2. Install it. Keep the official Echo Music installed.
3. Open Vector, enable **Echo Music Plus**, and add **Echo Music** to its scope.
4. Force-stop Echo Music (or reboot), then open Echo Music once.
5. Open **Echo Music Plus** from the launcher and tap **Test hook**.
   A report must come back. If it does not, the module is not active - check the scope and reboot.

## What works in 0.5.2

- Fixed the Log tab. Vector also loads the module in its own app process. The log bridge in
  that process replaced the log from Echo Music, so the Log tab showed
  `dev.novacraft.echoplus` instead of `echo.music.iad1tya`. The module now stays idle outside
  Echo Music's process.
- Fixed the settings bridge. The dashboard now writes the `ep_*` settings to the framework's
  remote preferences through the Xposed service (`libxposed:service`). The module inside Echo
  Music reads that same group. The content provider query returned nothing from Echo Music's
  process on Android 11+, so Spatial audio stayed off (`active=false`).

## What works in 0.5.1

- Fixed the settings bridge: the module inside Echo Music now reads the module app's read-only
  settings provider first, instead of the empty Xposed remote preferences. The Test hook request
  and setting changes (spatial audio, bubbles, gestures) now reach Echo Music without a restart.
  The provider read now uses the value column by name.

## What works in 0.5.0

- Hooks for Echo Music 1.4.12 are now structural and multi-loader safe: the audio chain hook
  matches classes and methods by shape, the music service hook uses the verified
  `echo.music.iad1tya.playback` package and scans methods instead of assuming a name, and the
  navigation hook skips a missing or shrunk `NavController` without stopping other hooks.
- Hook build warnings in the audio chain hook are fixed. Matched class and method names are
  logged at debug level.

## What works in 0.4.0

- Fixed the hook layer: it no longer links Echo's own classes (Media3 `Player` /
  `AudioProcessor`) directly. Under the framework's module class loader those classes are not
  visible, which crashed `HookManager` at load time. Host classes are now reached by reflection
  only, and the binaural stage is attached through a dynamic proxy over `AudioProcessor`.
- Logs reach the app: the `LOG_LINES` broadcast now matches the receiver filter and names the
  receiver explicitly. The buffer holds 1500 lines with milliseconds, stack frames and loader
  details. The hook report lists framework name/version/API, process, context state, settings
  source, class lookup results, hook states and bridge status.

## What works in 0.2.0

- Hook install in two passes: `onPackageLoaded` and `onPackageReady`. The second pass uses the real
  app class loader, which fixes the common "module is on but no hook is live" case.
- Test hook: one tap sends a request into Echo's process. The module writes a full report to logcat
  and to the manager log, and sends the report back to the app. The last log line is an ERROR line,
  so it is easy to find in the Vector log.
- Restart Echo Music from the app. With root it force-stops the process and opens it again.
  Without root it only reopens the app and says so.
- Long-press bubble menu on the floating bar: touch overlay, six configurable bubbles, swipe to
  choose, haptic tick, adjustable hold time and size. The bar keeps its own look and code.
- Binaural renderer: 5.1.4 and 7.1.4 layouts, synthetic HRTF profiles, distance, room simulation,
  headphone correction EQ, output limiter, immediate bypass.
- Tab gestures: double and triple tap actions through the navigation callback.
- New dashboard: four tabs (Home, Sound, Floating bar, Tools) with plain labels and short help text.
- Profiles, import and export by clipboard.

## Trade-off of the bubble menu

Echo's bar is a Compose `combinedClickable`. There is no hook that adds a bubble menu and keeps the
bar code and look. So the module uses a touch overlay:

- It watches touches on the activity and takes the gesture after the hold time.
- It sends a cancel to Echo, so the bar's own long-press does not also fire.
- It draws its own view on top of the window and removes it when the menu closes.

The bar keeps its exact look and code. The bubbles are drawn by the module, so their colours and
sizes are ours, not Echo's. This has not been run on a phone yet; the first test is on the user.

## Known gaps

See [docs/NOTES.md](docs/NOTES.md). SOFA import, offline source separation and verified hardware
head tracking are not done.

## Build

GitHub Actions builds the APK on every push to `main` and attaches it to the `v0.5.2` release.

Local build: `gradle assembleDebug` with JDK 17 and Android SDK 36.

## License

GPL-3.0. Echo Music is GPL-3.0. The floating bar and Echo's DSP were read from the upstream
source, which remains the property of its authors.
