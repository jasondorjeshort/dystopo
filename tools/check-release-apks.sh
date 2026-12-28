#!/usr/bin/env bash
# T612: refuses a release that holds anything but the app users have. Every APK of the folder must have exactly the release's
# application id: not the debug build's, nor the measuring build's (the release's settings with the debug routes on). The
# release workflow runs it just before the draft is made.
# Usage: bash tools/check-release-apks.sh <folder>
# Exit 0 all are; 1 one is not, cannot be read, or there is none; 2 bad arguments, or no aapt2.
# Environment: ANDROID_HOME (its newest build-tools' aapt2), or AAPT2 a program in its place (the test's stand-in).
set -uo pipefail
want=io.github.jasondorjeshort.dystopo
[ $# = 1 ] && [ -d "$1" ] || { echo "usage: bash tools/check-release-apks.sh <folder>" >&2; exit 2; }
aapt2=${AAPT2:-$(ls "${ANDROID_HOME:-/nowhere}"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n 1)}
[ -n "$aapt2" ] || { echo "check-release-apks: no aapt2 under ANDROID_HOME" >&2; exit 2; }
n=0
bad=0
while IFS= read -r -d '' apk; do
  n=$((n + 1))
  id=$("$aapt2" dump packagename "$apk" | tr -d '\r') || id=""
  if [ "$id" = "$want" ]; then echo "$(basename "$apk"): $id"; else echo "::error::$(basename "$apk") is '$id', not $want: not published" >&2; bad=1; fi
done < <(find "$1" -name '*.apk' -print0)
[ $n -gt 0 ] || { echo "::error::no APK in $1" >&2; exit 1; }
exit $bad
