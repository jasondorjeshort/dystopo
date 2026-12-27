#!/usr/bin/env bash
# The debug APK of a pushed commit, built by GitHub (T607, .github/workflows/debug-apk.yml) and signed here with this
# PC's own debug key, so that it installs over a debug build made here. Runs no Gradle: the load gate is not asked.
# Usage: bash tools/ci-apk.sh <commit> <out.apk> [measure]      (from any checkout; a short hash or a branch name will do)
# T612: with `measure`, the measuring build (the release's settings, debug routes on, an app of its own), signed the same way.
# Takes a running or finished run of that commit (its artifact is kept 3 days), else starts one; waits, a line a minute;
# checks the download's sha256 and commit; signs; writes <out.apk> and <out.apk>.sha256. An <out.apk> already there is
# deleted at the start, so after a failure there is none; only a usage error (too few or too many arguments, another kind, or an output not named
# *.apk) touches nothing.
# Exit 0 done; 1 something is missing on this PC, or GitHub cannot be asked; 2 bad arguments, or a commit that is not on
# the remote; 3 the run is red, was cancelled or took too long; 4 the run or its artifact is not what it should be;
# 5 signing failed.
# Environment: CI_APK_WAIT_MIN (60) the longest wait; CI_APK_POLL_S (20) the pause between two looks; CI_APK_SIGNER a
# program in place of the SDK's apksigner (the test's stand-in).
set -uo pipefail
WORKFLOW=debug-apk.yml
wait_min=${CI_APK_WAIT_MIN:-60}
poll_s=${CI_APK_POLL_S:-20}

tmp=""
trap '[ -z "$tmp" ] || rm -rf "$tmp"' EXIT
trap 'exit 130' INT TERM
die() { local code=$1; shift; echo "ci-apk: $*; no APK written" >&2; exit "$code"; }

[ $# = 2 ] || [ "$#:${3:-}" = 3:measure ] || die 2 "usage: bash tools/ci-apk.sh <commit> <out.apk> [measure]"
kind=${3:-debug}
out=$2
case "$out" in *.apk) ;; *) die 2 "the output must be named *.apk, not '$out'" ;; esac
[ -d "$(dirname "$out")" ] || die 2 "no folder $(dirname "$out")"
rm -f "$out" "$out.sha256" || die 1 "cannot delete the earlier $out"

# What signing needs, asked first: a missing key is said now, not after the build.
top=$(git rev-parse --show-toplevel) || die 1 "not in a git checkout"
command -v gh >/dev/null 2>&1 || die 1 "no gh on PATH"
key="$HOME/.android/debug.keystore"
[ -f "$key" ] || die 1 "no debug key at $key"
if [ -n "${CI_APK_SIGNER:-}" ]; then
  signer=("$CI_APK_SIGNER")
