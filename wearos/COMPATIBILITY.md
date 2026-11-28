# App compatibility — 0.8

The default watch build runs the complete 32-bit ARM firmware in QEMU. PBW
machine code and Moddable XS run in that same guest. Android's own 32/64-bit ABI
does not change Pebble pointers or XS slot layout. Both Android ARM64 and ARM32
emulator binaries are built; the guest remains Cortex-M33 in either case.

This removes the native/SAMSA engine's cross-architecture pointer and structure
translation boundary. It does not guarantee every PBW works: supported package
platforms, firmware/SDK versions, phone JavaScript/configuration, available
hardware, data permissions and upstream PebbleOS behavior still matter.

The existing installer accepts the configured Gabbro-compatible platform
fallbacks, imports resources/workers and retains identical-install detection.
Use the official Pebble phone app for phone-side JavaScript and configuration;
direct PBW transfers continue rejecting packages that need a missing phone
component.

Alloy keeps its ARM FFI API and app memory protection. Host functions, direct
string/ArrayBuffer handles, floating point and 64-bit BigInts are exercised by
the ARM fixture. XS allocations used by FFI live in app-accessible memory.
Bindings remain bounded at 256, and callback computation is limited. Old
SAMSA-specific slot/pointer-handle limits do not apply to this guest engine.

Health/sensor APIs read imported records or explicitly requested host samples.
Missing minute VMC, orientation and light history remain unavailable rather than
invented. Continuous background sensors and exact arbitrary periodic callbacks
are constrained by Wear OS; see FULL_EMULATION.md for the actual timer policy.

The retained native checkpoint can be built with `-PfullEmulation=false` after
building its native libraries. Its SAMSA and native XS restrictions still apply.
Keep its measurements separate from the full guest: emulator test CPU results
are not watch battery measurements.

Sources and engine provenance:
- https://github.com/coredevices/qemu/tree/v10.1.5-pebble19
- https://developer.repebble.com/pebbleos/docs/development/emulation/emulator/
- tools/wearos/emulation-sources.json
- tools/wearos/qemu/android.patch
