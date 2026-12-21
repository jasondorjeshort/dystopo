# Wave 60

Updated: 2026-12-21, at commit 0ece7138, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: waiting on owner; paused for a PC reboot; wave 60, the view location; 4 merged, T535 and T531 mid-run
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Paused 2026-12-21 for a reboot** (the owner: "Lets not start any new work so we can restart soon", then "I think I should just reboot now"). The reboot killed T535's verify run and T531's implementer mid-run; their worktrees and branches survive.
- **Merged:** T555 (87ee2001), T537 (3c6dd2aa), T558 (c48e6bda; android-emu.ps1 exits 5 when a hung boot needs a netsimd reset that other emulators block: drain the lanes), T530 (3e6dfe9c; features-sky timed out at the branch's old 2700 s ceiling, merged without a rerun, the closing sweep covers it; ADR 0085 outcomes d6ceccbe). Log entries in `docs/PLANNING.md`.
- **T535** (lane B), `origin/task/T535` at 514ecb8c: verify run 1 got `check` green (8726 tests, 44 min); then `-Mapped` mapped its 12 files to 16 sweep parts, and the sweep was cut by the reboot. Its own run had two reds it does not own: sky-agree (known) and peaks-online ("the first press fetched nothing"; not investigated). Edits outside Owns: GnssCases.kt, the GnssRoutes KDoc, two reference docs, test_android_ui.py.
- **T531** (lane A), `origin/task/T531` at d9011134 (rebased on 1d188366), stopped at a recorded point: the Done when built and its sky steps pass; left: `check` (one red, PointReadersTest, fixed in d9011134, not rerun), the frames again after the clock change (ad495f11), `verify-task.ps1 -Checks`. Its report: the second checkout's `out/w60/scratch/T531/report.txt` [no-check: gitignored out/].
- **Lane C outside the plan:** T559 (another session's, `origin/task/T559`), which that session verifies and merges itself.
- **Standing:** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); two lanes at once need distinct `-SweepArgs "-BasePort ..."`; even consoles 5554-5682; a blank line before every `### Tnn` heading (`merge-log.py`); worktrees belong to the main checkout, so remove them with its `tools/worktree-remove.ps1 -Main <main checkout>`; the live server on 8765 runs from main via the installDist launcher (restarted 2026-12-21; restart it after the reboot). Meter 35% of the week; reset Dec 24 21:00 Denver.
- **Later (carried):** `merge-log.py` should end a task at the next heading and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open findings: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md`, `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`, `2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`.
- **Launch order:** lane A T531, then T532, T533, T554; lane B T535, then T536, T540, T556, T557, T539, T538, T541, T542, T534, T543.

## Next

1. **After the reboot:** a Haiku chore restarts the live server on 8765 and removes the stale `dystopo-wt/T535-verify` worktree, AVD `dystopo35-T535v` and the stray empty folder `UsersjdorjDocumentssrcdystopo-wt/` in the second checkout [no-check: folders outside the repo or stray].
2. **Narrow verification first** (proposal, critic, ADR): verify only the task's own steps (its Done when frames and outputs) plus `check`, not whole sweep parts; a red in a step the change does not reach does not block a merge. The owner, 2026-12-21: "Yes, regressions at the wave close are fine." Why: T530's verify took about 12 h of features-sky reruns for one Flights row; T535's `-Mapped` mapped 16 parts.
3. **Resume T535** under the narrowed rule: a runner on 514ecb8c, then a Sonnet judge. **Resume T531:** a fresh Opus implementer in `dystopo-wt/T531` continues from d9011134 by its report's Next (`check`, the frames again, rebase, push, report). [no-check: worktree folder outside the repo]
4. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
5. Board follow-ups to file at the close: `verify-task.ps1` makes `<wt>-verify/out/verify/logs` before its worktree step and then refuses that folder (put `-Out` outside the worktree); the Flights page in `tools/android-a11y.py` and the FeedState.LIMITED "daily limit" text (T530).
