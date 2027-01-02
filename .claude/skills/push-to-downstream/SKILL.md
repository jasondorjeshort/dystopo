---
name: push-to-downstream
description: Base's workshop only: report how far each downstream project is behind the base and, on the owner's word for that wave, prepare the base's update in a worktree of each on the branch hatchery-update. Runs no git push and is not a request to push. Use only in a repository that holds the base's clone at hatchery/; anywhere else its first step stops.
---

# Push to downstream

How a base change reaches the downstream projects, from the base's workshop (ADR 0037, items 5 to
8; the line forms and states: its companion `0037-downstream-contract.md`, sections 4 to 6). Two
parts: the status pass, one line per downstream project, which launches nothing and runs alone as
often as wanted; and a wave, which prepares the base's update on a branch `hatchery-update` in a
worktree of each project, for that project's own session to merge. The name says the direction
only: this skill runs no `git push` and launches no `pusher`. The owner's request to push the base
is never the word for a wave, and a wave's word is never a request to push. It ships to every
project and runs in a workshop only.

## The gate

First, in Bash from the session root:

```
[ -e hatchery/.git ] && ! git -C hatchery remote | grep -qx hatchery && ! grep -rqE "^Hatchery base: [0-9a-f]{7,40}" hatchery/docs/design/decisions/
```

On failure print `push-to-downstream: no base checkout at hatchery/; this skill runs only in a
base's workshop` and stop.

## The status pass

What it writes in a downstream repository, the whole list: the remote refs of `origin` (one fetch
per checkout), and the removals of "A branch already there" that need no force. It adds no
worktree, no branch and no file there. In the scratchpad it writes the resolver's rows and
`<scratchpad>/push-to-downstream/status.tsv`, one row per project printed `behind` or `prepared`
(project, directory, `<Branch>`, `<T>`, worktree path, `<sha>`, its base line), and beside it
`reader.err`, the last stderr of the branch's reader.

1. Preconditions, in Bash from the root; the block prints nothing when all hold, else the first
   that fails, and the pass stops there:

```
X='push-to-downstream: stopped:'; B='^Hatchery base: [0-9a-f]{7,40}'
if [ -n "$(git -C hatchery status --porcelain)" ]; then echo "$X hatchery/ has uncommitted changes"
elif ! GIT_TERMINAL_PROMPT=0 git -C hatchery fetch -q origin; then echo "$X the base's origin could not be fetched"
elif [ "$(git -C hatchery rev-parse main)" != "$(git -C hatchery rev-parse origin/main)" ]; then echo "$X the base's main is not its origin/main"
elif W=$(grep -rhE "$B" docs/design/decisions/ | head -1 | cut -d' ' -f3); [ "$(git -C hatchery rev-parse -q --verify "$W^{commit}")" != "$(git -C hatchery rev-parse main)" ]; then echo "$X the workshop's base line is not the base's main; run its update first"
fi
```

   The tip of the base's `main` is then `<sha>`: every commit a project is given is public, a
   filing commit included, and the workshop's installed update skill is the text at `<sha>`.
2. The resolver: the block of `.claude/skills/workshop/downstream.md`, its first line written out
   as `ROWS='<scratchpad>/downstream-rows.tsv'; CLONE=0`. Its lines go in the report.
3. The projects, in Bash from the root, with the same `ROWS` and the scratchpad's `ST`:

