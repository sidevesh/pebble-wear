# User-confirmed Pebble mobile setup

The stock mobile app's exported QEMU setup receiver is protected by
`android.permission.DUMP`. Android gives this to shell/system callers, not our
ordinary companion app. The existing ADB setup therefore remains necessary with
an unmodified stock app. This is an upstream integration requirement, not a
missing permission prompt in the bridge.

`mobile-setup.patch` adds `coredevices.coreapp.debug.WearSetupActivity` to the
mobile app. The companion's **Connect to Pebble app** button opens it. The
activity always asks the user to confirm, then attaches only the fixed local
endpoint `127.0.0.1:12344`. It accepts no host or port from caller input. It does
not relax the shell-only receiver's permission.

Regenerate and apply against an appropriate mobile checkout:

```sh
python3 prepare_mobile.py --source /path/to/mobileapp --output mobile-setup.patch
git -C /path/to/mobileapp apply --check /absolute/path/to/mobile-setup.patch
git -C /path/to/mobileapp apply /absolute/path/to/mobile-setup.patch
```

In a source checkout, the generator is `tools/wearos/prepare_mobile.py`.

Build the mobile app using its own build instructions and signing/configuration.
This bundle includes the bridge APK, not an independently signed replacement for
the official Pebble app. A locally signed build cannot update a differently
signed official installation; do not uninstall or replace an existing app merely
to test this patch without accounting for its stored state. The patch has been
checked for clean application against the local reference revision; its complete
mobile build and interactive confirmation remain unverified.

The stock-app fallback is shown in the companion and remains supported by the
installer. No connection is configured until the user confirms in the modified
mobile app, or runs the ADB command with the stock app.

## Exactly what ADB does

The installer runs `adb shell am broadcast` on the PHONE, targeting the official
app's QemuSetupReceiver. Its host is `127.0.0.1`, port `12344`, connect defaults to
true. The receiver calls `libPebble.addQemuWatch("127.0.0.1:12344", true)`, supplying
a virtual scan result and requesting a connection through QemuTransport. That
transport opens TCP on the phone and speaks framed Pebble protocol. Our phone
bridge owns the loopback endpoint and relays to the watch over Wear Data Layer.
It does not require the watch to be on that TCP port or the home Wi-Fi network.

The command is executed by the ADB shell because the official receiver is guarded
by `android.permission.DUMP`. It does not grant that permission to our app, install
watch firmware, turn on permanent ADB tunnelling, or require a computer to remain
connected. It registers/requests the virtual-watch connection; its success still
requires the bridge enabled, a reachable paired watch and the official app's
working transport. Resetting official-app data or deleting the device may require
registration again. The user-confirmed upstream activity avoids this shell-only
entry point by performing the same operation inside the official app after
confirmation. That source patch remains unbuilt as a modified official APK.
