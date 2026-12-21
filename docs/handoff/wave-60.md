# Wave 60

Updated: 2026-12-20, at commit 4252b8b5, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60 (T530-T543, T554-T557), the view location's stages 1 and 2; the plan to paste after wave 59
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Wave 59 closed** (D59, 2026-12-21): v0.1.59-alpha published; the sweep ruled green by hand on the owner's word, its reds and the draft check's upgrade case in finding `docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md` (drafts T554-T557). Record `docs/tasks/wave-59.md`; main 1e63ffb5 and later; no hold. Hatchery: no new base commits.
- **Standing (from wave 59):** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); the session-0 java (6 to 8 GB) is the owner's other app's server, not a lane. Two verifications at once need distinct `-SweepArgs "-BasePort ..."`. Keep a blank line before every `### Tnn` heading (`merge-log.py`). A merge needing the owner's phone files a `docs/operator/` entry (Merge step 6). Announce heavy launches to a running Hatchery session; under 6 GB free, emulator steps pause. `android-emu.ps1` takes even consoles 5554-5682; a `-Mapped` verify on console E uses E+2; a sweep's `-BasePort` B puts network-server on B+5, never B 8760; `avdmanager delete avd` needs `ANDROID_AVD_HOME`. The live server runs on 8765 from main (`out/coordinator-pids.txt`). Meter 32% of the week at wave 59's close; reset Dec 24 21:00 Denver.
- **For the owner:** read the diagnostics' `direct` section from your phone after panning far from a pack (T527; the release's to-test line); strings to adjust from waves 57 to 59 (their log entries); idea Questions (`node .claude/hooks/queue-list.js ideas`).
- **Later (carried):** `merge-log.py` should end a task at the next heading and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` (exit 4) [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md` (heap half), `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`.

- **The split is pushed** (2026-12-20): rebased onto 38e03049 after D59 lifted the hold; `waves.md` is gone, D59's edits to it live in `wave-59.md`. D59 sets a fresh hold before the counted rerun of the closing sweep (the first came back red; fix task T552) and messages first.
- **The plan is ready, not on the board:** round 3, critic-reviewed twice (C1-C17, R3-1 to R3-13), in the second checkout's gitignored `out/w60/plan.md`, with the Owns re-read in `out/w60/owns-checks.md` [no-check: both in the second checkout's gitignored out/]. The board waits for wave 59's move: the move recipe refuses a board of 300 lines or more (`docs/tasks/README.md`, its script).
- **Launch:** after wave 59's close, so no Owns line meets one of wave 59's (the critic checked: none does). Two Gradle/emulator lanes on this PC: lane A T530-T533, lane B T537, T535, T536, T540, T539, T538, T541, T542, then T534, then T543 (the plan's Order).
- **Coordinator:** the session the owner names for wave 60 takes this stream; D60 drafted it. Account: the owner's (status line).

## Next

1. Done 2026-12-20: the split rebased and pushed; D59 told the verified sha.
2. After wave 59's move chore: paste the plan's section from `## Wave 60` through C1 above `## Queued for later waves` (drop "Before paste"; keep "Sweep steps per task" as the step list or drop it). Ids T530-T543 hold: wave 59's added tasks took T544-T551.
   Wave 59's closing reds (the owner: findings to the next wave; `docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md`) are drafted in the plan as T554 (render queue), T555 (features-sky ceiling, lands before T535's verify) and T556 (update `real-api` 404), marked [W59R]; at paste take the board's Later line for them off and confirm the ids are free (T553 was dropped). [no-check: plan in gitignored out/]
3. Done 2026-12-20 after T551's merge (HEAD 4252b8b5): `out/w60/owns-checks.md` section 7, its fixes in `plan.md` marked [S7] (the earlier text in `plan-before-s7.md`). Re-check only if the release or the move chore touches code. [no-check: all three in the second checkout's gitignored out/]
4. Take wave 59's standing lines when its close removes its stream (`wave` skill, Close step 4), then launch (`wave` skill, Plan and launch, step 5 on).
5. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
6. Amend ADR 0085's prediction when T530 merges.
