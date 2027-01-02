#!/usr/bin/env bash
set -euo pipefail

TARGET_BRANCH="${GITHUB_REF_NAME:-$(git branch --show-current)}"
if [[ "$TARGET_BRANCH" != "velora/proxy-runtime" ]]; then
  echo "Telegram source sync is restricted to velora/proxy-runtime; skipping."
  exit 0
fi

BASE_SHA="4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7"
UPSTREAM_SHA="6121048fa20114a8a44534ffad0758a5587be63d"
LOCAL_HEAD="$(git rev-parse HEAD)"

git remote add telegram-upstream https://github.com/TelegramMessenger/Telegram-Android.git 2>/dev/null || true
git fetch --no-tags telegram-upstream "$UPSTREAM_SHA"

if git merge-base --is-ancestor "$UPSTREAM_SHA" "$LOCAL_HEAD"; then
  echo "Telegram Android 13.5.0 is already merged."
  echo "VELORA_SOURCE_SHA=$LOCAL_HEAD" >> "${GITHUB_ENV:-/dev/null}"
  exit 0
fi

git merge-base --is-ancestor "$BASE_SHA" "$LOCAL_HEAD" || {
  echo "::error::VELORA branch no longer contains the expected Telegram 13.4.6 base."
  exit 1
}
git merge-base --is-ancestor "$BASE_SHA" "$UPSTREAM_SHA" || {
  echo "::error::Telegram upstream history does not contain the expected 13.4.6 base."
  exit 1
}

git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"

# Merge the upstream release while preferring VELORA for conflicts. The overlapping
# integration files are then rebuilt from the upstream file plus VELORA's small patch.
git merge --no-commit --no-ff -X ours "$UPSTREAM_SHA" || true

# Resolve .gitmodules explicitly: after a failed submodule merge, Git may
# retain multiple index stages and reject checkout with "does not match index".
git show "$LOCAL_HEAD:.gitmodules" > .gitmodules
git add .gitmodules

# Resolve the tgcalls gitlink directly from the VELORA pre-merge tree.
TGCALLS_SHA="$(git ls-tree "$LOCAL_HEAD" TMessagesProj/jni/tgcalls | awk '{print $3}')"
if [[ -z "$TGCALLS_SHA" ]]; then
  echo "::error::Could not read the VELORA tgcalls gitlink from $LOCAL_HEAD."
  exit 1
fi
git update-index --add --cacheinfo "160000,$TGCALLS_SHA,TMessagesProj/jni/tgcalls"

MERGED_FILES=(
  "TMessagesProj/build.gradle"
  "TMessagesProj/proguard-rules.pro"
  "TMessagesProj/src/main/AndroidManifest.xml"
  "TMessagesProj/src/main/java/org/telegram/messenger/ApplicationLoader.java"
  "TMessagesProj/src/main/java/org/telegram/messenger/MessagesController.java"
  "TMessagesProj/src/main/java/org/telegram/messenger/NotificationCenter.java"
  "TMessagesProj/src/main/java/org/telegram/messenger/SendMessagesHelper.java"
  "TMessagesProj/src/main/java/org/telegram/messenger/SharedConfig.java"
)

for path in "${MERGED_FILES[@]}"; do
  mkdir -p "$(dirname "$path")"
  git show "$UPSTREAM_SHA:$path" > "$path"
  # Replace any auto-merge/conflict stages with a clean upstream baseline before overlaying VELORA changes.
  git add "$path"
  patch_file="$(mktemp)"
  git diff "$BASE_SHA" "$LOCAL_HEAD" -- "$path" > "$patch_file"
  if [[ -s "$patch_file" ]]; then
    git apply --index "$patch_file"
  fi
  rm -f "$patch_file"
done

# MediaController's legacy AudioRecord hooks were replaced upstream by
# AudioRecorderV2Controller. Keep the upstream controller and map VELORA's
# noise-suppression toggle to Telegram's bundled RNNoise implementation.
git show "$UPSTREAM_SHA:TMessagesProj/src/main/java/org/telegram/messenger/MediaController.java" > TMessagesProj/src/main/java/org/telegram/messenger/MediaController.java
python3 - <<'PY'
from pathlib import Path
p = Path("TMessagesProj/src/main/java/org/telegram/messenger/AudioRecorderV2Controller.java")
s = p.read_text()
old = ".setNoiseSuppression(SharedSettings.audioRecorderNoiseSuppression.get())"
new = ".setNoiseSuppression(VeloraAudioFx.isEnabled() ? AudioRecordingSession.NoiseSuppression.RNNOISE : SharedSettings.audioRecorderNoiseSuppression.get())"
if old not in s:
    raise SystemExit("AudioRecorderV2Controller integration point not found")
p.write_text(s.replace(old, new, 1))
PY

# Keep VELORA's maintained call and MTProto submodule revisions.
git checkout "$LOCAL_HEAD" -- TMessagesProj/jni/mtproto-engine TMessagesProj/jni/tgcalls third_party/tg-ws-proxy-rs

# Telegram 13.5.0 build number, while retaining VELORA's application ID and
# the CI-only signing/API credential policy.
sed -i 's/^APP_VERSION_CODE=.*/APP_VERSION_CODE=7494/' gradle.properties
sed -i 's/^APP_VERSION_NAME=.*/APP_VERSION_NAME=13.5.0/' gradle.properties
sed -i 's/^APP_PACKAGE=.*/APP_PACKAGE=com.velora.messenger/' gradle.properties
sed -i '/^RELEASE_STORE_PASSWORD=/d; /^RELEASE_KEY_ALIAS=/d; /^RELEASE_KEY_PASSWORD=/d' gradle.properties

git add -A
if ! git diff --cached --quiet; then
  git commit -m "merge: Telegram Android 13.5.0 (7494) with VELORA customizations"
fi

git submodule sync --recursive
git submodule update --init --recursive --depth=1

SOURCE_SHA="$(git rev-parse HEAD)"
echo "VELORA_SOURCE_SHA=$SOURCE_SHA" >> "${GITHUB_ENV:-/dev/null}"
git push origin "HEAD:$TARGET_BRANCH"
echo "Merged Telegram Android 13.5.0 (7494): $SOURCE_SHA"
