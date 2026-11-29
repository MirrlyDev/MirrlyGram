#!/usr/bin/env python3

import argparse
import os
from pathlib import Path
import platform
import re
import subprocess
import sys
import tempfile
import zipfile


ABI_TARGETS = {
    "arm64-v8a": "aarch64-linux-android24",
    "armeabi-v7a": "armv7a-linux-androideabi24",
}

ENTRY_C = """#include <jni.h>
#include "exterahook.h"

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    return ExteraHookJniOnLoad(vm);
}

JNIEXPORT void JNICALL JNI_OnUnload(JavaVM *vm, void *reserved) {
    (void)reserved;
    ExteraHookJniOnUnload(vm);
}
"""

EXPORTS_MAP = """{
  global:
    JNI_OnLoad;
    JNI_OnUnload;
  local:
    *;
};
"""


def fail(message: str) -> None:
    raise SystemExit(f"[ExteraHook-Builder]: {message}")


def read_sdk_dir(repo_root: Path) -> str:
    local_props = repo_root / "local.properties"
    if local_props.exists():
        for line in local_props.read_text(encoding="utf-8", errors="replace").splitlines():
            m = re.match(r"^\s*sdk\.dir\s*[=:]\s*(.*?)\s*$", line)
            if m and m.group(1):
                return re.sub(r"\\(.)", r"\1", m.group(1))
    return os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""


def find_ndk29(repo_root: Path) -> Path:
    explicit = os.environ.get("EXTERA_HOOK_NDK_DIR", "").strip()
    candidates = [Path(explicit)] if explicit else []
    sdk_dir = read_sdk_dir(repo_root)
    if sdk_dir:
        ndk_root = Path(sdk_dir) / "ndk"
        if ndk_root.is_dir():
            versions = []
            for entry in ndk_root.iterdir():
                if not entry.is_dir():
                    continue
                parts = entry.name.split(".")
                try:
                    major = int(parts[0])
                except ValueError:
                    continue
                if major >= 29:
                    key = tuple(int(p) for p in parts if p.isdigit())
                    versions.append((key, entry))
            versions.sort(reverse=True)
            candidates.extend(entry for _, entry in versions)

    host = platform.system().lower()
    if "windows" in host:
        tags = ["windows-x86_64"]
        clang_name = "clang.exe"
    elif "darwin" in host:
        tags = ["darwin-arm64", "darwin-x86_64"]
        clang_name = "clang"
    else:
        tags = ["linux-x86_64"]
        clang_name = "clang"

    for ndk in candidates:
        for tag in tags:
            compiler = ndk / "toolchains" / "llvm" / "prebuilt" / tag / "bin" / clang_name
            if compiler.is_file():
                return compiler
    fail("NDK >= 29 is required to link libexterahook.so (liblsplant.a contains LLVM 21 bitcode)")


def build_abi(
    compiler: Path,
    hook_aar: Path,
    lsplant_aar: Path,
    shadowhook_aar: Path,
    abi: str,
    out_so: Path,
) -> None:
    target = ABI_TARGETS.get(abi)
    if not target:
        fail(f"Unsupported ABI for libexterahook.so: {abi}")

    out_so.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=f"exterahook-{abi}-") as tmp:
        tp = Path(tmp)
        entry_c = tp / "entry.c"
        exports_map = tp / "exports.map"
        entry_c.write_text(ENTRY_C, encoding="utf-8")
        exports_map.write_text(EXPORTS_MAP, encoding="utf-8")

        with zipfile.ZipFile(hook_aar) as zf:
            (tp / "exterahook.h").write_bytes(zf.read("prefab/modules/exterahook/include/exterahook.h"))
            hook_a = tp / "libexterahook.a"
            hook_a.write_bytes(zf.read(f"prefab/modules/exterahook/libs/android.{abi}/libexterahook.a"))

        with zipfile.ZipFile(lsplant_aar) as zf:
            lsplant_a = tp / "liblsplant.a"
            lsplant_a.write_bytes(zf.read(f"prefab/modules/lsplant/libs/android.{abi}/liblsplant.a"))
            dex_a = tp / "libdex_builder_static.a"
            dex_a.write_bytes(zf.read(f"prefab/modules/dex_builder_static/libs/android.{abi}/libdex_builder_static.a"))

        with zipfile.ZipFile(shadowhook_aar) as zf:
            shadow_so = tp / "libshadowhook.so"
            shadow_so.write_bytes(zf.read(f"prefab/modules/shadowhook/libs/android.{abi}/libshadowhook.so"))

        tmp_out = tp / "libexterahook.so"
        cmd = [
            str(compiler),
            f"--target={target}",
            "-shared",
            "-fPIC",
            "-O2",
            "-flto=full",
            f"-I{tp}",
            str(entry_c),
            str(hook_a),
            str(lsplant_a),
            str(dex_a),
            str(shadow_so),
            "-lc++_shared",
            "-lz",
            "-llog",
            "-landroid",
            "-lm",
            "-lc",
            "-ldl",
            "-Wl,--gc-sections",
            "-Wl,--icf=safe",
            "-Wl,--strip-debug",
            "-Wl,-z,max-page-size=16384",
            "-Wl,-z,common-page-size=16384",
            f"-Wl,--version-script={exports_map}",
            "-Wl,--no-undefined",
            "-Wl,-soname,libexterahook.so",
            "-o",
            str(tmp_out),
        ]
        result = subprocess.run(cmd, capture_output=True, text=True)
        if result.returncode != 0:
            fail(f"Linking {abi} failed:\n{result.stdout}\n{result.stderr}")
        out_so.write_bytes(tmp_out.read_bytes())


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", required=True)
    parser.add_argument("--abi", action="append", dest="abis", required=True)
    args = parser.parse_args(argv)

    repo_root = Path(__file__).resolve().parent.parent
    maven = repo_root / "Tools" / "maven"
    hook_aar = maven / "com" / "exteragram" / "hook" / "hook-core" / "1.0.0" / "hook-core-1.0.0.aar"
    lsplant_aar = maven / "com" / "exteragram" / "hook" / "thirdparty" / "lsplant" / "6.4-extera.8" / "lsplant-6.4-extera.8.aar"
    shadowhook_aar = maven / "com" / "bytedance" / "android" / "shadowhook" / "2.0.1" / "shadowhook-2.0.1.aar"
    for p in (hook_aar, lsplant_aar, shadowhook_aar):
        if not p.is_file():
            fail(f"Missing Maven archive: {p}")

    compiler = find_ndk29(repo_root)
    out_root = Path(args.out)
    for abi in args.abis:
        if abi not in ABI_TARGETS:
            continue
        build_abi(compiler, hook_aar, lsplant_aar, shadowhook_aar, abi, out_root / abi / "libexterahook.so")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
