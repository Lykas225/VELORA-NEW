#!/usr/bin/env bash
# Тесты и сборка libpikmi_tagall.so под arm64 в jniLibs. Запускать из корня репозитория.
set -euo pipefail
CRATE=.github/scripts/tagall_rust
NDK="$ANDROID_HOME/ndk/27.2.12479018"
OUT=TMessagesProj/src/main/jniLibs/arm64-v8a

cargo test --locked --manifest-path "$CRATE/Cargo.toml"
rustup target add aarch64-linux-android
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android23-clang"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
cargo build --locked --release --target aarch64-linux-android --manifest-path "$CRATE/Cargo.toml"

mkdir -p "$OUT"
cp "$CRATE/target/aarch64-linux-android/release/libpikmi_tagall.so" "$OUT/"
ls -l "$OUT/libpikmi_tagall.so"
