#!/usr/bin/env bash
# What came in on main: fetch the remote and list every commit in <base>..<remote>/main, so a commit another
# session pushed (the owner's side session writing ideas or the board) is read before this session pushes.
# Usage: bash tools/main-news.sh [--exit-code] [base] [remote]   (defaults: base the local main, remote origin)
# Per commit one line: short SHA, subject, session=<id of its Claude-Session: trailer> (or "session=none"), and
# BOARD, HANDOFF or IDEAS when it touches docs/TASKS.md, docs/HANDOFF.md or docs/handoff/, or docs/ideas/ (a merge is read against
# its first parent). Then one line on CI (T595): the result of the last run on main that finished (a cancelled one did
# not), and when it is red how many were red in a row; "CI on main: not read (why)" without gh, a github.com remote or
# an answer in 20 s. It never changes the exit code. Last line: "main-news: N new (M touch the board, handoff or ideas)".
# Exit 0 after the list; with --exit-code, 3 when it lists any commit (tools/push-verified.sh uses that);
# 1 when the fetch or a ref fails. Only the session id is printed, never the trailer's link: a report that quotes
# this output may become a commit body (.claude/rules/docs.md, Personal data). Tested by tools/test_main_news.py.
set -u
strict=0
if [ "${1:-}" = "--exit-code" ]; then strict=1; shift; fi
base="${1:-main}"
remote="${2:-origin}"
echo "repo   $(git rev-parse --show-toplevel)"
git fetch -q "$remote" || { echo "main-news: fetch from $remote failed" >&2; exit 1; }
git rev-parse -q --verify "$base^{commit}" >/dev/null || { echo "main-news: no commit $base" >&2; exit 1; }
git rev-parse -q --verify "$remote/main^{commit}" >/dev/null || { echo "main-news: no $remote/main" >&2; exit 1; }
commits=$(git rev-list --reverse "$base..$remote/main") || { echo "main-news: rev-list failed" >&2; exit 1; }
ci_line() {
  local url repo rows id concl sha at red=0 first="" more=" or more"
  url=$(git config --get "remote.$remote.url")
  repo=$(printf '%s\n' "$url" | sed -nE 's#^(https://([^@/]*@)?|ssh://git@|git@)github\.com[:/]([^/]+/[^/]+)$#\3#p')
  repo=${repo%.git}
  [ -n "$repo" ] || { echo "CI on main: not read ($remote is not on github.com)"; return; }
  command -v gh >/dev/null 2>&1 || { echo "CI on main: not read (no gh on PATH)"; return; }
  rows=$(timeout -k 5 20 gh run list -R "$repo" --workflow ci.yml --branch main --status completed --limit 60 \
    --json databaseId,conclusion,headSha,createdAt --jq '.[] | [.databaseId, .conclusion, .headSha[0:8], .createdAt] | @tsv' 2>/dev/null) \
    || { echo "CI on main: not read (gh run list failed or took over 20 s)"; return; }
  while IFS=$'\t' read -r id concl sha at; do
    case "$concl" in
      ""|cancelled|skipped) continue ;;
      success) [ -n "$first" ] || first="green, run $id of $sha, $at"; more=""; break ;;
      *) red=$((red + 1)); [ -n "$first" ] || first="RED ($concl), run $id of $sha, $at" ;;
    esac
  done <<< "${rows//$'\r'/}"
  [ -n "$first" ] || { echo "CI on main: no finished run among the last 60"; return; }
  if [ "$red" -gt 0 ]; then
    id=${first#*run }
    first="$first; $red$more red in a row; gh run view ${id%% *} --log-failed"
  fi
  echo "CI on main: $first"
}
n=0
m=0
for c in $commits; do
  n=$((n + 1))
  line=$(git log -1 --format='%h %s' "$c")
  sess=$(git log -1 --format='%(trailers:key=Claude-Session,valueonly,separator=%x20)' "$c" | tr -d '\r' | head -n 1)
  sess=${sess##*/}
  [ -n "$sess" ] || sess=none
  files=$(git show --format= --name-only --diff-merges=first-parent "$c")
  tags=""
  if printf '%s\n' "$files" | grep -qx 'docs/TASKS.md'; then tags="$tags BOARD"; fi
  if printf '%s\n' "$files" | grep -qE '^docs/(HANDOFF\.md|handoff/)'; then tags="$tags HANDOFF"; fi
  if printf '%s\n' "$files" | grep -q '^docs/ideas/'; then tags="$tags IDEAS"; fi
  [ -n "$tags" ] && m=$((m + 1))
  echo "$line  session=$sess$tags"
done
ci_line
echo "main-news: $n new ($m touch the board, handoff or ideas)"
if [ "$strict" = 1 ] && [ "$n" -gt 0 ]; then exit 3; fi
exit 0
