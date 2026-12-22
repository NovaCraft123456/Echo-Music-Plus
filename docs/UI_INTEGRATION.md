# UI Integration — Dashboard Navbar, Echo Navbar, Settings Entry

Scope: the module's own Compose dashboard (`dev.novacraft.echoplus`), the Echo Music 1.4.12 UI
that the module wants to integrate with (host source clone `E:\Temp\opencode\echo-music-ref`,
tag `f6cc394`), and the official 1.4.12 release APK (`E:\Temp\opencode\echo-apk`, class dump
`packages.txt`). All line numbers refer to the audited commit `28d7e74` unless marked "Echo".
No part of this document is based on running the UI on a device; there is no device attached.

---

## 1. Dashboard shell

### 1.1 Entry and navigation state

- `ui/MainActivity.kt`: edge-to-edge activity; builds `SettingsStore(this)`, applies a dark
  Material theme and calls `EchoPlusApp(store)`.
- `ui/Dashboard.kt:67` `EchoPlusApp`:
  - `dest` is `remember { mutableStateOf(Dest.HOME) }` — **not** `rememberSaveable`, so the
    selected tab resets to Home on process death / configuration change (`Dashboard.kt:68`).
  - `revision` increments every 1500 ms via `LaunchedEffect` (`Dashboard.kt:69-76`); `navEnabled`
    and `config` are re-read from `SettingsStore` on every `revision` (`Dashboard.kt:77-78`).
    Every tab also receives `revision` and an `onChanged` callback that bumps it.
  - Content switches with `AnimatedContent` over `Dest` (`Dashboard.kt:80-103`); each screen is
    wrapped in `statusBarsPadding()`.
  - Bottom bar (`Dashboard.kt:104-120`) is either `LiquidGlassNavBar` (default, when
    `ep_nav_enabled` is true) or `ClassicNavBar` (plain row). It sits above `navigationBarsPadding`.
- `ui/LiquidNavBar.kt:76` defines the five destinations: `HOME`, `SOUND`, `NAV`, `LOG`, `TOOLS`.
  This is the module's dashboard navbar only; it is **not** Echo's navbar.

### 1.2 Screens

| Dest | Composable | Main content (from source) |
| --- | --- | --- |
| HOME | `HomeScreen` (`Dashboard.kt:122-359`) | Echo version lookup (`EchoControl.versionName`), status pills (`hookOk = report.contains("installed")`), quick actions (Test hook, Restart Echo, Open Echo), switches (Module features, Spatial audio, Liquid glass navbar, Tab gestures), "New in 0.6.0" card, "First run" checklist. |
| SOUND | `SoundScreen` (`SoundScreen.kt`) | Live preview card, presets, spatial controls, head HRTF model, room, headphone correction, head tracking, output protection; spectrum visualizer. Pushes `PreviewEngine.setParams(store.readSpatial())`, `setProcessed`, `selectSample` and polls telemetry every 120 ms; stops preview on dispose. |
| NAV | `NavbarScreen` (`NavbarScreen.kt`) | Live preview of `LiquidGlassNavBar` with its own `preview` state (`NavbarScreen.kt:33`) and a "dragging" flag; controls for glass style, icon motion, hold time, bubble scale, haptic, labels; copy on bubble behavior. |
| LOG | `LogScreen` (`LogScreen.kt`) | Echo log card (copy/refresh/clear), app log + mark, "This app", "What to look for". |
| TOOLS | `ToolsScreen` (`ToolsScreen.kt`) | Hook test card (run/copy/test again, report text), Profiles card (save/reset/apply/delete/export/import), Diagnostics card. |

Shared visual components live in `ui/Components.kt` (Aurora background, glass cards/buttons,
pills, sliders, segmented controls, choice dialog, status pills, info rows, glass panel). The
theme is dark-only and fixed (`MainActivity.kt`), independent of Echo's theme.

### 1.3 Settings flow relevant to the UI

