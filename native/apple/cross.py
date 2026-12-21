"""Build both Metal JNI dylibs with Zig 0.13, a JDK and a local macOS SDK."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

root = Path(__file__).resolve().parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--zig", default="zig")
parser.add_argument("--sdk", type=Path, required=True, help="Extracted MacOSX.sdk directory")
args = parser.parse_args()
sdk = args.sdk.resolve()
include = Path(os.environ["JAVA_HOME"]) / "include"
frameworks = sdk / "System/Library/Frameworks"
if not (frameworks / "Metal.framework/Headers/Metal.h").is_file():
    parser.error("Incomplete macOS SDK")

for arch in ("aarch64", "x86_64"):
    folder = root.parents[1] / "common/src/main/resources/director/native" / f"macos-{arch}"
    folder.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="director-metal-", dir=root / "build" if (root / "build").is_dir() else None) as temp:
        output = Path(temp) / "libdirector_metal.dylib"
        subprocess.run([
            args.zig, "cc", "-target", f"{arch}-macos.11.0", "-isysroot", str(sdk),
            "-F" + str(frameworks), "-isystem", str(sdk / "usr/include"),
            "-L" + str(sdk / "usr/lib"), "-I" + str(include), "-I" + str(root.parent / "cross"),
            "-fobjc-arc", "-fobjc-arc-exceptions", "-fblocks", "-fvisibility=hidden",
            "-O3", "-shared", "-s", "-Wno-deprecated-declarations", "-Wno-missing-method-return-type",
            "-Wl,-install_name,@rpath/libdirector_metal.dylib", "-lobjc",
            "-framework", "Foundation", "-framework", "OpenGL", "-framework", "CoreFoundation",
            "-framework", "IOSurface", "-framework", "CoreVideo", "-framework", "CoreMedia",
            "-framework", "Metal", "-framework", "VideoToolbox", str(root / "metal.m"),
            "-o", str(output)
        ], check=True)
        shutil.copyfile(output, folder / output.name)
    print("Built", folder.name, output.name, flush=True)
