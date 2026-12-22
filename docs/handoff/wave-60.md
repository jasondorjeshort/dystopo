# Wave 60

Updated: 2026-12-22, at commit 31fbf117, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60, the view location; 8 merged; T532, T540, T554 and T556 await verification, T560 in a fix round, T538 in work
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Resumed 2026-12-21 after the reboot;** the live server on 8765 was restarted. Agent ids: the second checkout's `out/w60/scratch/agent-ids.txt` [no-check: gitignored out/].
- **Verification is by the task's own steps from now on: ADR 0088** (the owner's ruling; critic done).
- **Merged:** T555 (87ee2001), T537 (3c6dd2aa), T558 (c48e6bda; android-emu.ps1 exits 5 when a hung boot needs a netsimd reset that other emulators block: drain the lanes), T530 (3e6dfe9c; features-sky timed out at the branch's old 2700 s ceiling, merged without a rerun, the closing sweep covers it; ADR 0085 outcomes d6ceccbe). Log entries in `docs/PLANNING.md`.
- **T535** (891dc017), **T531** (68a09a5a), **T536** (cff67c84) and **T561** (31fbf117: `check` takes about 27 min instead of over an hour) merged, by ADR 0088.
- **Await verification** (implementers done, reports in `out/w60/scratch/<id>/writer-1.txt` [no-check: gitignored out/]), main with T561 merged into each first: **T532** at 72bf41b6 (steps `panorama-height,view-location`), **T554** at 580133ea (with `boot,tour`: its `DirectSources` lines have no unit test), **T540** at d35522b9, **T556** at 294bddbd (no emulator).
- **T538** (lane B): an Opus implementer, console 5608, host port 8708.
- **T560** (the verify script takes the steps itself, ADR 0088), `origin/task/T560`: its real run was green at c10bfcfc; the judge's FIX (a skipped named step read green) is with its implementer. Then a small rerun and judge.
- **T562** (four small tool faults) is on the board, not started.
- **Lane C outside the plan:** T559 (another session's, `origin/task/T559`), which that session verifies and merges itself.
- **Standing:** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); two lanes at once need distinct `-SweepArgs "-BasePort ..."`; even consoles 5554-5682; a blank line before every `### Tnn` heading (`merge-log.py`); worktrees belong to the main checkout, so remove them with its `tools/worktree-remove.ps1 -Main <main checkout>`; the live server on 8765 runs from main via the installDist launcher (PID in the main checkout's `out/coordinator-pids.txt` [no-check: gitignored out/]). Meter 35% of the week; reset Dec 24 21:00 Denver.
- **Later (carried):** `merge-log.py` should end a task at the next heading (T535's and T537's Status lines had landed under the next task; moved by hand) and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open findings: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`, `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`.
- **Launch order:** lane A T533 (after T532); lane B T557 (after T556), T539, T541, T542, T534 (after T533), T543, T562.

## Next

1. Verify and merge the four above, T532 first; then T560, T538. Two heavy lanes at most, no third while free memory is under 17 GB.
2. At the close: the closing sweep's reds get suspects by the `sweep` skill's section, and the log entry gives ADR 0088's two figures.
3. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
4. Board follow-ups to file at the close: the Flights page in `tools/android-a11y.py` and the FeedState.LIMITED "daily limit" text (T530); `peaks-online` red once with a warm cache (T535's own run).