- `SettingsStore` wraps `SharedPreferences("echoplus_settings")`; `RemotePrefsBridge` mirrors all
  plain `ep_*` keys (boolean/int/long/float/string) into the framework remote-prefs group read
  by the injected module. The UI never writes Echo's DataStore.
- Profiles: `ToolsScreen` exports/imports a JSON map (`SettingsStore.exportJson/importJson`,
  only `ep_*` Boolean/Int/Long/Double/String keys accepted). `resetAll()` clears all prefs.
- Because the dashboard is a normal app, none of it is visible inside Echo; it is opened from
  the launcher or (planned) from Echo's settings row.

### 1.4 UI defects (dashboard-wide)

| ID | Finding | Evidence |
| --- | --- | --- |
| U-3 | `dest` is not saveable; the 1.5 s revision tick re-reads prefs forever even while idle; `NavbarScreen`'s `preview` state is also plain `remember`. | `Dashboard.kt:68-78`, `NavbarScreen.kt:33-34` |
| U-4 | Copy overstates integration and verification: "Tab gestures — Double and triple tap on Echo's nav, where a nav hook exists" (the nav hook does not exist in the 1.4.12 release APK; see §3.3), "Spatial audio switches live, mid-track" (only if the graph attach succeeds; unverified), and the Home "Test hook" result is inferred by `report.contains("installed")`, which can match informational lines. | `Dashboard.kt:300-332`, `Dashboard.kt` status pill logic |
| U-6 | `NavbarScreen` labels the in-dashboard preview "the real navbar" while a separate paragraph says it only picks tabs in this screen; the wording conflates the module's dashboard bar with Echo's bar. | `NavbarScreen.kt:53,83` |

---

## 2. Dashboard liquid-glass navbar (`ui/LiquidNavBar.kt`)

### 2.1 Component contract

- `LiquidGlassNavBar(selected, onSelect, config, modifier, onDraggingChanged)` (`LiquidNavBar.kt:180`).
- `NavConfig` (`:104`): `style` (`aurora`/`mono`/`sunset`), `anim` (`jump`/`flip`/`turn`), `holdMs`
  (default 180, clamped in `navConfig()`), `bubbleScale` (1.22), `haptic` (true), `labels` (true).
  `navConfig()` (`:113-121`) reads `ep_nav_*` keys with coercion. `paletteFor(style, active)`
  (`:125-169`) returns two palettes per style.
- Geometry: bar height 72 dp, bubble 58 dp, inner horizontal padding 6 dp, bubble width = item
  width + 6 dp; item width = `(containerWidth - 2*pad) / 5` (`:192-215`).
- Layers inside one `Box` modifier chain (`:246-346`):
  1. `graphicsLayer { scaleX = scaleY = barLift }` (`barLift` = 1.04 while a bubble is active),
  2. `onSizeChanged` to record `containerWidthPx`,
  3. `pointerInput(...)` gesture handler,
  4. `shadow`, `clip`, gradient background, gradient border.
- Bubble: a `Box` offset by `indicatorX.value - bubbleWidthPx/2` and vertically centred, then
  `graphicsLayer { scaleX = scaleY = bubbleScale }`, clipped/painted with a gradient, border and
  a `Canvas` specular highlight (`:350-404`).
- Tab row: five `NavItem`s in a `Row` over the bar; each `NavItem` renders icon + optional label
  with an animation based on `anim`, `highlighted`, `selected`, `hovered` (`:406-429`, `:434+`).
- `ClassicNavBar` (`:516+`) is the non-glass fallback.

### 2.2 Gesture state machine (as implemented, `:257-328`)

State: `bubbleActive: Boolean`, `hoverIndex: Int`, `dragCenterX: Float`, `indicatorX: Animatable`,
`bubbleScale`/`barLift` animated floats.

