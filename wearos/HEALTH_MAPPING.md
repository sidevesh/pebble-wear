# Health mapping — 0.7

Health Connect can contain much more than a daily total, but the provider decides
which records it writes and their granularity. It is not a raw sensor archive.

Already imported: selected-provider daily steps/distance/energy, historical BPM,
measured sleeping intervals/stages and walking/running sessions. Local passive
watch totals/BPM have priority over corresponding phone imports.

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
