# Hook Architecture — Echo Music Plus on Echo Music 1.4.12

Scope: how `dev.novacraft.echoplus` injects into `echo.music.iad1tya` (Echo Music v1.4.12,
versionCode 173) with libxposed API 102. Every statement is grounded in the module source, the
Echo 1.4.12 source clone (`E:\Temp\opencode\echo-music-ref`, tag `f6cc394`), or the official
1.4.12 release APK (`E:\Temp\opencode\echo-apk\EchoMusic-1.4.12.apk`, class dump
`packages.txt`).

---

## 1. Entry point and lifecycle

`app/src/main/resources/META-INF/xposed/`:

- `module.prop`: `minApiVersion=102`, `targetApiVersion=102`.
- `java_init.list`: `dev.novacraft.echoplus.EchoPlusModule`.
- `scope.list`: `echo.music.iad1tya`.

`EchoPlusModule : XposedModule()` (`EchoPlusModule.kt`):

| Callback | Behavior |
| --- | --- |
| `onModuleLoaded` (:34-56) | Attaches log sink; logs process/PID/UID/SDK/framework/API/loader. Starts `LogBridge` **only** when `param.processName == "echo.music.iad1tya"` — the module app's own process and framework processes must not run hooks or overwrite the log. |
| `onPackageLoaded` (:58-69) | If package matches, calls `start(param.defaultClassLoader, null)`. Marks first package loaded. |
| `onPackageReady` (:76-94) | Re-invokes `installWith(param.classLoader)` for missing hooks and registers `defaultClassLoader`; else calls `start(classLoader, defaultClassLoader)`. |
| `onHotReloading` (:97-100) | Returns `false` (declines hot reload so running hooks/proxies stay in one code generation; user must force-stop Echo). |

`start()` (:102-121) creates one `HookManager(this, loader)`, runs `installWith(loader)` inside
try/catch ("Hook installation failed; Echo is unchanged"), creates a `ModuleSettingsReader`, then
starts two daemon threads:

1. **`EchoPlusSettings`** (:123-180) — loop every 1 s:
   - `settingsReader.read()` → `hookManager.applySettings(settings)`;
   - `handleTestRequest(settingsReader, hookManager, settings)`: if `ep_test_request` changed,
     run `HookSelfTest.run(...)`;
   - `HookSelfTest.deliver(hookManager)` retries a pending report;
   - every 10 s reads Echo's `versionName` via `PackageManager`; logs version-support warning
     (throttled 5 min);
   - `hookManager.updateTracking()`;
   - `Thread.sleep(1_000)`.
2. **`EchoPlusTracking`** (:206-228) — loop every 16 ms: if tracker exists and `activeMode != "off"`,
   set `processor.headYawDeg = if (tracker.available && !tracker.isStale()) tracker.yawDeg else 0f`.
   Note: the thread itself wakes at 60 Hz even when tracking is off.

Class-loader constraint: the module runs in its own loader, whose parent does **not** see Echo's
classes. Every host class must be resolved through `HookManager.findClass` which tries, in order
(`HookManager.kt:186-240`): `echoLoader`, every registered extra loader (context/app/service/
player/`onPackageReady` default loader, wrapped `ContextWrapper` loaders), player/service class
loaders, module loader, thread context loader, boot loader. Hooks must never link Media3 or
Navigation types at compile time; all host interaction is done through `Any`, reflection and
dynamic proxies. `AudioProcessorHandler`/`ChainProxyHandler`/`AudioGraphHooks` obey this;
`AudioChainHooks.kt` imports `java.lang.reflect.*` and `java.nio.ByteBuffer` only.

---

## 2. HookManager state and install pass

