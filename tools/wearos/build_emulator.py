#!/usr/bin/env python3
"""Build the pinned full ARM system emulator for Android (not SAMSA).

Use a cache directory without spaces: upstream QEMU/GLib build helpers require it.
The generated executable is installed in the APK's extracted native library dir.
"""

import argparse
import hashlib
import json
import os
import platform
import shutil
import subprocess
import tarfile
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PINS = json.loads(Path(__file__).with_name("emulation-sources.json").read_text())


def run(*args, cwd, env):
    subprocess.run([str(a) for a in args], cwd=cwd, env=env, check=True)


def git_source(name, directory, env):
    pin = PINS[name]
    if not (directory / ".git").exists():
        directory.mkdir(parents=True, exist_ok=True)
        run("git", "init", directory, cwd=ROOT, env=env)
        run("git", "remote", "add", "origin", pin["url"], cwd=directory, env=env)
    current = subprocess.run(
        ["git", "-C", str(directory), "rev-parse", "--verify", "HEAD"],
        check=False,
        text=True,
        capture_output=True,
    ).stdout.strip()
    if current != pin["revision"]:
        run(
            "git",
            "fetch",
            "--depth",
            "1",
            "origin",
            pin["revision"],
            cwd=directory,
            env=env,
        )
        run("git", "checkout", "--detach", "FETCH_HEAD", cwd=directory, env=env)
    return directory


def archive_source(name, cache):
    pin = PINS[name]
    archive = cache / (name + ".archive")
    if not archive.exists():
        temporary = archive.with_suffix(".download")
        with (
            urllib.request.urlopen(pin["url"], timeout=120) as response,
            temporary.open("wb") as out,
        ):
            shutil.copyfileobj(response, out)
        temporary.replace(archive)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != pin["sha256"]:
        raise RuntimeError(f"Source hash mismatch: {archive}")
    with tarfile.open(archive) as bundle:
        top = bundle.getnames()[0].split("/")[0]
        directory = cache / top
        if not directory.exists():
            bundle.extractall(cache, filter="data")
    return directory


