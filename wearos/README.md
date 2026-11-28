# PebbleOS for Wear OS

The real PebbleOS firmware runs as a complete 32-bit ARM guest inside the watch
app, using the Core Devices QEMU system emulator. Pebble apps and Moddable XS
share that guest architecture. Android owns health collection, hardware access,
wake scheduling, screen brightness and ambient rendering. The round Gabbro
platform is 260 × 260 pixels. This is a Wear OS activity with ambient support.

Version 0.8 replaces the native/SAMSA engine as the default. The backed-up 0.7
build remains available for comparison. See [FULL_EMULATION.md](FULL_EMULATION.md)
for architecture, build steps, power ownership and timer limits.

Version 0.9 starts a continuous guest session when you open Pebble. App timers,
clock ticks and workers keep executing with the display off. A notification and
the watch dashboard can pause the session. See [SESSION_EXECUTION.md](SESSION_EXECUTION.md)
for battery exemption, lifecycle and the retained paused-mode behavior.

## What is implemented

- Firmware UI, persistent flash, PBW installation, touch, rotary input and four
  peripheral buttons. Multiple fingers support button chords. TalkBack actions
  expose Back, Up, Select, Down and options; the firmware pixels themselves do
  not expose a semantic accessibility tree.
- In explicitly paused sessions, background worker timers track wall-clock deadlines across suspension. Android
  WorkManager coalesces them with a one-minute minimum delay and battery/storage
  constraints. Due callbacks catch up once, rather than replaying every missed
  tick. A bounded job wake lease ends when delivery completes. Running workers
  restore after native engine death; options can stop a worker. This is deferred
  worker execution, not exact timer parity or continuous background sensor access.
- Explicit pause uses whole-process guest suspension after QMP freezes virtual time. Android wall
  and elapsed time continue; parked QEMU threads consume no CPU.
- Pebble-only ambient snapshots with dim color or device-required monochrome,
  current-time event delivery, an app-event completion fence, bounded early-ending
  wake leases, frame delivery only during capture, burn-in shifting and an atomic
  fallback-image cache. The unrelated Android clock is removed. See ALWAYS_ON_OPTIONS.md.
- ARM XS/Piu and native PBW FFI in one 32-bit guest address space. Strings,
  ArrayBuffers, integers, doubles, BigInts and direct XS handles retain their ARM
  layout. App-accessible XS allocations preserve MPU protection. The binding
  cap is 256; per-callback computation limits contain runaway JS. Standard JS
  features remain enabled. This is not a guarantee that every Pebble app works.
- A launch tile and bridge ongoing activity provide quick return to the UI.
- Wear Health Services supplies passive steps/distance and permitted passive BPM.
  Observations and BPM minute history persist for 30 days without booting firmware. Pebble step/sleep
  algorithms and their continuous sensor requests are disabled.
- Optional phone Health Connect import supplies daily active/basal calories and
  measured sleep-stage duration, attributed to the session's wake date. Choose
  one provider; repeated syncs replace data and overlapping sleeping intervals
  are merged. Actual sleep spans feed the Pebble session API; permissions and
  source corrections replace imported records. Walking/running sessions, historical
  BPM and daily steps/distance backfill are imported from the chosen provider;
  local Wear observations take priority. Histories use bounded compressed Assets.
  Revisioned revocation snapshots prevent older imports from restoring removed data. No stages means unknown sleep duration. Deep sleep is not labelled
  Pebble restful sleep. Both devices should use the same timezone for daily totals.
- Android battery percentage/charging/plugged state, voltage and temperature;
  timezone/DST and 12/24-hour settings; bounded haptics. Pebble hardware charging
  popups are suppressed because Wear OS owns charging UI.
- On-demand accelerometer, tap gestures, rotation-vector compass, 16 kHz mono
  microphone and PCM speaker. Sensors/audio stop when the UI suspends, including
  ambient and headless phone/alarm leases. Microphone permission is explicit;
  captures are bounded to two minutes. Battery saver/moderate thermal state
  limits motion to 25 Hz and disables capture; severe thermal state disables
  optional hardware. Native audio consumers stop when host access is removed. Audio and sensor axis/gesture calibration
  need physical validation. Recording support does not prove dictation service
  compatibility.
- Android-owned persistent alarm/app-wakeup deadlines with permission-aware exact
  scheduling, boot restoration, wall-clock snooze rescheduling and cold-start
  snooze restoration. Alarm notifications follow sound/vibration flags and Android
  channel/DND policy. Precise alarms and notifications must be enabled for reliable
  timing and visible alerts. They do not bypass force-stop or OS restrictions.
- A phone companion relays the official Pebble mobile app's supported emulator
  TCP transport over Wear Data Layer channels. The local TCP sockets bind only to
  loopback. Both APKs use the same application ID and signing certificate. Phone
  frames grant short CPU leases; idle channels block without polling. No fake BLE
  watch is advertised and connectivity is reported only for an actual relay session.
- ARM calls have a 50-million-instruction limit. Native XS host callbacks have
  a 10-million-operation metering budget. These contain simple runaway loops;
  the firmware runs in a separate process with bounded automatic recovery.
  The Android UI does not load the firmware library; shared-memory frames keep
  rendering outside Binder transaction limits. Repeated crashes pause recovery;
  **Restart safely** opens the launcher without restoring the last external app.

