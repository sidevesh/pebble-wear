# Wear OS data and hardware integration

Design and research, updated 2026-11-06 (0.5). Implementation status is tracked in
[README.md](README.md). Local passive health storage, phone Health Connect daily sleep/energy import,
native battery, timezone/DST, haptics, Android alarm scheduling, and on-demand
motion/compass/audio adapters are implemented. Android disables Pebble's own
activity tracking. Measured sleep sessions and passive BPM minute histories are imported. Motion
minute history, unmeasured durations and restful-sleep classification remain
unavailable. The phone relay uses the official mobile app's emulator transport
through Wear Data Layer; paired-device verification is pending.

## Ownership

Wear OS owns health collection, hardware access, wall time, display power,
and background delivery. PebbleOS owns the Pebble UI and app API compatibility.
Use derived health records for health APIs, and register real sensors only
when a Pebble application explicitly needs their samples.

Android multiplexes sensor clients. A second client does not necessarily turn
on a second collection pipeline, but its requested sampling frequency and
delivery latency can increase costs for the shared pipeline. The extra
application-processor wakeups, JNI transfers and duplicate algorithms are
additional costs. A low-power design must control delivery as well as sensing.
[AOSP sensor stack](https://source.android.com/docs/core/interaction/sensors/sensor-stack)

## Health providers

### Local live data

Use `PassiveMonitoringClient` with a `PassiveListenerService` and capability
checks. Subscribe only to enabled/consumed data types, not every sensor at
startup. Preserve the service's timestamps: receipt time is not measurement
time. Re-register after boot; passive registrations do not survive reboot.
[Background monitoring](https://developer.android.com/health-and-fitness/health-services/monitor-background)

- Today's steps: `STEPS_DAILY` is an absolute daily total; replace the stored
  total for that source/day. Never add successive totals. `STEPS` is an interval
  delta; ingest it idempotently if interval history is needed.
- Distance: use supported passive distance data. Do not start GNSS for a
  watchface's daily distance display.
- Heart rate: store passive BPM with its actual measurement time. An old
  measurement is not a live measurement. A visible, explicit measurement can
  temporarily use `MeasureClient`; do not keep it registered all day.
- Calories: daily calories include basal expenditure. Pebble exposes active
  and resting calories separately: require suitable source data for each,
  rather than copying total calories into active calories.
- User activity: use supported asleep/awake or exercise states as coarse
  states, not as complete sleep histories.

Delivery cadence and some capabilities vary by watch. Health Services is a
shared interface, not a guarantee of identical vendor algorithms or identical
numbers to the manufacturer's health app.
[Compatibility](https://developer.android.com/health-and-fitness/health-services/compatibility),
[Clients and measurement costs](https://developer.android.com/health-and-fitness/health-services)

### Sleep and historical data

Read historical records through Health Connect on the Android phone, with a
small companion app owned by this project. On Samsung, the route is Galaxy
Watch -> Samsung Health on phone -> Health Connect -> our phone bridge ->
our watch app. Vendor synchronization controls freshness; full sleep records
may arrive later than waking up. Health Connect is not a watch-local API.
[Samsung Health Connect FAQ](https://developer.samsung.com/health/health-connect-faq.html)

Send changed records, corrections and deletions in batches. Our phone and
watch applications can use Wear's Data Layer with matching package identity
and signing certificates. This companion does not automatically gain access
to the official Pebble app's internal state or connection.
[Data Layer overview](https://developer.android.com/training/wearables/data/overview)

Keep the phone bridge optional for basic local steps and passive BPM. Without
phone history, report unavailable historical data instead of inventing it.

Sleep mappings require deliberate semantics:

- Session duration can include awake periods; calculate asleep duration from
  supported records/stages, with explicit treatment of unknown intervals.
- Pebble's restful sleep is not automatically equivalent to a vendor's deep
  sleep stage. Leave it unavailable until there is a defensible mapping.
- Retain UTC intervals and source zone offsets; handle sessions crossing
  midnight and DST before generating Pebble's local-day summaries.
- Do not infer minute-by-minute steps or sleep stages from a daily total.
- Do not add phone-exported totals to watch-local totals. They can cover the
  same activity, and vendor exports can also combine phone and watch activity.
  Keep source identity and define a source-selection policy per metric/range.

### Persistent host repository

Proposed flow:

```text
Watch Health Services ---------> Android HealthRepository
Phone Health Connect bridge ---> Android HealthRepository
                                     |
                         versioned snapshot / history batch
                                     |
                               JNI import queue
                                     |
                         Pebble host activity provider
                                     |
                  existing health APIs, events and Health UI
```

Use an Android-owned persistent database, outside the firmware's flash image.
Keep measurement timestamp/interval, boot identity when relevant, source,
source record ID/version, units, availability, freshness and completeness.
Store daily aggregates separately from interval observations. Handle record
updates and deletes idempotently. Persist grant/capability state and invalidate
access when permission is revoked.

The background service must not initialize `RuntimeBridge` or load/boot the
firmware merely to receive a batch. While parked, update host storage and
coalesce pending changes. On resume, import the latest state before the first
meaningful health render and deliver bounded summary events. Avoid replaying
every historical callback or blocking a service callback on the paused CPU.

## Pebble integration point

The current call chain is `fw/applib/health_service.c` -> activity syscalls ->
`fw/services/activity/activity_metrics.c` and `activity.c`. Those provide
current metrics, daily history, minute history and sessions. Consumers also
cache results and subscribe to health events.

Introduce a build-time host provider choice for Wear OS. Keep the public
health API/syscalls and event contracts, but replace data acquisition and
history lookup with imported host data. Prevent the host provider from starting
`prv_start_tracking_cb()`'s accelerometer subscription, heart-rate session,
SpO2 session and Kraepelin step/sleep processing. Preserve the original
implementation for real Pebble boards.

Do not simply set `CONFIG_SERVICE_ACTIVITY=n`: the service contains app-facing
functions as well as algorithms. Replace the provider coherently, including
event delivery, cache invalidation, sessions and accessibility masks. Review
the built-in Health UI, insights and workout service for direct activity calls.

Return unavailable for unsupported data. Zero is a valid measurement and must
not double as missing/denied/stale. Use existing Pebble accessibility and failure
mechanisms where possible. Keep additional host freshness metadata for our UI.
An old `.pbw` cannot display new fields its SDK never defined.

## Hardware and system adapters

| Interface | Android source | Pebble mapping / policy |
| --- | --- | --- |
| Battery | `BatteryManager`, sticky `ACTION_BATTERY_CHANGED` | Exact percent, charging and plugged state; voltage/temperature only when valid. Refresh on foreground and observe relevant events. |
| Haptics | `Vibrator` / `VibratorManager` | Map start/stop and patterns; use amplitude only where supported; honor relevant user settings. |
| Display/sleep | Activity + ambient lifecycle, platform display policy | Preserve the current suspend gate; let Wear OS own brightness, wrist wake and timeout. Do not emulate always-on backlight as a screen wakelock. |
| Clock/settings | Android wall clock, timezone, locale, 12/24-hour settings | Wall time is already host-backed. Add timezone/DST and preference synchronization plus proper time-change events. |
| Accelerometer | `SensorManager` on explicit app subscriptions | Convert m/s² to Pebble milli-g, transform axes, map active-session timestamps and batch delivery. Stop subscriptions on pause/unsubscribe/app death. |
| Compass | Supported orientation/magnetometer sensors | Only while needed; map heading, orientation and accuracy. Do not synthesize accurate compass data when unsupported. |
| Light/pressure | Optional `SensorManager` sources | Only for actual consumers; system automatic brightness does not require our own light sensor listener. |
| Location | Preserve phone-side PebbleKit JS geolocation where used; watch location for explicit watch features | Choose source and accuracy intentionally. Do not turn on watch GNSS for every weather/watchface request. |
| Microphone/dictation | Explicit audio capture or supported speech service | Permission and session bounded; a Wear speech API is not automatically compatible with Pebble dictation transport. |
| Speaker | Android audio APIs | Map supported tones/PCM; honor routing, volume and relevant quiet modes. |
| Input | Touch, rotary and available key events | Keep virtual buttons. Respect OS-reserved Home/power gestures; add button chords and accessibility. |
| Connectivity | Actual Pebble protocol session / phone bridge | Report logical app connectivity, not merely that Wear OS is paired over Bluetooth. Avoid duplicate notification delivery/haptics. |
| Alarms/wakeups | Android scheduling and persistence | User alarms and supported background work need native ownership across firmware pause, process death and boot. Use appropriate permissions and platform scheduling rules. |
| Storage | Android app-private storage | Keep persistent firmware flash and host database; migrate and restore state deliberately. |
| Thermal/battery saver | Platform power/thermal notifications | Reduce optional refresh and sensor activity; Android retains device-wide shutdown and charging policy. |

The battery adapter belongs at the battery state/service boundary, not just
at its voltage input. `fw/services/battery/voltage/battery_state.c` currently
estimates charge, reserves a low-power margin and rounds exposed percentages.
The host path should expose Android's percent directly, keep battery events
working and prevent Pebble's hardware-specific power/charging decisions from
controlling the Android device. Its configured seven-day battery-life estimate
must not become a Wear OS battery-life claim.
[Battery broadcast](https://developer.android.com/reference/android/content/Intent#ACTION_BATTERY_CHANGED)

One host sensor broker should merge app requests and deliver samples in
batches through JNI. Raw motion access remains available for games and
gesture apps; using imported health totals does not require continuous raw
motion access. An optional expensive background sensor mode must be explicit.
[Sensor lifecycle guidance](https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview)

## Workouts and permissions

Use `ExerciseClient` only for a workout the user starts in our application,
with the required native foreground service. Check existing ownership first:
only one Health Services exercise is active at a time. Do not start an exercise
merely to obtain fresher watchface readings or silently interrupt another app.
[ExerciseClient](https://developer.android.com/reference/androidx/health/services/client/ExerciseClient)

Request activity recognition for relevant activity data. Heart-rate and
background health permissions differ between API 30-35 and API 36+. Request
them in context, and keep basic watch operation usable after denial. Phone
Health Connect access requires its own grants. Extra SpO2/HRV/ECG capabilities
must be checked separately; do not promise them from the presence of a sensor.
[Health Services permissions](https://developer.android.com/health-and-fitness/health-services/permissions)

## Implementation and validation order

1. Introduce host repository/provider contracts and unavailable-data semantics.
2. Implement exact battery state and local steps, including health events.
3. Add passive BPM, timestamps and subscription lifetime management.
4. Add phone historical/sleep import with source selection and corrections.
5. Complete haptics, timezone, alarms and on-demand motion/compass adapters.
6. Verify existing watchfaces against totals, history and events; verify no
   native activity-algorithm sensor registration remains in host mode.
7. Test boot, process death, revoked permissions, offline phone, missing data,
   duplicate/reordered batches, local midnight, timezone changes and DST.
8. Measure battery and wakeups on physical watches against matched baselines:
   stock Wear, port idle, passive health enabled, explicit live measurements
   and representative third-party sensor apps. Emulator CPU samples are not
   battery evidence.


## 0.4 runtime and delivery boundaries

The Android UI and hardware broker run separately from `:firmware`. Private AIDL
carries control messages; shared memory carries frames and bounded BPM history.
A pipe carries PBWs. Native faults restart only the engine, with a persisted
recovery circuit and a launcher-only safe restart. Child death releases hardware
and closes active protocol sessions. The bound child exits if its UI owner dies.

The phone pins a chosen Wear node. Protocol v2 requires an explicit watch hello;
reconnection starts a fresh TCP/Pebble session. A separate durable PBW outbox
stores checksums, target nodes and job IDs; a watch ledger records completed
imports. This is retry-safe after ledger commit, not an atomic transaction with
Pebble flash. Paired-device delivery still needs validation.

Health Connect schema v2 includes absolute sleeping spans and permission state.
Watch snapshots reject stale imports and replace corrections atomically. Sleep
intervals are unioned; timezone mismatch suppresses incompatible daily totals.
Health Services BPM is persisted by minute with unknown motion fields, rather
than synthesizing a complete accelerometer history. Revoking local passive
permissions clears local records independently of phone-imported records.


## 0.5 additions

Worker evented timers keep their own Android wall-clock deadlines while the
firmware monotonic clock remains frozen. WorkManager delivers bounded execution
leases at a minimum one-minute cadence, subject to battery/storage constraints
and Android deferral. A job executes one overdue callback rather than replaying
missed periods. Updates during a running job are held until that job finishes,
avoiding self-cancellation. Android records the running worker for cold engine
restoration; safe restart clears it, and the watch can stop it explicitly.
Foreground app animation timers remain frozen during suspension.

Transfer v2 exchanges a durable file offset before streaming. Partial PBWs are
private files with atomic identity metadata, bounded to eight jobs/8 MB each,
with a seven-day expiry and complete SHA-256 verification before import. Upgrade
file writes wait for native app/worker cleanup to finish. Native import and the
Android completion ledger are still not one atomic transaction.

Health v3 includes measured walking/running sessions, provider BPM history and
daily steps/distance backfill. Wear observations have precedence. Historical BPM
is streamed page by page from Health Connect, reduced to at most 43,200 minute
samples, compressed into a Data Layer Asset and decoded with a strict bound.
Daily totals are not spread into fabricated minute samples. Revocation is a
revisioned durable snapshot so delayed imports cannot restore removed records;
revisions are reserved before reading history so an older in-flight sync cannot
supersede a later revocation or source switch.

The Android XS host retains the standard features stripped by the hardware host
manifest. This does not remove guest/native structure-layout differences, fixed
app memory limits, or resource metering.

The stock mobile receiver remains protected by DUMP. The user-confirmed setup
activity patch provides an integration point without weakening that receiver.
It is not included in an upstream signed release by this project. Speech and
phone location continue through the existing official phone protocol/PKJS paths;
there is no duplicate continuous watch-local collector. Ambient options and
accessibility are unchanged; see ALWAYS_ON_OPTIONS.md.

## 0.6 host and runtime refinements

The launcher opens a native watch dashboard without booting PebbleOS. The phone
uses Overview, Apps, Health and Settings tabs. Shared vector assets provide the
launcher and notification identities. Direct PBW delivery rejects phone-JS apps
and unsupported payload platforms; the official-app handoff preserves PKJS and
configuration ownership. Native import compares installed contents before any
mutation, preserving a running worker on an identical retry. Android smart alarms
use configured-time delivery because passive health imports do not supply timely
sleep classification. Resource identity caching, indexed framebuffer conversion,
bounded display budgets and coalesced health traffic reduce avoidable work.
See OPTIMIZATION.md, PARITY_STATUS.md and VALIDATION.md for measured evidence and
remaining boundaries. No new system watchface behavior was implemented.

## 0.7 ambient, duration and interval handling

Ambient uses only Pebble images, with an app-event fence, bounded early-ending
wake lease, frame delivery restricted to capture, and a validated atomic cache.
Host elapsed deadlines advance app/worker timers across parking. Callback delivery
coalesces missed repeats; code that counts every tick instead of reading elapsed
or wall time still cannot gain exact sleep-time behavior without replay/wake cost.
User alarms/snoozes use Android AlarmClockInfo with exact access; generic jobs
remain best effort. Health Connect step records retain measured interval counts
and exact coverage, separate from the incomplete raw Pebble motion-minute record.
See ALWAYS_ON_OPTIONS.md, HEALTH_MAPPING.md, COMPATIBILITY.md and MOBILE_SETUP.md.
