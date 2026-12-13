# Waves

Updated: 2026-12-13, at commit 1c35800f, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`, run by the wave skill; wave 57 closing (T489 before the sweep)
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (## Wave 57: its paragraph holds the Order, Files in series and Verification; T489 at its end), the last closed wave's record `docs/tasks/wave-56.md`.

## Now

- **Wave 57: all seventeen tasks merged** (the last on 2026-12-13: T478, T479, T485, T480 at dccb24d8, T480's threshold set at 0.70 by the coordinator from its samples), plus this PC's launch budget (e7a6b724). The 7-day meter read 58 on the morning of 2026-12-13 against the hold of 97.
- **T489 in flight** (Sonnet implementer, branch `task/T489`, worktree `dystopo-wt/T489`, AVD `dystopo35-T489` console 5650): the features-routes download poll treated a resumable `partial` as final (two verify reds, the app resumed the download one step later); the fix polls through it and saves the download JSON and logcat on a real failure. It runs its own `verify-task -SweepParts features-routes -Checks` into `out/w57/T489/verify`; then one Haiku verifier on the Checks and that summary, merge.
- **Known on this PC:** features-routes peaks at 11.5 to 12.1 GB private against the 12 GB memory guard; the sweep's retry passes (T480's verify). The montblanc pack pair is absent here: T479, T485 and T480 did their walks on rainier.
- **Cleanup done** for T478, T479, T485, T480 and `budget-dorje-pc`. `dystopo-wt/T476` is still held by an unnamed process (exit 4 twice): retry after a reboot, then `git branch -d task/T476`. Held branches `T402`, `T412`. No hold on `main`. Live viewer on 8765 (PID in `out/coordinator-pids.txt`).

## Next

1. **First in a fresh session:** `git branch -r --list 'origin/task/*'` and the worktrees; if T489 is pushed with `out/w57/T489/implementer-report.md` [no-check: written by the implementer], a Haiku verifier reads its verify summary and reruns the Checks, then merge (`merge-log.py T489`).
2. The wave's close (`wave` skill, Close): README status; the closing sweep (`sweep` skill; `tools/sweep-known.json`; exit 3 means tool reds only, a counted rerun; features-routes may need its retry at the memory guard); `tools/startup-judged.json`; release (`release` skill); costs per task (`tools/agent-cost.py`); the wave record chore; brainstorm offer; update from the base.
   **Wave 58 is planned by a peer session (D58, draft `out/w58/plan-draft.md` [no-check: on this PC only]);** it keeps off `docs/TASKS.md` until the wave-57 record commit lands and waits for the sweep. Message D58 at the close: the closing sweep's a11y JSON path; the revised per-task figure (wave 57's agents: about 7.3M fresh tokens over 17 tasks, five lower bounds); the record commit's sha; when `hold/main` is cleared.
3. Next wave's plan (D58's now): the startup disk-read fix (owner: next wave, in the board's queue), "After T486", ADR 0083's passes 0a and 1, the features-routes memory ceiling (raise the guard or split the part), the follow-ups in wave 57's Status lines.
4. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome (held) and a pointer to 0083.
5. Later: a leftover stash entry `adr0083` holds content committed in 5ac3b110 (the owner's to drop); on the first PC the chores in the handoff at d0d3487a (Next 6) and wave 54's costs; a chore for `test-hooks.js`'s ceiling and `verify-task.ps1`'s default `-Out`.

## For the owner

- **After the next release:** the compact route card and folded column (T479), Fit folding an expanded card at large text and the readout hiding while you plan at rest (T485), "Avoids US 12 (closed to bikes here)" on bike and foot routes (T480), the "Routes: …" and Background work lines (T478), the pressure warning (T477).
- **Strings to adjust:** T471's, T443d's, T473's, T477's, T478's, T479's and T480's, in their log entries and merge commits (2026-12-08 to 2026-12-13).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (next wave), `docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`, `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`, `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
