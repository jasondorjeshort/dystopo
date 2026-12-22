# Wave 60

Updated: 2026-12-22, at commit ccad0cb8, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60, the view location; 19 merged; T554 in verification, T534 in work
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, wave 60 in `docs/TASKS.md`, ADR 0085 as amended, ADR 0088, the last closed wave's record `docs/tasks/wave-59.md`
Waiting: T534: may the sky views show the old place's land for the first second after opening, or an empty view until the new one is ready?

## Now

- **T554** at 22cc9ce4: the whole `check` is green (8950 tests). The fourth run's tour was cut by the PC's memory guard after 7 views, no fault of the branch's; a fifth run (boot, tour, the task's own check) is queued to run alone, then a Sonnet judge. No branch tour was fully green so far, each red on another check. When the app is gone in a tour, read the reason and the logcat it now saves; the cause is an open finding on the branch.
- **T534** at 5c9279ab, pushed: part 2 (T533's two notes) is done and its implementer's `check` is green; its device steps ran before a one-line lint fix and a rebase. Part 1 stopped for the owner, below. Not verified yet.
- Runs queue behind the second checkout's `out/w60/scratch/gated-verify.ps1` [no-check: gitignored out/]; each task's inputs, output (`<id>-verify*`) and the agents launched (`agent-ids.txt`) lie beside it. No duplicate of a run still under way.

## Next

1. T554: on the runner's report a judge, then the merge sequence.
2. T534: the owner's choice below goes to its implementer; then a runner with `-Steps sky-first-second,view-height` (and `view-marker` when part 1 is built) and a judge.
3. T557 (Opus implementer) after T554 merges: both touch the device tools. Its text holds T556's and T541's judges' notes.
4. Close: the whole closing sweep by the `sweep` skill (it covers T533 with T542, merged but never run together, and T530's features-sky), suspects for its reds, ADR 0088's two figures in the log, then the alpha. Its notes carry the phone tests `docs/operator/2026-12-21-test-routes-rebuilt-after-an-upgrade.md` and `docs/operator/2026-12-19-test-panning-far-from-a-pack.md`, and quote `skippedSteps`.
5. At the close, file: the Flights page in `tools/android-a11y.py` and the "daily limit" text (T530); `peaks-online` red once with a warm cache (T535); the SyntaxWarning in `tools/android-ui.py` near line 7655; T561's timing on an idle PC and its carry-back, with T562's hook cases (AM08, AM13, AM14); the `wave` skill's length.
6. Triage (the scan): three ADR predictions dated 2026-12-01 have no Outcome; ADR 0064's last one is due an outcome and a pointer to 0083; four untriaged ideas of 9ec13bcf.
7. Chore: stale `origin/task/T402` and `T412`; the worktree `dystopo-wt/T502-verify` [no-check: worktree folder outside the repo].

## For the owner

- T534. The sky views deliberately show the last place's land while the new view is computed, and nothing says it is old. From the air there is no limit: land swept 75 km away was shown. The choice: (a) keep it, (b) an empty view for the 2 to 7 seconds the new one takes. Either way the air gets its documented limit of 50 km and 2 minutes. Evidence: T534's report.

## Standing

- The next wave is the map download design (`docs/handoff/map-downloads.md`, another session, which also pushes `main`): P3a and P3b are not launched from here. T559 is that session's too (`docs/handoff/t559.md`).
- Load: every build or boot passes `tools/pc-load.ps1 -Gate`; two heavy lanes at most, no third while free memory is under 17 GB. Implementers waited two hours for a `check` on 2026-12-22, so launch few at once.
- A worktree is removed with the `tools/worktree-remove.ps1` of the checkout that made it (`git -C <worktree> rev-parse --git-common-dir`); exit 4 clears by itself, retry later.
- Meter 57% of the week; reset Dec 24 21:00 Denver. The weather and winter waves stay delayed (the owner, 2026-12-13).

## Open findings

- `docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md`: T554 and T557 close its Next.
- `docs/findings/2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`: the phone test.
- `docs/findings/2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `docs/findings/2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`: a workaround each, no task.