else
  sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
  if [ -z "$sdk" ]; then  # local.properties of this checkout, else of the main one
    for d in "$top" "$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")"; do
      [ -z "$sdk" ] && [ -f "$d/local.properties" ] && sdk=$(sed -n 's/^sdk\.dir=//p' "$d/local.properties" | tr -d '\r' | sed 's#\\\\#/#g; s#\\:#:#g')
    done
  fi
  jar=$(ls -d "${sdk//\\//}"/build-tools/*/lib/apksigner.jar 2>/dev/null | sort -V | tail -n 1)
  [ -n "$jar" ] || die 1 "no apksigner under the Android SDK '${sdk}' (ANDROID_HOME or local.properties)"
  java=java
  [ -n "${JAVA_HOME:-}" ] && java="${JAVA_HOME//\\//}/bin/java"
  "$java" -version >/dev/null 2>&1 || die 1 "no java (JAVA_HOME or PATH)"
  signer=("$java" -jar "$jar")
fi

# The commit, and that the remote has it: GitHub can build nothing else.
repo=$(git config --get remote.origin.url | sed -nE 's#^(https://([^@/]*@)?|ssh://git@|git@)github\.com[:/]([^/]+/[^/]+)$#\3#p')
repo=${repo%.git}
[ -n "$repo" ] || die 1 "origin is not on github.com"
git fetch -q origin || die 1 "git fetch failed"
sha=$(git rev-parse --verify -q "$1^{commit}") || die 2 "'$1' names no commit here, nor on origin"
[[ "$sha" =~ ^[0-9a-f]{40}$ ]] || die 2 "'$1' gave no full hash"
[ -n "$(git for-each-ref --count=1 --contains "$sha" refs/remotes/origin)" ] || die 2 "$sha is on no branch of origin: push it first"
name="$kind-apk-$sha"

# Every run is named by its commit (run-name in the workflow), so another call's run is never taken for this one's. The
# name alone proves nothing: a pull request from a fork runs its own copy of the workflow file, under any name and with
# any artifact. So a run counts only when this repository's own push or start made it, as GitHub's record of it says.
fields='"\(.id) \(.status) \(.conclusion // "-") \(.event) \(.head_sha) \(.head_branch // "-") \(.head_repository.full_name // "-") \(.display_title)"'
ours() {  # <event> <head sha> <head branch> <head repository> <title>
  [ "${4,,}" = "${repo,,}" ] || return 1
  case "$1" in
    push) [ "$2" = "$sha" ] && [ "$5" = "debug APK $sha" ] ;;  # builds both kinds, under this one name
    workflow_dispatch) [ "$3" = main ] && [ "$5" = "$kind APK $sha" ] ;;
    *) return 1 ;;
  esac
}
# Prints "<id> <status> <conclusion>" for each such run of this commit, newest first.
runs() {
  local rows r status conclusion event head branch from title
  rows=$(gh api "repos/$repo/actions/workflows/$WORKFLOW/runs?per_page=100" --jq ".workflow_runs[] | $fields" < /dev/null | tr -d '\r') || return 1
  while read -r r status conclusion event head branch from title; do
    if ours "$event" "$head" "$branch" "$from" "$title"; then echo "$r $status $conclusion"; fi
  done <<< "$rows"
}
has_artifact() {
  [ -n "$(gh api "repos/$repo/actions/runs/$1/artifacts" --jq ".artifacts[] | select(.name == \"$name\" and .expired == false) | .id" < /dev/null)" ]
}

known=$(runs) || die 1 "GitHub did not list the runs"
id=""
while read -r r status conclusion; do
  [ -n "$r" ] || continue
  if [ "$status" != completed ] || { [ "$conclusion" = success ] && has_artifact "$r"; }; then id=$r; break; fi
done <<< "$known"
start=$SECONDS
if [ -n "$id" ]; then
  echo "ci-apk: $sha has run $id already ($status)"
else
  more=()
  [ "$kind" = debug ] || more=(-f "kind=$kind")
  gh workflow run "$WORKFLOW" -R "$repo" --ref main -f "commit=$sha" "${more[@]}" >/dev/null || die 1 "the workflow could not be started"
  while [ -z "$id" ]; do
    sleep $((poll_s < 5 ? poll_s : 5))
    while read -r r _; do
      if [ -n "$r" ] && ! grep -q "^$r " <<< "$known"; then id=$r; break; fi
    done <<< "$(runs)"
    [ -n "$id" ] || [ $((SECONDS - start)) -lt $((wait_min < 3 ? wait_min * 60 : 180)) ] || die 3 "the run started for $sha did not appear in time"
  done
  echo "ci-apk: started run $id for $sha"
fi
url="https://github.com/$repo/actions/runs/$id"
echo "ci-apk: $url"

said=$SECONDS
missed=0
while true; do
  # The run's own record, by its id; the last look, just before the download, is checked like the first.
  if record=$(gh api "repos/$repo/actions/runs/$id" --jq "$fields" < /dev/null | tr -d '\r') && [ -n "$record" ]; then
    missed=0
    read -r _ status conclusion event head branch from title <<< "$record"
    ours "$event" "$head" "$branch" "$from" "$title" || die 4 "run $id is not this repository's own run of $sha (event $event, from $from, branch $branch, head $head)"
    state="$status $conclusion"
  else
    missed=$((missed + 1)); state="not read"
    [ $missed -lt 10 ] || die 1 "GitHub did not answer 10 times in a row about run $id"
  fi
  [ "${state%% *}" = completed ] && break
  [ $((SECONDS - start)) -lt $((wait_min * 60)) ] || die 3 "run $id is not done after $wait_min minutes ($url)"
  if [ $((SECONDS - said)) -ge 60 ]; then said=$SECONDS; echo "ci-apk: $(date +%H:%M) ${state% -}, $(((SECONDS - start) / 60)) min"; fi
  sleep "$poll_s"
done
if [ "${state#* }" != success ]; then
  gh run view "$id" -R "$repo" --log-failed 2>/dev/null | cut -f3- | cut -c1-300 | tail -n 25 >&2
  die 3 "run $id ended '${state#* }' ($url)"
fi

# Into a new folder beside the output, so the finished APK is moved into place whole.
tmp=$(mktemp -d "$(dirname "$out")/.ci-apk.XXXXXX") || die 1 "cannot make a folder beside $out"
got=1
for pause in 5 15 0; do
  mkdir "$tmp/dl"
  if gh run download "$id" -R "$repo" -n "$name" -D "$tmp/dl"; then got=0; break; fi
  rm -rf "$tmp/dl"
  [ $pause = 0 ] || sleep $((poll_s < pause ? poll_s : pause))
done
[ $got = 0 ] || die 4 "the artifact $name of run $id could not be downloaded"
for f in app.apk app.apk.sha256 commit.txt; do [ -s "$tmp/dl/$f" ] || die 4 "the artifact holds no $f"; done
want=$(cut -c1-64 "$tmp/dl/app.apk.sha256")
have=$(sha256sum < "$tmp/dl/app.apk" | cut -c1-64)
[ "$want" = "$have" ] || die 4 "the APK's sha256 is $have, the artifact says $want"
built=$(tr -d '\r\n' < "$tmp/dl/commit.txt")
[ "$built" = "$sha" ] || die 4 "the artifact is of commit '$built', not $sha"

# The debug key's store, alias and passwords are the Android tools' published defaults, not secrets. The v2
# signature alone, as Gradle signs a debug build here.
"${signer[@]}" sign --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false \
  --ks "$key" --ks-pass pass:android --ks-key-alias androiddebugkey --key-pass pass:android \
  --out "$tmp/signed.apk" "$tmp/dl/app.apk" || die 5 "apksigner could not sign"
"${signer[@]}" verify --print-certs "$tmp/signed.apk" > "$tmp/certs" || die 5 "the signature does not verify"
[ -s "$tmp/signed.apk" ] || die 5 "apksigner wrote no APK"
sum=$(sha256sum < "$tmp/signed.apk" | cut -c1-64)
echo "$sum  $(basename "$out")" > "$out.sha256" && mv "$tmp/signed.apk" "$out" || { rm -f "$out" "$out.sha256"; die 1 "cannot write $out"; }
grep -m 1 'SHA-256 digest' "$tmp/certs"
echo "ci-apk: $out, commit $sha, run $id, sha256 $sum"
