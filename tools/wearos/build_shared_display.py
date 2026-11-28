#!/usr/bin/env python3
"""Build the small Android reader for QEMU's private pixel mapping."""

import os
import platform
import subprocess
from pathlib import Path

root = Path(__file__).resolve().parents[2]
sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
ndk = Path(os.environ.get("ANDROID_NDK_HOME", sdk / "ndk/28.2.13676358"))
host = "darwin-x86_64" if platform.system() == "Darwin" else "linux-x86_64"
llvm = ndk / "toolchains/llvm/prebuilt" / host / "bin"
for abi, prefix in (
    ("armeabi-v7a", "armv7a-linux-androideabi"),
    ("arm64-v8a", "aarch64-linux-android"),
):
    dest = root / "wearos/app/src/main/jniLibs" / abi / "libpebbleframe.so"
    dest.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [
            str(llvm / f"{prefix}30-clang"),
            "-O3",
            "-Wall",
            "-Wextra",
            "-Werror",
            "-shared",
            "-fPIC",
            "-Wl,-z,max-page-size=16384",
            str(root / "tools/wearos/native/shared_frame.c"),
            "-o",
            str(dest),
        ],
        check=True,
    )
