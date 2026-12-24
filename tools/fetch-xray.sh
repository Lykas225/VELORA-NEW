#!/usr/bin/env bash
# Downloads the pinned AndroidLibXrayLite AAR (LGPL-3.0, https://github.com/2dust/AndroidLibXrayLite),
# verifies its checksum, and strips what VELORA does not use: geo data files and x86 ABIs.
set -euo pipefail
VERSION="v26.12.22"
SHA256="6dd2e2a0d7a07713790b96109020667594db920153c5a0e924a7dbfa166330e0"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/TMessagesProj/libs"
mkdir -p "$OUT"
cd "$OUT"
gh release download "$VERSION" --repo 2dust/AndroidLibXrayLite --pattern libv2ray.aar --clobber
echo "$SHA256  libv2ray.aar" | sha256sum -c -
zip -q -d libv2ray.aar 'assets/*' 'jni/x86/*' 'jni/x86_64/*'
ls -la libv2ray.aar
