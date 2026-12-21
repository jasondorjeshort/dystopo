# Wave 60

Updated: 2026-12-21, at commit d6ceccbe, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60 (T530-T543, T554-T557), the view location's stages 1 and 2; T555, T537, T558, T530 merged; T535 verifying; T531 building
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Wave 59 closed** (D59, 2026-12-21): v0.1.59-alpha published; the sweep ruled green by hand on the owner's word, its reds and the draft check's upgrade case in finding `docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md` (drafts T554-T557). Record `docs/tasks/wave-59.md`; main 1e63ffb5 and later; no hold. Hatchery: no new base commits.
- **Standing (from wave 59):** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); the session-0 java (6 to 8 GB) is the owner's other app's server, not a lane. Two verifications at once need distinct `-SweepArgs "-BasePort ..."`. Keep a blank line before every `### Tnn` heading (`merge-log.py`). A merge needing the owner's phone files a `docs/operator/` entry (Merge step 6). Announce heavy launches to a running Hatchery session; under 6 GB free, emulator steps pause. `android-emu.ps1` takes even consoles 5554-5682; a `-Mapped` verify on console E uses E+2; a sweep's `-BasePort` B puts network-server on B+5, never B 8760; `avdmanager delete avd` needs `ANDROID_AVD_HOME`. The live server runs on 8765 from main (`out/coordinator-pids.txt`). Meter 32% of the week at wave 59's close; reset Dec 24 21:00 Denver.
- **For the owner:** read the diagnostics' `direct` section from your phone after panning far from a pack (T527; the release's to-test line); strings to adjust from waves 57 to 59 (their log entries); idea Questions (`node .claude/hooks/queue-list.js ideas`).
- **Later (carried):** `merge-log.py` should end a task at the next heading and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` (exit 4) [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md` (heap half), `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`.

- **On the board** (2026-12-21): the plan pasted as `## Wave 60` in `docs/TASKS.md` with T554-T557 joined (lane A ends with T554; lane B starts with T555, T556 and T557 after T540); the board's Later line for them removed. Not launched yet. The plan's working files stay in the second checkout's `out/w60/` [no-check: gitignored out/].
- **Merged:** T530 (3e6dfe9c, MERGE WITH NOTES on the fifth run; log 93c0048a; features-sky timed out at the branch's old 2700 s ceiling, merged without a rerun, the closing sweep covers it; ADR 0085's predictions given outcomes, d6ceccbe). T558 (c48e6bda, log daca8b5f; android-emu.ps1 exits 5 when a hung boot needs netsimd reset and other emulators block it: drain the lanes). T537 (3c6dd2aa, MERGE WITH NOTES, single verifier; log 7b4f2d9f). T555 (87ee2001, MERGE WITH NOTES; log 6b03b3a7, which also restored the changelog's `## Unreleased` heading the v0.1.59 cut had renamed).
- **Verifying:** T535 at 514ecb8c (Haiku runner, `-Mapped -SweepParts features-sky` plus Checks; console 5620, `-BasePort 9200`, AVD `dystopo35-T535v`). Its own features-sky run had two reds it does not own: sky-agree (known) and peaks-online ("the first press fetched nothing", all tiles from cache; not investigated).
- **Building:** T531 (Opus, `dystopo-wt/T531`, console 5600, host 8702, `-BasePort 9400`). Lane C outside the plan: T559 (another session's, console 5650, `-BasePort 9500`), which it verifies and merges itself. Reports in the second checkout's `out/w60/scratch/<Tnn>/report.txt`, agent ids in `out/w60/scratch/agent-ids.txt` [no-check: gitignored out/].
- **Emulator boots hung 2026-12-21** from a wedged machine-wide `netsimd.exe` (finding `docs/findings/2026-12-21-a-wedged-netsimd-hangs-every-new-emulator.md`); stopped on the owner's word; T558 now catches it. A same-AVD boot right after `-Stop` exits code 1: wait about 30 s.
- **Launch:** two Gradle/emulator lanes on this PC, the board's Order: lane A T530-T533 then T554; lane B T555, T537, T535, T536, T540, T556, T557, T539, T538, T541, T542, then T534, then T543.
- **Coordinator:** the session the owner names for wave 60 takes this stream; D60 drafted it. Account: the owner's (status line).

## Next

1. Done 2026-12-20: the split rebased and pushed; D59 told the verified sha.
2. Done 2026-12-21: the plan on the board (T530-T543, T554-T557).
3. Done 2026-12-20 after T551's merge (HEAD 4252b8b5): `out/w60/owns-checks.md` section 7, its fixes in `plan.md` marked [S7] (the earlier text in `plan-before-s7.md`). Re-check only if the release or the move chore touches code. [no-check: all three in the second checkout's gitignored out/]
4. Wave 59's standing lines are in Now (D59 carried them). Launch (`wave` skill, Plan and launch, step 5 on).
5. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
6. Done 2026-12-21: ADR 0085's P1a and stage 1 outcomes (d6ceccbe).
7. Board follow-ups to file at the close: `verify-task.ps1` makes `<wt>-verify/out/verify/logs` before its worktree step and then refuses that folder (T535's report); the Flights page in `tools/android-a11y.py` (T530).
