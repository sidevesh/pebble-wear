# Connect the official Pebble app

## From your phone with Shizuku

1. Open Pebble Wear on the watch. In the companion, select the watch and turn on the connection.
2. On an Android 11+ phone, install Shizuku 13 or later and start it using
   Wireless debugging. [Shizuku setup guide](https://shizuku.rikka.app/guide/setup/#start-via-wireless-debugging)
3. In Pebble Wear, tap **Add watch to Pebble**, then **Connect with Shizuku**.
   Approve access when Shizuku prompts you.
4. Open the official **Pebble** app and select the virtual watch under **Devices**.
   To give it a name such as **Pebble Wear**, use **Rename** in its device menu.

Shizuku supplies the shell identity required by Pebble's emulator receiver
for this one action. You can stop Shizuku after setup. To register the watch again,
restart Shizuku and repeat the last two steps.

## From a computer

On the same setup screen, **Use a computer** shows a guide and a copyable
command. Run it against the phone, then select the virtual watch in **Devices**.
The test-bundle installer's `--configure-pebble` option runs the same registration.

## Optional upstream integration

`mobile-setup.patch` adds a confirmation screen and the default name **Pebble Wear**
to the Pebble phone app. The companion opens the screen when present. After
confirmation, the screen requests a connection to `127.0.0.1:12344`. The patch
also recognizes that connection when it is registered through Shizuku or ADB
with the `pebble_wear` flag. The endpoint and any nickname you set stay the same.
The stock app labels the same endpoint **QEMU 1**.

Apply it against a Pebble mobile checkout:

```sh
git -C /path/to/mobileapp apply --check /absolute/path/to/mobile-setup.patch
git -C /path/to/mobileapp apply /absolute/path/to/mobile-setup.patch
```

Build the mobile app with its own signing and configuration instructions.

## How the watch connects

The official app's `QemuSetupReceiver` requires `android.permission.DUMP`.
Shizuku and computer-based ADB both send this shell-protected receiver a
registration request for the phone's loopback address. Pebble's
`QemuTransport` connects to the phone bridge there. The bridge forwards
Pebble protocol traffic over the existing Wear OS pairing. Once the request
has been delivered, the watch still needs to be reachable to complete the
connection. Keep Pebble open on the watch during first setup.

The Shizuku setup was checked on Android emulators with an upstream Pebble
debug build and a running PebbleOS guest. The lab used temporary TCP forwarding.
The official Pebble app also completed its handshake over Wear Data Layer on a
paired Galaxy S23 Ultra and Galaxy Watch 4 Classic.
