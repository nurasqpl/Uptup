#!/bin/sh
# Downloads the PCSX2 sources that the Android GS (pcsx2gs) builds from, at a pinned commit of
# owaissseeee/godhand-android-port, into android/app/src/main/cpp/third_party/psx2_android_ref.
# Only the paths in scripts/pcsx2gs_paths.txt are taken (about 45 MB, not the 355 MB tree). The copy is not in git.
# The commit is the pin: git names every file by its content, so the commit fixes all of them.
set -e
pinned=138daa01dad4189f4eeb682187ba7e63dceedde2
repo=https://github.com/owaissseeee/godhand-android-port.git
src=app/src/main/cpp/thirdparty/psx2_android_ref
here=$(cd "$(dirname "$0")/.." && pwd)
paths="$here/scripts/pcsx2gs_paths.txt"
target="$here/android/app/src/main/cpp/third_party/psx2_android_ref"
commit=${1:-$pinned}
[ "$commit" = "$pinned" ] || { echo "pcsx2gs: only the pinned commit $pinned is allowed (got $commit)" >&2; exit 1; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
git init -q .
git remote add origin "$repo"
git config core.sparseCheckout true
cp "$paths" .git/info/sparse-checkout
git fetch -q --depth 1 --filter=blob:none origin "$commit"
git checkout -q FETCH_HEAD
got=$(git rev-parse HEAD)
[ "$got" = "$pinned" ] || { echo "pcsx2gs: fetched $got, expected $pinned" >&2; exit 1; }
rm -rf "$target"
mkdir -p "$target"
cp -R "$work/$src/." "$target/"
count=$(find "$target" -type f | wc -l)
echo "pcsx2gs sources ($count files) at $pinned in $target"
