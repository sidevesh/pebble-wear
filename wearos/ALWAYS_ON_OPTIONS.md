# Pebble ambient display — 0.9-dev

Ambient always retains the actual Pebble image. The standalone Android clock and
its settings/fallbacks have been removed. The shipped 0.6 APK remains unchanged;
these changes require the matching 0.7 build.

On entering ambient and on the system's next minute update, the UI coalesces one
capture request per wall-clock minute. A bounded wake lease resumes firmware and
queues current-time/data handling. A tokenized fence follows tick delivery into
the app's event queue. Frame delivery is capped at 10 fps during capture, with a
short settling window after the fence/new frames; completion releases the wake
lease early. A 600 ms timeout remains if the guest stalls or cannot acknowledge.
These are completed framebuffer images, not a guarantee that an arbitrary app
finishes all asynchronous work before the budget expires.

Between captures, frame delivery is disabled. The user-opened continuous session
keeps guest timers executing; only an explicitly paused session parks. Raw sensors
and audio stay governed by visibility, not by render leases. Interaction restores
the selected frame budget. Normal ambient preserves dim colors. Devices declaring
low-bit ambient receive a cached ordered black/white rendering; image placement
shifts to reduce burn-in. No decorative animation timer runs in the Android UI.

Completed images are cached atomically on the IO executor at most once per five
minutes, rather than for each interactive frame. The saved image can be restored
after the UI process restarts; malformed/oversized images are ignored. Native
engine restarts also retain the UI's last completed in-memory image. A saved image
is not proof of current time: it may be stale until a successful refresh.

Battery saver retains Pebble's appearance and the low display budget. Severe
thermal state suppresses capture and holds the last image; it does not substitute
an unrelated clock. Slow, stalled or asynchronous apps can also leave an old
frame. Accurate arbitrary-app time cannot be promised when rendering is blocked.

Wear OS still controls Home, wrist-wake, return-to-watchface timeout and display
power. This remains an ambient app, not a system watchface. No separate WFF face
is included. Guest timers continue in ambient during the ongoing session, but
Android still presents occasional snapshots rather than continuous animations.
See SESSION_EXECUTION.md for the execution policy and Doze exemption.

Reference: https://developer.android.com/training/wearables/always-on
