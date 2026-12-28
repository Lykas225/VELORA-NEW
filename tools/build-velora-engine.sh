#!/usr/bin/env bash
# Builds VELORA's own Rust networking engine for the Android ABIs shipped by the app.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CRATE="$ROOT/TMessagesProj/jni/velora-engine"
OUT="$ROOT/TMessagesProj_App/src/main/jniLibs"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-/usr/local/lib/android/sdk/ndk/27.2.12479018}}"

[ -f "$CRATE/Cargo.toml" ] || { echo "missing Rust engine crate: $CRATE"; exit 1; }
[ -d "$NDK" ] || { echo "Android NDK not found: $NDK"; exit 1; }

export ANDROID_NDK_HOME="$NDK"
export ANDROID_NDK_ROOT="$NDK"
export PATH="$HOME/.cargo/bin:$PATH"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  cargo install cargo-ndk --version 4.1.2 --locked
fi

rustup target add aarch64-linux-android armv7-linux-androideabi
cd "$CRATE"
# Build host-side tests first; this also resolves and writes the crate lockfile.
cargo test --all-targets
cargo ndk -t arm64-v8a -t armeabi-v7a -p 23 -o "$OUT" build --release --locked

for abi in arm64-v8a armeabi-v7a; do
  test -s "$OUT/$abi/libvelora_engine.so"
  ls -lh "$OUT/$abi/libvelora_engine.so"
done