State fields (`HookManager.kt`): captured `hostContext`, `player`, `navController`,
`serviceClassName`, `resolvedServiceClass`, `headTracker`, `processor`
(`EchoPlusSpatialProcessor`), `settings`/`lastSettings`, hook flags
(`contextHookInstalled`, `audioHookInstalled`, `serviceHookInstalled`, `playerHookInstalled`,
`navHookInstalled`, `touchHookInstalled` legacy), `audioChainHooks` count, `audioProcessorInserted`,
`audioWeakHookCount`, `audioAttachArmed`, `audioAttachStatus`, `classStatus` map, `hookErrors`
list, caches for fields/audio component/sink detection.

`installWith(classLoader)` (:113-125):

```
registerLoader(classLoader, "echoLoader")
if (!contextHookInstalled)            installContextHook()
if (!audioHookInstalled || audioChainHooks == 0) installAudioChainHook()
if (!serviceHookInstalled)            installMusicServiceHook()
if (!navHookInstalled)                installNavigationHook()
```

Each hook installation is individually wrapped (`try/catch` → `fail(...)` or `hookErrors.add`);
one failure never aborts the others. `captureContext` (:276-302) records host context once and
calls `updateTracking()` + `retryMissingHooks()` (:305-312), which re-attempts audio/service/
navigation installs if a new loader arrived.

---

## 3. Hook points — ground truth vs. what the code expects

### 3.1 Context capture — `Application.onCreate`

- Installed on `android.app.Application.onCreate` (`HookManager.kt:255-274`); after
  `proceed()`, calls `captureContext(this, "Application.onResume")` (label is a copy-paste
  wart).
- Needed because remote prefs, the content-provider fallback, `PackageManager` version lookup,
  sensor manager and broadcasts all require a `Context`.
- Failure mode: logged; settings keep waiting for a context.

### 3.2 Audio chain — named path (`AudioChainHooks.kt`)

What it tries, in order (`installAudioChainHook`, :21-93):

1. `findClass("androidx.media3.common.audio.AudioProcessor")`. If absent, it calls
   `discoverAudioProcessorInterface()` (:99-135) which looks for arrays of an
   "AudioProcessor-like" interface in the constructors/methods of the named chain/sink classes,
   or in Echo's `DspControllerImpl` list return types.
2. Hooks constructors of `DefaultAudioSink$DefaultAudioProcessorChain` (and alternate chain name)
   that take an `AudioProcessor[]` (`hookProcessorArrayTargets`, :190-243) and replaces the array
   argument with `appendOurProcessor(existing, iface)`.
3. Hooks methods of `DefaultAudioSink` / `DefaultAudioSink$Builder` taking an `AudioProcessor[]`,
   plus `hookChainSetter` (:251-301): any one-arg setter whose parameter is an interface with a
   no-arg array getter returning an AudioProcessor-like component type; wraps the supplied chain
   in a `Proxy` (`ChainProxyHandler`, :303-331) whose array getter returns the original array
   plus our proxy.
4. Weak hook on Echo's `DspControllerImpl.getAudioProcessors()` (:138-181): returns a copy of the
   list plus our proxy. Documented as weak because `MusicService.createRenderersFactory` builds
   the sink chain from local processor instances, not from the DspController list
   (`MusicService.kt:5914-5941` in the Echo source).
5. Always sets `audioAttachArmed = true` and, if a player is already captured, calls
   `attachAudioToPlayerGraph(player)` (:66-89).

If nothing named was found, it logs `"Audio chain: no named hook point; will attach our
AudioProcessor through the player graph"` and reports
`audioHookInstalled = true` with `audioChainHooks = 0` (the graph fallback is "armed", not yet
attached).

**Echo 1.4.12 release APK reality** (from `packages.txt`):

- No `androidx.media3.common.audio.*` classes → `AudioProcessor` lookup fails.
- No `androidx.media3.exoplayer.audio.*` classes → `DefaultAudioSink`,
  `DefaultAudioProcessorChain`, `Builder` lookups fail.
- No `echo.music.dsp.controller.*` classes → DspController lookup fails.
- Therefore `discoverAudioProcessorInterface()` returns `null`, no named hook installs, and the
  module depends entirely on `AudioGraphHooks`.
