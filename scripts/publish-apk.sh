#!/usr/bin/env bash
# Selfband: build a release APK and publish it to the apk-builds branch, where the in-app updater
# (com.noop.update.SelfUpdater) finds it through latest.json.
#
#   scripts/publish-apk.sh "Short release notes"
#
# Bump versionCode/versionName in android/app/build.gradle.kts first: the updater only installs a
# HIGHER versionCode than the one on the phone.
set -euo pipefail

notes="${1:-}"
repo="$(cd "$(dirname "$0")/.." && pwd)"
work="${TMPDIR:-/tmp}/selfband-apk-builds"

cd "$repo/android"
# Selfband builds are signed with the private release key (android/keystore.properties + the keystore
# it names, both git-ignored). Refuse to publish without it: a build signed with any other key cannot
# update an installed copy, and a public test key is what Play Protect flags.
if [ ! -f keystore.properties ]; then
  echo "No android/keystore.properties: restore the Selfband release key before publishing." >&2
  exit 1
fi
./gradlew --no-daemon -q assembleFullRelease
apk_src="app/build/outputs/apk/full/release/app-full-release.apk"

code="$(sed -nE 's/^\s*versionCode = ([0-9]+).*/\1/p' app/build.gradle.kts | head -1)"
name="$(sed -nE 's/^\s*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts | head -1)"
apk_name="Selfband-${name}.apk"

rm -rf "$work"
git -C "$repo" fetch -q --depth=1 origin apk-builds
git -C "$repo" worktree prune
git -C "$repo" worktree add -q --force "$work" FETCH_HEAD
cp "$apk_src" "$work/$apk_name"
sha="$(sha256sum "$work/$apk_name" | cut -d' ' -f1)"

python3 - "$work/latest.json" "$code" "$name" "$apk_name" "$sha" "$notes" <<'PY'
import json, sys
path, code, name, apk, sha, notes = sys.argv[1:]
json.dump({"versionCode": int(code), "versionName": name, "apk": apk, "sha256": sha, "notes": notes},
          open(path, "w"), indent=2)
PY

cd "$work"
git add "$apk_name" latest.json
git -c user.name="Selfband publisher" -c user.email="noreply@anthropic.com" \
    commit -q -m "Publish Selfband $name ($code)"
git push -q origin HEAD:apk-builds
cd "$repo" && git worktree remove --force "$work"
echo "Published Selfband $name (versionCode $code), sha256 $sha"
