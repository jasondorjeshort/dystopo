# Wave 60

Updated: 2026-12-23, at commit ff83ca51, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; v0.1.60-alpha is out; T594 is being verified, then the wave closes
Resume: `docs/reference/machines.md`, the `wave` and `brief` skills, wave 60 in `docs/TASKS.md`, the close's entry of 2026-12-23 in `docs/PLANNING.md`

## Now

- **T594** (`origin/task/T594`, 961bf139): the implementer is done; the runner has `check` and the sweep's `features-sky`, then a judge. Known and not its fault: `sky-agree`, and `peaks-online` when the cache is warm.
- Inputs, outputs and agent ids: the second checkout's `out/w60/scratch/` [no-check: gitignored out/].

## Next

1. Merge T594 on a MERGE, resolve `docs/findings/2026-12-23-a-dead-emulator-left-a-sweep-at-double-text-size.md`, tell wave 61's session (its T595, CI's red `toolsTest`, starts after it).
2. A Haiku chore moves wave 60 to `docs/tasks/wave-60.md` (that folder's README); strike what is done from the lifted follow-ups; the standing lines below go to `docs/handoff/map-downloads.md`; this file is removed.
3. Triage (the scan): three ADR predictions dated 2026-12-01 have no Outcome; ADR 0064's last one is due an outcome and a pointer to 0083; four untriaged ideas of 9ec13bcf.
4. The brainstorm offer after the release, with the rest review if seven days have passed.
5. `origin/task/T402` (the laned sweep, unfinished) and `T412` (proposal 0073 and its spike) are not merged: keep or delete is the owner's.

## Standing

- Wave 61 is `docs/handoff/map-downloads.md`, another session, which pushes `main` directly again; P3a and P3b are not launched from here.
- Load: every build or boot passes `tools/pc-load.ps1 -Gate`; two heavy lanes at most, one for each session.
- A worktree is removed with the `tools/worktree-remove.ps1` of the checkout that made it (`git -C <worktree> rev-parse --git-common-dir`); exit 4 clears by itself, retry later.
- Meter 19% of the week; reset Dec 24 21:00 Denver. The weather and winter waves stay delayed (the owner, 2026-12-13).

## Open findings

- `docs/findings/2026-12-23-a-dead-emulator-left-a-sweep-at-double-text-size.md`: resolved by T594's merge.
- `docs/findings/2026-12-22-the-app-gone-in-the-tours-quiet-wait.md`: the next tour that loses the app names the reason.
- `docs/findings/2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`: the phone test, in v0.1.60-alpha's notes.
- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `docs/findings/2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`: a workaround each, no task.