- Only `androidx.media3.exoplayer.ExoPlayer` (a kept shell) and other non-audio entry points
  survive; the real player implementation and its sink chain are obfuscated/repackaged.

### 3.3 Audio chain — structural path (`AudioGraphHooks.kt`)

`attachAudioToPlayerGraph(player)` (:21-102) runs on the captured player:

- BFS over object fields (`instanceFields`, cached; skips static and primitive fields; traverses
  non-`java.*`/`android.*`/`kotlin.*` objects; skips `Context`, `Looper`, `Handler`, `Thread`,
  class loaders, reflective objects, collections, maps, throwables). Limits: `visited < 4000`,
  object depth < 10, array depth < 6, up to 12 elements of each non-processor array, **renderer
  arrays are pushed to the front** (`addFirst`) and AudioSink-like objects are prioritized
  (`isAudioSinkLike`: an interface method `(ByteBuffer, long, int) -> boolean`, :153-175).
- Recognizes a processor array when the component type is an interface with methods
  (`isAudioProcessorComponent`, :177-192): one `(ByteBuffer) -> void`, one `() -> ByteBuffer`,
  and at least one `() -> boolean`.
- Replaces the field value with `appendOurProcessor(value, iface)` (new array = original entries
  + idempotent proxy singleton per interface, `AudioChainHooks.kt:333-368`). Logs
  `"Binaural renderer inserted at index N of M: [...]"` and
  `"Attached binaural processor through graph: <class>.<field> ..."`.
- Success sets `audioHookInstalled = true`, `audioAttachArmed = true`,
  `audioAttachStatus = "attached via player graph (N array(s))"`.
- Failure logs either `"Audio graph scan saw N processor arrays but could not update them"` or
  `"Audio graph scan found no AudioProcessor array from <player class> (visited=…)"`.

Risks / open questions:

- **Array-copy risk:** if the sink's constructor already copied the processor array into another
  field (Media3 `DefaultAudioProcessorChain` stores the array reference; `DefaultAudioSink` keeps
  the chain), setting the field on the *chain object* is enough only if the chain is not final in
  the sink or was not read yet. If the sink holds a `final AudioProcessor[]` copied at
  construction, replacing the chain's field does **not** change what `DefaultAudioSink` drains.
  This must be verified on device via logs (`queueInput` called on our proxy, telemetry lines).
- **Graph traversal blind spots:** fields of type `java.*`/`android.*`/collections are skipped,
  so a sink reachable only through a collection or wrapper in an excluded package is missed.
  Depth/visited caps may cut off a deep ExoPlayer graph.
- **Proxy method mapping:** `AudioProcessorHandler` (:389-626) matches calls by descriptor and
  by call order because R8 may have renamed interface methods:
  - `queueInput(ByteBuffer)->void` by descriptor;
  - `getOutput()->ByteBuffer` by descriptor;
  - `configure(AudioFormat)->AudioFormat` by `(1 param, returns param type)` and reads
    `sampleRate`/`channelCount`/`encoding` by field name first, else by value heuristics
    (rate 8000..768000 Hz, channels 1..8, encoding 2 or 4, plus bytes-per-frame field match);
    constructs a new `AudioFormat(int,int,int)` for stereo output;
  - `getDurationAfterProcessorApplied(long)->long` passes through;
  - boolean getters: `isActive`/`isEnded` by name, else the first boolean call after `configure`
    is assumed `isActive`, the next new boolean is assumed `isEnded`, anything unmapped returns
    `isEnded()` (safe = false);
  - no-arg void calls: `flush`/`reset`/`queueEndOfStream` by name, else heuristics based on
    "just configured"/"input queued"; unknown methods log a warning and return default.
  - If the host calls a method whose descriptor does not match these shapes (e.g. extra
    `AudioProcessor` default methods in Media3 1.7.1), the proxy returns a default value. Any
    mismatch will surface as telemetry silence or wrong boolean answers.