```
ROWS='<scratchpad>/downstream-rows.tsv'; ST='<scratchpad>/push-to-downstream/status.tsv'
B='^Hatchery base: [0-9a-f]{7,40}'; S=$(git -C hatchery rev-parse main); X='push-to-downstream:'; mkdir -p "${ST%/*}"; : > "$ST"
SEEN=""; a=0; b=0; c=0; w=0; x=0; m=$(grep -c '^bad' "$ROWS")
PH=$(awk -F'\t' '$1 == "ok" { print $4 }' "$ROWS")
RS='^[A-Za-z][A-Za-z0-9+.-]*://(.*)$'; RU='^[^@/]*@(.*)$'; RC='^([^@/:]*@)?([^/:]{2,}):(.+)$'
norm() { local v=$1 h; if [[ $v =~ $RS ]]; then v=${BASH_REMATCH[1]}; [[ $v =~ $RU ]] && v=${BASH_REMATCH[1]}
  elif [[ $v =~ $RC ]]; then v="${BASH_REMATCH[2]}/${BASH_REMATCH[3]}"; fi
  v=${v%/}; v=${v%.git}; v=${v%/}; h=${v%%/*}; printf '%s' "${h,,}${v:${#h}}"; }
rk() { local u; u=$(git -C "$1" remote get-url origin 2>/dev/null); u=${u:+$(norm "$u")}; printf '%s' "${u:-path:$2}"; }
bl() { git -C "$1" grep -hE "$B" "$2" -- docs/design/decisions/ 2>/dev/null | head -1 | cut -d' ' -f3; }
while IFS=$'\t' read -r -u 3 k e d r; do
  [ "$k" = ok ] && git -C "$d" rev-parse -q --verify refs/heads/hatchery-update >/dev/null 2>&1 && SEEN=$(printf '%s\n%s\t%s' "$SEEN" "$(rk "$d" "$r")" "${e#../}")
done 3< "$ROWS"
while IFS=$'\t' read -r -u 3 k e d r; do
  [ "$k" = url ] && { echo "$X $d: not prepared: reached by URL only; its own session updates"; x=$((x + 1)); continue; }
  [ "$k" = ok ] || continue
  p=${e#../}; L="$X $p:"
  n=0; WT=$(git -C "$d" worktree list --porcelain 2>/dev/null | sed -n 's/^worktree //p' | while IFS= read -r q; do (cd "$q" 2>/dev/null && pwd -P); done)
  for q in "$d"/*/docs/design/decisions/; do [ -d "$q" ] && grep -rqE "$B" "$q" || continue; q=$(cd "${q%/docs/design/decisions/}" && pwd -P)
    printf '%s\n' "$WT" "$PH" | grep -qxF -- "$q" || n=$((n + 1)); done
  [ "$n" -gt 0 ] && echo "$L holds $n repositories with a base line that are not on the downstream list"
  Br=$(tr -d '\r' < "$d/CLAUDE.md" 2>/dev/null | sed -n 's/^Branch:[[:space:]]*\([^[:space:]]*\).*/\1/p' | head -1)
  [ -n "$Br" ] || { echo "$L not prepared: no branch named by a Branch: line; its own session"; x=$((x + 1)); continue; }
  nf=""; GIT_TERMINAL_PROMPT=0 GCM_INTERACTIVE=never git -C "$d" fetch -q origin 2>/dev/null || nf=" (origin not fetched)"
  lh=$(git -C "$d" rev-parse -q --verify "refs/heads/$Br^{commit}"); oh=$(git -C "$d" rev-parse -q --verify "refs/remotes/origin/$Br^{commit}")
  if [ -z "$lh$oh" ]; then echo "$L not prepared: no branch named by a Branch: line; its own session$nf"; x=$((x + 1)); continue
  elif [ -z "$oh" ]; then T=$lh; elif [ -z "$lh" ]; then T=$oh
  elif git -C "$d" merge-base --is-ancestor "$lh" "$oh"; then T=$oh; elif git -C "$d" merge-base --is-ancestor "$oh" "$lh"; then T=$lh
  else echo "$L not prepared: $Br has diverged from its origin; its own session$nf"; x=$((x + 1)); continue; fi
  key=$(rk "$d" "$r")
  same=$(printf '%s\n' "$SEEN" | K=$key awk -F'\t' '$1 == ENVIRON["K"] { print $2; exit }'); [ -n "$same" ] || SEEN=$(printf '%s\n%s\t%s' "$SEEN" "$key" "$p"); [ "$same" = "$p" ] && same=""
  FROM=$(bl "$d" "$T"); FS=$(git -C hatchery rev-parse -q --verify "${FROM:-none}^{commit}" 2>/dev/null)
  if [ -z "$FS" ] || ! git -C hatchery merge-base --is-ancestor "$FS" "$S"; then echo "$L not prepared: its base line is not a commit of the base; its own session$nf"; x=$((x + 1)); continue; fi
  git -C "$d" cat-file -e "$T:.claude/hooks/ownership.js" 2>/dev/null || { echo "$L not prepared: a first update under ADR 0016; its own session$nf"; x=$((x + 1)); continue; }
  [ -n "$same" ] && { echo "$L not prepared: the same repository as $same; it pulls$nf"; x=$((x + 1)); continue; }
  U=$(node hatchery/.claude/hooks/update-branch-state.js "$d" --merged-into "${lh:-$T}" --line-at "$T" --base hatchery --fields 2>"${ST%/*}/reader.err") ||
    { echo "$L not prepared: hatchery-update could not be read: $(head -1 "${ST%/*}/reader.err")$nf"; x=$((x + 1)); continue; }
  { IFS= read -r us; IFS= read -r wt; IFS= read -r dt; IFS= read -r BL; IFS= read -r bf; IFS= read -r sn; IFS= read -r dirty; IFS= read -r uw; } <<< "$U"
  if [ "$us" != none ]; then
    rm1="git -C $(printf '%q' "$d") worktree remove $(printf '%q' "$wt") && "; [ -n "$wt" ] || rm1=""
    case $us in
      staged) echo "$L staged since $dt$nf"; w=$((w + 1)) ;;
      merged) echo "$L merged; remove: ${rm1}git -C $(printf '%q' "$d") branch -d hatchery-update" ;;
      prepared) echo "$L prepared since $dt, at ${BL:0:7}$nf"; c=$((c + 1)); printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$p" "$d" "$Br" "$T" "$wt" "$S" "$FROM" >> "$ST" ;;
      stopped) echo "$L stopped at step $sn since $dt$nf"; w=$((w + 1)) ;;
      stale) echo "$L stale$nf"; [ -n "$rm1" ] && echo "$L remove: ${rm1% && }"
        yw="its base line ${BL:0:7} is not ahead of the checkout's ${FROM:0:7}"; [ "$uw" = 'cut point' ] && yw="its cut point is no longer in $Br"
        echo "$L for the owner: git -C $(printf '%q' "$d") branch -D hatchery-update ($yw)" ;;
      *) echo "$L in progress (${dirty:-no uncommitted file; commits on top of the update})$nf"; w=$((w + 1)) ;;
    esac
    continue
  fi
  if [ "$FS" = "$S" ]; then echo "$L level$nf"; a=$((a + 1)); continue; fi
  tk=""; [ -n "$oh" ] && [ "$T" != "$oh" ] && case $(git -C "$d" log -1 --format=%s "$T") in WIP:*) tk='WIP:' ;; 'Update from Hatchery'*) tk='Update from Hatchery' ;; esac
  [ -n "$tk" ] && { echo "$L not prepared: $Br's tip is an unpushed $tk commit; its own session$nf"; x=$((x + 1)); continue; }
  if git -C "$d" check-ignore -q .claude/worktrees/x; then pl="$d/.claude/worktrees/hatchery-update"
  else pr=${r%/*}; pl="$d-wt/hatchery-update"
    git -C "$pr" rev-parse --show-toplevel >/dev/null 2>&1 && ! git -C "$pr" check-ignore -q "${r##*/}-wt/hatchery-update" && pl=""
  fi
  if [ -z "$pl" ]; then echo "$L not prepared: no place its checkout or its parent would not list as untracked; the owner$nf"; x=$((x + 1)); continue; fi
  echo "$L behind ${FROM:0:7}..${S:0:7} ($(git -C hatchery rev-list --count "$FS..$S") commits)$nf"; b=$((b + 1))
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$p" "$d" "$Br" "$T" "$pl" "$S" "$FROM" >> "$ST"
done 3< "$ROWS"
echo "$X $a level, $b behind, $c prepared, $w waiting, $x not prepared, $m not read"
```

