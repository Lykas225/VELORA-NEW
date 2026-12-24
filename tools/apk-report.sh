#!/usr/bin/env bash
# Prints a short report about a built APK: package info, native libs, the bundled proxy library and
# whether the proxy classes survived minification. Usage: tools/apk-report.sh path/to.apk
set -u
APK="$1"
SDK="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
NDK_BIN="$(ls -d "$SDK"/ndk/* | sort -V | tail -1)/toolchains/llvm/prebuilt/linux-x86_64/bin"

echo "apk: $APK size: $(stat -c %s "$APK")"
echo; echo "== badging"; "$BT/aapt2" dump badging "$APK" 2>&1 | grep -E "^package|native-code|sdkVersion|targetSdk" | head
echo; echo "== bundled proxy library"
for abi in arm64-v8a armeabi-v7a; do
  unzip -l "$APK" | grep -E "lib/$abi/libtg_ws_proxy_jni.so" || echo "MISSING for $abi"
done
TMP="$(mktemp -d)"
if unzip -q -o "$APK" 'lib/arm64-v8a/libtg_ws_proxy_jni.so' -d "$TMP" 2>/dev/null; then
  SO="$TMP/lib/arm64-v8a/libtg_ws_proxy_jni.so"
  echo; echo "== NEEDED / SONAME"; "$NDK_BIN/llvm-readelf" -d "$SO" | grep -E "NEEDED|SONAME"
  echo; echo "== exported JNI symbols"; "$NDK_BIN/llvm-nm" -D --defined-only "$SO" | grep -i java_ | head
  echo; echo "== LOAD alignment"; "$NDK_BIN/llvm-readelf" -lW "$SO" | grep LOAD | head -4
fi
echo; echo "== dex mentions"
for d in $(unzip -l "$APK" | awk '{print $4}' | grep -E '^classes[0-9]*\.dex$'); do
  s="$(unzip -p "$APK" "$d" | strings)"
  echo "$d NativeProxy=$(grep -c 'tgwsproxyrs/NativeProxy' <<<"$s") VeloraProxy=$(grep -c 'VeloraProxy' <<<"$s") seedflag=$(grep -c 'velora_builtin_seeded' <<<"$s")"
done
