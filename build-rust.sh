#!/usr/bin/env bash
# Builds the adblock-rust JNI library for both TV ABIs into app/src/main/jniLibs.
# Needs: Rust (rustup) with aarch64-linux-android + armv7-linux-androideabi
# targets, cargo-ndk, and an Android NDK (ANDROID_NDK_HOME or the default
# SDK location below).
set -euo pipefail
cd "$(dirname "$0")"

export PATH="$HOME/.cargo/bin:$PATH"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$HOME/workspace/toolchains/android-sdk/ndk/28.2.13676358}"

# Keep memory in check on small build machines.
export CARGO_BUILD_JOBS="${CARGO_BUILD_JOBS:-2}"

cd rust/adblock-jni
cargo ndk \
  -t arm64-v8a \
  -t armeabi-v7a \
  -P 26 \
  -o ../../app/src/main/jniLibs \
  build --release

echo "Native libraries:"
find ../../app/src/main/jniLibs -name '*.so' -exec ls -lh {} \;