```
awaitFirstDown(requireUnconsumed = false)
downIndex = indexAt(down.x)
within holdMs.coerceAtLeast(60):
    loop pointer events for this pointer:
        released -> break (fast tap)
        moved > touchSlop -> break (movedAway)
timeout (finished == null) -> LONG PRESS:
    haptic LongPress (if haptic)
    bubbleActive = true; hoverIndex = downIndex
    dragCenterX = if (downIndex == selected index) indicatorX.value.coerceIn(center(0), center(4))
                  else center(downIndex)
    onDraggingChanged(true)
    loop while pressed:
        dragCenterX = change.x.coerceIn(center(0), center(4))
        hoverIndex = indexAt(change.x); if changed -> haptic TextHandleMove
        consume
        on release:
            target = indexAt(change.x)
            bubbleActive = false; hoverIndex = -1; onDraggingChanged(false)
            haptic TextHandleMove
            consume
            if target != selected -> onSelect(items[target])
fast release inside holdMs without moving away:
    if downIndex != selected -> onSelect(items[downIndex])
```

Bubble position:
- `targetCenter = if (bubbleActive && hoverIndex >= 0) dragCenterX else centerOf(activeIndex)`
  (`:220`).
- `LaunchedEffect(targetCenter, bubbleActive, itemWidthPx)` (`:221-231`): if dragging,
  `indicatorX.snapTo(dragCenterX)`; otherwise `animateTo(targetCenter, spring(0.72, 520))`.
- A second `LaunchedEffect(dragCenterX, bubbleActive)` (`:233-235`) also `snapTo(dragCenterX)`
  while active.
- `bubbleScale` springs to `config.bubbleScale` while `bubbleActive`, else 1 (`:237-241`).
- `barLift` springs to 1.04 while `bubbleActive`, else 1 (`:242-246`).

### 2.3 Defects in the bubble implementation

| ID | Sev | Defect | Root cause / line | Fix direction |
| --- | --- | --- | --- | --- |
| U-1a | High | On first composition the bubble starts at `x = 0` (partly off the left edge of the bar) and springs to the selected tab. | `indicatorX = remember { Animatable(0f) }` (`:219`); `targetCenter` is not known until layout, and there is no initial `snapTo`. | Initialise/snap `indicatorX` when `containerWidthPx` first becomes positive (or use `Animatable(centerOf(activeIndex))` once width is known) before the spring; no visible entrance slide. |
| U-1b | Medium | Inactive palette branch is dead: `palette = paletteFor(config.style, true)` hard-codes `active = true`. | `:189` | Decide active state from selection/animation or remove the dead `active` parameter; make the palette a pure function of style + active flag and test both. |
| U-2a | Medium | Long-press on a non-selected tab makes the bubble jump to the centre of that tab instead of appearing where the finger is; long-press on the selected tab seeds from `indicatorX.value`, which may still be mid-spring. | `:290-295` | Start from the finger's current x clamped to the bar, and only animate the scale; do not seed from an in-flight animation. |
| U-2b | Medium | During a drag, the previous selection loses its highlighted icon (`highlighted = hovered || (!bubbleActive && isSelected)`) while the bubble is still over it; the item under the bubble only highlights when `hoverIndex` changes; after release the new selection animates from the drag position with no hover preview. | `:413-415` | Keep selected highlight while bubble travels; highlight `hoverIndex`; optionally preview selection on release. |
| U-2c | Medium (needs UI test) | `barLift` scales the outer `Box` including the inner `pointerInput`; pointer coordinates are delivered through the layer transform, but touch-slop and edge clamping (`indexAt` clamps to 0..4) are computed in unscaled content coordinates. At the edges, a down outside the visual bar width can resolve to the first/last tab; a tap far outside the bar is rejected only because the pointer input hit region excludes it. | `:250-260` | Verify with a Compose UI test or device; clamp hit testing to `[pad, width-pad]` and ignore downs outside, or keep the scale on a draw-only layer inside the pointer input. |
| U-2d | Low | Two `LaunchedEffect`s both call `snapTo(dragCenterX)` while dragging; on release `bubbleActive=false` makes the first effect animate to the *old* `activeIndex` centre for one frame until the parent recomposes with the new `selected`. | `:220-235, 300-310` | Derive target directly from the pending selection, and drive drag with a single effect/`snapTo`; set the indicator to the target centre synchronously before clearing `bubbleActive`. |
| U-2e | Low | `onDraggingChanged` is exposed but only `NavbarScreen` uses it; `Dashboard`'s real bottom bar ignores dragging. Accessibility: the bar is a `Box` with raw `pointerInput`; `NavItem` has no `selectable` semantics/role and no keyboard/switch-access activation, so tabs cannot be operated without touch. | `:246-328, 406-429` | Add `selectable`/content descriptions (icon labels exist; add stateDescription) and a semantics click action for each tab; keep the drag gesture as an addition. |
| U-5a | Low | `NavbarScreen` preview has its own `preview`/`dragging` state (`remember`, not saveable) and its preview height/padding differs from the real bar (`NavbarScreen.kt:66-80`). | `NavbarScreen.kt:33-36,66-80` | Use `rememberSaveable` for preview tab; document that it is a preview. |

