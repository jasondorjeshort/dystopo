# 0040. A conflict on a rowed path is folded: the base's hunks arrive, the row's lines stay

Date: 2026-12-17
Status: accepted

Amended 2026-12-18, in item 2's merge and item 3's reading only: both `git merge-file` passes of
`--fold` diff with `--diff-algorithm=histogram`. Under git's default (myers) diff a block the base
moved and the project edited paired HEAD's edit with unrelated base code where the block had been,
and HEAD's side dropped that code. Histogram avoids that when the moved block is the longer unique
run, not when a short block moves past a longer one: a mitigation, not a guarantee. The hunks may
now differ from the apply's markers. A git whose `merge-file` has no `--diff-algorithm` (before
2.44) exits 1 with nothing written. A kept hunk's incoming side is read before the hunk is
settled: one that is other code, not an edit of the hunk's `base` lines, means the base moved the
block, whose copy stands elsewhere in the file; the project's edit is merged there and the
incoming side taken here (the update skill's settle step). Case O20. No promised surface changes.

Amended 2026-12-18 again, in items 3, 5, 6, 7 and 8 and the Consequences' "More stops" only,
from two waves' reports. A hunk left in a script (a `.js` file under `.claude/`, or a file under
`.claude/hooks/git/`: the set item 5's two diffs name) meets base cases that test the base's side
of it, so the harness is expected to fail, and the update cannot tell that red from a real fault.
The probes still run; the harness is not run, and the update stops at its gate step with `gate:
harness not run: a left hunk in <path> is expected to fail it`, every such path named, and each
left hunk's item 7 line in the report and, in a wave, the `WIP:` body; a wave reports `stopped at
step <n>:` with those words. Item 6's "a harness that was not run" includes that stop. One
exception, never a wave's, since a wave cannot judge it: a project's own session that judges no
case tests the hunk may run the harness anyway; when it passes, the update goes on as before and
the hunk is named as left (items 3 and 7). Otherwise, for a script, items 3 and 7's "left" is a
stop until the hunk is merged or taken, and item 6's own-session exception does not reach it: the
base's new cases did not exist on the commit the update started from. Running the harness with the
cases a left hunk touches named as expected failures was considered and not taken. Item 8's
prediction lists only the scripts that will still differ after the apply: one the base holds at
`<sha>` with a departure row or under `update.exclude`, or one whose blob at `<T>` differs from
the base's at `<FROM>` (the project's own edit). Compared with the base's at `<sha>`, a project
only behind listed every script the range changed and read as firing when its gate did not. No
promised surface changes.

Record: no proposal; an idea of 2026-11-25 and the fit reviews read before a wave on 2026-12-16,
kept in the base's workshop; built on the owner's word of 2026-12-17. Supersedes in part
[ADR 0016](0016-base-owned-and-project-owned-files.md) (item 2's rowed clause; item 6's "the
project wins on a rowed path"), its siblings [the procedure](0016-update-procedure.md) (Conflicts:
the rowed bullet, the rowed half of the rename bullet; when the base line moves) and
[the map](0016-ownership-map.md) (the departure table's rowed forms), and
[0037's contract](0037-downstream-contract.md), section 5, item 5 (a rowed entry at a stop).
Everything else stands: the one command, the unrowed, mixed and `AA` rules, the whole-failure table
with its `kept: row`. The helper gains a flag and none changes, so no Migration table.

## Context

ADR 0016 settled a conflict on a base-owned path with a departure row by `git checkout HEAD --
<path>`: the project's whole file. The three-way apply had already merged every other hunk of that
file; the checkout threw them away, the path counted as settled, the base line moved, and no later
update offered those hunks again. Seen:

- Agent files, skills and a rowed harness kept whole in six updates, each merged by hand afterwards.
  A one-line header conflict in a rowed harness dropped over a thousand lines of base cases.
- Read before a wave: ten rowed paths conflict in one project; its guard, scan and harness would
  stay whole while the loader and the records of ADR 0039 apply clean. In another an old `policy.js`
  kept whole beside the incoming guard denies every git command once `git.refusals` is written.
- A path named by several rows, one of them landed: "take the base's and delete the row" drops the
  living rows' lines with no error. One conflict hunk can belong to a landed row and a living one.

The first remedy considered, `git merge-file --ours` alone (the base's clean hunks, HEAD's side of
each conflict hunk), is not enough. Folded so in a scratch copy, a scan parsed and could not run
(`c.words is not iterable`: a kept hunk had dropped a definition a clean hunk used) and every push
was refused; a guard's push rule read names declared in a dropped hunk; `node --check` passed both.
In agent and skill files the base's new lines sat in the same hunks as the rowed lines, so `--ours`
dropped what the whole-file rule dropped, and no test reads that text.

Verified 2026-12-17 on a scratch repository: after a conflicted `git apply --3way` the index holds
the three blobs as stages 1 (the base line's), 2 (HEAD's) and 3 (the incoming), under the new path
for a base rename the project edited; `git merge-file -p` on them reproduces the apply's marked
file byte for byte; `--ours` keeps a use and drops its declaration. Also rejected: not moving the
base line while a path is kept whole (the project reads behind for ever); it survives as the stop.

## Decision

1. **The rule.** A conflict on a base-owned path with a departure row is folded: the result holds
   every hunk the apply merged clean, and each conflict hunk is settled by hand, by the rows that
   own its lines (item 3). The row stays. A base rename the project edited is folded under its new
   path. `git checkout HEAD -- <path>` settles no conflict; it remains only inside a stop (item 6).
2. **The helper's fold**, `node .claude/hooks/ownership.js --fold <path>`: one path, no `--ref`, no
   `--exclude`. It is the helper's one mode that writes, since the blobs, the merge and the hunk
   list are one operation that printed lines could not report on. It needs `<path>` unmerged with
   stages 1, 2 and 3; it writes the stages out with the checkout's line endings (`git
   checkout-index --temp --stage=all -- <path>`, the temporary files removed before it exits),
   writes over `<path>` what `git merge-file -p --ours <2> <1> <3>` prints, and runs `git add --
   <path>`. It reads neither the map nor the departure table. Stdout: `fold: <path>: <n> hunks kept
   at HEAD`, then per hunk, in file order, `fold: <path>: hunk <i> of <n> at line <L>, <k> lines`
   (where HEAD's side sits in the file just written; `<k>` may be 0) and the hunk as `git
   merge-file --diff3` marks it, labelled `HEAD`, `base` and `incoming`; `<n>` counts those blocks.
   Exit 0 folded; 1 with one `ownership:` line and nothing written (not an unmerged three-way
   entry, as `AA` and `DU` are not; a file git will not merge as text; a path that is a link or
   lies under one, a junction included; git failed); 2 on a usage error. The path then holds no
   marker and is not yet settled.
3. **Every kept hunk is then settled by hand**, in a script and in prose alike, from its three
   sides and the rows that name the path. Lines a living row describes stay. Lines of a row whose
   carry-back the range landed become the base's. Lines no row describes are the base's (ADR 0016:
   no row, the base wins); a line whose row is in doubt is read as rowed. So a hunk ends merged (the
   base's lines laid in beside the rowed lines), taken (the base's side whole), or left (HEAD's
   side whole) where the base's change and the row cannot both stand, a choice that is the
   project's; a left hunk is named (item 7). The harness is folded first and none of its hunks is
   left: a base case not taken is a check the gate no longer makes. A settled path is checked by
   its remainder: every line `git diff <sha> -- <path>` shows belongs to a living row or to a named
   left hunk. A kept hunk in a script is `coder` work; a lighter agent running the update stops
   there and reports the `fold:` lines for its coordinator.
4. **A landed row** (a `Carry-back` cell the incoming commits settle, ADR 0019) takes the base's
   whole file and goes, conflict or not, only when no other row names the path. Otherwise the path
   is folded if it conflicts, the landed row's lines are taken, only that row is deleted, and the
   remainder is read against the rows that stay.
5. **The gate**, before the base line moves, whenever the scripts in the tree are a set nobody has
   run: `git diff --name-only <FROM> <sha> -- '.claude/*.js' .claude/hooks/git` prints a path (the
   range changed a script) and `git diff --name-only --diff-filter=M <sha> -- '.claude/*.js'
   .claude/hooks/git` prints one (a script here differs from the base's blob: rowed or edited; a
   script the project removed does not fire it). First the probes, seconds each, after the folds
   and again after every hand edit to a script; each must exit 0: `node .claude/hooks/policy.js`;
   `node .claude/hooks/privacy-scan.js --text <file>` on a file in the scratchpad holding the one
   line `hello`; `node .claude/hooks/git-guard.js --explain 'git push origin HEAD' < /dev/null` (a
   deny is a pass; an internal error exits 1). Then the harness in full, `node
   .claude/hooks/test-hooks.js`, with no failing case; `--only` serves while fixing, and the run
   that counts is whole. A failing probe or case is traced to the hunk it comes from and that hunk
   is merged again. `node --check` is no part of the gate. A tree with no harness is
   gated by the probes alone and its report says `harness: absent`.
6. **A stop** is a `--fold` that exits other than 0, a kept script hunk left unsettled, a probe or
   case that still fails after its hunk is merged again, or a harness that was not run. The base
   line stays unset. A stop leaves no marker and no unmerged entry on a rowed path: each is folded
   first, and a path whose fold failed goes back to HEAD's by `git checkout HEAD -- <path>`, named
   `Left for this project: <path>: not folded: <the fold's ownership: line>`. It leaves no script
   that fails a probe: while one fails, scripts go back to HEAD's by `git checkout HEAD --
   <path>`, one written-out path each, the folded ones first, then every script the apply changed
   that HEAD holds, which is the set the project ran before the update. A script that passes the
   probes stays as folded. In a project's own session the live guard loads `git-guard.js`,
   `policy.js` and `shell-parse.js` on every Bash call, so a fold or hand edit that breaks one of
   them refuses every call, the restore included (`git-guard: internal error`): HEAD's copy of
   each of them that is rowed is written to the scratchpad before its fold, and is written back
   with the Write tool when that refusal appears; the probes then run again. In a wave the
   workshop's guard is live. Nothing is lost for good: the range is applied again from the same
   base line. In a wave the stop is the `WIP:` commit of 0037's contract; elsewhere the files stay
   and the report says where it stopped. One exception, never a wave's: a project's own session
   may finish over a case that fails the same way on the commit the update started from, named so.
7. **What is written.** The base line moves when every failed path has a disposition (ADR 0016),
   every kept hunk is merged, taken or named as left, and the gate, where it fired, passed. The
   commit body and the report carry per folded path `Left for this project: <path>: hand-merged,
   <n> hunks (<m> merged, <t> taken, <l> left); review against its rows`, and per left hunk `Left
   for this project: <path>:<line>: base hunk not taken, <FROM7>..<sha7>: <why>`. A stop's body
   carries one line per hunk not yet settled and every failing line verbatim.
8. **A wave** settles a rowed entry by the fold wherever its step 5 said "HEAD's", makes no choice
   for the project (a hunk whose sides cannot both stand is left, never taken), and never reports
   the gate `not run here`: unrun is a stop. The harness is the heaviest process an update starts,
   so a wave runs one gate at a time: projects whose gate will fire (the range changes a script,
   and the fact sheet lists a script at `<T>` whose blob differs from the base's) are launched one
   after another.
9. **Checks.** Harness group `O`, on scratch repositories: `--fold` takes a clean base hunk and
   keeps HEAD's side of a conflict hunk; the count line, each hunk's header and three sides; a base
   rename the project edited, folded under the new path with `R <old> -> <new>` staged; exit 1 and
   nothing written for a path not unmerged, an `AA` entry, a binary file and a path through a
   link; no temporary file
   left; a use whose declaration sits in a kept hunk, which `node --check` passes and a run fails.

Out of scope: what a clean apply does; mixed files and `AA` collisions; markers the apply writes
into a script a live guard loads, before any rule here runs.

Deferred:

- A "kept at `<FROM7>`" cell per row, so that a later update offers a left hunk again: when a `base
  hunk not taken` line is found unsettled at that project's next update, twice.
- The fold for a mixed file at a stop: when a wave stops on one twice.
- `--fold --ref <sha>`, printing the hunks of a path not yet applied and writing nothing: when a
  review before a wave again merges the three blobs by hand.

## Consequences

- A project with rows receives every base hunk that does not touch its rowed lines in the update
  that brings it, and each hunk that does is read once, with the row beside it. A path named by
  several rows, or a hunk shared by a landed row and a living one, has one answer.
- Costs. A hand merge per conflict hunk at update time, where it came afterwards or never. The
  harness on every update whose range changes a script, for every project holding a script that is
  not the base's: about 25 minutes in the base today, longer with a project's own cases, a wave's
  gates in sequence. More stops: a project whose harness is red stops until it is green or its own
  session finishes over the named cases. The helper writes a file for the first time. Reading lines
  by row can go wrong; the remainder, the commit's one review and the harness catch it, for prose
  only the first two. A left hunk is named, not kept: unread, it is lost as a whole file was.
- To maintain: `--fold` and its `O` cases; the update's conflict step and base-line step, the
  wave's stop and order; the three probe lines when a script's command line changes.
- Supersede when the update stops being a three-way patch, or left hunks need a base line of
  their own. Exit: restore ADR 0016's rowed forms in the two skills; `--fold` can stay unused.

Predictions (the trigger scan reads these).
- Prediction, check when the first wave after this record's build is reported: every project held
  on this rule is prepared or stopped, and no folded path's remainder shows a line outside its rows.
- Prediction, check by 2027-03-31: no update report or idea names a base hunk found missing after
  an update that moved the base line.