- The proxy's `configure` always makes the processor active for PCM16/PCM_FLOAT 1–8 ch and returns
  a stereo `AudioFormat`. If `AudioFormat` integer-field heuristics misidentify fields (e.g.
  `channelCount` vs `bytesPerFrame` when values coincide: 2 channels * 2 bytes = 4 = `ENCODING_PCM_FLOAT`
  — both are 4!), `readAudioFormat` may pick the wrong encoding/channels. This is a concrete
  ambiguity to test: for stereo PCM16 (encoding=2, ch=2, bytesPerFrame=4) the encoding loop only
  accepts 2 or 4 so candidate `enc=2` is found before `enc=4`? It iterates fields in declaration
  order, so whichever int field it sees first can win. Needs a unit test with fake format classes.
- The module's `EchoPlusSpatialProcessor` is pure Kotlin (no Media3 imports); it is wrapped by
  `audioProxy(iface)` (`AudioChainHooks.kt:333-342`).

### 3.4 MusicService and player capture (`MusicServiceHooks.kt`)

- `installMusicServiceHook` (:21-138) tries `Compat.musicServiceCandidates()` in order:
  `echo.music.iad1tya.playback.MusicService`, `com.music.echo.playback.MusicService`,
  `echo.music.iad1tya.MusicService`, `com.music.echo.MusicService`.
- In the release APK, `echo.music.iad1tya.playback.MusicService` **exists** (166 methods,
  obfuscated names).
- Hooks lifecycle methods `onCreate`, `onStartCommand`, `onBind`, `onDestroy` in the class
  hierarchy (:49-73). After `proceed()`, calls `captureContext(self, "MusicService.<method>")`
  and `capturePlayersFromService(self, source)` (:214-238): scans instance fields for
  Player-like objects and calls `capturePlayer`.
- Hooks zero-arg, non-void, non-static methods on the service class whose return type is
  player-like (`looksLikePlayerType`, :205-212: resolved Player interface or structural
  `play`/`pause`/`isPlaying` methods), or named `createExoPlayer`/`getExoPlayer`/`getPlayer`
  (:78-111). In 1.4.12 source the real factory is `private fun createExoPlayer(): ExoPlayer`
  (`MusicService.kt:2419`), R8-renamed to something like `x0()` in the APK; it is matched by
  return type if the return type resolves to the `ExoPlayer`/Player class.
- Hooks `ExoPlayer.Builder.build()` or its structural twin (`installPlayerBuilderHook`,
  :140-179; candidates in `Compat.playerBuilderCandidates()`). In the release APK
  `ExoPlayer$Builder` does not exist by name, so this fallback likely does not install either.
- `capturePlayer` (:239-259) stores the player and, when new, triggers
  `attachAudioToPlayerGraph(player)`.

In the release APK, the expected working capture path is therefore: MusicService lifecycle
hooks → scan service fields → find the `ExoPlayer`-typed field(s) (`t1`, `u1`, `v1` per the
decompile summary) → `capturePlayer` → `primaryPlayer` → `AudioGraphHooks`.

### 3.5 Gesture touch-zone recognizer (`GestureHooks.kt`)

The dead `NavigationHooks`/`NavController.navigate` path was removed: the release APK has no
`androidx.navigation.*` class, so `navController` stayed null and tab gestures never fired.

The replacement (Milestone 3) is `installGestureHook()`, a hook on
`Activity.dispatchTouchEvent(MotionEvent)`:

- Installed once; acts only when the dispatching activity is Echo's `MainActivity`
  (`echo.music.iad1tya.MainActivity`, name confirmed in the release manifest).
- Inert unless `masterEnabled && gesturesEnabled` (checked per event, so the 1 s settings poll
  turns it on/off without a restart). When inert, the recognizer is reset.
