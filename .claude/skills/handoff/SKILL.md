---
name: handoff
description: Rewrite the handoff (the streams in docs/handoff/ under the map docs/HANDOFF.md) so the next session can resume from it alone. Use at the end of every coordinator session, before any stop (usage gate, a long pause, the owner leaving), after a merge or a re-plan changes what is next, or when asked for a handoff.
---

# Handoff

The handoff is in the base's split shape (`split.md` beside this file; ADR 0082, since 2026-12-08:
several sessions in two checkouts work `main`). `docs/HANDOFF.md` is the map, not imported (since
2026-12-04, to keep it out of every other session's context): `CLAUDE.md` tells a coordinator
session to read it on start and resume, and the map says to read the stream it works on,
`docs/handoff/<stream>.md`. A session rewrites only its own stream, never appends; the map's lines
below the marker are generated (`node .claude/hooks/handoff-map.js`). Guidelines per file: `size.md`
beside this file; the post-edit hook warns above them, nothing refuses. From the Hatchery base; the
resume pointers and the stream's extra sections are this project's.

## When (rule in `CLAUDE.md`)

- At the end of every coordinator session, and before any stop: the usage gate (75% of the 5-hour
  meter, the 7-day hold `policy.json` sets), the owner
  pausing, a context that is about to run out.
- After a merge, a launch or a re-plan that changes Now or Next.

## Steps

1. When the usage gate denied a launch, read `hold.md` beside this file first: what follows the
   handoff depends on the meter, and one row says to report before anything else (the `wave` skill,
   Coordinator rules, wins where the two differ). Gather: `git -C <main checkout> status -sb`, `git log --oneline -8`,
   `git log -1 --format='%h %cs' -- docs/HANDOFF.md docs/handoff/` (the last handoff change; its
   distance from `HEAD` and from today is the staleness), the open findings
   (`node .claude/hooks/queue-list.js findings --status open --json`), and what this session knows that is not yet in a file.
   Also `git branch -r --list 'origin/task/*'` and the tasks still in flight (task id, branch head,
   verdict so far).
   Not this session's process ids, ports, emulator serials or agent ids: they are one machine's, and
   the next session cannot rely on them. Say that a server or device is wanted, or was left running
   and which file holds its PID.
   With `D=docs/hatchery/decisions` where `! git remote | grep -qx hatchery && ! grep -rqE "^Hatchery base: [0-9a-f]{7,40}" docs/design/decisions/`, else `D=docs/design/decisions` (the `adr` skill's test):
   `grep -rh "^- Prediction, check by" $D/ | grep -v " Outcome " | grep -oE "[0-9]{4}-[0-9]{2}-[0-9]{2}" | sort | head -1`;
   a date on or before today, or a `FAIL` or `SKIP` fitness line in the last test run, puts
   "triage (the scan)" in Next. A claim about the state of another repository or checkout (for
   example "<sha> in `../<dir>` is held, not pushed") is re-checked against that repository in the
   same sitting before it is written: `git -C <path> ls-remote --heads origin`
   compared with `git -C <path> merge-base --is-ancestor <sha> <remote-sha>`. The Updated line dates the file, not the claims it carries forward.
   When the reader of a `hatchery-update` branch (`.claude/hooks/update-branch-state.js`, ADR
   0038) reads it `staged`, `in progress`, `prepared`, `stopped` or `unread` (a reader that fails
   while the branch exists counts as `unread`), the `base-updates` stream's Next carries one line: "an update from the base is
   prepared on `hatchery-update`: run the update" (`update-from-hatchery` skill, step 2). No branch
   is `none` whatever the reader does; a `merged` or `stale` branch is the owner's to remove and
   adds no line. The check, in Bash from the root:

   ```
   s=none; [ -n "$(git branch --list hatchery-update)" ] && { s=$(node .claude/hooks/update-branch-state.js --fields) && s=${s%%$'\n'*} || s=unread; }
   case $s in staged|"in progress"|prepared|stopped|unread) echo "hatchery-update: waiting" ;; *) echo "hatchery-update: none" ;; esac
   ```
2. Rewrite each stream this session touched with the Write tool (`split.md`, Procedure; open or
   close a stream there too), in this shape, then run `node .claude/hooks/handoff-map.js` and stage
   `docs/HANDOFF.md` with the streams. The map is edited by hand only above its marker line.

   ```
   # <Stream>

   Updated: YYYY-MM-DD, at commit <short sha>, by <main session | agent name>
   Summary: <active | waiting on owner | blocked | idle>; <what the stream is for or waits on>
   Resume: <the reference files a fresh session needs for this stream; for the waves, normally
   docs/reference/machines.md and the wave skill, the open wave in docs/TASKS.md and the last closed
   wave's record in docs/tasks/>
   Waiting: <the owner question on this one line, or the line is absent>

   ## Now
   1-4 bullets: what is in flight (task, branch, verdict so far), exact state; none of this
   session's process ids, ports, serials or agent ids. The account the session ran on (the status line's account segment) and, if
   the gate named another account with room, which one. A push refused as behind or diverged, or a
   conflict on a stream file, as one bullet: it is how a session learns a parallel session exists.

   ## Next
   Ordered, 3-7 items, each actionable in a single brief. Name the agent when it is obvious.

   ## For the owner (optional)
   The detail behind the Waiting: line (anything humans see or touch, accounts, devices). Never a
   heading starting "Waiting": the map does not read it.

   ## Open findings (optional)
   Paths of the open findings this stream acts on, one line each, with what it waits for.
   ```

3. Anything that does not fit: a task or follow-up to `docs/TASKS.md`; evidence to a finding
   (`finding` skill); durable facts to `docs/reference/`. The handoff links, it never explains. An
   idea nobody asked for goes through the `brainstorm` skill, never straight into `docs/ideas/`.
4. Check the map and each stream touched against `size.md` beside this file (`wc -l`, 40 lines;
   `wc -c`, a stream's 6,000 bytes) and `node .claude/hooks/handoff-map.js --check` (it ends
   `0 stale`); over a guideline, trim or split as `size.md` says. The hook warns; nothing refuses.
5. If a triage, a wave close or a release happened this session and no brainstorm offer was made,
   make it now (`brainstorm` skill); and if an update from the base was committed this session and
   its own offer was not made, make that one too, whatever else was offered (Hatchery ADR 0028). Their
   files ride in this commit, and the record of an offer that wrote nothing, or had no line, is one
   line of this commit's body.
   Commit and push it from the main session (the coordinator's own doc edit, ADR 0026) with
   `bash tools/push-verified.sh`, and report the VERIFIED line, not the command's output. At the gate
   too: the handoff commit is the one thing the coordinator does with its own hands before stopping.
6. Report in one paragraph what moved to findings or the board.

## Rules

- Never write procedure, rationale, or history here. Git log has the history; ADRs have the why.
- Once step 5 has committed, the session can end: a brainstorm does not need it kept open, and a
  fresh session runs `/brainstorm` as well.
- Public places only; local pack names are aliases (the `wave` skill, Coordinator rules, Privacy at the coordinator too).
- A fresh session must be able to resume from the map and the stream it works on, and the files
  they name: if you needed to know something to continue, it is there or one pointer away.
- The pointer is checked, not assumed: `CLAUDE.md` names `docs/HANDOFF.md` with its read-on-start sentence; any `@` line in `docs/HANDOFF.md` (or a file it imports) is still resolved by the post-edit hook and `policy.js --claude-check`. An `@` line that does not resolve loads nothing and says nothing.
