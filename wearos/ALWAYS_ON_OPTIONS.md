# Pebble ambient display — 0.9-dev

Pebble hides its setup and permission explanations while the display is asleep
and restores them when the display becomes interactive.
On wake and at Wear OS minute ticks while visible, the Android app asks the
guest to refresh its clock. The watch face updates without button or touch input.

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

Between captures, frame delivery is disabled and the guest normally parks. The
optional continuous session keeps guest timers executing. Raw sensors and audio
stay governed by visibility. Interaction restores the selected frame budget.
Normal ambient preserves dim colors and lowers window brightness. Devices declaring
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

The watch uses display state and the Wear OS always-on setting where exposed.
The display-off state draws no Pebble frames and generates no snapshot requests.
When installed as Home, Pebble also goes idle after 60 seconds while awaiting the
system timeout.

On Wear OS 5 or newer, an optional continuous session registers an Ongoing Activity to
keep that display visible past the return-to-watch-face timeout. This works with
notification access and uses the same dim Pebble snapshots. Home still returns to
the system watch face, where the session indicator can reopen Pebble in one tap.
Pause ends the Ongoing Activity. Wear OS controls display power and wrist wake.
Guest timers continue in ambient during the continuous session, with occasional
framebuffer snapshots on screen.
See SESSION_EXECUTION.md for the execution policy and Doze exemption.

Reference: https://developer.android.com/training/wearables/always-on
