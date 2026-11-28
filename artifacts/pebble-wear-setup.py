#!/usr/bin/env python3
"""Install Pebble Wear or add its watch to the official Pebble app."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess

PACKAGE = "org.pebbleos.wear"
PEBBLE = "coredevices.coreapp"
VERSION = "0.10.0-dev"


def adb_path():
    executable = "adb.exe" if os.name == "nt" else "adb"
    found = shutil.which(executable)
    if found:
        return found
    for directory in (
        Path.cwd() / "platform-tools",
        Path(__file__).resolve().parent / "platform-tools",
        Path.home() / "Library/Android/sdk/platform-tools",
        Path.home() / "Android/Sdk/platform-tools",
        Path(os.environ.get("LOCALAPPDATA", "__none__")) / "Android/Sdk/platform-tools",
    ):
        if (directory / executable).is_file():
            return str(directory / executable)
    return executable


def run(adb, *args, timeout=30):
    result = subprocess.run([adb, *args], timeout=timeout, capture_output=True, text=True)
    if result.returncode:
        raise ValueError(result.stderr.strip() or result.stdout.strip() or "The device didn’t respond.")
    return result.stdout.strip()


def select_device(adb, watch, serial):
    rows = run(adb, "devices").splitlines()[1:]
    devices = [row.split() for row in rows if row.strip()]
    if serial and not any(row[:2] == [serial, "device"] for row in devices):
        raise ValueError("The selected device is unavailable. Check the debugging prompt and try again.")
    matches = []
    for row in devices:
        if len(row) < 2 or row[1] != "device" or (serial and row[0] != serial):
            continue
        features = run(adb, "-s", row[0], "shell", "pm", "list", "features").splitlines()
        is_watch = any(line.split("=")[0] == "feature:android.hardware.type.watch" for line in features)
        if is_watch == watch:
            matches.append(row[0])
    kind = "watch" if watch else "phone"
    if not matches:
        raise ValueError(f"No ready {kind} found. Connect it and allow debugging on that device.")
    if len(matches) > 1:
        raise ValueError(f"More than one {kind} is connected. Unplug or disconnect the extras, or use --serial.")
    return matches[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("watch", "phone", "connect"),
                        help="install on the watch, install on the phone, or register with Pebble")
    parser.add_argument("--serial", help="select a specific already connected device")
    parser.add_argument("--adb", default=adb_path(), help="path to Android Platform Tools adb")
    args = parser.parse_args()
    try:
        serial = select_device(args.adb, args.action == "watch", args.serial)
        if args.action == "connect":
            for package in (PACKAGE, PEBBLE):
                if not run(args.adb, "-s", serial, "shell", "pm", "path", package).startswith("package:"):
                    raise ValueError("Install Pebble Wear and the official Pebble app on your phone first.")
            output = run(args.adb, "-s", serial, "shell", "am", "broadcast",
                         "-a", f"{PEBBLE}.ADD_QEMU_WATCH",
                         "-n", f"{PEBBLE}/{PEBBLE}.debug.QemuSetupReceiver",
                         "--es", "host", "127.0.0.1", "--ei", "port", "12344")
            if "Broadcast completed" not in output or "Error" in output or "Exception" in output:
                raise ValueError(output or "Pebble didn’t accept the setup request.")
            print("Setup request sent. Open Devices in Pebble on your phone to check the connection.")
            return

        filename = "pebble-wearos" if args.action == "watch" else "pebble-wear-phone"
        apk = Path(__file__).resolve().with_name(f"{filename}-{VERSION}.apk")
        if not apk.is_file():
            raise ValueError(f"Keep {apk.name} in the same folder as this helper.")
        output = run(args.adb, "-s", serial, "install", "-r", str(apk), timeout=180)
        if "Success" not in output:
            raise ValueError(output or "Android couldn’t install the app.")
        print(f"Pebble Wear is installed on your {args.action}. Open it to continue.")
    except FileNotFoundError:
        parser.exit(1, "Android Platform Tools couldn’t be found. See the setup guide.\n")
    except subprocess.TimeoutExpired:
        parser.exit(1, "The device didn’t respond in time. Keep it awake and try again.\n")
    except ValueError as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