What is **not** a defect: modifying prefs from the dashboard requires the 1.5 s `revision` tick or
an explicit `onChanged`; the bubble itself does not touch Echo's process.

### 2.4 Verification plan for navbar fixes

- Compose UI unit tests (`app/src/androidTest`) if an emulator becomes available: initial frame
  has bubble centred on selected tab; long-press/drag/release picks the tab under the finger;
  tapping outside the bar does nothing; scale
  animation completes; disabled labels/haptic paths; accessibility semantics expose selected
  state.
- Without an emulator, at minimum compile, lint, and a pure-math test for `indexAt`/clamping
  refactored into a testable helper (`NavGeometry`) covering edges and scaled bounds.
- Screenshot check on the Xiaomi 12T Pro is still required before calling the visual fix
  verified.

---

## 3. Echo Music 1.4.12 navbar and gesture integration

### 3.1 Host source map (verified in upstream source)

- `MainActivity.kt` (package `echo.music.iad1tya`):
  - `val navController = rememberNavController()` at `:837`; `NavHost(...)` at `:1854`.
  - `Screens.MainScreens` list (Home, Podcast, Search, ListenTogether, Library) filtered by a
    preference at `:867-869`.
  - `UseFloatingNavBarKey`, default `false`, at `:954`; the floating bar is opt-in.
  - `currentRoute` from the nav back-stack entry (`:1145`), used to decide navbar visibility.
  - Default bottom bar branch around `:1703-1780`; `AppFloatingNavBar` at `:1612-1625` when
    `useFloatingNavBar` is true and `!showRail && shouldShowNavigationBar`, with slide/offset
    animation (`:1626-1672`).
  - `onNavItemClick` lambda at `:1539-1569`:
    - collapses the player bottom sheet if expanded;
    - if the clicked tab is already selected (`isSelected && currentDestination.route == route`):
      sets `savedStateHandle["scrollToTop"] = true` and resets the top-app-bar offset — **no
      `navigate()` call**;
    - otherwise: `popBackStack(route, inclusive = false)`, and only if that returns false calls
      `navController.navigate(route)` with `popUpTo(startDestination){saveState=true}`,
      `launchSingleTop=true`, `restoreState=true`.
  - `navController.navigate("settings/ai")` is used from two places (`:1689`, `:1847`).
- `ui/component/FloatingNavBar.kt` (package `echo.music.iad1tya.ui.component`):
  - `AppFloatingNavBar(...)` at `:54`; takes `navigationItems`, `currentRoute`,
    `onItemClick(Screens, Boolean)`, `scrollConnection`, `pureBlack`, `showPlayerAccessory`,
    `onAccessoryClick`, `onMusicRecognitionClick`, `onSearchLongClick`, `modifier`.
  - Selected route resolved by `isRouteSelected` (`:113-116`); Search is split out and gets an
    optional `onLongClick = onSearchLongClick` (`:273-274`); tab clicks call
    `onClick = { onItemClick(screen, isSelected) }` (`:249`).
  - Uses Material3/Compose animation, `SharedTransitionScope`, optional liquid-glass modifier.
    It is a Compose-only component with no View IDs and no XML menu.
