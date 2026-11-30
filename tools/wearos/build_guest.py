#!/usr/bin/env python3
"""Build the patched Cortex-M33 firmware and package it for the Android app."""

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--firmware-source", required=True, type=Path)
    keymap_input = parser.add_mutually_exclusive_group(required=True)
    keymap_input.add_argument("--qemu-source", type=Path)
    keymap_input.add_argument("--keymap", type=Path)
    parser.add_argument("--sdk-root", type=Path, default=os.environ.get("PEBBLEOS_SDK_ROOT"))
    parser.add_argument("--output", type=Path, default=ROOT / "wearos/app/src/main/assets/guest")
    parser.add_argument("--jobs", type=int, default=4)
    args = parser.parse_args()

    firmware = args.firmware_source.resolve()
    sdk = (args.sdk_root or firmware / ".toolchains/sdk").resolve()
    strip = sdk / "arm-none-eabi/bin/arm-none-eabi-strip"
    keymap = (args.keymap or args.qemu_source / "pc-bios/keymaps/en-us").resolve()
    env = os.environ.copy()
    env["PATH"] = str(Path(sys.executable).parent) + os.pathsep + env["PATH"]
    ninja = shutil.which("ninja", path=env["PATH"])
    if not (firmware / "soc/qemu/wear_host.c").is_file():
        parser.error("apply firmware/pebbleos.patch to the pinned PebbleOS checkout first")
    if not strip.is_file():
        parser.error("set PEBBLEOS_SDK_ROOT or --sdk-root to the installed PebbleOS SDK")
    if not keymap.is_file():
        parser.error("provide the QEMU source checkout or an existing en-us keymap")
    if ninja is None:
        parser.error("ninja is required")

    def run(*command):
        subprocess.run([str(arg) for arg in command], cwd=firmware, env=env, check=True)

    moddable = firmware / "third_party/moddable/moddable"
    if not (moddable / "build/devices/pebble/host/manifest.json").is_file():
        parser.error("initialize the Moddable submodule in the PebbleOS checkout")
    revision = subprocess.check_output(["git", "-C", str(moddable), "rev-parse", "HEAD"], text=True).strip()
    identity = hashlib.sha256(os.fsencode(firmware)).hexdigest()[:12]
    tools = Path(tempfile.gettempdir()) / f"pebble-xs-{identity}-{revision[:12]}"
    manifest_path = tools / "build/devices/pebble/host/manifest.json"
    if not manifest_path.is_file():
        if not tools.exists():
            run("git", "clone", "--shared", "--no-checkout", moddable, tools)
        run("git", "-C", tools, "checkout", "--detach", revision)
    manifest = json.loads(manifest_path.read_text())
    if manifest.get("strip") != []:
        manifest["strip"] = []
        manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")

    build = firmware / "build-android/guest-gabbro"
    run("cmake", "-S", firmware, "-B", build, "-GNinja",
        f"-DCMAKE_MAKE_PROGRAM={ninja}", "-DBOARD=qemu_gabbro",
        f"-DPEBBLEOS_SDK_ROOT={sdk}", f"-DPython3_EXECUTABLE={sys.executable}",
        f"-DPBL_MODDABLE_TOOLS_SOURCE={tools}", "-DCONFIG_WEAR_GUEST=y",
        "-DCONFIG_MODDABLE_XS=y", "-DCONFIG_SPEAKER=y", "-DCONFIG_SPEAKER_ANDROID=y",
        "-DCONFIG_SERVICE_SPEAKER=y", "-DCONFIG_APP_RAM_4X_SEGMENT_SIZE=524288",
        "-DCONFIG_PULSE_EVERYWHERE=n")
    run("cmake", "--build", build, "--target", "all", "qemu_image_spi", "--parallel", args.jobs)

    output = args.output.resolve()
    (output / "keymaps").mkdir(parents=True, exist_ok=True)
    run(strip, "--strip-debug", "-o", output / "pebbleos.elf", build / "pebbleos.elf")
    shutil.copy2(build / "qemu_spi_flash.bin", output / "flash.bin")
    shutil.copy2(keymap, output / "keymaps/en-us")
    files = ["pebbleos.elf", "flash.bin", "keymaps/en-us"]
    hashes = {name: hashlib.sha256((output / name).read_bytes()).hexdigest() for name in files}
    (output / "sha256.json").write_text(json.dumps(hashes, indent=2) + "\n")
    print(f"Packaged PebbleOS guest in {output}")


if __name__ == "__main__":
    main()
