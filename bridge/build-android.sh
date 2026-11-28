#!/bin/bash
# Build the mdm-bridge JNI library (libmdm_bridge.so) for Android arm64-v8a
# and copy it into the app's jniLibs.
#
# Prerequisites:
#   - Rust via rustup with the aarch64-linux-android target:
#       rustup target add aarch64-linux-android
#     (the upstream workspace requires Rust >= 1.98)
#   - Android NDK r27 (ANDROID_NDK_HOME pointing at it, or edit NDK below)
#   - libclang 18 on the host (bindgen, used by rquickjs-sys, needs it):
#     LIBCLANG_PATH must point at the directory containing libclang.so.
#     If your libclang cannot find its builtin headers from its install
#     prefix, also set BINDGEN_EXTRA_CLANG_ARGS as shown below.
#   - The upstream checkout present at ../upstream (git submodule).
#
# After this script, build the app from ../app with Gradle (JDK 21).
set -e
cd "$(dirname "$0")"

NDK=${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to your Android NDK r27}
NDK_BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
API=21

export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$NDK_BIN/aarch64-linux-android${API}-clang
export CC_aarch64_linux_android=$NDK_BIN/aarch64-linux-android${API}-clang
export CXX_aarch64_linux_android=$NDK_BIN/aarch64-linux-android${API}-clang++
export AR_aarch64_linux_android=$NDK_BIN/llvm-ar
export RANLIB_aarch64_linux_android=$NDK_BIN/llvm-ranlib
# bindgen must parse against the Android sysroot, not the host's headers.
export BINDGEN_EXTRA_CLANG_ARGS="--sysroot=$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot ${BINDGEN_EXTRA_CLANG_ARGS:-}"

cargo build --release --target aarch64-linux-android
cp target/aarch64-linux-android/release/libmdm_bridge.so \
   ../app/src/main/jniLibs/arm64-v8a/libmdm_bridge.so
echo "libmdm_bridge.so copied into app/src/main/jniLibs/arm64-v8a/"
