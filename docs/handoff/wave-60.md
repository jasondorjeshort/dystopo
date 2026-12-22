# Wave 60

Updated: 2026-12-21, at commit 88f4c36f, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60, the view location; 5 merged, T531 and T536 in verification, T560 waits for T531, T554 and T561 in work
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Resumed 2026-12-21 after the reboot;** the live server on 8765 was restarted. Agent ids: the second checkout's `out/w60/scratch/agent-ids.txt` [no-check: gitignored out/].
- **Verification is by the task's own steps from now on: ADR 0088** (the owner's ruling; critic done).
- **Merged:** T555 (87ee2001), T537 (3c6dd2aa), T558 (c48e6bda; android-emu.ps1 exits 5 when a hung boot needs a netsimd reset that other emulators block: drain the lanes), T530 (3e6dfe9c; features-sky timed out at the branch's old 2700 s ceiling, merged without a rerun, the closing sweep covers it; ADR 0085 outcomes d6ceccbe). Log entries in `docs/PLANNING.md`.
- **T535 merged** (891dc017), the first by ADR 0088. Its worktree and branch go to a cleanup chore.
- **T536** (lane B), `origin/task/T536` at 4f898eae: its runner is on the PC (`out/w60/scratch/T536-verify-in/gated.ps1`: the reproduction and the four a11y glance screens) [no-check: gitignored out/], then a judge. Its worktrees belong to the second checkout.
- **T531** (lane A), `origin/task/T531` at e5376ff1: the first run was red at `check` on `RenderQueueTest` line 101 alone (T554, which its diff does not touch; the hook tests passed), so no device step ran. The second run waits behind the load gate (`T531-verify-in/gated2.ps1`, out `T531-verify-2`) [no-check: gitignored out/], then a judge.
- **T560** (the verify script takes the steps itself, ADR 0088), `origin/task/T560` at 7b5a7e0b: its verification stopped at `check`, the hook tests at their 3600 s ceiling for the second time, no other red; no device step run yet. It conflicts with T531 in `tools/test_android_ui.py`: after T531 merges, merge main into it, then one run by `out/w60/scratch/T560-verify-in/gated.ps1` [no-check: gitignored out/].
- **T561** (the hook tests in parts; three checks hit the ceiling on 2026-12-21) and **T554** (the render queue test, red in four runs that day; brought forward from the end of lane A): an Opus implementer each, light builds only.
- **Lane C outside the plan:** T559 (another session's, `origin/task/T559`), which that session verifies and merges itself.
- **Standing:** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); two lanes at once need distinct `-SweepArgs "-BasePort ..."`; even consoles 5554-5682; a blank line before every `### Tnn` heading (`merge-log.py`); worktrees belong to the main checkout, so remove them with its `tools/worktree-remove.ps1 -Main <main checkout>`; the live server on 8765 runs from main via the installDist launcher (PID in the main checkout's `out/coordinator-pids.txt` [no-check: gitignored out/]). Meter 35% of the week; reset Dec 24 21:00 Denver.
- **Later (carried):** `merge-log.py` should end a task at the next heading and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open findings: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`, `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`.
- **Launch order:** lane A T531, then T532, T533; lane B T536, then T540, T556, T557, T539, T538, T541, T542, T534, T543.

## Next

1. T531 and T560: runner, judge, merge. Then T532 (lane A) and, after T536, T540 (lane B), by the launch order above.
2. At the close: the closing sweep's reds get suspects by the `sweep` skill's section, and the log entry gives ADR 0088's two figures.
3. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
4. Board follow-ups to file at the close: the Flights page in `tools/android-a11y.py` and the FeedState.LIMITED "daily limit" text (T530); `peaks-online` red once with a warm cache (T535's own run).