The report carries every line. Per project, the first that applies:

| Line after `push-to-downstream: <project>: ` | When | Who acts |
|---|---|---|
| `not prepared: reached by URL only; its own session updates` | a URL entry of the list | that project's session |
| `not prepared: no branch named by a Branch: line; its own session` | no `Branch:` line in its `CLAUDE.md`, or no such branch here or at `origin` | that project's session |
| any line ending ` (origin not fetched)` | `git -C <dir> fetch origin` failed; the pass went on with the local tip | nobody |
| `not prepared: <Branch> has diverged from its origin; its own session` | neither `refs/heads/<Branch>` nor `origin/<Branch>` contains the other | that project's session |
| `not prepared: its base line is not a commit of the base; its own session` | its base line, read at `<T>`, is not in the history of `<sha>` | that project's session |
| `not prepared: a first update under ADR 0016; its own session` | `<T>` holds no `.claude/hooks/ownership.js` | that project's session |
| `not prepared: the same repository as <project>; it pulls` | another row is the same repository and stands for it (below the table) | nobody |
| `not prepared: hatchery-update could not be read: <the reader's error>` | the reader (section "A branch already there") exited non-zero | the coordinator |
| a line of "A branch already there" | a branch `hatchery-update` exists | that section |
| `level` | its base line at `<T>` is `<sha>` | nobody |
| `not prepared: <Branch>'s tip is an unpushed WIP: commit; its own session` | `<T>` is the local tip, ahead of a set `origin/<Branch>`, and its subject starts `WIP:`: a commit its session may still amend, which a cut there would leave under the update | that project's session |
| `not prepared: <Branch>'s tip is an unpushed Update from Hatchery commit; its own session` | the same, its subject starting `Update from Hatchery`: an unpushed update commit, the project's own (which its review may amend) or a merged wave's; the reader takes every commit of that subject for a wave's, so a cut there would still read `prepared` once it was amended away | that project's session |
| `behind <FROM7>..<sha7> (<n> commits)` | a place for a worktree exists (section "A wave") | a wave |
| `not prepared: no place its checkout or its parent would not list as untracked; the owner` | otherwise | the owner |

