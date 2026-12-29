#!/usr/bin/env bash
# Linux x86_64 host, Android arm64-v8a. Run from the repository root.
set -euo pipefail
config=android/app/build.gradle.kts
ndk=$(awk '$1 == "ndkVersion" {gsub(/"/, "", $3); print $3}' "$config")
api=$(awk '$1 == "minSdk" {print $3}' "$config")
[[ "$ndk" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$api" =~ ^[0-9]+$ ]]
bin="$ANDROID_HOME/ndk/$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC_aarch64_linux_android="$bin/aarch64-linux-android$api-clang"
export AR_aarch64_linux_android="$bin/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android"
export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
cargo build --locked --target aarch64-linux-android --release -p sc-ffi
install -Dm644 "${CARGO_TARGET_DIR:-target}/aarch64-linux-android/release/libsc_ffi.so" \
  android/app/src/main/jniLibs/arm64-v8a/libsc_ffi.so
