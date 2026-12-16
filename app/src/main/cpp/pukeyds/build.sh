#!/bin/bash
# Builds libpukeyds.so into jniLibs. Needs ANDROID_HOME with an NDK.
set -e
cd "$(dirname "$0")"
bin=$(ls -d "$ANDROID_HOME"/ndk/*/toolchains/llvm/prebuilt/*/bin | tail -1)
"$bin/clang" --target=aarch64-linux-android29 -O2 -Wall -Wno-unused-parameter -shared -fPIC -fvisibility=hidden -s \
  -Wl,-z,max-page-size=16384 -Wl,-soname,libpukeyds.so pukeyds.c \
  -o ../../jniLibs/arm64-v8a/libpukeyds.so -lEGL -lGLESv3 -landroid -lnativewindow -llog -ldl
