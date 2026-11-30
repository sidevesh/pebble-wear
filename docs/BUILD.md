# Build Pebble Wear

The watch and phone use one Gradle project. The watch build also needs a PebbleOS guest image, two Android builds of QEMU, and the shared framebuffer reader. Build those once before running Gradle. The phone can be built on its own with `./wearos/gradlew -p wearos :phone:assembleDebug`.

## Prerequisites

- Android SDK Platform 36, Android NDK `28.2.13676358`, Android platform-tools, and JDK 17.
- Python 3.12 or later, CMake, Ninja, Meson, `pkg-config`, and a host C/C++ toolchain.
- [PebbleOS SDK 0.1.11](https://github.com/coredevices/PebbleOS-SDK/releases/tag/v0.1.11). Set `PEBBLEOS_SDK_ROOT` to the extracted SDK directory containing `arm-none-eabi/`.

Run the following from the Pebble Wear repo root. Use a build directory with no spaces for the upstream QEMU and firmware tools.

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk" # Use your SDK location on Linux.
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
export PEBBLEOS_SDK_ROOT=/absolute/path/to/pebbleos-sdk
export PEBBLE_WEAR_BUILD=/tmp/pebble-wear-build
mkdir -p "$PEBBLE_WEAR_BUILD"
python3 -m venv .venv
. .venv/bin/activate

git clone https://github.com/coredevices/PebbleOS.git "$PEBBLE_WEAR_BUILD/firmware"
git -C "$PEBBLE_WEAR_BUILD/firmware" checkout --detach 5ce87225aadcbd570618703f9147d6ce85119aea
git -C "$PEBBLE_WEAR_BUILD/firmware" apply "$PWD/firmware/pebbleos.patch"
git -C "$PEBBLE_WEAR_BUILD/firmware" submodule update --init --depth 1 -- \
  third_party/cmsis_core/CMSIS third_party/nanopb/nanopb \
  third_party/tinymt/TinyMT third_party/qr_code_generator/QR-Code-generator \
  third_party/uzlib/uzlib third_party/upng/upng third_party/samsa/samsa \
  third_party/nimble/mynewt-nimble third_party/resources/iconography \
  third_party/mbedtls/mbedtls third_party/speex/speex third_party/moddable/moddable

(cd "$PEBBLE_WEAR_BUILD/firmware" && python -m pip install -r requirements.txt)
python tools/wearos/build_emulator.py --abi arm64-v8a --cache "$PEBBLE_WEAR_BUILD/emulator"
python tools/wearos/build_emulator.py --abi armeabi-v7a --cache "$PEBBLE_WEAR_BUILD/emulator"
python tools/wearos/build_guest.py \
  --firmware-source "$PEBBLE_WEAR_BUILD/firmware" \
  --qemu-source "$PEBBLE_WEAR_BUILD/emulator/qemu"
python tools/wearos/build_shared_display.py

./wearos/gradlew -p wearos :app:assembleDebug :phone:assembleDebug
```

The APKs are `wearos/app/build/outputs/apk/debug/app-debug.apk` and `wearos/phone/build/outputs/apk/debug/phone-debug.apk`. Keep the matching pair. Wear Data Layer requires both builds to share the application ID and signing certificate.

## Test on the watch or emulator

```sh
./wearos/gradlew -p wearos :app:assembleDebugAndroidTest
adb -s WATCH_SERIAL install -r wearos/app/build/outputs/apk/debug/app-debug.apk
adb -s WATCH_SERIAL install -r wearos/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s WATCH_SERIAL shell am instrument -w \
  -e class org.pebbleos.wear.AmbientSnapshotTest,org.pebbleos.wear.ContinuousSessionTest,org.pebbleos.wear.AmbientCacheTest,org.pebbleos.wear.QemuRpcTest \
  org.pebbleos.wear.test/androidx.test.runner.AndroidJUnitRunner
```

Use a test device or emulator. Tests can install fixtures and modify temporary app state. The ambient test needs Always-on Display, and the continuous-session test needs notification permission. See [setup](../wearos/SETUP.md) for regular installation.
