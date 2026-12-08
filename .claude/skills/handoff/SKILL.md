---
name: handoff
description: Rewrite docs/HANDOFF.md so the next session can resume from it alone. Use at the end of every coordinator session, before any stop (usage gate, a long pause, the owner leaving), after a merge or a re-plan changes what is next, or when asked for a handoff.
---

# Handoff

`docs/HANDOFF.md` is not imported (since 2026-12-04, to keep it out of every other session's context): `CLAUDE.md` tells a coordinator session to read it on start and resume, so it is the one
file a coordinator is guaranteed to read. It is rewritten, not appended. Guideline 40 lines (`size.md` beside this
file); the post-edit hook warns above it, nothing refuses. From the Hatchery
base (single-file shape; `split.md` beside this file is the base's split shape, unused here); the
resume pointers are this project's.

## When (rule in `CLAUDE.md`)

- At the end of every coordinator session, and before any stop: the usage gate (75% of the 5-hour
  meter, the 7-day hold `policy.json` sets), the owner
  pausing, a context that is about to run out.
- After a merge, a launch or a re-plan that changes Now or Next.

## Steps

1. When the usage gate denied a launch, read `hold.md` beside this file first (the `wave` skill,
   Coordinator rules, wins where the two differ). Gather: `git -C <main checkout> status -sb`, `git log --oneline -8`, `git branch -r --list 'origin/task/*'`, the open rows of
   `docs/findings/README.md`, the tasks still in flight (task id, branch head, verdict so far), and what
   this session knows that is not yet in a file. Not PIDs, ports, emulator serials or agent ids: they
   die with the session and are one machine's; `out/coordinator-pids.txt` (gitignored) is their
   only record, and the handoff says at most that a server is wanted (owner, 2026-10-17).
   `git log -1 --format='%h %cs' -- docs/HANDOFF.md` gives the last handoff change; its distance
   from `HEAD` and from today is the staleness. A claim about the state of another repository or
   checkout (for example "<sha> in `../<dir>` is held, not pushed") is re-checked against that
   repository in the same sitting before it is written: `git -C <path> ls-remote --heads origin`
   compared with `git -C <path> merge-base --is-ancestor <sha> <remote-sha>`. The Updated line dates
   the file, not the claims it carries forward. The ADR scan:
   `grep -rh "^- Prediction, check by" docs/design/decisions/ | grep -v " Outcome " | grep -oE "[0-9]{4}-[0-9]{2}-[0-9]{2}" | sort | head -1`;
   a date on or before today, or a `FAIL` or `SKIP` fitness line in the last hook-test run, puts
   "triage (the scan)" in Next.
   When `git branch --list hatchery-update --no-merged HEAD` prints the branch, or the branch's
   worktree holds a staged update (a first wave's staged update adds no commit, so the branch is
   not unmerged), Next carries one line: "an update from the base is prepared on
   `hatchery-update`: run the update" (`update-from-hatchery` skill, step 2). The check, in Bash
   from the root:

   ```
   w=$(git worktree list --porcelain | awk '/^worktree / { w = substr($0, 10) } $0 == "branch refs/heads/hatchery-update" { print w; exit }')
   { [ -n "$(git branch --list hatchery-update --no-merged HEAD)" ] || { [ -n "$w" ] && [ -f "$(git -C "$w" rev-parse --absolute-git-dir)/hatchery-update-message.txt" ]; }; } && echo "hatchery-update: waiting" || echo "hatchery-update: none"
   ```
2. Rewrite the file with the Write tool, keeping exactly these sections:

   ```
   # Handoff

   Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
   Updated: YYYY-MM-DD, at commit <short sha>, by <main session | agent name>
   Resume: <the reference files a fresh session needs, normally docs/reference/machines.md and the
   wave skill; the open wave in docs/TASKS.md and the last closed wave's record in docs/tasks/>

   ## Now
   1-4 bullets: what is in flight (task, branch, PR, verdict so far), exact state; no process ids,
   ports or serials. The account the session ran on (the status line's account segment) and, if
   the gate named another account with room, which one. A push refused as behind or diverged, or a
   conflict on this file, as one bullet: it is how a session learns a parallel session exists.

   ## Next
   Ordered, 3-7 items, each one brief's worth. Name the kind of agent when it is obvious.

   ## Waiting on user
   Questions or actions for the owner (anything humans see or touch, accounts, devices), or "none".

   ## Open findings
   Paths of findings with status open, one line each, or "none".
   ```

3. Anything that does not fit: a task or follow-up to `docs/TASKS.md`; evidence to a finding
   (`finding` skill); durable facts to `docs/reference/`. The handoff links, it never explains. An
   idea nobody asked for goes through the `brainstorm` skill, never straight into `docs/ideas/`.
4. Check `docs/HANDOFF.md` against `size.md` beside this file (`wc -l`, 40 lines; `wc -c`, 6,000
   bytes); over a guideline, trim as it says. The hook warns; nothing refuses.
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

- Never write procedure, rationale or history here. The log in `docs/PLANNING.md` has the history;
  ADRs have the why; skills have the steps.
- Once step 5 has committed, the session can end: a brainstorm does not need it kept open, and a
  fresh session runs `/brainstorm` as well.
- Public places only; local pack names are aliases (the `wave` skill, Coordinator rules, Privacy at the coordinator too).
- A fresh session must be able to resume from this file and the files it names: if you needed to
  know something to continue, it is here or one pointer away.
- The pointer is checked, not assumed: `CLAUDE.md` names `docs/HANDOFF.md` with its read-on-start sentence; any `@` line in `docs/HANDOFF.md` (or a file it imports) is still resolved by the post-edit hook and `policy.js --claude-check`. An `@` line that does not resolve loads nothing and says nothing.
