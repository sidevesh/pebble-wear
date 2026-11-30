# Pebble Wear

**Run PebbleOS on a Wear OS watch.** Browse the Pebble menus, use Pebble watchfaces and apps, and swipe up from the bottom to get back to your other apps.

<p align="center">
  <img src="docs/screenshots/watch-face.png" width="190" alt="Pebble watch face on a round Wear OS watch">
  <img src="docs/screenshots/pebble-menu.png" width="190" alt="Pebble's settings and apps menu">
  <img src="docs/screenshots/all-apps.png" width="190" alt="All apps list on the watch">
</p>

Pebble Wear runs the full 32-bit PebbleOS firmware inside QEMU on the watch. The phone companion connects it to the official Pebble app over your existing Wear OS pairing.

<details>
<summary>More screenshots</summary>
<p>
  <img src="docs/screenshots/shortcuts.png" width="190" alt="Shortcut guide with a centered OK button">
  <img src="docs/screenshots/always-on.png" width="190" alt="Pebble watch face in dim always-on mode">
  <img src="docs/screenshots/phone-companion.png" width="165" alt="Pebble Wear phone companion and setup button">
</p>
</details>

## Try it

**[Download the watch APK](https://github.com/sidevesh/pebble-wear/releases/latest/download/pebble-wear-watch.apk)** · **[Download the phone APK](https://github.com/sidevesh/pebble-wear/releases/latest/download/pebble-wear-phone.apk)** · [Release notes and checksums](https://github.com/sidevesh/pebble-wear/releases/latest)

1. [Install the APKs](wearos/SETUP.md). Open Pebble Wear on the watch to try it on its own.
2. Install the matching companion for phone controls, supported health data, and app transfers.
3. [Connect the official Pebble app](wearos/MOBILE_SETUP.md) to install Pebble apps and watchfaces. The phone companion guides you through Shizuku or a computer setup.

If your watch lets you choose a default Home app, you can set it to **Pebble Wear**. Turn the bezel or crown to scroll, press **Back** to go back, and tap the circle on the right to select. Swipe up from the **bottom center** for **All apps**. The shortcut guide includes a **Don’t show again** checkbox.

## What’s supported

- **Real Pebble apps.** Native ARM apps and Moddable XS apps run inside the same PebbleOS guest. App compatibility varies.
- **Watch-face sleep.** Pebble returns to its watch face when idle and suspends emulation between updates. Always-on Display uses dim snapshots of your Pebble face. A companion setting can keep foreground Pebble apps running through sleep for demos and timers.
- **Health and alarms.** Wear OS supplies passive activity data, with optional history from Health Connect. Android handles scheduled wakeups and precise alarms when permissions allow.

The app has been exercised on a Galaxy Watch 4 Classic and in a Wear OS emulator. Battery endurance, hardware buttons on other watches, and individual Pebble apps vary and need device testing. Pebble Wear is an independent project. The Pebble interface runs in a Wear OS app, with an optional Home app role on supported watches.

## Source

| Path | What’s inside |
| --- | --- |
| [`wearos/app`](wearos/app) | Watch interface, QEMU runtime, and Android hardware bridge |
| [`wearos/phone`](wearos/phone) | Companion, pairing, and Health Connect |
| [`firmware`](firmware) | Wear changes against a pinned PebbleOS revision |
| [`tools/wearos`](tools/wearos) | Guest, QEMU, and framebuffer build tools |
| [`docs`](docs) | Build instructions and screenshots |

[Build from source](docs/BUILD.md) · [How emulation works](wearos/FULL_EMULATION.md) · [Sleep and timers](wearos/SESSION_EXECUTION.md) · [Compatibility notes](wearos/COMPATIBILITY.md)

Firmware and emulator dependencies retain their upstream notices. See the [PebbleOS license](firmware/LICENSE.upstream) and [bundled emulator notices](wearos/app/src/main/assets/licenses/).
