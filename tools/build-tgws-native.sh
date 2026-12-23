#!/usr/bin/env bash
# Builds the tg-ws-proxy-rs JNI library (libtg_ws_proxy_jni.so) for the Android ABIs VELORA ships
# and drops it into TMessagesProj_App/src/main/jniLibs. Mirrors upstream's own Gradle task.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/third_party/tg-ws-proxy-rs"
OUT="$ROOT/TMessagesProj_App/src/main/jniLibs"
API="${TG_ANDROID_API:-23}"
NDK="${ANDROID_NDK_HOME:-/usr/local/lib/android/sdk/ndk/27.2.12479018}"
HOST_TAG="linux-x86_64"
BIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
LIB="libtg_ws_proxy_jni.so"

[ -d "$SRC" ] || { echo "missing $SRC (submodule not checked out)"; exit 1; }
[ -d "$BIN" ] || { echo "NDK toolchain not found at $BIN"; exit 1; }

cd "$SRC"
# rustup picks the exact toolchain from rust-toolchain.toml and installs it on first use.
rustc --version

build_abi() {
  local abi="$1" triple="$2" clang_prefix="$3"
  local env_triple="${triple//-/_}"
  local env_upper
  env_upper="$(echo "$env_triple" | tr '[:lower:]' '[:upper:]')"
  local clang="$BIN/${clang_prefix}${API}-clang"
  local clangxx="$BIN/${clang_prefix}${API}-clang++"
  local ar="$BIN/llvm-ar"

  rustup target add "$triple"
  echo "building $triple ($abi)"
  env \
    "PATH=$BIN:$PATH" \
    "ANDROID_NDK_HOME=$NDK" \
    "CC_${env_triple}=$clang" \
    "CXX_${env_triple}=$clangxx" \
    "AR_${env_triple}=$ar" \
    "CARGO_TARGET_${env_upper}_LINKER=$clang" \
    "CARGO_TARGET_${env_upper}_AR=$ar" \
    cargo build --package tg-ws-proxy-jni --lib --target "$triple" --locked --release

  mkdir -p "$OUT/$abi"
  cp "target/$triple/release/$LIB" "$OUT/$abi/$LIB"
  ls -la "$OUT/$abi/$LIB"
}

build_abi arm64-v8a   aarch64-linux-android   aarch64-linux-android
build_abi armeabi-v7a armv7-linux-androideabi armv7a-linux-androideabi
