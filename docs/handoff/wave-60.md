# Wave 60

Updated: 2026-12-22, at commit cff67c84, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60, the view location; 7 merged, T560 in verification, T532, T554 and T561 in work, T540 next
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Resumed 2026-12-21 after the reboot;** the live server on 8765 was restarted. Agent ids: the second checkout's `out/w60/scratch/agent-ids.txt` [no-check: gitignored out/].
- **Verification is by the task's own steps from now on: ADR 0088** (the owner's ruling; critic done).
- **Merged:** T555 (87ee2001), T537 (3c6dd2aa), T558 (c48e6bda; android-emu.ps1 exits 5 when a hung boot needs a netsimd reset that other emulators block: drain the lanes), T530 (3e6dfe9c; features-sky timed out at the branch's old 2700 s ceiling, merged without a rerun, the closing sweep covers it; ADR 0085 outcomes d6ceccbe). Log entries in `docs/PLANNING.md`.
- **T535** (891dc017), **T531** (68a09a5a) and **T536** (cff67c84) merged, the first three by ADR 0088.
- **T532** (lane A): an Opus implementer, console 5610, host port 8710; it also takes two of T531's follow-ups (its task text).
- **Until T561 merges**, a verification runs `check` in parts: `check -x toolsTest`, `run-tool-tests.py --no-hooks`, and the hook tests as a process of their own without the 3600 s ceiling (`out/w60/scratch/hooks-alone.ps1`, `gated-split.ps1`) [no-check: gitignored out/]; T536's took the PC to 2 GB free, so no further lane beside one.
- **T560** (the verify script takes the steps itself, ADR 0088), `origin/task/T560` at c10bfcfc (main merged in): its first run was red on the hook tests' ceiling alone; the second waits for room, by `out/w60/scratch/T560-verify-in/gated-split.ps1` [no-check: gitignored out/], then a judge.
- **T561** (the hook tests in parts; three checks hit the ceiling on 2026-12-21) and **T554** (the render queue test, red in four runs that day; brought forward from the end of lane A): an Opus implementer each, light builds only.
- **Lane C outside the plan:** T559 (another session's, `origin/task/T559`), which that session verifies and merges itself.
- **Standing:** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); two lanes at once need distinct `-SweepArgs "-BasePort ..."`; even consoles 5554-5682; a blank line before every `### Tnn` heading (`merge-log.py`); worktrees belong to the main checkout, so remove them with its `tools/worktree-remove.ps1 -Main <main checkout>`; the live server on 8765 runs from main via the installDist launcher (PID in the main checkout's `out/coordinator-pids.txt` [no-check: gitignored out/]). Meter 35% of the week; reset Dec 24 21:00 Denver.
- **Later (carried):** `merge-log.py` should end a task at the next heading (T535's and T537's Status lines had landed under the next task; moved by hand) and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open findings: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`, `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`.
- **Launch order:** lane A T532, then T533; lane B T540, T556, T557, T539, T538, T541, T542, T534, T543.

## Next

1. T560: runner, judge, merge. T554 and T561 the same when their reports come. Then T540 (lane B) once a lane is free, T533 (lane A) after T532.
2. At the close: the closing sweep's reds get suspects by the `sweep` skill's section, and the log entry gives ADR 0088's two figures.
3. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
4. Board follow-ups to file at the close: the Flights page in `tools/android-a11y.py` and the FeedState.LIMITED "daily limit" text (T530); `peaks-online` red once with a warm cache (T535's own run).
