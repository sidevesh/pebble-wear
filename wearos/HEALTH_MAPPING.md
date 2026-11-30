# Health mapping — 0.7

Health Services on the watch supplies passive daily steps and distance, heart
rate with permission, and activity state where available. These work with the
phone disconnected. Health Connect is an optional import for provider history,
including past sleep sessions, workout records and additional measurements. The
provider decides which records it writes and at what granularity.

Already imported: selected-provider daily steps/distance/energy, historical BPM,
measured sleeping intervals/stages and walking/running sessions. Local passive
watch totals/BPM have priority over corresponding phone imports.

The phone uses Health Connect's aggregation API for daily steps, distance and
energy, scoped to the selected provider. Health Connect can deduplicate activity
and sleep aggregates across providers using Android's app priority. This does
not resolve overlaps in raw workout sessions, sleep stages, heart-rate samples
or exact step intervals. One provider supplies these details, and the importer
excludes records written by the official Pebble app.

PebbleOS reads daily activity and history from the Wear OS host. The watch uses
Wear OS's daily step total when available and falls back to the imported total
for days without a local observation. These totals are never added together.
The companion has read-only access to Health Connect. The official Pebble app's
exporter uses its own database of Pebble health logs, separately from these host
measurements.

The watch's clock and health data arrive independently. Until the watch has a
health reading, Health and Workout explain that they are waiting for data and
point to Wear OS activity access. Wear OS batches delivery, so granting access
can be followed by a period without readings.

New in 0.7: original step interval counts are preserved in bounded compressed
Assets, validated and stored transactionally, then transferred to the firmware
through read-only shared memory. Duplicate identical intervals are collapsed;
ambiguous overlapping groups are omitted. A queried partial-day step range must
be fully covered by complete records. A recorded zero remains known zero; a gap
or a cut through a coarse record is unavailable. Counts are not spread into
invented minutes. Full-day/today totals keep their existing total-based path.
Raw Pebble minute motion records remain invalid: possessing a step count does
not supply the missing VMC, wrist orientation and ambient-light fields. The new
exact path is for SDK sum/accessibility queries, not fabricated raw motion.

| Missing field | Can Health Connect fill it faithfully? |
| --- | --- |
| Step count over recorded intervals | Yes, when that provider has records covering the query; implemented |
| Minute steps from an hourly total | No; proportional allocation would be an estimate |
| Historical heart rate and sleep stages | Yes when provider records exist; already imported |
| Pebble VMC / wrist orientation / raw light | No matching standard records in the reviewed Health Connect type catalogue |
| Pebble restful sleep | Provider deep/REM sleep is a different classification; cannot silently substitute |
| Pebble active seconds | Health Connect activity-intensity durations and exercise sessions have different definitions; a future labelled approximation is possible, not equivalent |
| Live sleep state for smart wake | Historical provider writes do not guarantee timely classification; scheduled-time fallback remains |

Future work can expose more recorded fields or explicit approximations, but must
preserve provenance and availability. Provider presence, permissions, corrections,
revocation and paired delivery still need physical-phone validation.

https://developer.android.com/health-and-fitness/health-connect/data-types