- `ui/screens/Screens.kt`: routes `home`, `podcasts`, `search_input`, `listen_together`,
  `library`, `generate`; `MainScreens` = Home, Podcast, Search, ListenTogether, Library.

### 3.2 Why the current navigation hook cannot work

1. **R8 release artifact:** `packages.txt` has **zero** `androidx.navigation.*` classes, zero
   `SettingsScreen*` composable symbols, no `AppFloatingNavBar*`; `MainActivity` survives with
   only 15 methods (`onCreate/onStart/onStop/onDestroy/onNewIntent`, a few obfuscated helpers
   and a 2356-byte composable entry `i(...)`). Compose classes are obfuscated to short names
   (e.g. `g3.x`, `w8.x`, `bm.x2`).
2. `NavigationHooks.installNavigationHook` (`NavigationHooks.kt:11-94`) looks up the named
   `NavController` candidates and otherwise logs "skipped: NavController not visible in any
   loader". So `navController` is always null, `onTabRoute` is never called, and `navigateTo`
   always fails (`HookManager.kt:483-507`).
3. Even in a hypothetical non-obfuscated build, intercepting `NavController.navigate(String, …)`
   is the wrong trigger for Echo's navbar:
   - tapping the **already-selected** tab calls no `navigate()` (it sets `scrollToTop` through
     `savedStateHandle`), so double/triple taps on the current tab would never be seen;
   - clicking a different tab that is already on the back stack uses `popBackStack`, not
     `navigate`;
   - `navigate()` is called from many non-navbar places (search, settings, deep links), so
     route-based interception would apply gesture logic to unrelated navigation and could
     swallow it;
   - the route list in `Compat.navigationRoutes` (`home`, `podcasts`, `search_input`, `library`,
     `listen_together`) matches the five main tabs, but Echo's Search tab opens the search-input
     screen and the search screen is excluded from `tabScreens` in `AppFloatingNavBar` (it is a
     separate slot), so the geometric layout of five items is not the same in the floating bar.
4. `runAction` (`HookManager.kt:351-407`): `OPEN_PLAYER`, `SCROLL_TOP`, `QUEUE` are explicit
   stubs that log "no safe hook point in v1.4.12"; `gestureLongPress` pref is never read;
   `PLAY_PAUSE`/`NEXT`/`PREVIOUS`/`SHUFFLE` need a captured host player (`playerInvoke`), so
   they only work if `MusicServiceHooks` captured a player; `HOME/LIBRARY/SEARCH/PODCAST/
   LISTEN_TOGETHER` need a navigation mechanism that does not exist; `SPATIAL_TOGGLE` works
   (non-persistent override, see H-4).

### 3.3 Gesture integration design options

Requirement: double/triple tap (and long-press if configured) on Echo's own navbar, without
adding a second navbar and without touching Echo's code or DataStore. Options considered:

