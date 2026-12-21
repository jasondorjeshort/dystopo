# Wave 60

Updated: 2026-12-20, at commit 4252b8b5, by D60 in the second checkout (`~/Documents/src/dystopo 2`)
Summary: blocked; wave 60 (T530-T543), the view location's stages 1 and 2; waits on wave 59's close
Resume: `docs/reference/machines.md`, the `wave`, `brief`, `sweep` and `release` skills, ADR 0085 (`0085-following-and-the-place-line.md`, as amended), ADR 0082's amendment of 2026-12-20, the plan below, the stream `docs/handoff/wave-59.md` for what the machine and the owner wait on until wave 59 closes.

## Now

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
5. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome (also on wave 59's Next; one session runs it).
6. Amend ADR 0085's prediction when T530 merges.
