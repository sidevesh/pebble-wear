> Version 0.9 changes the default execution policy: user-opened sessions run
> continuously for compatibility. Parking and deferred worker optimizations below
> apply after explicit pause. Hidden frame transport and raw-hardware visibility
> controls still apply during continuous execution. See SESSION_EXECUTION.md.

# Full guest power changes — 0.8

The full guest freezes virtual time using QMP and then SIGSTOPs its owned QEMU
process. This stops virtual-device, display-server and worker threads together.
Resume keeps the same child and repairs elapsed app/worker deadlines. A kernel
parent-death signal prevents an orphan emulator after firmware-service failure.

Frame requests are driven by guest draw events and explicit capture fences,
follow Android's selected frame budget, and stop when hidden.
Two reusable RGB buffers avoid per-frame array allocation. Imported host state
is coalesced while parked, and does not itself wake the guest. TCG's translation
cache is bounded to 8 MiB. The full APK excludes the old native runtime library.

Pebble's activity algorithms, wrist-raise detection and guest rest/table
classification are disabled. Apps retain on-demand hardware through Android's
permission, visibility, thermal and battery-saver broker. Android owns charging
UI, backlight and ambient dimming.

See FULL_EMULATION.md for the complete boundary. Real Galaxy Watch energy,
sensor calibration and long-session memory measurements remain hardware work.

The following table records the earlier native checkpoint; JNI/8-bit palette
measurements are specific to that engine.

# Power and performance — 0.7-dev

The goal is to reduce work at its source, without inventing sensor data or keeping
the watch awake to imitate a physical Pebble. Emulator CPU observations are not
battery-life estimates. Real paired-watch power profiling is still required.

## Implemented in 0.6

| Area | Change | Practical effect |
| --- | --- | --- |
| Host controls | Native Android dashboard and settings do not start the firmware | Browsing controls needs no Pebble process or sensor startup |
| Native framebuffer | Keep 8-bit Pebble pixels; convert through a 256-entry palette only when Android requests a frame | Source buffer drops from 270,400 to 67,600 bytes; intermediate frames avoid full RGBA conversion |
| Display delivery | Bounded, backpressured 10/20/30 fps budgets; Balanced defaults to 20 | UI/frame-copy work cannot accumulate into an unbounded queue; device power saver and moderate heat cap delivery at 10 fps |
| Hidden display | Ignore frame callbacks when no surface needs them; disable frames outside bounded ambient captures | Background event leases do not need to publish unseen frames |
| JNI | Native threads attach once, detach via a thread-local destructor on exit | Avoid attach/detach on every frame or host request |
| UI drawing | Cache dim color filter, geometry and recovery text layout; copy only new frame generations | Avoid repeated drawing allocations and identical bitmap copies; generations distinguish firmware processes |
| Firmware resources | Content-identified AtomicFile cache | Unchanged resources avoid a rewrite and disk sync at each engine boot; missing resources are repaired |
| Health repository | Battery broadcasts update battery only; coalesce pending health reads | Battery changes do not reload 30 days of health history |
| Health transport | Skip unchanged snapshots, sleep/workout arrays and heart history | Avoid repeated Binder/shared-memory work for unchanged data |
| History allocation | Fill a primitive array directly from the cursor | Avoid boxing each historical timestamp and BPM into Long objects |
| PBW delivery | Sync at 256 KiB checkpoints and completion | Avoid a disk sync for every small network read; final SHA-256 still verifies the entire file |
| Import retries | Compare installed binary, worker and resources before changing the database | A lost completion record does not reinstall an identical app or restart its running worker |
| Worker wake lease | Finish after a new deadline is reported, with a five-second settling bound | Avoid always holding the lease for the entire settling period when work already completed |
| UI motion | Event-driven native views, no decorative animation timers | The host UI introduces no continuous animation loop |

Raw motion, compass, audio and vibration remain demand-driven and constrained by
visibility/thermal policy. Android Health Services performs passive collection;
the firmware does not run a second health tracker. Sleep and workouts come from
measured provider records. Ambient retains the Pebble image; severe thermal conditions hold the last frame.

The frame budget limits delivery/conversion, not arbitrary guest instructions.
An app that continuously computes while visible can still consume power; runaway
JS containment and firmware-process isolation do not make every app efficient.
The current continuous session executes even while hidden. After explicit Pause,
the runtime parks when hidden. Host controls can display while the firmware
remains absent or parked.

## Validation and next measurements

Run the instrumentation suite, `tests/wearos/smoke_android.py --ambient`, host power
and bridge tests, and inspect `dumpsys power`, per-process CPU and memory. Preserve
both the settling cost and steady idle observation. Device tests should compare
interactive static/animated faces, ambient clock/snapshot, idle paired transport,
PBW transfer, health batches, raw sensors/audio, and worker/alarm events over hours.
Check wakelock durations, suspend residency, thermal response and reconnect storms.
Do not infer daily battery endurance from a short emulator idle sample.

Official references:

- [Conserve power on Wear OS](https://developer.android.com/training/wearables/apps/power)
- [Health Services and passive collection](https://developer.android.com/health-and-fitness/health-services)
- [JNI thread attachment and TLS destructors](https://developer.android.com/ndk/guides/jni-tips)
- [Wear OS Watch Face Format](https://developer.android.com/training/wearables/wff)

## 0.7 capture and timer policy

Ambient now uses a tokenized app-event fence and early-ending wake lease, capped
at 600 ms. Frame delivery is disabled between captures, limited to 10 fps within
them, and restored to the interactive budget on wake. Low-bit image conversion
is cached by frame generation. Persistent images are validated before decoding
and written at most every five minutes. App deadlines advance by host elapsed
time while parked; expired callbacks coalesce rather than replaying missed ticks.
Generic worker scheduling now has a one-minute coalescing floor. That improves
short-interval compatibility but may increase wake frequency relative to the
old fifteen-minute policy; OEM jobs can still be delayed. Physical measurements
must evaluate that tradeoff. User alarms use the separate Android alarm-clock path.
