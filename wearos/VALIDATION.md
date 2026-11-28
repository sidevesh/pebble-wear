# 0.8-dev full guest validation — 2026-11-07

The full ARM guest passes **19 instrumentation tests** on the Wear OS API 36
ARM64 AVD in 91.172 seconds. Tests include ARM/Piu/Alloy FFI and standard JS,
protocol ping, exact imported step ranges, sleep/heart/workout data, worker
upgrade and recovery, native-app ambient capture, timer catch-up, runaway JS
containment, zero parked child CPU, and parent-death cleanup of a stopped child.

Both watch and phone APKs assemble and pass lint. Emulator binaries cross-build
for Android ARM64 and ARM32; actual runtime testing used the ARM64 AVD. Host
bridge/power tests and source checks pass. The debug-stripped packaged guest has
identical loadable segments and passes a separate ambient/idle/resume smoke test:
5 combined settling ticks over five seconds, then **0 ticks over five seconds**.
The APK contains the two QEMU executables and excludes the old JNI runtime.
Watch/phone signatures match, and APK alignment verification passes.

Evidence: `artifacts/wearos/verification-0.8.json`, `integration-tests-0.8.txt`,
`smoke-tests-0.8.txt` and `0.8-smoke/`. See FULL_EMULATION.md for architecture and
rebuild instructions. The exact pre-migration 0.7 source/APK backup is retained.

Physical watch battery/thermal behavior, sensor calibration, ARM32 execution,
official-phone-app pairing and real Health Connect provider sync remain
unverified. Arbitrary background periodic callbacks retain the documented
bounded catch-up policy; exact user alarms still depend on Android permission
and scheduling policy. These results do not establish universal app parity.

## Historical native checkpoint

# 0.7-dev validation — 2026-11-07

The exact packaged watch APK passes **18 instrumentation tests** on Wear OS 6/API
36 ARM64 (454 × 454 round), in 85.644 seconds. Both native ARM targets compile;
watch, phone and normal instrumentation APKs build. Android lint has no errors;
advisory warnings remain. The phone's new provider import path has not been
exercised against a real Health Connect provider or paired watch.

New regression coverage checks persisted ambient image reload/corruption,
Pebble-only ambient rendering even with the old clock preference and battery-saver
budget, completion of the app-event fence and subsequent parking, transactional
measured-step import/overlap rejection/revocation/stale replay, a real ARM app
whose eight-second deadline expires while parked and fires once promptly on
resume, and Android alarm-clock registration for user alarms. Existing tests
continue to cover ARM/XS, workers/upgrades/retries, health/BPM/sleep/workout access,
protocol, wakeup delivery, crash recovery, malformed ZIPs and resource caching.

The timer test waits for a previous test's real alarm wake lease to expire before
installing its timer fixture. This isolates the parking assertion without clearing
production wake leases or weakening the deadline assertion. Exact-alarm access
is granted only in the task-owned emulator test setup. A fresh-emulator cold boot
needed a longer readiness allowance; the ambient test now permits 45 seconds.
Lint found an API-33-only bounded-read helper; it was replaced with a bounded
stream loop to preserve the API-30 minimum before final packaging.

Host tests pass for suspend/frozen kernel time, health snapshots, sensor/audio
queues, malformed protocol/history payloads and PBW routing. New checks cover
measured interval deduplication and ambiguous overlaps, compressed interval
round-trip, exact coverage/zero/gaps/partial-record rejection, and low-bit ambient
pixels. Formatting, Python ruff and git diff whitespace checks pass.

The final smoke check passes isolated engine boot, ambient/background parking and
same-process resume. Combined UI/engine CPU measured **6 settling ticks over five
seconds, then 0 ticks over five settled seconds**. The observed ambient capture
completed its fence/frame settling in **158 ms**, below its 600 ms cap. These are
short emulator observations, not physical energy or battery-endurance estimates.
The exported ambient image is an actual Alloy test-fixture screenshot.

This release removes the unrelated Android clock; default ambient retains the
Pebble image. Severe heat can hold a stale image, and arbitrary asynchronous apps
may not finish within the render budget. Timer deadlines catch up once; callback
counting apps are not given every missed tick. Generic workers now have a
one-minute floor and remain subject to OS scheduling. User alarms use their own
alarm-clock path with exact access; hardware reboot/snooze/endurance still need
validation. Health step queries preserve provider granularity and do not fill raw
VMC/orientation/restful sleep. Paired Data Layer, live providers, OEM sensors/audio,
Doze latency and physical battery life remain unverified.

A full ARM guest compatibility backend is investigated/documented, not shipped.
The current native engine retains private guest-ABI limitations. Both 32-bit and
64-bit native libraries are included; only ARM64 execution was tested in this
emulator. The official mobile integration remains a source patch, not a rebuilt
signed official APK. Stock-app registration still uses the documented one-time
ADB command on the phone. See COMPATIBILITY.md, HEALTH_MAPPING.md,
ALWAYS_ON_OPTIONS.md and MOBILE_SETUP.md for exact scope.
