# Wave 60

Updated: 2026-12-22, at commit 94659710, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60, the view location; 17 merged; T541, T554 and T562 in verification, T534 in work
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Resumed 2026-12-21 after the reboot;** the live server on 8765 was restarted. Agent ids: the second checkout's `out/w60/scratch/agent-ids.txt` [no-check: gitignored out/].
- **Verification is by the task's own steps from now on: ADR 0088** (the owner's ruling; critic done).
- **The next wave** is the map download design (`docs/handoff/map-downloads.md`, another session): P3a and P3b are not launched from here.
- **Merged:** T555 (87ee2001), T537 (3c6dd2aa), T558 (c48e6bda; android-emu.ps1 exits 5 when a hung boot needs a netsimd reset that other emulators block: drain the lanes), T530 (3e6dfe9c; features-sky timed out at the branch's old 2700 s ceiling, merged without a rerun, the closing sweep covers it; ADR 0085 outcomes d6ceccbe). Log entries in `docs/PLANNING.md`.
- **T535** (891dc017), **T531** (68a09a5a), **T536** (cff67c84), **T561** (31fbf117: `check` takes about 27 min instead of over an hour), **T538** (6f6e4f5e), **T540** (1fa9b445), **T532** (ee71934d), **T560** (d69b6b54), **T556** (00b257b4), **T539** (2399687a), **T533** (80b6619c) and **T542 with T543** (94659710) merged, by ADR 0088.
- **In verification** (Haiku runners launched, then a Sonnet judge each): **T541** at c0377072 (console 5602, steps route-fit, route-avoided), **T554** at 22cc9ce4 (console 5604, `check` and the tour, output in `T554-verify-4`), **T562** at d4deb6ae (no emulator). For T541 and T562 this is the first whole `check`: the load gate held their own. Runners queue behind one gate script, `out/w60/scratch/gated-verify.ps1` [no-check: gitignored out/]; output in `<id>-verify/` beside it.
- **From now on** the coordinator's verify runs use `-Steps <names>` (T560) from a checkout that holds d69b6b54 instead of a hand-written scenario script.
- **T554**'s tour reds: `pacific-z3` was the tour's own fault (a style reload reads as an empty map for a second; `main` too), fixed on the branch. The app gone 85 to 100 s after its start did not come back in four boots, cause not known (an open finding on the branch); the tour now names the system's reason. If the rerun is red on that again, read its logcat before deciding.
- **T534** (console 5610; it also takes T533's two notes): an Opus implementer.
- **T559** (another session's, issue #39) merged by it (6b7bf386); its stream is `docs/handoff/t559.md`. Its phone test goes into the next alpha's notes and the issue stays open until the owner reports.
- **Standing:** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); two lanes at once need distinct `-SweepArgs "-BasePort ..."`; even consoles 5554-5682; a blank line before every `### Tnn` heading (`merge-log.py`); worktrees belong to the main checkout, so remove them with its `tools/worktree-remove.ps1 -Main <main checkout>`; the live server on 8765 runs from main via the installDist launcher (PID in the main checkout's `out/coordinator-pids.txt` [no-check: gitignored out/]). Meter 35% of the week; reset Dec 24 21:00 Denver.
- **Later (carried):** `merge-log.py` should end a task at the next heading (T535's and T537's Status lines had landed under the next task; moved by hand) and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify`, `T542-verify` [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open findings: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`, `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`.
- **Launch order:** T557 (after T554: both touch the device tools).

## Next

1. Verify and merge the ones above. Two heavy lanes at most, no third while free memory is under 17 GB.
2. At the close: the closing sweep's reds get suspects by the `sweep` skill's section, and the log entry gives ADR 0088's two figures.
3. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
4. Board follow-ups to file at the close: the Flights page in `tools/android-a11y.py` and the FeedState.LIMITED "daily limit" text (T530); `peaks-online` red once with a warm cache (T535's own run).