`<T>` is found from the `Branch:` line, never from HEAD: after the fetch, whichever of
`refs/heads/<Branch>` and `origin/<Branch>` contains the other. Two checkouts are one repository
when their `origin` URLs are equal after normalising (scheme and user part dropped, the `host:path`
form read as a URL, the host in lower case, no `.git` suffix, no trailing slash). The one that
stands for the repository, and is prepared, is the first, in the resolver's order, that has a local
branch `hatchery-update`, whatever its own line then says, a `merged` leftover included: an update
prepared in a later checkout then shows only as `it pulls`. Where none has the branch, it is the
first that has a `<T>`. A repository nested one level in a downstream project is one only when the
list names it: `holds <n> repositories with a base line that are not on the downstream list` counts
the others, leaving out the project's worktrees and every row's directory, and adds none. The last
line counts `level`, `behind`, `prepared`, `waiting` (`staged`, `stopped` and `in progress`), `not
prepared`, and `not read`, the resolver's `bad` rows; a `merged` or `stale` line is in none of them.

4. The migration rows: for each row of a Migration table under `hatchery/docs/hatchery/decisions/`
   that names a tree and is not redacted (`adr` skill, Redact), and for each tree it names, whether
   the row's Check, or its stated end state, holds in that tree's checkout as the resolver found
   it, one line each: `migration: <record> <tree>: holds`, `migration: <record> <tree>: does not
   hold (<what>)`, or `migration: <record> <tree>: no checkout`. Where the project has a
   `hatchery-update` worktree the Check is read there too, on a second line ending ` on
   hatchery-update`: holding there, it will hold at the merge; not holding, it names an edit for
   the owner or the project ("The owner's edits"). A row that holds for every tree it names is
   ready for its redaction, which an ADR authorises by file and lines; the coordinator puts it in
   the handoff's Next.