## Build

Requirements: Android SDK 36, NDK 28.2.13676358, JDK 17+, CMake and PebbleOS
SDK 0.1.11. Set `ANDROID_SDK_ROOT`, optionally `ANDROID_NDK_HOME` and
`PEBBLEOS_SDK_ROOT` (default `.toolchains/sdk`).

```sh
git submodule update --init --depth 1 -- \
  third_party/cmsis_core/CMSIS third_party/nanopb/nanopb \
  third_party/tinymt/TinyMT third_party/qr_code_generator/QR-Code-generator \
  third_party/uzlib/uzlib third_party/upng/upng third_party/samsa/samsa \
  third_party/nimble/mynewt-nimble third_party/resources/iconography \
  third_party/mbedtls/mbedtls third_party/speex/speex third_party/moddable/moddable
python3 -m venv .venv
.venv/bin/pip install pillow freetype-py pypng svg.path bitarray polib \
  'sh<2' packaging PyYAML kconfiglib intelhex pyelftools libclang \
  nanopb grpcio-tools ninja meson libpebble2 requests
# pkg-config must also be installed on the host.
.venv/bin/python tools/wearos/build_emulator.py --abi arm64-v8a --cache /private/tmp/pebble-emulation
.venv/bin/python tools/wearos/build_emulator.py --abi armeabi-v7a --cache /private/tmp/pebble-emulation
.venv/bin/python tools/wearos/build_guest.py --qemu-source /private/tmp/pebble-emulation/qemu
./wearos/gradlew -p wearos :app:assembleDebug :phone:assembleDebug
```

Emulator Android targets: `armeabi-v7a` and `arm64-v8a`, minimum watch API 30.
The guest firmware always targets 32-bit Cortex-M33. The phone app requires API 28+;
Health Connect availability/background reads vary independently.
APKs are under `wearos/{app,phone}/build/outputs/apk/debug/`.

## Install the test bundle

The prepared files are `artifacts/wearos/pebble-wearos-0.8-dev.apk` (watch) and
`artifacts/wearos/pebble-wear-bridge-0.8-dev.apk` (phone). Keep the matching pair;
a differently signed watch/phone build cannot use the Data Layer. Transfer v2
and health v3 are included in the matching 0.8 pair.

Once both devices are available over ADB:

```sh
python3 tools/wearos/install.py --watch WATCH_SERIAL --phone PHONE_SERIAL --configure-pebble
```

The phone's **Connect to Pebble app** button opens a user-confirmed setup activity
when the Pebble app includes `mobile-setup.patch`. The supplied stock app's debug
receiver requires `android.permission.DUMP`; an ordinary companion cannot invoke
it. The button supplies a copyable ADB command when the activity is absent.
The patch is provided for integration in the mobile app and is not a modified
signed official APK. Its patch application is checked; an upstream app build and
release remain separate. See [MOBILE_SETUP.md](MOBILE_SETUP.md).

The setup flag adds a virtual watch to the current official Pebble mobile app
through its ADB-only debug receiver. It requires that app installed on the phone.
The command is:

```sh
adb -s PHONE_SERIAL shell am broadcast -a coredevices.coreapp.ADD_QEMU_WATCH \
  -n coredevices.coreapp/coredevices.coreapp.debug.QemuSetupReceiver \
  --es host 127.0.0.1 --ei port 12344
```