| Option | How | Pros | Cons / risk |
| --- | --- | --- | --- |
| A. Structural hook of the navigation implementation | Scan loaded classes for a class with a `navigate(String, ...)` method / Compose navigation implementation and proxy it. | Clean if found. | `androidx.navigation` is R8-renamed and possibly inlined; `NavigationHooks` already fails by name. `navigate` is not called for selected-tab taps or `popBackStack`; filtering to the navbar is impossible from this level. Needs a different structural anchor (e.g. `NavBackStackEntry` route strings) that is not guaranteed. **High fragility, does not solve selected-tab taps.** |
| B. Touch-zone gesture recognizer on `Activity`/`ComposeView` | Hook `MainActivity.dispatchTouchEvent` (inherited; hook `Activity.dispatchTouchEvent` with `this is MainActivity`) or the root Compose view's touch dispatch. Detect quick taps inside the bottom navigation strip (respecting gesture/navigation insets, floating bar margins, and rail mode on wide screens), correlate same horizontal item region for double/triple tap within ~340 ms, let the first tap through and consume the repeated tap only when an action is bound. | Independent of R8 and Compose; works with either classic bottom bar or floating bar because it only uses screen coordinates; can also detect long-press and drag on the navbar region. | Must be strictly bounded to the navbar strip and only for taps (movement < touch slop, duration < ~250 ms) so scrolling/player gestures/typing are unaffected; item hit boxes in the floating bar are inset 16 dp plus round shape, and the bar can auto-hide/offset with the player sheet or scroll (`MainActivity.kt:1626-1672`); must not intercept touches while a dialog/bottom sheet or settings route is open; coordinates on foldables/tablets/rails need guards. Needs on-device tuning and an easy kill switch. |
| C. Injected overlay view in Echo's window | Like the old 0.5.0 overlay (`BubbleArcView`), add a transparent View to the decor view that only intercepts touches in the navbar strip and forwards the rest. | Same R8-independence as B; can draw optional visual feedback. | Overlay is the approach removed in 0.6.0; adds a second visual/gesture layer that can conflict with Echo's own UI and system gesture navigation; no known-good window type/insets logic here; rendering inside another app is fragile across HyperOS/Android 17. Only use as fallback if B cannot be made reliable. |
| D. Compose semantics / recomposition hook | Find Echo's `AppFloatingNavBar`/`onNavItemClick` in the Compose tree via reflection/semantics. | Closest to the "real" navbar. | Obfuscated composables and lambdas; no stable names; not feasible without changing Echo. |

**Recommendation (for Milestone 3):** implement B as a guarded `NavGestureController` that lives
in `HookManager`:

1. Install only when `gesturesEnabled` is true and `masterEnabled` is true; re-evaluate on the 1 s
   settings poll; remove/disable immediately when off.
