# 0038. One reader for the `hatchery-update` branch, run first by the update

Date: 2026-12-08
Status: accepted

Record: no proposal; an idea triaged in the base's workshop, its plan settled with the owner on
2026-12-08 ("go", on the script option). Supersedes in part [ADR 0037](0037-downstream-skills-by-direction.md):
item 9 (the two readers in the project) and its companion
[0037-downstream-contract.md](0037-downstream-contract.md), section 6 (who judges a branch's state,
and one state added) and section 7 (where and how the project's update and handoff read the
branch). Everything else in 0037 and its companion stands, the status pass's lines included. No
promised surface changes, so no Migration table.

Amended 2026-12-18, in items 1 and 2 only, by additions: `stale` gains a second cause, read right
after `merged` and before `prepared`: tip an `Update from Hatchery` commit over a commit whose
subject is neither an update's nor the wave's `WIP:` form and that neither `--merged-into`,
origin's remote-tracking refs nor any other local branch holds, the cut point amended or reworded
since; its `why` is `cut point` and the owner's line reads `(its cut point is no longer in <ref>)`.
`--fields` prints eight lines, the eighth the `why`, so a reader of the first seven reads as before.
The status pass names that why on its `stale` line, and refuses a cut at an unpushed `WIP:` or
`Update from Hatchery` tip (the companion's section 4): the test takes every update's commit for a
wave's, so it cannot see a project's own one amended away under the cut. No promised surface changes. Every other item stands.

## Context

ADR 0037 gave the `hatchery-update` branch two readers written twice. The status pass of
`push-to-downstream` judged it, in this order: staged; in progress (uncommitted files, or `git
status` failed); merged; prepared; stopped; stale; in progress (commits on top). The update
skill's step 2 paragraph read staged, stopped, prepared, stale, anything else, and the handoff
check read "unmerged, or a message file". Read in the skill text on 2026-12-08:

- The update would merge a prepared tip over a worktree holding uncommitted work, since it had no
  in-progress state before prepared.
- It read a merged branch as stale or "anything else", since it had no merged state; the handoff
  check read a stale branch as waiting.
- It looked for the branch only in step 2, after the fetch and the re-read of the skill, so a
  session that did not reach that paragraph saw nothing. After the first wave, two downstream
  projects reported it: in one a briefed agent applied the update fresh in the main checkout beside
  a prepared branch holding the same update; in the other the owner had to name the branch.
- The prepared bullet merged and went on: the prepared commit reached the project's default branch
  with no independent review (`.claude/agreement/one-review.md`), from where the next push took it.

ADR 0037's deferred item "Promising the branch name, the `Left for` lines or the message file" had
the trigger "a hook or script reads one"; the reader below reads the branch name and the message
file, so the trigger fires and item 7 answers it.

## Decision

1. **One reader, `.claude/hooks/update-branch-state.js`.** Node, built-ins only, read-only. It reads
   one checkout's `hatchery-update` branch and prints its state. Inputs: the checkout (default
   `.`); `--merged-into <ref>`, the ref the branch is judged merged into (default `HEAD`);
   `--line-at <ref>`, the ref the checkout's base line is read at (default: `--merged-into`);
   `--base <repo>`, a repository holding the base's history (default: the checkout). Outputs: one
   line `hatchery-update: <state>; worktree <path>` (or `no worktree`), with a second line
   `hatchery-update: for the owner: <command> (<why>)` for `merged` and `stale`, and the owner's
   `git worktree prune` for a worktree whose directory is gone; `--json`, one
   object (`state`, `why`, `worktree`, `date`, `tip`, `subject`, `line`, `from`, `step`, `files`,
   `remove`); `--fields`, seven lines for a shell (state, worktree, date, line, from, step, files).
   Exit 0 with a state, 2 on a usage error or a checkout, base or ref it cannot read.
2. **The states and their order**, the first that applies; the names are section 6's:
   `staged` (the worktree's git directory holds the message file); `in progress` (the worktree
   holds uncommitted changes, or `git status` fails there); `merged` (an ancestor of
   `--merged-into`); `prepared` (tip an `Update from Hatchery` commit whose base line is ahead of
   the checkout's in the base's history); `stopped` (tip the wave's `WIP:` commit); `stale` (tip an
   `Update from Hatchery` commit, the checkout's base line at or past the branch's); `unread`
   (tip an `Update from Hatchery` commit whose base line, or the checkout's, is not a commit in
   `--base`); `in progress` (anything else: commits on top); and `none` (no branch). `unread` is
   new: before it, such a branch fell through to "commits on top", a reason that did not name it.
