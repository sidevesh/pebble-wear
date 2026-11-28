# Pebble Wear 0.10.0-dev validation

## Menu responsiveness

16 menu taps per build on an ARM64 Wear OS 6 emulator, using the same app test and fresh guest storage for each eight-tap run. The run order was 0.9.5, 0.10.0-dev, 0.10.0-dev, 0.9.5. Timing starts at dispatch of the touch-down event to the watch app and ends at delivery of the first changed Pebble menu image to Android. It excludes the physical touchscreen and final screen scanout.

| Measurement | 0.9.5 | 0.10.0-dev |
| --- | ---: | ---: |
| Median tap-to-frame | 94 ms | 61.5 ms |
| Observed range | 75–100 ms | 44–73 ms |
| Successful taps | 16 of 16 | 16 of 16 |
| Cold guest ready | 3.80–3.96 s | 3.63–3.80 s |
| Distinct images during each menu transition sample | 4 | 4–5 |

Median response was 35% shorter in this sample. These are simulator measurements. The shipping frame path is the same as the benchmark build. Subsequent shipping changes refined phone connection lifetimes and avoided redundant power-state commands.

Smooth mode allows up to 60 frame deliveries per second when the guest produces them and power and temperature permit. The guest determines how many frames a particular animation actually contains. Background execution can be turned off in **Battery & behavior**. The emulator park test verified that the parked QEMU process stopped accruing CPU ticks and resumed without rebooting. That test doesn't measure battery runtime.

## Scope of verification

- Both APKs built and passed Android lint. The phone and watch use the same signing certificate as the 0.9.5 watch APK. The watch package includes ARM32 and ARM64 binaries, with the same guest kernel and flash template as 0.9.5.
- All 21 Wear OS instrumentation tests passed with the bundled watch APK. They include native ARM and Alloy app execution, Pebble protocol loopback to the guest, ambient snapshots, wakeups, timer catch-up, transfer recovery, and park and resume.
- The bundled installer updated the watch and phone emulator apps. The phone smoke test passed watch-only setup, discovery recovery, Apps, Health, Settings, and the computer setup screen with command copying.
- The Watch 4 Classic was disconnected during this work. Its touch latency, thermal throttling and battery runtime remain unmeasured. The phone emulator does not provide a signed-in Wear OS pairing environment. Connecting the stock Pebble app to a real paired watch still needs a device test.

The benchmark source is in `wearos/app/src/androidTest/java/org/pebbleos/wear/MenuLatencyTest.java`. For the shipping build and fallback display transport, see `wearos/FULL_EMULATION.md`.
