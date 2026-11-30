# Continuous Pebble sessions — 0.9

By default, the guest returns to its watch face on display sleep or after 60
seconds without interaction. Once the screen sleeps, the guest parks between
ambient snapshots. When the display is off, Android stops requesting snapshots.
Pebble releases the idle wake lock when the firmware confirms it is already at
the watch face or draws the first face frame. An ambient capture can take over
that wake lock immediately. If the watch wakes before then, it cancels the
idle capture and resumes the same ARM guest. The view can show its retained
frame while live updates resume. Starting and recovery messages are for a
firmware boot or restart.

Turn on **Keep apps running with screen off** in the phone companion to start a
continuous session when opening Pebble. Its foreground service and partial CPU
wake lock keep callbacks ticking while the Android activity is hidden or
ambient. Android skips deferred worker jobs during that session.

The session notification offers Pause and registers the running watch screen as
an Ongoing Activity. On supported Wear OS versions, this can keep Pebble visible
past the system's inactivity timeout when notifications are allowed. The phone
companion also offers Pause Pebble session under Settings → Watch behavior.
The guest parks after its event leases expire. With continuous execution
enabled, reopening Pebble starts another session. A visible interactive Pebble
display always executes, even after Pause.
The session does not restart automatically after reboot or Android process death.
It remains independent of the phone connection toggle.

The service uses Android's specialUse foreground type on API 34+ (a generic
foreground service on older versions). Its declared use is the user-started
virtual watch session, not a simulated phone connection. A partial wake lock
keeps the CPU available without holding the display on. It is intentionally held
for the whole session and released when its service stops. A firmware crash loop
stops the session at the existing recovery threshold to avoid an idle wake lock.

Android Doze ignores ordinary wake locks. In the phone companion, use **Settings →
Watch behavior → Watch permissions**, then open **Background battery access** on
the watch to grant the battery optimization
exemption. Without it, the foreground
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
ordinary app timers that remain active catch up on resume without replaying
every missed tick. The default return to the watch face closes the foreground
Pebble app. Continuous sessions keep its timers running.

References:
- https://developer.android.com/training/monitoring-device-state/doze-standby
- https://developer.android.com/develop/background-work/services/fgs/service-types