def dependencies(cache, prefix, abi, ndk, env, jobs):
    pc = shutil.which("pkg-config", path=env["PATH"])
    if not pc:
        raise RuntimeError("pkg-config is required")
    llvm = (
        ndk
        / "toolchains/llvm/prebuilt"
        / ("darwin-x86_64" if platform.system() == "Darwin" else "linux-x86_64")
        / "bin"
    )
    triple = (
        "aarch64-linux-android" if abi == "arm64-v8a" else "armv7a-linux-androideabi"
    )
    package_config = prefix / "lib/pkgconfig"
    package_config.mkdir(parents=True, exist_ok=True)
    (package_config / "zlib.pc").write_text(
        "Name: zlib\nDescription: Android system zlib\nVersion: 1.2.13\nLibs: -lz\n"
    )
    cross = cache / (abi + ".ini")
    cross.write_text(f"""[binaries]
c = '{llvm}/{triple}30-clang'
cpp = '{llvm}/{triple}30-clang++'
ar = '{llvm}/llvm-ar'
strip = '{llvm}/llvm-strip'
pkg-config = '{pc}'
[host_machine]
system = 'android'
cpu_family = '{"aarch64" if abi == "arm64-v8a" else "arm"}'
cpu = '{"aarch64" if abi == "arm64-v8a" else "armv7"}'
endian = 'little'
[properties]
needs_exe_wrapper = true
pkg_config_libdir = ['{package_config}']
[built-in options]
c_args = ['-Os', '-fPIC']
pkg_config_path = ['{prefix}/lib/pkgconfig']
default_library = 'static'
""")
    if not (prefix / "lib/libglib-2.0.a").exists():
        pcre = archive_source("pcre2", cache)
        build = cache / (abi + "-pcre")
        run(
            "cmake",
            "-S",
            pcre,
            "-B",
            build,
            "-GNinja",
            f"-DCMAKE_MAKE_PROGRAM={shutil.which('ninja', path=env['PATH'])}",
            f"-DCMAKE_TOOLCHAIN_FILE={ndk}/build/cmake/android.toolchain.cmake",
            f"-DANDROID_ABI={abi}",
            "-DANDROID_PLATFORM=android-30",
            f"-DCMAKE_INSTALL_PREFIX={prefix}",
            "-DBUILD_SHARED_LIBS=OFF",
            "-DCMAKE_POSITION_INDEPENDENT_CODE=ON",
            "-DCMAKE_BUILD_TYPE=MinSizeRel",
            "-DPCRE2_BUILD_TESTS=OFF",
            "-DPCRE2_BUILD_PCRE2GREP=OFF",
            cwd=cache,
            env=env,
        )
        run("cmake", "--build", build, "-j", jobs, cwd=cache, env=env)
        run("cmake", "--install", build, cwd=cache, env=env)
        ffi = archive_source("libffi", cache)
        build = cache / (abi + "-ffi")
        build.mkdir(exist_ok=True)
        ffi_env = env | {
            "CC": str(llvm / (triple + "30-clang")),
            "CXX": str(llvm / (triple + "30-clang++")),
            "AR": str(llvm / "llvm-ar"),
            "RANLIB": str(llvm / "llvm-ranlib"),
        }
        run(
            ffi / "configure",
            "--host="
            + (
                "aarch64-linux-android"
                if abi == "arm64-v8a"
                else "arm-linux-androideabi"
            ),
            f"--prefix={prefix}",
            "--disable-shared",
            "--enable-static",
            "--disable-docs",
            "CFLAGS=-Os -fPIC",
            cwd=build,
            env=ffi_env,
        )
        run("make", "-j", jobs, cwd=build, env=ffi_env)
        run("make", "install", cwd=build, env=ffi_env)
        glib = archive_source("glib", cache)
        git_source("proxy-libintl", glib / "subprojects/proxy-libintl", env)
        build = cache / (abi + "-glib")
        run(
            "meson",
            "setup",
            build,
            glib,
            f"--cross-file={cross}",
            f"--prefix={prefix}",
            "--libdir=lib",
            "-Dtests=false",
            "-Dinstalled_tests=false",
            "-Dintrospection=disabled",
            "-Ddocumentation=false",
            "-Dnls=disabled",
            "-Dlibmount=disabled",
            "-Dselinux=disabled",
            "-Dman-pages=disabled",
            "-Dsysprof=disabled",
            cwd=cache,
            env=env,
        )
        run("ninja", "-C", build, "-j", jobs, "install", cwd=cache, env=env)
        shutil.rmtree(build)
        # QEMU uses only static target libraries/headers, never these target CLI tools.
        shutil.rmtree(prefix / "bin", ignore_errors=True)
    if not (prefix / "lib/libpixman-1.a").exists():
        pixman = archive_source("pixman", cache)
        build = cache / (abi + "-pixman")
        run(
            "meson",
            "setup",
            build,
            pixman,
            f"--cross-file={cross}",
            f"--prefix={prefix}",
            "--libdir=lib",
            "-Dtests=disabled",
            "-Ddemos=disabled",
            "-Dgtk=disabled",
            "-Dlibpng=disabled",
            f"-Dcpu-features-path={ndk}/sources/android/cpufeatures",
            cwd=cache,
            env=env,
        )
        run("ninja", "-C", build, "-j", jobs, "install", cwd=cache, env=env)
    wrapper = cache / (abi + "-pkg-config")
    # Arguments stay separate; generated wrapper contains only build-controlled paths.
    import shlex

    wrapper.write_text(
        "#!/bin/sh\nexport PKG_CONFIG_LIBDIR="
        + shlex.quote(str(prefix / "lib/pkgconfig"))
        + "\nexec "
        + shlex.quote(pc)
        + ' --static "$@"\n'
    )
    wrapper.chmod(0o755)
    return llvm, triple, wrapper


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path)
    parser.add_argument("--source", type=Path, help="Existing pinned QEMU checkout")
    parser.add_argument(
        "--deps-prefix", type=Path, help="Existing target-ABI static dependencies"
    )
    parser.add_argument(
        "--abi", choices=["arm64-v8a", "armeabi-v7a"], default="arm64-v8a"
    )
    parser.add_argument("--jobs", default="4")
    args = parser.parse_args()
    identity = hashlib.sha256(str(ROOT).encode()).hexdigest()[:12]
    cache = (
        args.cache or Path(tempfile.gettempdir()) / f"pebble-emulation-{identity}"
    ).resolve()
    if " " in str(cache):
        parser.error("The upstream emulator build requires a cache path without spaces")
    cache.mkdir(parents=True, exist_ok=True)
    alias = cache / "venv"
    if not alias.exists():
        alias.symlink_to(ROOT / ".venv", target_is_directory=True)
    env = os.environ.copy()
    env["PATH"] = str(alias / "bin") + os.pathsep + env["PATH"]
    sdk = Path(env.get("ANDROID_HOME", str(Path.home() / "Library/Android/sdk")))
    ndk = Path(env.get("ANDROID_NDK_HOME", str(sdk / "ndk/28.2.13676358")))
    prefix = (args.deps_prefix or cache / (args.abi + "-prefix")).resolve()
    llvm, triple, pkg = dependencies(cache, prefix, args.abi, ndk, env, args.jobs)
    source = (
        args.source.resolve()
        if args.source
        else git_source("qemu", cache / "qemu", env)
    )
    actual = subprocess.check_output(
        ["git", "-C", str(source), "rev-parse", "HEAD"], text=True
    ).strip()
    if actual != PINS["qemu"]["revision"]:
        raise RuntimeError("QEMU source revision mismatch")
    patch = Path(__file__).with_name("qemu") / "android.patch"
    applied = (
        subprocess.run(
            ["git", "apply", "--reverse", "--check", str(patch)],
            cwd=source,
            capture_output=True,
            check=False,
        ).returncode
        == 0
    )
    if not applied:
        run("git", "apply", patch, cwd=source, env=env)
    for name in ["dtc", "keycodemapdb", "berkeley-softfloat-3", "berkeley-testfloat-3"]:
        project = git_source(name, source / "subprojects" / name, env)
        overlay = source / "subprojects/packagefiles" / name
        if overlay.exists():
            shutil.copytree(overlay, project, dirs_exist_ok=True)
    (source / "configs/devices/arm-softmmu/wearos.mak").write_text("CONFIG_PEBBLE=y\n")
    build = cache / (args.abi + "-qemu")
    build.mkdir(exist_ok=True)
    env["PKG_CONFIG"] = str(pkg)
    run(
        source / "configure",
        f"--cc={llvm}/{triple}30-clang",
        f"--cxx={llvm}/{triple}30-clang++",
        f"--cross-prefix={llvm}/llvm-",
        "--cpu=" + ("aarch64" if args.abi == "arm64-v8a" else "arm"),
        "--target-list=arm-softmmu",
        "--with-devices-arm=wearos",
        "--without-default-features",
        "--enable-tcg",
        "--enable-vnc",
        "--enable-pixman",
        "--disable-docs",
        "--disable-tools",
        "--disable-plugins",
        "--disable-modules",
        "--disable-guest-agent",
        "--disable-install-blobs",
        "--disable-werror",
        "--disable-debug-info",
        f"--python={alias}/bin/python",
        f"--ninja={alias}/bin/ninja",
        "--extra-cflags=-O2 -fPIE",
        "--extra-ldflags=-pie -Wl,-z,max-page-size=16384",
        cwd=build,
        env=env,
    )
    run("ninja", "-C", build, "-j", args.jobs, "qemu-system-arm", cwd=cache, env=env)
    destination = ROOT / "wearos/app/src/main/jniLibs" / args.abi / "libpebbleqemu.so"
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(build / "qemu-system-arm", destination)
    run(llvm / "llvm-strip", "--strip-all", destination, cwd=cache, env=env)
    print(f"Packaged {args.abi}: {destination}")


if __name__ == "__main__":
    main()
