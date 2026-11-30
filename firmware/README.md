# Firmware patch

`pebbleos.patch` applies to [PebbleOS `5ce8722`](https://github.com/coredevices/PebbleOS/commit/5ce87225aadcbd570618703f9147d6ce85119aea). It contains the current Wear integration, including the host transport, display and power hooks, Android health data, alarm handoff, and ARM/XS support. It also contains the source used to generate the PBW fixtures in the Android tests.

Follow the [source build](../docs/BUILD.md) to apply the patch and build the guest. The [upstream firmware license](LICENSE.upstream) is included here. The [QEMU patch](../tools/wearos/qemu/android.patch) and [dependency revisions](../tools/wearos/emulation-sources.json) live with the emulator build scripts. See the watch app’s [third-party notices](../wearos/app/src/main/assets/licenses/) for bundled emulator dependencies.