5. The fact sheet. For each row of `status.tsv` the coordinator writes
   `<scratchpad>/push-to-downstream/<project>.md`, never tracked, read only from `<T>` (`git -C
   <dir> show <T>:<path>`) and from git:
   - `<dir>`, `<Branch>`, `<T>`, the worktree path, `<sha>`; the base line and the file that holds it.
   - The test and lint commands of its `CLAUDE.md`.
   - The commit facts: `core.hooksPath` and the hooks there; the `git.commit` keys as its own `node
     .claude/hooks/policy.js` prints them; any commit rule its text states (an identity given on
     the command line, a confirmation).
   - The departure rows on paths the incoming range touches; its open worktrees.
   - The gate's two facts (the update's gate step): whether the range changes a script, `git -C
     hatchery diff --name-only <FROM> <sha> -- '.claude/*.js' .claude/hooks/git`; and the scripts
     that will still differ from the base's after the apply, a script being a `.js` file under
     `.claude/` or one under `.claude/hooks/git/`: each script `git -C hatchery ls-tree -r <sha>
     -- .claude` lists that has a departure row or matches the project's `update.exclude` (its
     policy at `<T>`), and each one that `git -C <dir> ls-tree -r <T> -- .claude` and `git -C
     hatchery ls-tree -r <FROM> -- .claude` both list with a different blob (the project's own
     edit). A script that differs at
     `<T>` from the base's at `<sha>` only because the project is behind is not listed: the apply
     brings the base's.
   - The rules of its `CLAUDE.md` that bind whoever runs its commands.
   - The files to open by name, since outside the session's root nothing loads by itself:
     `CLAUDE.md`, the target of each `@` line, each `.claude/project/*.md`, each
     `.claude/rules/*.md` whose `paths:` match a path the update touches.

## A branch already there

One branch per project is the fan-out's, `hatchery-update`, with no sha in its name. Its state
comes from `hatchery/.claude/hooks/update-branch-state.js`, the reader the project's update and
handoff skills run too (ADR 0038), judged merged against `<Branch>`'s local tip (else `<T>`), the
checkout's base line read at `<T>`, base lines looked up in `hatchery`. The pass prints the state,
the first row that applies:

| State | Line | What happens |
|---|---|---|
| the message file exists | `staged since <date>` | skipped by every wave until the project's session commits; the worktree stays |
| its worktree holds uncommitted changes (tracked or untracked, staged or not), whatever its commits, merged included; or `git status` fails there | `in progress (<the untracked and modified files>)`, or `in progress (status failed)` | skipped; nothing is removed and no deletion is offered |
| merged into `<Branch>` | `merged; remove: <command>` | the coordinator runs the command as printed, in a Bash call of its own (the guard wants the worktree's path written out, rule 19), and reports `removed`: `git worktree remove` without force, then `git branch -d`. A removal git refuses is reported, never forced. The next wave makes the branch anew |
| tip an `Update from Hatchery` commit over a commit that is neither an update's nor the wave's `WIP:` form, held by neither the judged ref, origin's remote-tracking refs nor another local branch: the cut point was amended or reworded since (the reader's `stale`, why `cut point`) | `stale`, then `remove: <command>` when there is a worktree, and `for the owner: git -C <dir> branch -D hatchery-update (its cut point is no longer in <Branch>)` | as the `stale` row below |
| unmerged, tip an `Update from Hatchery` commit, its base line ahead of the checkout's | `prepared since <date>, at <line7>` | a later wave adds one more commit in the same worktree |
| tip a `WIP:` commit of "A wave" | `stopped at step <n> since <date>` | skipped by every wave until the project's session finishes it; the worktree stays |
| tip an `Update from Hatchery` commit, and the checkout's base line is at or past the branch's | `stale`, then `remove: <command>` when there is a worktree, and `for the owner: git -C <dir> branch -D hatchery-update (<why>)` | the coordinator runs the `remove:` command as above; the owner runs the deletion |
| tip an `Update from Hatchery` commit whose base line, or the checkout's, is not a commit of the base (the reader's `unread`) | `in progress (no uncommitted file; commits on top of the update)`, the line the pass printed before the reader named the state | skipped; no deletion is offered |
| anything else: commits by another hand on top, whatever the base lines | `in progress (no uncommitted file; commits on top of the update)` | skipped; no deletion is offered |

