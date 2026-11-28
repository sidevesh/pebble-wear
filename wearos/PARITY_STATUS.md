# Parity status — 0.9-dev

This is real PebbleOS inside a Wear OS application, with a separate Android phone
bridge. ARM firmware, applications and Moddable XS execute together in QEMU.
The previous native/SAMSA engine is a retained checkpoint. It is not a validated replacement for every feature of every Pebble watch.

## Full guest additions

- Complete ARM guest for Android ARM64 and ARM32, with no SAMSA/host XS pointer bridge.
- Android-owned health/history, app-requested hardware, battery/time and deadlines
  integrated through a private UART channel.
- Whole-process guest parking and parent-death cleanup. Event-driven framebuffer
  requests preserve the app fence used by ambient snapshots.
- App-protected XS FFI memory, wider binding capacity, standard JS features and
  bounded runaway computation. Health session history uses the kernel heap rather
  than overflowing the app stack.
- Full guest tests cover ARM, Alloy/FFI/Piu, phone-protocol ping, imported data,
  workers/upgrades, timer catch-up, ambient, zero parked CPU and crash recovery.
  Hardware energy and paired-watch/provider validation remain outstanding.

## Features retained from the previous build

- A modern native watch dashboard, round-screen peripheral controls, phone
  Overview/Apps/Health/Settings pages, a shared vector/adaptive launcher icon,
  readable permission/setup flows, provider rationale and compatibility screens.
- An interrupted completion handshake can be reconciled against the installed
  binary, worker and resources. An identical retry skips native reimport and
  preserves an already-running worker. Genuine upgrades still perform cleanup.
  This repairs the post-import Android-ledger gap; it does not make all of the
  underlying filesystem/database operations a single power-loss transaction.
- Smart alarms safely use the configured alarm time on Android. The first-use
  explanation identifies the missing live-classification capability. The runtime
  no longer applies the inherited 30-minute early window with unknown sleep/VMC.
- Official-app PBW handoff for PebbleKit JS and app configuration. Direct watch
  transfers now reject phone-JS apps and incompatible payload platforms instead
  of silently installing only part of the app. The handoff still needs the
  official app and a configured bridge, and is not physically paired validation.
- Lower display budgets and an extensive event-driven power pass. See
  OPTIMIZATION.md for implemented changes and the limits of emulator evidence.

## Architectural or platform limits still present

| Area | Remaining boundary |
| --- | --- |
| System watchface | Current Wear OS faces use resource-only Watch Face Format. Arbitrary Pebble ARM/XS execution cannot be placed in that declarative renderer. A separate WFF companion face could offer time/complications and an entry point to the app, but would not be arbitrary Pebble-face parity. Pebble-only ambient snapshots are implemented; no system face is included. |
| Arbitrary apps | The full ARM guest removes the former guest/host XS pointer-width boundary. Memory, callback and resource budgets remain finite. PBWs need a compatible platform payload; other virtual hardware profiles are not implemented. Broad compatibility still requires real-app coverage and coverage of requested host services. |
| Background precision | User-opened sessions now keep the guest executing through hidden/ambient UI, using a foreground service and partial wake lock. App timers, clock ticks and workers continue normally while Android schedules the process. Doze requires user-granted battery exemption. Explicitly paused sessions retain deferred worker delivery and bounded catch-up. Force-stop, process death and OEM restrictions can still interrupt execution. See SESSION_EXECUTION.md. |
| Health fidelity | Missing minute motion, orientation, VMC, restful-sleep semantics and unsupported workout types are not fabricated. Faithful smart wake needs timely measurements unavailable through the current passive/provider pipeline. The safe scheduled-time fallback is implemented. |
| Official app setup | The stock signed app still requires its one-time ADB registration. The user-confirmed integration remains a source patch. An isolated debug build was attempted, then stopped when new toolchain/dependency downloads left the host short of disk space. No modified official APK is shipped. |
| Accessibility | Still deferred as previously requested; the new host controls use standard native Android widgets. |

## Hardware evidence still required

A paired phone with the official app and Wear Data Layer; real health-provider
permissions, corrections and revocations; OEM sensors, audio and haptics; alarms
across reboot; interruptions/memory pressure; Doze scheduling latency; thermal
behavior and battery endurance. Successful emulator tests and screenshots do not
establish these. The gallery identifies test fixtures and unavailable services.

The user-confirmed setup patch can be regenerated with prepare_mobile.py and
applied to the documented reference revision. It cannot grant an ordinary bridge
app the stock app's signature/privileged permissions.

## 0.7 additions

The unrelated Android clock is removed. Ambient uses completion-fenced, bounded
Pebble captures, color/low-bit rendering and an atomic fallback image. App timers
use host elapsed deadlines across suspension. User alarms use AlarmClockInfo when
exact access is granted. Measured provider step intervals support exact partial-day
queries without inventing minute records. The full ARM guest now removes the former XS pointer-width boundary. OS scheduling
limits, provider gaps and hardware-validation needs remain.
See COMPATIBILITY.md, HEALTH_MAPPING.md and ALWAYS_ON_OPTIONS.md.