- Only single-pointer taps inside the bottom bar strip count. Bar bounds are the union of
  Echo's classic floating toolbar (72 dp high, 16 dp side margins, max 480 dp, bottom padding
  = nav inset + 12 dp) and optional floating bar (nav inset + 8 dp) layouts
  (`NavBarGeometry`). Movement beyond touch slop, a hold longer than 260 ms, multi-touch,
  down/up outside the bar, or down/up in different tap slots cancel the sequence.
- Repeated taps on the same slot within 340 ms of the previous tap count: 2 runs
  `gestureDouble`, 3 runs `gestureTriple`. First tap and single taps always pass through.
- The repeated tap is consumed only when the action really executed; the consumed event is
  answered with a synthetic ACTION_CANCEL so Compose does not keep a pressed state.
- Supported actions: `PLAY_PAUSE`, `NEXT`, `PREVIOUS`, `SHUFFLE` (via the captured player)
  and `SPATIAL_TOGGLE` (temporary until Echo restarts). `OFF` and `DEFAULT` pass through.
  Route actions, `OPEN_PLAYER`, `SCROLL_TOP` and `QUEUE` are unavailable on 1.4.12 and are not
  offered; `runAction` now distinguishes "method exists and ran" from "not reachable" via
  `playerCall`/`CallResult`.

Release APK reality: the hook point itself is a framework method and works without Echo class
names beyond the manifest activity name. What remains unverified is the geometry on real
devices (classic vs floating bar, inset changes) and the runtime behavior of the repeated
taps.

### 3.6 Gesture timing logic (`NavGestureRecognizer.onUp`)

```
if (!tracking || moved || multiTouch) -> not a tap (pass)
if (duration > maxTapMs) -> not a tap (pass)
if (down/up not both in bar, or slots differ) -> not a tap (pass)
if (slot == lastSlot && now - lastTapAt <= tapTimeoutMs) sequence++ else { lastSlot = slot; sequence = 1 }
if (sequence > 3) sequence = 1
if (sequence == 1) -> Decision(consume = false, tapSequence = 1)
action = if (sequence == 2) gestureDouble else gestureTriple
if (action == OFF || action == DEFAULT) -> Decision(consume = false, action = action)  // pass through
else -> Decision(consume = true, action = action)
```

Notes:
- First tap always passes through; the double tap only runs when the action executed.
- `OFF` and `DEFAULT` both let Echo handle the repeated tap (for example scroll to top).
- `inAction` guards re-entrancy of `runAction`.

### 3.7 Touch overlay (removed)

`touchHookInstalled` is gone. The dashboard's `LiquidGlassNavBar` is an ordinary Compose
component inside the module app, not an overlay in Echo.

---

## 4. Settings path into Echo

1. Dashboard writes `dev.novacraft.echoplus` shared prefs `"echoplus_settings"` (`PrefsSchema`).
2. `RemotePrefsBridge` (dashboard side, bound to LSPosed service) mirrors all `ep_*` keys with
   plain types into the framework's remote preference group `echoplus_settings`.
   (`RemotePrefsBridge.kt:20-120`; service API 101.0.0 dependency.)
3. Inside Echo, `ModuleSettingsReader` (`ModuleSettings.kt:34-190`) obtains two sources:
   - a read-only `ContentProvider` (`SettingsProvider`, authority
     `dev.novacraft.echoplus.settings`, only `ep_*` rows), queried with an 800 ms cache
     (`:162-190`);
   - `XposedInterface.getRemotePreferences("echoplus_settings")` (`:38-44`).
   `read()` asks `providerValues()` first for every key and uses the remote prefs only for keys
   the provider did not return (`:71-112`). The comments disagree about which source is primary:
   `RemotePrefsBridge.kt:9-15` says Android 11+ package visibility makes the provider unreliable
   in Echo's process and remote prefs are the bridge, while `ModuleSettings.kt:72-74` calls the
   provider the live source. In practice, if the provider query returns rows it wins even if the
   remote store holds a newer value; if it returns nothing, remote prefs are used. This is
   logged in the diagnostic line (`providerKeys=`, `remoteKeys=`) and tracked as H-7.
