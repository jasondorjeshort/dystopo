# Wave 60

Updated: 2026-12-20, at commit 5f060047, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: blocked; wave 60 (T530-T543), the view location's stages 1 and 2; waits on wave 59's close
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the stream `docs/handoff/wave-59.md` for what the machine and the owner wait on until wave 59 closes.

## Now

- **This stream is local only.** The split (5f060047, `waves.md` renamed `wave-59.md`, this file opened, the `wave` skill and ADR 0082 amended) and this handoff commit sit on `main` in the second checkout, unpushed: `hold/main` (wave 59's closing sweep, then v0.1.59-alpha, set by D59) refuses pushes. `origin/main` (f231eda7 at writing) still has `docs/handoff/waves.md`. Agreed with D59 by message: D59 will not edit `waves.md` beyond what the release needs. [no-check: `waves.md` exists only on origin until the push]
- **The plan is ready, not on the board:** round 3, critic-reviewed twice (C1-C17, R3-1 to R3-13), in the second checkout's gitignored `out/w60/plan.md`, with the Owns re-read in `out/w60/owns-checks.md` [no-check: both in the second checkout's gitignored out/]. The board waits for wave 59's move: the move recipe refuses a board of 300 lines or more (`docs/tasks/README.md`, its script).
- **Launch:** after wave 59's close, so no Owns line meets one of wave 59's (the critic checked: none does). Two Gradle/emulator lanes on this PC: lane A T530-T533, lane B T537, T535, T536, T540, T539, T538, T541, T542, then T534, then T543 (the plan's Order).
- **Coordinator:** the session the owner names for wave 60 takes this stream; D60 drafted it. Account: the owner's (status line).

## Next

1. On D59's message "hold lifted, main at <sha>": `git fetch`, rebase the local commits onto `origin/main`, carry every edit D59 made to `docs/handoff/waves.md` (from 4e644bb9 on) into `docs/handoff/wave-59.md` and leave `waves.md` deleted, run `node .claude/hooks/handoff-map.js`, push with `bash tools/push-verified.sh`, and message D59 the VERIFIED sha. [no-check: `waves.md` exists only on origin until the push]
2. After wave 59's move chore: paste the plan's section from `## Wave 60` through C1 above `## Queued for later waves` (drop "Before paste"; keep "Sweep steps per task" as the step list or drop it). Ids T530-T543 hold: wave 59's added tasks took T544-T551.
3. Re-read the files wave 59 touched (`owns-checks.md` section 4: T526's settings files, T529's `SkyNames.kt`, `PanoramaScene.kt`, `LensView.kt`, `android-ui.py`, `a11y-baseline.json`, `devtool-commands.md`, `android-debug-routes.md`, `android-online.md`) and fix any Owns line or line number they moved.
4. Take wave 59's standing lines when its close removes its stream (`wave` skill, Close step 4), then launch (`wave` skill, Plan and launch, step 5 on).
5. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome (also on wave 59's Next; one session runs it).
6. Amend ADR 0085's prediction when T530 merges.