3. **The status pass calls it** as `node hatchery/.claude/hooks/update-branch-state.js "$d"
   --merged-into "${lh:-$T}" --line-at "$T" --base hatchery --fields`, and formats every line,
   removal command, `status.tsv` row and count exactly as before. It prints `unread` as the line
   such a branch printed before, `in progress (no uncommitted file; commits on top of the
   update)`, counted waiting. A reader that exits non-zero prints `not prepared: hatchery-update
   could not be read: <error>`, counted not prepared; there was no such failure before.
4. **The update looks first and reads with the same reader.** Step 1's first precondition: when
   `git branch --list hatchery-update` prints the branch and the current branch is not
   `hatchery-update`, the session says so, step 2 reads it before anything is applied, and the
   update starts fresh beside it only where step 2 goes on: after `merged` or `stale`, or after a
   conflicted merge. Step 2 runs the reader right after the fetch and the re-read of the skill at
   `<sha>` (its own copy, else the base's at `<sha>` written to the scratchpad, as `ownership.js`
   is), against `HEAD` and its own history. A reader that exits non-zero stops the update. By
   state: `staged`, commit it, read again; `in progress`, stop and report (with the owner's prune
   where the worktree is gone); `merged` and `stale`, print the owner's removal line (no agent
   runs it) and go on; `prepared`, the one independent review of what the branch adds over the
   checkout and its origin (the tip, and any earlier wave's commit under it), then the `--ff-only`
   merge by the agent the project's policy lets merge (`git.integrate`); `stopped`, finish it,
   read again; `unread`, stop and report. The re-entry: a run whose brief names the tip as
   reviewed with no blocking finding goes straight to the merge, and one briefed with a tip just
   merged (or that merged it itself) reads `merged` and does the merge's follow-up: the `Left
   for` lines, step 9's checks live, step 11's offer.
5. **The handoff check calls it.** Waiting is `staged`, `in progress`, `prepared`, `stopped` or
   `unread`, and a reader that fails while the branch exists; no branch is `none` whatever the
   reader does. The printed lines `hatchery-update: waiting` and
   `hatchery-update: none` stay. A `merged` or `stale` branch is the owner's removal, not the
   project's work. The handoff fetches nothing (ADR 0002), so a prepared line the checkout has not
   fetched reads `unread`, which waits too.
6. **The checks.** Harness group `UB`: a scratch workshop with one downstream checkout per state;
   the reader on each, the orders where they decide (staged before a dirty worktree; a dirty
   worktree before a prepared tip and before merged; merged before stale); its default base,
   `--json`, line and usage forms; the status pass's block, read from its skill and run there,
   every line, row and the count compared with the text written before the reader; the handoff
   check's block; where the update's text reads the branch. Cases `WK13` and `WK14`, which read
   the status pass's order in its text, now check that the three skills call the reader.
7. **Not promised.** The reader's options, states and output are read only by base skills that
   ship with it; they are outside ADR 0013's table. The branch name, the `Left for` lines and the
   message file stay unpromised for the same reason: every reader is a base file at the same
   commit as the writer. The deferral is renewed with a new trigger (below).

Out of scope: how a conflict on a rowed file is settled in a wave; whether the workshop reviews a
prepared commit before the project does; every downstream checkout.

Deferred:

- A status-pass line of its own for `unread`: when the owner asks, or a status pass prints the
  commits-on-top line for a branch whose tip is an `Update from Hatchery` commit.
- Promising the reader, the branch name, the `Left for` lines or the message file: when a file a
  project owns (its own script, skill or hook) reads one.

## Consequences

- One order in one file: a dirty worktree is never merged over or offered for removal by any of
  the three skills, a merged branch reads merged everywhere, and a session meets a prepared
  update at step 1, before it could start a second.
- A prepared commit is reviewed once, by the project, before it reaches the default branch; a
  subagent running the update stops at the review for its coordinator. Costs a `reviewer` per
  prepared merge.
- Costs. A Node process per downstream checkout in the status pass; per run in the update and the
  handoff. The update stops on `in progress` and `unread` where it went on before. A project whose
  installed copy predates this record still runs its old paragraph first; what reaches it is the
  wave itself.
- To maintain: the reader and the status pass's line formats; group `UB` holds the formats as
  written.
- Supersede when a project's own file needs the reader's output (then promise it), or the update
  needs a state the status pass does not print.
- Exit: inline the reader again in the three skills; nothing else reads it.

Predictions (the trigger scan reads these).
- Prediction, check when the first wave after this record reaches the downstream projects is
  reported: no project whose copy holds this record's step 1 applies an update fresh beside a
  prepared branch.
- Prediction, check by 2027-02-28: every prepared branch a downstream project merged had its tip
  reviewed first, as that project's update report shows.
