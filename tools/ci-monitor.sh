#!/usr/bin/env bash
# Pushes a resource/log snapshot to the ci-snapshot branch every couple of minutes, so the cause of a
# build that kills its own runner (out of memory or disk) is still visible afterwards.
# Uses a separate git dir so it never touches the build workspace.
set -u
REPO_URL="https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}.git"
LOG="${GITHUB_WORKSPACE}/build.log"
D=/tmp/cisnap
rm -rf "$D"; mkdir -p "$D"; cd "$D"
git init -q
git config user.name github-actions
git config user.email github-actions@users.noreply.github.com
git remote add origin "$REPO_URL"
while true; do
  {
    echo "snapshot $(date -u +%H:%M:%S) UTC | run ${GITHUB_RUN_ID} | ref ${GITHUB_REF_NAME}"
    echo; echo "== disk"; df -h / /mnt 2>/dev/null
    echo; echo "== memory"; free -m
    echo; echo "== top memory"; ps aux --sort=-%mem 2>/dev/null | head -6 | cut -c1-190
    echo; echo "== kernel (oom)"; (dmesg 2>/dev/null | grep -i -E "out of memory|oom-kill|killed process" | tail -5) || true
    echo; echo "== build.log tail"; tail -n 120 "$LOG" 2>/dev/null | cut -c1-300
  } > snapshot.txt 2>&1
  git add snapshot.txt
  git commit -q --amend -m "snapshot" 2>/dev/null || git commit -q -m "snapshot"
  git push -q -f origin HEAD:refs/heads/ci-snapshot >/dev/null 2>&1 || true
  sleep 120
done
