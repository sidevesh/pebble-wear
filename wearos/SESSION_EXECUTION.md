# Continuous Pebble sessions — 0.9

Opening the Pebble display starts a user-visible foreground service and a partial
CPU wake lock. The guest continues executing when the Android activity becomes
hidden or ambient. This includes the current Pebble app or watchface, ordinary
AppTimer callbacks, clock tick subscribers and workers. Worker deadlines do not
also enqueue deferred Android jobs while this session is running.

The ongoing notification offers Pause; Battery & behavior offers Pause Pebble
session. These end continuous execution, not the Pebble app itself. Normal event
leases must expire before the guest parks. Reopening Pebble starts another
session. A visible interactive Pebble display always executes, even after Pause.
The session does not restart automatically after reboot or Android process death.
It remains independent of the phone connection toggle.

The service uses Android's specialUse foreground type on API 34+ (a generic
foreground service on older versions). Its declared use is the user-started
virtual watch session, not a simulated phone connection. A partial wake lock
keeps the CPU available without holding the display on. It is intentionally held
for the whole session and released when its service stops. A firmware crash loop
stops the session at the existing recovery threshold to avoid an idle wake lock.

Android Doze ignores ordinary wake locks. On the watch, open Battery & behavior →
Allow execution during Doze and grant the battery optimization exemption. The UI
shows whether this exemption is currently granted. Without it, the foreground
session alone cannot promise continued execution through deep idle. OEM power
management, force-stop and process death can still interrupt the app; this is not
a hard real-time execution guarantee. Battery consumption is higher than parked
mode and must be measured on actual hardware.

Hidden frame delivery remains off. Ambient still shows bounded Pebble snapshots,
not full-rate animation. Raw sensors and audio retain the existing visibility,
permission and thermal policy. Health statistics remain Android/provider-owned.
Continuous CPU execution does not grant background microphone or sensor access.

When explicitly paused, the previous policy remains: user alarms, snoozes and
wakeup_schedule use Android alarms; workers use best-effort WorkManager delivery;
ordinary app timers catch up on resume without replaying every missed tick. The
future option to close the Pebble app when the display sleeps is not implemented
by Pause: it will need an explicit guest app-exit path.

References:
- https://developer.android.com/training/monitoring-device-state/doze-standby
- https://developer.android.com/develop/background-work/services/fgs/service-types
