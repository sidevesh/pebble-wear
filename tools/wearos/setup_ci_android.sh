#!/usr/bin/env bash
set -euo pipefail

sdk_root="$RUNNER_TEMP/android-sdk"
archive=commandlinetools-linux-15859902_latest.zip
digest=4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT

curl --fail --silent --show-error --location --retry 3 \
    "https://dl.google.com/android/repository/$archive" -o "$scratch/$archive"
echo "$digest  $scratch/$archive" | sha256sum --check
unzip -q "$scratch/$archive" -d "$scratch"
mkdir -p "$sdk_root/cmdline-tools"
mv "$scratch/cmdline-tools" "$sdk_root/cmdline-tools/latest"

sdkmanager="$sdk_root/cmdline-tools/latest/bin/sdkmanager"
# Ignore the expected SIGPIPE from yes once sdkmanager finishes reading.
(set +o pipefail; yes | "$sdkmanager" --sdk_root="$sdk_root" --licenses >/dev/null)
"$sdkmanager" --sdk_root="$sdk_root" --install "$@"
echo "ANDROID_HOME=$sdk_root" >> "$GITHUB_ENV"
echo "ANDROID_SDK_ROOT=$sdk_root" >> "$GITHUB_ENV"
