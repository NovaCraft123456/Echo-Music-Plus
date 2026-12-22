# Echo Mix Beta — module-scoped observation and upstream proposal

Scope: this repo's module (`dev.novacraft.echoplus`) and its interaction with Echo Music
1.4.12's **Echo Mix Beta** (`MixAudioSink` / `MixEngine`). The upstream source clone
(`E:\Temp\opencode\echo-music-ref`) is reference only; nothing here modifies Echo.

This is the Milestone 5 deliverable. It records what the module guarantees in code, the
profiling protocol to run on the primary device, and a source-level upstream patch proposal.
No number below is a measurement; the mix path itself remains unverified on a device.

---

## 1. Module-side non-interference (code audit, source references)

Verified by reading the module sources, not by a device trace.

- The injected audio proxy lives in the existing sink/processor chain path; it is optional
  and fails independently (see `AUDIT.md` H-1/H-6).
- The module audio classes (`SpatialAudioProcessor`, `Layout`, `OutputLimiter`,
  `RoomSimulator`, `Hrtf`) contain no logging, no `Thread.sleep`, and no `synchronized` /
  locks in the render loop. The only module-side logging near audio is `HeadTracker`
  sensor-listener messages (not on the audio path) and the optional DSP telemetry pushed to
  the Log tab (low-frequency, off by default).
- Passthrough (spatial off or bypass) is a clean copy pass-through: PCM16 and float stereo are
  copied bit for bit, mono is duplicated, multichannel folds down per the canonical map, and
  unsupported encodings/channel counts are copied raw. No extra buffer copy is added beyond
  the output contract.
- Steady-state allocation claims (preallocated decoder/norm probes, room buffers allocated at
  maximum length and retuned, ping-pong preview buffers) are code-structure verdicts from
  Milestone 1. They are not measured here; allocation is re-checked during the device
  profiling protocol (exit thresholds in `PERFORMANCE_BASELINE.md` §5.6).
- Deliberate module-side synchronization that is **not** on the audio path:
  `PreviewEngine` synchronizes its play/stop state (UI-side control), and
  `audio/TestSignals.kt` synchronizes a test-only cache. Neither runs on the audio thread.

## 2. Observability

- Protocol (Mix Beta on/off, module spatial off vs on, stock vs module): see
  `PERFORMANCE_BASELINE.md` §5.5.
- A safe structural hook point to observe Echo's mix state (e.g. `MixAudioSink` fields or
  `MixEngine` state) was not added: there is no reliable structural anchor in the release APK
  (R8-renames the mix classes, they are absent from `packages.txt`), and an unverified hook
  would violate the "fails independently / echo unchanged" rule. The self-test does not
  claim anything about Mix Beta.
- Device verification (CPU share, GC, underruns, blocking reasons, subjective continuity)
  is pending the primary device run; no Mix Beta behavior under the module is claimed.

## 3. Upstream patch proposal (source-level, not applied)

Source references (v1.4.12 source, `E:\Temp\opencode\echo-music-ref`):

- `playback/src/main/kotlin/echo/music/iad1tya/playback/mix/MixAudioSink.kt`:
  `synchronized(engine) { ... }` around engine-state decisions (lines 173, 181, 228, 261,
  286, 291, 309, 318, 397, 474, 487) and `synchronized(segments) { ... }` around the
  outgoing-segment list (lines 302, 353, 365, 410, 432). These run on the audio path and
  hold a monitor the engine also uses.
- `playback/src/main/kotlin/echo/music/iad1tya/playback/mix/IncomingDecoder.kt`:
  `synchronized(lock) { ... }` with `lock.notifyAll()` (lines 87, 98, 102, 119), a
  hand-rolled condition variable on a lock held across decode waits.

Proposed changes (Echo maintainers, explicit approval required):

1. Move the engine monitor off the audio path: publish a small immutable state snapshot
   (state, positions, segment list) each time a switch/holding decision is needed; keep the
   engine's own fields guarded by a dedicated lock or atomics, and have the audio loop read
   only the snapshot. `synchronized(engine) { engine.state == ... }` style checks should
   become unsynchronized reads of volatile state.
2. Replace the hand-rolled `IncomingDecoder` lock/notify with `java.util.concurrent`
   blocking-queue/poll semantics (or keep the lock only for the condition wait), so the
   monitor is not held across decode work.
3. Keep the module unchanged; the proposed patch is only for Echo.

---