The uncommitted-changes row comes before `merged` and `stale` because a removal must never discard
work that is not committed, and a worktree whose state git cannot read is not known to be clean;
the staged row comes before it, a staged update being the one dirty worktree whose state the pass
names. `stale` asks only for a branch whose tip is the update's own commit (a `WIP:` tip reads
`stopped` first), since a deletion offered for a branch holding another hand's commits would discard
them under a reason that does not name them. The cut-point row comes before `prepared`: merging such
a branch takes back the commit the checkout amended away, with no conflict where a review fix
restored a line. The row takes every commit whose subject starts `Update from Hatchery` for a
wave's, so it cannot see a project's own update commit amended away under the cut; the status pass
refuses that cut instead (its unpushed `Update from Hatchery` line).

A date is the tip commit's, or the message file's. A `staged`, `stopped` or `in progress` line
older than seven days goes under the workshop handoff's Waiting on user. Every line that asks the
owner for a deletion has the `for the owner: <command> (<why>)` form; no agent runs it.

## A wave

Preconditions besides the status pass's: the owner's word for this wave, naming projects or meaning
every `behind` and `prepared` one; below HOLD; a fresh status pass; and the session can write in
each project's directory without a prompt nobody answers (its permission mode is auto, or the owner
has granted the directories; that grant is the owner's and no agent edits a settings file for it).
A call that is refused or asks stops that project with `push-to-downstream: <project>: refused:
<tool> on <path>; the owner answers the prompt or grants the directory`.

Order. One project first, alone: the first `behind` or `prepared` line, or the one the coordinator
names. Its report is read before anything else launches. A fault that is the base's (a failing base
case, markers in a script every tree holds) stops the wave and becomes an idea in the workshop;
that project's branch takes the fix at the next wave. Then the rest, one agent each, together,
except that projects whose gate will fire are launched one after another: each runs the update's
harness, the heaviest process an update starts (ADR 0040, item 8). The gate will fire when the
range changes a script and the fact sheet lists a script that will still differ from the base's
after the apply (a departure row, an exclude or the project's own edit); a project that is only
behind does not fire it. After the first, one project's stop never stops another. Nothing is
rolled back; an interrupted wave resumes from a new status pass. The first wave's report also
says, per project, whether any call was refused or asked. A project inside a workspace folder that
is itself downstream is prepared in the same wave as the folder, or before it: a workspace on ADR
0039 sends a refused push of the nested project to the judge, whose form the nested project's
older scan cannot print. The downstream list's nesting (the `holds <n> repositories` line) says
which project is nested; when the nested project is not in the wave or cannot be prepared, the
folder waits and the report says why.

Where the worktree goes, asked of git and not assumed: `<dir>/.claude/worktrees/hatchery-update`
when `git -C <dir> check-ignore -q .claude/worktrees/x` passes; else `<dir>-wt/hatchery-update`
beside it, when that place is not inside another repository's work tree or is ignored there; else
the project is not prepared. The status pass wrote the place in `status.tsv`.

Per project:

1. The coordinator's brief to a `coder` writes out `<dir>`, `<T>`, the worktree path and `<sha>`
   and carries the fact sheet; the agent opens the files the sheet names before anything else.
2. `git -C <dir> worktree add <path> -b hatchery-update <T>`, the sha written out. For a
   `prepared` branch no worktree is added: the update runs again in the one that is there.
3. The update's steps from the first through its checks step in the worktree (the
   `update-from-hatchery` skill, the text at `<sha>`), every command after `cd <path> &&` in one
   Bash call. Its gate is never reported `not run here`: where it fired and did not run, that is a
   stop. `S` of its step 2 must be `<sha>`, else stop: the base moved. Its `FROM` is the base line
   the worktree holds, so a second wave takes only what the base added since the first. The branch holds only what is committed on
   `<T>`: an idea or an edit not yet committed in the main checkout is neither seen nor touched. A
   test command runs with its output redirected into the scratchpad; every `git add` names its
   paths; a file a test left untracked is named in the report and never added. The helper, map,
   departure table, policy, harness and scan are the project's own, run as scripts; the live
   hooks are the workshop's.