This integration point is documented in the
[official mobile-app testing guide](https://developer.repebble.com/guides/tools-and-resources/testing-with-the-mobile-app/)
and implemented in the [mobile app source](https://github.com/coredevices/mobileapp).
It is a supported emulator connection, not ordinary Bluetooth watch discovery.
Receiver availability can depend on mobile-app version.

On the watch, hold the top edge for options. Enable the phone bridge, grant
notifications and allow precise alarms. Background worker jobs do not use exact alarms. Activity and heart-rate permissions are
optional; background heart-rate access is requested separately. Enable microphone
only when needed. On the phone, enable the bridge and choose the target watch. The phone and watch must
already be paired through Wear OS. Select the virtual watch in Pebble's Devices
tab. End-to-end behavior with an actual paired phone/watch remains unverified.

For health history, allow the chosen health app to write Health Connect records,
grant read access to the bridge, choose that provider, then sync. Background sync
runs about every six hours when supported and permitted. Watch local steps and
phone sleep/energy remain separately sourced; the bridge does not start exercise
tracking or duplicate the system's health collection.

The phone companion can queue up to eight PBWs for a chosen watch, with durable
WorkManager retries, SHA-256 verification and install-completion acknowledgments.
Partial files survive interrupted connections and process death; matching jobs
resume from their saved offset. Watch storage holds at most eight partial jobs,
which expire after seven days.
A completed-job ledger avoids repeat imports after acknowledgment loss; a crash
between the native commit and ledger commit can still repeat that import.
Cancellation cannot undo an installation already committed. Protocol sessions
close on disconnect and require a fresh handshake; their frames are not replayed.

Install PBWs through the watch options menu. Without a watch file picker:

```sh
adb -s WATCH_SERIAL shell run-as org.pebbleos.wear mkdir -p files/inbox
adb -s WATCH_SERIAL shell 'run-as org.pebbleos.wear sh -c "cat > files/inbox/example.pbw"' < example.pbw
```

Then choose **Install .pbw**. Gabbro/Chalk payloads are accepted; archive size is
limited to 8 MB and firmware app/resource limits still apply.

## Verification

```sh
python3 tests/wearos/test_power.py
python3 tests/wearos/test_host_data.py
python3 tests/wearos/test_bridges.py
.venv/bin/python tools/wearos/build_fixtures.py
cd wearos
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :phone:assembleDebug :app:lintDebug :phone:lintDebug
adb -s WATCH_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s WATCH_SERIAL install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Enable precise alarms in the watch UI before this test.
adb -s WATCH_SERIAL shell am instrument -w -r org.pebbleos.wear.test/androidx.test.runner.AndroidJUnitRunner
cd ..
python3 tests/wearos/smoke_android.py --serial WATCH_SERIAL --ambient
```

Host tests exercise suspension races, frozen time, stale/missing observations,
bounded motion/audio rings, fragmented/malformed relay frames and overlapping
sleep intervals. Android tests exercise persisted/corrected health totals, a real
ARM app reading battery/steps, native XS/Piu rendering, custom ARM FFI, protocol
ping/reply, scheduled wake-up delivery, dim ambient snapshots and runaway-script termination. Emulator CPU results are functional
checks, not battery-life measurements. Evidence is in `artifacts/wearos/`.

## One-session physical checklist

1. Boot, navigate with buttons/bezel, exercise chords and install representative PBWs.
2. Test screen-off/ambient/reopen, then leave it overnight with the phone bridge off
   and on. Compare against stock Wear OS with equivalent AOD and connectivity.
3. Enable the bridge on both devices. Check Pebble app installation, notification
   delivery/actions, PebbleKit JS weather/location, phone offline/reconnect and reboot.
4. Compare steps, BPM, sleep and energy against their selected native sources;
   check permissions denied/revoked, day rollover and timezone changes.
5. Schedule alarms and app wakeups; test snooze, screen off, process removal and
   reboot. Force-stop intentionally disables Android delivery until reopened.
6. Try sensor/compass/audio apps, then confirm diagnostics show no active sensor or
   audio after leaving the UI. Validate axes, tap sensitivity and audio routing.
7. Try both ambient modes. Watch snapshot brightness and updates; native clock is
   the lower-power default. Disconnect wireless ADB for endurance measurements.

Collect setup/lifecycle information with:

```sh
python3 tools/wearos/diagnose.py --watch WATCH_SERIAL --phone PHONE_SERIAL
```

## Remaining limitations

Daily-driving is not established. Stock Pebble app pairing/relay, Health Connect
on a real phone, physical sensors/audio, alarm reboot/snooze behavior and endurance
still require paired hardware validation. Motion minute histories and restful-sleep classification remain unavailable.
Passive/imported BPM minute history and measured sleep/walking/running sessions are supported; missing
source records remain unknown. Existing phone-side
PebbleKit JS location/network features depend on the relay and official app;
there is no separate watch-GPS implementation. Workouts are not mapped to
ExerciseClient. Wear OS retains Home, power, wrist-wake and launcher policy; this activity
cannot promise the same default watchface behavior as a system watchface.


For the ambient/system-watchface differences and possible approaches, read
[ALWAYS_ON_OPTIONS.md](ALWAYS_ON_OPTIONS.md). Accessibility and ambient behavior
were deliberately left unchanged in 0.5.

The 0.6 build adds the shared adaptive icon, native watch dashboard and four-tab
phone UI. The watch launcher opens controls without booting firmware; Open Pebble
or the tile opens the runtime. Hold the top edge of Pebble for host controls.
See [OPTIMIZATION.md](OPTIMIZATION.md) and [PARITY_STATUS.md](PARITY_STATUS.md).

The actual 0.6 emulator walkthrough is in `artifacts/wearos/gallery-0.6/index.html`.
It includes scroll captures, unavailable-service states, real firmware and labelled
ARM/Alloy fixtures. See VALIDATION.md for the 14-test suite and idle CPU evidence.

## 0.7 refinements

Foreground app timers now retain elapsed-time deadlines across parking and catch
up once on resume. Repeating timers do not replay every missed callback. Generic
workers use a one-minute coalescing floor instead of fifteen minutes, while Android
jobs remain best effort. User alarms/snoozes use Android's alarm-clock facility
when exact access is granted; app wakeup events retain their separate deadline path.

Measured Health Connect step intervals now reach exact partial-day SDK sum and
availability queries, with gaps/ambiguous overlaps left unavailable. Full-day
passive/imported totals keep their existing path. See HEALTH_MAPPING.md for why
this cannot manufacture VMC, orientation or equivalent restful sleep.
COMPATIBILITY.md compares native 32/64-bit bridges and full guest emulation; no
second emulator backend or universal app-compatibility claim is shipped.
