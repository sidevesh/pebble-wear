# Install and use Pebble Wear

[Build the watch and phone APKs](../docs/BUILD.md) from the same checkout. The watch runs on supported ARM Wear OS devices based on Android 11 or later. The companion requires Android 9 or later, and Shizuku setup uses Android 11 or later.

If you use a computer to install the apps, enable wireless debugging on the watch and USB or wireless debugging on the phone. Connect both devices with ADB and run these commands from the repo root. Get each serial from `adb devices`.

```sh
adb -s WATCH_SERIAL install -r wearos/app/build/outputs/apk/debug/app-debug.apk
adb -s PHONE_SERIAL install -r wearos/phone/build/outputs/apk/debug/phone-debug.apk
```

## On the watch

Open **Pebble Wear**. On watches with a **Default Home app** picker, you can make Pebble Wear your Home app.

As Home, turn the bezel or crown to scroll, press **Back** to go back, and hold **Back** to select. The upper button selects when Wear OS delivers it. Swipe up from the bottom center for **All apps** in either launch mode. In the guide, check **Don’t show again** and tap **OK** to hide it on future launches.

## On the phone

1. Ensure the phone and watch are paired in Wear OS. Open Pebble Wear on both devices.
2. In the phone companion, choose your watch and turn on the connection.
3. Tap **Add watch to Pebble** and follow the [official app setup](MOBILE_SETUP.md) to install Pebble watchfaces and apps.

For optional health history, choose **Health** and grant the Health Connect permissions you want. See [which health data is shared](HEALTH_MAPPING.md).

You can review watch access under **Settings → Watch behavior → Watch permissions**. The default mode returns to the watch face and parks PebbleOS during sleep. **Keep apps running with screen off** keeps the guest active for longer-running timers and demos. See [sleep and timers](SESSION_EXECUTION.md).