4. No choice the update gives the project is made. Where a step says the project picks (an exclude
   or the base's file, an `AA` collision, a replacement section to update or drop, a conflict that
   fits no rule), the agent stops there or, where the update can go on, records `Left for this
   project: <what>`. A kept hunk whose base side and row cannot both stand is left and named,
   never taken; one left in a script stops the update at its gate step with the update's `gate:
   harness not run: a left hunk in <path> is expected to fail it` line (the probes still run; a
   wave runs no harness over it, since whether a case tests the hunk is the project's judgement),
   reported `stopped at step <n>: gate: harness not run: ...` with every path the line names and
   each left hunk's `Left for this project:` line in the `WIP:` body. It never edits the owner's
   four lists.
5. A stop never leaves an unmerged entry or a marker under `.claude/hooks/` or in
   `.claude/settings.json`: each is settled first by the update's own conflict rule (a departure
   row: the fold, then the probes, a script that fails one going back to HEAD's, and a path whose
   fold failed going back to HEAD's with its `not folded` line; no row: the base's; a mixed file
   that does not merge by hand: HEAD's, with a `Left for this project:` line naming the base's
   hunks). Then the `runner` commits the stop as `WIP: update from Hatchery
   <FROM7>..<sha7>, stopped at step <n>`, the base line unset, the `Left for` lines in its body.
6. The update's commit (its commit step), subject as the update says; body: the incoming list,
   then one line per item, `Left for the owner: <what>` and `Left for this project: <what>`, each
   folded path as `Left for this project: <path>: hand-merged, <n> hunks (<m> merged, <t> taken,
   <l> left); review against its rows` and each left hunk as `Left for this project:
   <path>:<line>: base hunk not taken, <FROM7>..<sha7>: <why>`, other hand-merged paths named as
   the ones to review. Where the worktree's `.claude/hooks/policy.json` has no `git.refusals`,
   the body carries `Left for the owner: the guard's level (the update's level step); role keys
   as set: commit <v>, integrate <v>, push <v>`, each value the `subagents` of `git.commit`,
   `git.integrate` and `git.push` as `node .claude/hooks/policy.js` prints them in the worktree,
   so the project's session asks the level with the kept role keys in front of it. The
   workshop's `runner` makes it with `git -C <path> commit -F <file>`
   only when all three hold: the project's policy, as `node .claude/hooks/policy.js` prints it in the
   worktree, lets a `runner` commit and does not protect `hatchery-update`; the fact sheet records
   no further commit rule; the project's commit hooks pass. Otherwise the update is left staged,
   the base line set, the message in `hatchery-update-message.txt` in the worktree's git directory
   (`git -C <path> rev-parse --git-dir`), and the report line reads `staged: <the rule or the
   hook's words>`.
7. After a commit: the project's own scan over that one commit, in the worktree, the sha written
   out: `cd <path> && node .claude/hooks/privacy-scan.js --no-remote <sha40> ^<sha40>^`; a hit is
   a report line, not a lift. The project's test command where a bare worktree can run it, else
   `not run here: <reason>` (the gate's harness is never this line). The update's offer is the
   merging session's: candidates marked `base` and defects go in the agent's report to the
   workshop's coordinator, who files them as ordinary ideas there.

The owner's edits are found, never made. Sources: an incoming record's migration row whose Check
does not hold in the worktree; a scan hit on the wave's commit; a report or check line that names
the policy. Each prints `push-to-downstream: <project>: owner: <what>`, which the coordinator puts
under its handoff's Waiting on user and asks about in the turn it reports; each one known before the
commit is also a `Left for the owner:` line of its body or of the message file, which the project's
main session meets at the merge and where, after asking, the edit is made.

The wave's report, one line per project after the prefix: `prepared`; `staged: <words>`; `stopped
at step <n>: <the update's words>`; `not prepared: <reason>`; then its `owner:` and `refused:`
lines, the idea lines of the update's base-line step and every failed check verbatim.

Outside the worktree a wave writes the branch ref, the worktree's entry and the remote refs of two
fetches; never the checkout's files, index, HEAD, stash or `Branch:` branch. It pushes nothing.

## In the downstream project

The project's own session merges: the `update-from-hatchery` skill looks for a `hatchery-update`
branch in step 1 and reads it with the same reader in step 2, right after the fetch, reviewing a
prepared tip before the merge; the `handoff` skill names one that waits on the project.