4. `ModuleSettingsReader.read()` maps keys to `ModuleSettings` every poll. `SettingsStore` in
   the dashboard is the only writer. The module never writes Echo's DataStore.

`ModuleSettings` fields: `masterEnabled` (default true), `gesturesEnabled` (false),
`gestureDouble`/`gestureTriple` (OFF), `testRequest` (0), `spatial: SpatialParams` (enabled=false, bypass=false, layout 5.1.4,
neutral HRTF, room off, HP off, limiter on at -1 dB, tracking off). Legacy dead prefs
(`gestureLongPress`, `bubblesEnabled`, `bubbleActions`, `bubbleHoldMs`, `bubbleHaptic`,
`bubbleStrength`) were removed from the settings reader; old exported profile keys are
ignored on import.

`HookManager.applySettings`:

```kotlin
processor.params = if (newSettings.masterEnabled && !runtimeSpatialOff)
    newSettings.spatial else newSettings.spatial.copy(enabled = false, bypass = true)
```

Master off therefore forces the passthrough path with `bypass=true` → stereo PCM copied
bit-exact, but **note** `configure()` stays active for PCM16/PCM_FLOAT 1–8ch regardless, so
"Echo unchanged when Plus off" holds for stereo PCM16/float (bit-exact copy) but for >2-channel
or other encodings the stage's passthrough still folds/rewrites the bytes. Also the stage still
sits in the chain (an extra proxy hop) even when everything is off. For "Echo unchanged when
Plus off" on stereo (the norm) this is bit-exact; multichannel passthrough is not a bit-exact
no-op. That is a relevant caveat for the requirements.

---

## 5. Self-test and log bridge

