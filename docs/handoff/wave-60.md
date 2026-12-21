# Wave 60

Updated: 2026-12-21, at commit 6b03b3a7, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: active; wave 60 (T530-T543, T554-T557), the view location's stages 1 and 2; T555 merged; T530 verifying (fifth run), T537 finishing its emulator proof
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the last closed wave's record `docs/tasks/wave-59.md`.

## Now

- **Wave 59 closed** (D59, 2026-12-21): v0.1.59-alpha published; the sweep ruled green by hand on the owner's word, its reds and the draft check's upgrade case in finding `docs/findings/2026-12-20-wave-59-closing-sweep-reds-ruled-at-release.md` (drafts T554-T557). Record `docs/tasks/wave-59.md`; main 1e63ffb5 and later; no hold. Hatchery: no new base commits.
- **Standing (from wave 59):** launches pass the load gate (`tools/pc-load.ps1 -Gate -CostGB <n>`; T550); the session-0 java (6 to 8 GB) is the owner's other app's server, not a lane. Two verifications at once need distinct `-SweepArgs "-BasePort ..."`. Keep a blank line before every `### Tnn` heading (`merge-log.py`). A merge needing the owner's phone files a `docs/operator/` entry (Merge step 6). Announce heavy launches to a running Hatchery session; under 6 GB free, emulator steps pause. `android-emu.ps1` takes even consoles 5554-5682; a `-Mapped` verify on console E uses E+2; a sweep's `-BasePort` B puts network-server on B+5, never B 8760; `avdmanager delete avd` needs `ANDROID_AVD_HOME`. The live server runs on 8765 from main (`out/coordinator-pids.txt`). Meter 32% of the week at wave 59's close; reset Dec 24 21:00 Denver.
- **For the owner:** read the diagnostics' `direct` section from your phone after panning far from a pack (T527; the release's to-test line); strings to adjust from waves 57 to 59 (their log entries); idea Questions (`node .claude/hooks/queue-list.js ideas`).
- **Later (carried):** `merge-log.py` should end a task at the next heading and keep `## Unreleased` after a cut; the SyntaxWarning in `tools/android-ui.py` near line 7655; stale `origin/task/T402` and `T412`; held verify worktrees `dystopo-wt/T502-verify`, `T503-verify`, `T508-verify` (exit 4) [no-check: worktree folders outside the repo]; the weather and winter waves the owner delayed (2026-12-13). Open: `2026-12-19-panning-far-from-a-pack-starts-hundreds-of-threads.md` (heap half), `2026-12-14-sweep-timeout-kills-the-reboots-adb-not-the-part.md`.

- **On the board** (2026-12-21): the plan pasted as `## Wave 60` in `docs/TASKS.md` with T554-T557 joined (lane A ends with T554; lane B starts with T555, T556 and T557 after T540); the board's Later line for them removed. Not launched yet. The plan's working files stay in the second checkout's `out/w60/` [no-check: gitignored out/].
- **Merged:** T555 (87ee2001, MERGE WITH NOTES; log 6b03b3a7, which also restored the changelog's `## Unreleased` heading the v0.1.59 cut had renamed).
- **Verifying:** T530 at 9789f9d1, its second runner run (`-Mapped -SweepParts features-sky`, 26 parts mapped; console 5604, `-BasePort 9300`, AVD `dystopo35-T530v`). The first runs of both tasks failed at device-boot because the brief named `E:\dystopo-avd`: this PC has no E:, its AVD home is `~\Android\avd` (machines.md, this PC's table).
- **Building:** T537 (Sonnet, pushed 533777a9, check green, the long-press proof pending; `dystopo-wt/T537`, console 5620, `-BasePort 9200`). Reports in the second checkout's `out/w60/scratch/<Tnn>/report.txt`, agent ids in `out/w60/scratch/agent-ids.txt` [no-check: gitignored out/].
- **Emulator boots hung all day 2026-12-21** (both T555 and T530 verifies, T537's four tries: offline forever or exit 0xC0000005): a machine-wide `netsimd.exe` up since 2026-12-20 21:03 was wedged (new emulators logged 8 netsim starts, then nothing). Stopped by PID with the owner's word (2026-12-21: "Stop PID 62480"); the next boots took 57 s and 27 s. A same-AVD boot right after `-Stop` exits code 1 (the graceful shutdown is still finishing): wait about 30 s. Draft finding with fixes (a boot-progress watchdog well short of 60 min; kill the own qemu on a boot timeout, which is T555's follow-up; `-no-netsim`) in the second checkout's `out/w60/scratch/boot-hang/draft.md` [no-check: gitignored out/]; file it under `docs/findings/` and put the fix on the board.
- **Seen in T555's verify:** a new emulator hung at boot after an in-part reboot and kept its console, so every later part errored (`android-emu.ps1` does not stop its own qemu after a boot timeout; follow-up on T555's Status line); device-tour's Mont Blanc z9 `@offline` step red twice (onlineViewFetchedNothing), not the branch's.
- **Launch:** two Gradle/emulator lanes on this PC, the board's Order: lane A T530-T533 then T554; lane B T555, T537, T535, T536, T540, T556, T557, T539, T538, T541, T542, then T534, then T543.
- **Coordinator:** the session the owner names for wave 60 takes this stream; D60 drafted it. Account: the owner's (status line).

## Next

1. Done 2026-12-20: the split rebased and pushed; D59 told the verified sha.
2. Done 2026-12-21: the plan on the board (T530-T543, T554-T557).
3. Done 2026-12-20 after T551's merge (HEAD 4252b8b5): `out/w60/owns-checks.md` section 7, its fixes in `plan.md` marked [S7] (the earlier text in `plan-before-s7.md`). Re-check only if the release or the move chore touches code. [no-check: all three in the second checkout's gitignored out/]
4. Wave 59's standing lines are in Now (D59 carried them). Launch (`wave` skill, Plan and launch, step 5 on).
5. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083; the brainstorm ideas of 9ec13bcf (four, untriaged).
6. Amend ADR 0085's prediction when T530 merges.
