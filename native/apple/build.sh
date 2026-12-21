#!/bin/bash
# Run on a Mac with Xcode command line tools and a JDK: bash native/apple/build.sh
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:=$(/usr/libexec/java_home)}"
dest=../../common/src/main/resources/director/native
for arch in arm64 x86_64; do
    dir="$dest/macos-${arch/arm64/aarch64}"
    mkdir -p "$dir"
    xcrun --sdk macosx clang -arch "$arch" -mmacosx-version-min=11.0 \
        -dynamiclib -fobjc-arc -fobjc-arc-exceptions -fvisibility=hidden -O3 -Wall -Wextra \
        -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" \
        -framework Foundation -framework OpenGL -framework CoreFoundation \
        -framework IOSurface -framework CoreVideo -framework CoreMedia \
        -framework Metal -framework VideoToolbox \
        -install_name @rpath/libdirector_metal.dylib metal.m -o "$dir/libdirector_metal.dylib"
    codesign --force --sign - "$dir/libdirector_metal.dylib"
done
