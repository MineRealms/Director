"""Build Linux x64 on Linux or Windows with Zig 0.13, JDK 17/21 and git."""
import argparse
import os
from pathlib import Path
import subprocess

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
# Khronos Vulkan-Headers, Apache-2.0 (see LICENSE.md and include/vulkan/vulkan_core.h).
# Build input only. Never fetch or link a Vulkan SDK runtime.
HEADERS = ROOT / "build/amf-vulkan-headers"
REVISION = "b379292b2ab6df5771ba9870d53cf8b2c9295daf"  # v1.3.290
URL = "https://github.com/KhronosGroup/Vulkan-Headers.git"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--zig", default="zig")
    args = parser.parse_args()
    jni = Path(os.environ["JAVA_HOME"]) / "include"
    if not (jni / "jni.h").is_file():
        raise SystemExit("Set JAVA_HOME to a JDK")
    if not HEADERS.exists():
        subprocess.run(["git", "clone", "--depth=1", "--branch", "v1.3.290", URL, HEADERS], check=True)
    rev = subprocess.check_output(["git", "-C", HEADERS, "rev-parse", "HEAD"], text=True).strip()
    if rev != REVISION:
        raise SystemExit(f"Expected Vulkan-Headers {REVISION} in {HEADERS}")
    dest = ROOT / "common/src/main/resources/director/native/linux-x86_64/libdirector_amf.so"
    dest.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run([args.zig, "c++", "-target", "x86_64-linux-gnu.2.28", "-std=c++17",
                    "-O2", "-fPIC", "-fvisibility=hidden", "-shared", "-s", "-ldl", "-Wl,-z,defs",
                    "-I", jni, "-I", ROOT / "native/cross", "-I", HEADERS / "include",
                    "-isystem", HERE.parent / "sdk/amf/public/include",
                    HERE / "amf.cpp", "-o", dest], check=True)


if __name__ == "__main__":
    main()
