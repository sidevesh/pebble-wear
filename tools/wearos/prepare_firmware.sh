#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 ]]; then
    printf 'Usage: %s FIRMWARE_DIRECTORY\n' "$0" >&2
    exit 2
fi

repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
firmware=$1
revision=5ce87225aadcbd570618703f9147d6ce85119aea
patch="$repo_root/firmware/pebbleos.patch"

if [[ ! -d "$firmware/.git" ]]; then
    git init --quiet "$firmware"
    git -C "$firmware" remote add origin https://github.com/coredevices/PebbleOS.git
    git -C "$firmware" fetch --depth 1 origin "$revision"
    git -C "$firmware" checkout --detach FETCH_HEAD
fi

if [[ $(git -C "$firmware" rev-parse HEAD) != "$revision" ]]; then
    printf 'Expected PebbleOS revision %s in %s\n' "$revision" "$firmware" >&2
    exit 1
fi

if ! git -C "$firmware" apply --reverse --check "$patch" 2>/dev/null; then
    git -C "$firmware" apply "$patch"
fi

git -C "$firmware" submodule update --init --depth 1 --jobs 4 -- \
    third_party/cmsis_core/CMSIS third_party/nanopb/nanopb \
    third_party/tinymt/TinyMT third_party/qr_code_generator/QR-Code-generator \
    third_party/uzlib/uzlib third_party/upng/upng third_party/samsa/samsa \
    third_party/nimble/mynewt-nimble third_party/resources/iconography \
    third_party/mbedtls/mbedtls third_party/speex/speex third_party/moddable/moddable
