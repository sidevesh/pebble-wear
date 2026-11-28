# PebbleOS Wear 0.9-dev test bundle

Unzip this folder. Install Android platform-tools so `adb` is on PATH. Connect
your paired Wear OS watch and Android phone over ADB, then run:

```sh
python3 install.py --bundle . --watch WATCH_SERIAL --phone PHONE_SERIAL --configure-pebble
```

`--configure-pebble` requires the official Pebble app on the phone. It performs
its one-time virtual-watch registration. Enable the bridge on both devices;
choose the watch on the phone. Select the virtual device in Pebble's Devices tab.
Grant notifications and precise alarms on the watch. Health/microphone access is
optional. Open Pebble from the dashboard. Hold the top edge for controls, including Restart safely and Stop
background worker. Keep the matching watch/phone APKs.

For setup without ADB, the companion's Connect to Pebble app button supports the
user-confirmed activity in mobile-setup.patch. That patch must be built into the
Pebble mobile app; this archive does not contain a modified official mobile APK.
With the stock app, the button displays a copyable one-time ADB command. Read
MOBILE_SETUP.md for the integration and its build/validation limits.

The phone queues PBWs and resumes partial transfers to the selected watch.
Health history sync imports measured data from one provider. In 0.9, opening
Pebble starts a continuous session. For screen-off execution during Doze, use
Battery & behavior → Allow execution during Doze. Pause the session using its
notification or dashboard. See SESSION_EXECUTION.md. Paused worker timers can
run through coalesced Android jobs with a one-minute minimum delay, rather than
continuous execution. Read README.md and VALIDATION.md for remaining limits.
ALWAYS_ON_OPTIONS.md explains the ambient/system-face choices; Pebble-only ambient snapshots are implemented in 0.7; accessibility remains deferred.

The optional instrumentation APK deliberately installs fixture apps, injects
synthetic health data, and crashes/restarts the private firmware process. The
normal setup command does not install or run it. Physical paired operation and
battery endurance remain unverified.
