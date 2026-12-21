"""Cross-compile the portable JNI downsampler; no GPU SDK needed."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile
import shutil

root = Path(__file__).resolve().parent
targets = {
    "windows": ("windows-gnu", "director_resolve.dll"),
    "linux": ("linux-gnu.2.28", "libdirector_resolve.so"),
    "macos": ("macos.11.0", "libdirector_resolve.dylib"),
}
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--zig", default="zig")
parser.add_argument("--os", choices=targets)
parser.add_argument("--arch", choices=("x86_64", "aarch64"))
args = parser.parse_args()
include = Path(os.environ["JAVA_HOME"]) / "include"
if not (include / "jni.h").is_file():
    parser.error("Set JAVA_HOME to a JDK with include/jni.h")
for system, (suffix, name) in targets.items():
    if args.os and system != args.os:
        continue
    for arch in ("x86_64", "aarch64"):
        if args.arch and arch != args.arch:
            continue
        folder = root.parent / "common/src/main/resources/director/native" / f"{system}-{arch}"
        folder.mkdir(parents=True, exist_ok=True)
        flags = [] if system == "windows" else ["-fPIC", "-fvisibility=hidden"]
        # Zig also produces import libraries on Windows. Keep them out of the mod.
        with tempfile.TemporaryDirectory(prefix="director-") as build:
            output = Path(build) / name
            subprocess.run([args.zig, "cc", "-target", f"{arch}-{suffix}", "-std=c11",
                            "-O3", "-shared", "-s", *flags, "-I"+str(include), "-I"+str(root/"cross"),
                            str(root/"resolve.c"), "-o", str(output)], check=True)
            shutil.copyfile(output, folder/name)
        print("Built", folder.name, name, flush=True)
