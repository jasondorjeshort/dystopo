# Wave 60

Updated: 2026-12-22, at commit 00b257b4, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60, the view location; 13 merged; T554 in verification, T539 in a fix round, T533, T541 and T542 in work
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Resumed 2026-12-21 after the reboot;** the live server on 8765 was restarted. Agent ids: the second checkout's `out/w60/scratch/agent-ids.txt` [no-check: gitignored out/].
- **Verification is by the task's own steps from now on: ADR 0088** (the owner's ruling; critic done).
- **Merged:** T555 (87ee2001), T537 (3c6dd2aa), T558 (c48e6bda; android-emu.ps1 exits 5 when a hung boot needs a netsimd reset that other emulators block: drain the lanes), T530 (3e6dfe9c; features-sky timed out at the branch's old 2700 s ceiling, merged without a rerun, the closing sweep covers it; ADR 0085 outcomes d6ceccbe). Log entries in `docs/PLANNING.md`.
- **T535** (891dc017), **T531** (68a09a5a), **T536** (cff67c84), **T561** (31fbf117: `check` takes about 27 min instead of over an hour), **T538** (6f6e4f5e), **T540** (1fa9b445), **T532** (ee71934d), **T560** (d69b6b54) and **T556** (00b257b4) merged, by ADR 0088.
- **In verification** (runners queue behind one gate script, `out/w60/scratch/gated-verify.ps1` [no-check: gitignored out/]; output in `<id>-verify/` beside it), each with T561 merged in: **T554** at bec77977 (with the tour). After a green run: a Sonnet judge, then the merge.
- **From now on** the coordinator's verify runs use `-Steps <names>` (T560) from a checkout that holds d69b6b54 instead of a hand-written scenario script.
- **T554's tour** was red once: the offline step's `pacific-z3` read water 0 with 10 tile requests, its frame showing the sea; 4 and 5 in every earlier tour on file. A counted tour rerun decides (`T554-verify-2/`): green, then the judge and a finding; the same red, back to its implementer.
- **T533** (lane A): an Opus implementer, console 5610, host port 8710; single verifier by its text.
- **T541** (console 5602) and **T542 with T543** (console 5600): Opus implementers.
- **T539** (lane B): MERGE WITH NOTES at 79caa2ba, sent back for two of the notes (an emergency lost its label; no label at all at a warm z8.4); console 5608; then a small verification with its `T539-verify-in/` scenario.
- **T562** (four small tool faults) is on the board, not started.
- **T559** (another session's, issue #39) merged by it (6b7bf386); its stream is `docs/handoff/t559.md`. Its phone test goes into the next alpha's notes and the issue stays open until the owner reports.
- **Standing:** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); two lanes at once need distinct `-SweepArgs "-BasePort ..."`; even consoles 5554-5682; a blank line before every `### Tnn` heading (`merge-log.py`); worktrees belong to the main checkout, so remove them with its `tools/worktree-remove.ps1 -Main <main checkout>`; the live server on 8765 runs from main via the installDist launcher (PID in the main checkout's `out/coordinator-pids.txt` [no-check: gitignored out/]). Meter 35% of the week; reset Dec 24 21:00 Denver.
- **Later (carried):** `merge-log.py` should end a task at the next heading (T535's and T537's Status lines had landed under the next task; moved by hand) and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open findings: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`, `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`.
- **Launch order:** lane A T534 (after T533); lane B T557, T562.

## Next

1. Verify and merge the ones above. Two heavy lanes at most, no third while free memory is under 17 GB.
2. At the close: the closing sweep's reds get suspects by the `sweep` skill's section, and the log entry gives ADR 0088's two figures.
3. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
4. Board follow-ups to file at the close: the Flights page in `tools/android-a11y.py` and the FeedState.LIMITED "daily limit" text (T530); `peaks-online` red once with a warm cache (T535's own run).
