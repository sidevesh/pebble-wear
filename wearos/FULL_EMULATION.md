# Full ARM guest — 0.9

The watch app embeds the Core Devices QEMU Cortex-M33 system emulator. The ARM
firmware, PBW code and Moddable XS share the same 32-bit architecture and address
space. Android runs the emulator executable natively; QEMU dynamically translates
the guest ARM instructions. The full build neither packages nor loads SAMSA or
the native PebbleOS JNI library. The verified 0.7 source/APK checkpoint is retained
in `artifacts/backups/pebble-wearos-0.7-before-full-emulation.tar.gz`.

## Boundaries

- The existing Wear UI, ambient snapshots, phone relay and Health Connect import
  remain Android components. A separate `:firmware` service owns the QEMU child.
- QMP, RFB and the host bridge use private filesystem sockets in the app's private
  directory. Only the existing phone emulator protocol listens on loopback TCP.
- RFB supplies the guest framebuffer; Android requests frames only after guest draw notifications or capture fences,
  caps requests to the selected frame budget and stops requesting hidden frames. Two reusable pixel buffers avoid a
  full-frame allocation per update. Guest backlight simulation does not dim the
  pixels; Android handles screen brightness and ambient rendering.
- Ambient completion is delayed until a framebuffer request made after the guest
  app-event fence has completed. This prevents capturing an older cached frame.
- Pebble normally parks the guest between ambient snapshots. The optional
  continuous foreground session holds a partial wake lock independent of display
  visibility. Doze additionally requires the user-granted battery exemption.
- When parking, QMP stops guest virtual time, then Android SIGSTOPs the entire owned process.
  Parked QEMU threads cannot poll devices, advance guest timers or consume CPU.
  Resume uses SIGCONT, QMP `cont`, current wall time and elapsed-deadline repair.
- Android's parent-death signal kills the child if its owning service dies,
  including while the child is stopped. Normal teardown also kills the child.

The virtual machine has 16 MiB RAM, including bounded imported history and an
8 MiB maximum PBW staging buffer. App RAM remains bounded separately. The TCG
translation cache is limited to 8 MiB. Virtual RAM is not a power measurement or
a guarantee about the Android process's resident memory.

## Health and hardware ownership

`CONFIG_WEAR_GUEST` disables Pebble's activity tracker before it starts its
accelerometer subscription. It also suppresses kernel wrist-raise subscription
and guest rest/table detection. A quiet or absent guest sensor stream is never
treated as evidence that the wearer is asleep or stationary.

Wear Health Services and phone Health Connect provide the existing measured
records. Guest SDK calls read the imported snapshot and history. Raw minute VMC,
orientation and light records remain unavailable; no substitute data is invented.
Partial-day step sums enter a checked firmware syscall rather than accessing
privileged host records directly from unprivileged app code.

The clock on the virtual watch comes from Wear OS. The
[health status patch](../artifacts/pebble-guest-wear-health-status.patch) separates
guest activity initialization from availability of the first health reading.

Apps can still explicitly request accelerometer, tap, compass, microphone and
speaker services. The Android broker retains visibility, permission, thermal and
battery-saver policy. Health imports, timezone, clock style and battery updates
are retained while parked and applied on resume without waking the guest for
each provider update. Large PBWs and histories use bounded, sequentially checked
uploads on private UART3, separate from the official phone protocol on UART1.

XS FFI allocations live in app-accessible RAM so direct 32-bit handles remain
valid under the guest MPU. The host's 256-binding cap and per-callback computation
limit are retained. App protection is not disabled to make FFI work.

## Timers

Version 0.9 prioritizes running-app compatibility: user-opened sessions continue
executing clock ticks, AppTimers and workers while hidden or ambient. Display
delivery and raw-hardware visibility policy remain separate. See
SESSION_EXECUTION.md. The following catch-up behavior applies only when paused
or otherwise suspended by Android.

A five-minute one-shot countdown needs a finish deadline, not five minutes of
continuous execution. While the guest is parked, Android holds user-alarm and
app-wakeup deadlines. Worker callbacks retain the existing deferred WorkManager
policy: at least one minute, OS/battery constraints, and one overdue delivery on
resume. App/worker timers use host elapsed time, including device suspend;
wall-clock changes do not stretch a relative countdown.

Arbitrary periodic callbacks are not automatically equivalent to a countdown.
An app may decrement a counter, sample input, send a message or write storage on
every callback. Skipping those callbacks changes behavior; executing all of them
requires wakeups and power. Full CPU emulation does not remove Android's scheduling
constraints or make arbitrary background callbacks exact. Explicitly paused sessions preserve
the bounded catch-up policy. Continuous sessions execute the callbacks instead.

## Rebuilding

Follow the [source build](../docs/BUILD.md) to assemble the watch and phone
applications. The [firmware patch](../firmware/README.md) and
[QEMU build inputs](../tools/wearos/) are pinned separately.

Android reads the guest's raw framebuffer from a private shared mapping by
default. Use `-PsharedFramebuffer=false` to build with the previous VNC display
transport for diagnosis. Both transports use the same emulated ARM machine.

The complete guest is the default APK build. `-PfullEmulation=false` selects the
older native engine for comparisons; it requires the native libraries generated
by `tools/wearos/build.py --native-only`. The two engines use different flash
files. Reinstalling the old engine does not migrate new guest apps or settings.

QEMU and its static dependencies retain their upstream licenses. The pinned
source locations, local patch and build scripts are part of the corresponding
source; keep them with any distributed build and include upstream license files.