2. Hook `Activity.dispatchTouchEvent` on Echo's activity (check `this.javaClass.name ==
   "echo.music.iad1tya.MainActivity"` or assignable), and only inspect events of action
   `ACTION_DOWN`/`ACTION_UP`/`ACTION_CANCEL` with pointer count 1.
3. Use a conservative bottom strip: `bottom <= navBarBottomInset + 96 dp` (classic bar height) or
   the same strip for the floating bar (already inside 16 dp margins + 72 dp bar); reject if the
   window is in multi-window/split-screen or width indicates rail/tablet layout unless verified.
4. Track `(x, y, time)` of taps ending inside the strip with movement below touch slop and
   duration below a short threshold. Resolve an "item slot" from x; only count repeats on the
   same slot within 340 ms. On the second/third tap, if the bound action is not `DEFAULT`, consume
   the event (return `true`) after running the action; if the action cannot run, let Echo handle
   it.
5. Actions:
   - Navigation actions (`HOME`, `LIBRARY`, `SEARCH`, `PODCAST`, `LISTEN_TOGETHER`): cannot use
     `navController`; either send the tap through to Echo's own navbar at the target slot by
     synthesizing a tap? Safer: dispatch a real `MotionEvent` tap to the target nav item? That
     re-enters `dispatchTouchEvent` and needs recursion guard; or use player/service intents if
     Echo exposes them (none verified). Initially limit actions to those that can be executed
     reliably without nav: `PLAY_PAUSE`, `NEXT`, `PREVIOUS`, `SHUFFLE` (captured player),
     `SPATIAL_TOGGLE`, and leave route actions as "unavailable" until a navigation mechanism is
     verified. Document this in the UI instead of silently doing nothing.
   - `OPEN_PLAYER`, `SCROLL_TOP`, `QUEUE` remain unimplemented unless a safe hook is found; do
     not advertise them as working.
6. Kill switch: `gesturesEnabled=false` or master off removes interception on the next poll;
   all reflection/hook install wrapped in try/catch; any exception logs once and disables the
   controller (Echo unchanged).

Acceptance criteria (Milestone 3): verified on device that (a) single taps and scrolling still
behave exactly like stock Echo; (b) double/triple taps on the navbar run the configured
supported actions; (c) toggling gestures off restores stock behavior without restarting Echo;
(d) no crash when Echo's activity is recreated, player sheet open, or in PiP; (e) self-test
report shows gesture controller state and the last recognized gesture. Until device-tested,
the UI must say "requires device verification" rather than claiming it works.

---

## 4. Echo Settings and the "Show in Echo Music" entry

### 4.1 Host settings map (verified in Echo source)

- `SettingsScreen.kt` (`:74`): `@Composable fun SettingsScreen(navController:
  androidx.navigation.NavController, scrollBehavior: TopAppBarScrollBehavior, highlightKey:
  String? = null)`.
  - Top-level rows are `Material3SettingsItem`s added to local lists (`accountItems`,
    `audioItems`, `personalizeItems`, `libraryItems`, `systemItems`) built from
    `buildList { if (matches(...)) add(...) }`; `matches` filters on a search query.
  - Routes: Account (`settings/account`, `:127`), Echo Connect (`:138`), Listen Together
    (`:149`), Listening Summary (`:159`), Wrapped (`:169`), Player (`:183`), Equalizer
    (`:194`), **Audio Lab & Signal Path** (`settings/audio_lab`, title at `:202`, row `:198-207`,
    search keywords "audio lab", "signal path", "reverb", "8d", "spatial", "dsp"), Extensions
    (`settings/extensions`, `:214`), Music Flow (`:225`), Appearance (`:239`), AI (`settings/ai`,
    `:259`), Content (`:273`), Storage (`:284`), Backup & Restore (`:295`), Privacy (`:306`),
    System Update (`:333`), Supported Links (`:374-377`, platform settings), About (`:377`).
  - Search results include `getAllSearchableSettings()` entries and can be highlighted via
    `highlightKey` when navigating (`:525-528`).
- `NavigationBuilder.kt` (`:321`): `composable("settings") { SettingsScreen(navController,
  scrollBehavior) }`; other routes include `settings/audio_lab` (`:351`,
  `AudioLabScreen`), `settings/extensions` (`:596-601`), `settings/equalizer` (`:560`), etc.
- `SettingsScreen` has no plugin/extension registry; `ExtensionSettings` is an audio-source
  addon list (`AddonEndpoint`/`ExtensionManager`), not a UI-slot mechanism. There is no exported
  intent-filter or settings deep link for third-party modules.

### 4.2 Release-APK reality

- In the official release APK, `androidx.navigation.*` is fully renamed/removed; `SettingsScreen`
  is not a preserved class (`packages.txt` has no `SettingsScreen`), and Compose code is
  mangled (`g3.x`, `w8.x`, …). `MainActivity` is preserved (15 methods) and remains the only
  reliable lifecycle anchor.
- Therefore a row injected into Echo's `SettingsScreen` cannot be done by name or by calling a
  known composable. Any in-settings entry must be either:
  1. a Compose-level injection found structurally at runtime (e.g. hooking a Compose runtime
     function or `NavHost` destination builder), which is unproven and brittle; or
  2. an overlay/navigation entry the module itself injects into Echo's window, without editing
     Echo; or
  3. a user-visible entry in Echo's settings provided through a host-supported mechanism — none
     exists in v1.4.12 (`SettingsScreen` is closed code), so this is not available today.

### 4.3 Proposed design for "Show in Echo Music"

Goal: a discoverable entry so a user who is inside Echo can open Echo Music Plus controls
without duplicating any Echo settings. Proposed approach to validate in Milestone 4:

- **Preferred candidate — settings-adjacent overlay chip:** hook `MainActivity.onCreate` and
  `onResume`; attach one small `TextView`/`ImageButton` (or minimal `FrameLayout` with a
  Compose-free styled chip reading "Echo Music Plus") to the activity's content root, visible
  only when the settings screen appears to be shown. Detecting "settings screen is shown"
  without navigation classes is the hard part:
  - The settings route hides the mini-player and bottom navigation (`MainActivity.kt:1578`:
    `currentRoute?.startsWith("settings") != true`, and nav bar visibility checks around
    `:921-954`), so the absence of the bottom bar + presence of the top app bar is a heuristic,
    not a reliable signal;
  - Accessibility node text ("Settings", "Audio Lab & Signal Path") via
    `AccessibilityNodeProvider`/`AccessibilityEvent` is possible but privacy/permission-sensitive
    and not guaranteed on Compose.
- **Alternative candidate — structural Compose hook:** find the compiled `SettingsScreen`
  composable at runtime by scanning the loaded classes for a method whose bytecode references
  the literal route strings "settings/audio_lab" / "settings/account" (available via class
  constant pool / dex introspection is not available from Xposed without parsing the APK), then
  wrap/insert a row. This is high effort and fragile across app updates; it also requires
  touching Compose internals.
- **Fallback (honest MVP):** a "Show in Echo Music" row lives in the module dashboard's Home
  quick actions (launch Echo with `PackageManager.getLaunchIntentForPackage("echo.music.iad1tya")`)
  and the dashboard is reachable from Echo via an optional overlay chip only where a safe anchor
  can be verified; no claim of an in-settings row until a device-verified hook exists.

- The dashboard-side part of that fallback is implemented in this repo: the Home quick
  actions contain a **Show in Echo Music** button (see `EchoControl.showInEcho`), which opens
  the Echo package's launcher activity with `FLAG_ACTIVITY_NEW_TASK`. There is still no entry
  inside Echo's own Settings.

Design constraints for whichever path is chosen:
- One entry only; no duplicate settings UI. The entry opens the existing dashboard activity
  (`dev.novacraft.echoplus/.ui.MainActivity`) with `FLAG_ACTIVITY_NEW_TASK`; it never writes Echo
  prefs.
- It must degrade to nothing if the Echo version/package does not match, and never block or
  crash Echo's settings screen.
- It must be gated by the master switch and respect "Echo unchanged when Plus is off".
- Wording: "Echo Music Plus" with an icon matching the dashboard; tapping opens the dashboard,
  not a new in-Echo settings page.
- Exit criteria: on device, entering Echo's Settings shows exactly one extra entry; tapping it
  opens the Plus dashboard; it does not appear in player/full-screen areas; toggling module off
  leaves Echo's settings UI unchanged. Before that is verified, README must say "planned /
  not yet available" rather than listing it as a feature.

---

## 5. Copy and claims in the UI that must be corrected

- Home "Tab gestures — Double and triple tap on Echo's nav, where a nav hook exists": change to
  reflect actual state after Milestone 3 (and keep "not verified on your device" until tested).
- Home "New in 0.6.0" list: "Spatial audio switches live, mid-track. No more next-track wait."
  only holds if `configure()` stays active (it does in code) and the proxy is in the chain
  (unverified). "HRTF off, bass redirect, height cue and early level now work" — bass redirect
  is ignored when the input has a discrete LFE channel (D-2 notes); height/early level work in
  code.
- `NavbarScreen` copy "This is the real navbar" should say "Preview of the dashboard navbar";
  Echo's own navbar is a separate component that the module does not yet render.
- `README.md` 0.7.0 claims about limiter/hard ceiling, every slider ramping, and screenshots as
  renders are covered in [AUDIT.md](AUDIT.md) §8 and [DSP_PIPELINE.md](DSP_PIPELINE.md) §7.

---

## 6. Unverified UI items

- Any rendering/animation behavior of the Compose UI on Android 17 / HyperOS 4 port (font
  scaling, gesture navigation insets, refresh rate, predictive back).
- Whether Compose UI tests can run in this environment (no emulator attached; only a Gradle
  debug assemble was verified).
- Echo's actual runtime appearance on the Xiaomi 12T Pro with the user's settings (the
  `useFloatingNavBar` preference, rail mode, theme, player sheet state) — all source-derived
  behavior above must be confirmed on device.
- Whether the overlay/structural approaches in §3 and §4 can be made reliable on the release
  APK; they are designs with explicit risks, not implemented features.