- `EchoPlusLog` mirrors every line to logcat + framework log + `LogBuffer` (in Echo's process).
  `LogBuffer`: 1500 lines, 1200 chars/line, synchronized, `version` counter; snapshots capped at
  400,000 chars because Android binders cap at 1 MB.
- `LogBridge` (`LogBridge.kt`): daemon thread every 1500 ms; if `LogBuffer.version` changed and
  process is Echo, sends snapshot broadcast `dev.novacraft.echoplus.LOG_LINES` explicitly to
  `dev.novacraft.echoplus.receiver.HookReportReceiver` (ComponentName explicit; receiver is in
  the module app).
- `HookSelfTest.deliver(manager)` (:55-74) retries a pending report until a Context exists, then
  sends it the same way (`dev.novacraft.echoplus.HOOK_REPORT`). Single-flight/pending logic.
- `HookSelfTest.build` (:76-153) report contains: module version, time, process/PID/UID, Android
  version, framework name/version/versionCode/API, Echo version + supported flag, Context state,
  Echo class-loader chain, settings source, settings values (including `testRequest`), processor
  active/processing/bypass/telemetry line, captured player class, fresh lookups of
  `Compat.requiredClasses()`, every hook flag via `manager.summary()` + `classStatus` +
  `hookErrors`, log bridge status, last report delivery, final `result:`. The gesture hook
  lines report installed/gated status, the last recognized tap sequence and last action
  result; the spatial runtime override is reported separately.
- `HookReportReceiver` (dashboard side) saves `HOOK_REPORT` + `HOOK_REPORT_AT` to prefs and
  appends module log lines to the app's log file (off the main thread).

Use: open Echo once after install, tap "Test hook" in the dashboard → report shows which of the
named hooks were skipped/found and whether the graph attach succeeded. On the official APK the
report is expected to show missing `Audio chain` / `AudioSink` / `AudioProcessor` /
`ExoPlayer.Builder` names, MusicService hook installed, the gesture hook line
(`installed ... active=false ...` unless Tab gestures is on), and (if the graph
scan succeeds) `Audio chain hook: attached via player graph (N array(s))`. Until a device run
exists, this expectation is **unverified**.

---

## 6. Failure-mode matrix

| Hook | Install target | Failure mode | Echo impact if it fails | Current status on 1.4.12 release APK |
| --- | --- | --- | --- | --- |
| Context | `Application.onCreate` | `fail(...)` logged, context null | settings/test/tracking wait | expected OK (framework method) |
| Audio chain (named) | media3 chain/sink ctors/methods/setters + DspController list | skipped, graph fallback armed | none | **absent in APK** → skipped |
| Audio graph | fields reachable from player | logs warning, `classStatus` note | spatial stage never inserted (silence of features; Echo normal) | **unverified** |
| MusicService | class exists; lifecycle + factory methods | `not found` or no matching method | no player capture → no graph attach, no playback actions | class exists; lifecycle hooks expected OK; field scan/factory unverified |
| Player builder | `ExoPlayer.Builder.build` | returns without note | fallback only | name likely absent |
| Gesture touch zone | `Activity.dispatchTouchEvent` (Echo `MainActivity` only) | skipped line in `classStatus` | every touch passes through | installed on 1.4.12 (gestures gated by settings) — runtime unverified |
| Touch overlay | — | removed in 0.6.0 | — | not installed by design |

---

## 7. Root-cause observations and constraints for Milestone 2+

1. **The graph-attach path is the critical path for spatial audio in the release APK.** Before
   building new features on it, Milestone 1 should add better diagnostics (e.g. log what
   `capturePlayersFromService` sees: field names/types of player-like candidates, whether
   `attachAudioToPlayerGraph` found sink-like objects and processor arrays, and whether
   `queueInput` was ever invoked on the proxy) so the next device test yields actionable data.
2. **Navigation cannot be hooked by class name.** Options for Milestone 3 (gestures) and
   Milestone 4 ("Show in Echo Music"):
   - hook Compose Navigation's *implementation* by structural search over loaded classes (find
     classes with a `navigate`-like method taking String or Compose runtime anchors), which is
     fragile across versions;
   - attach to the **Activity/Compose** layer: e.g. hook `Activity.dispatchTouchEvent` again
     (touch overlay) as the least invasive route for gestures, or hook Compose's recomposition /
     semantics; a settings entry inside Echo requires finding the settings composable tree
     (R8-renamed) or an accessibility/service overlay alternative — none are trivial;
   - document clearly that Echo's own navbar is a Compose `FloatingNavBar`/`AppFloatingNavBar`
     (`MainActivity.kt:1612`, `ui/component/FloatingNavBar.kt`), not an XML/View hierarchy.
3. **Avoid extra named assumptions**: `Compat.requiredClasses()` reports 8 names, 5 of which are
   absent in the release APK. That is expected; the self-test result line should not treat this
   as a module failure.
4. **Keep every hook optional**: any new structural search must be wrapped and bounded (avoid
   walking the whole heap; cap classes/time), and must never throw into Echo's code paths.
5. **No write to Echo preferences**; settings stay in `echoplus_settings` /
   framework remote prefs.
6. **Hot reload is declined**; changing module code requires force-stop of Echo.

---

## 8. Suggested diagnostics additions (for Milestone 1/2)

- Log every field scanned in `capturePlayersFromService` (name, type, whether player-like).
- In `attachAudioToPlayerGraph`, log sink-like object found and the visited count/depth at exit.
- In `AudioProcessorHandler`, count and log `queueInput`/`configure`/`flush` calls in the report
  (blocks, last format) so the self-test proves the proxy is actually in the chain.
- In `HookSelfTest`, add a dedicated line: `graph attach: <audioAttachStatus>` and
  `proxy configured: yes/no`.
- These are diagnostic-only and must not log audio data or personal data.
