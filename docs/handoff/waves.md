# Waves

Updated: 2026-12-13, at commit 11fba572, by the main session in the main checkout (before a PC restart)
Summary: active; the waves of the board, `docs/TASKS.md`; wave 57 closing (T489 to verify and merge, then the sweep)
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB, two Gradle-using agents at once since 2026-12-12), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (## Wave 57; T489 at its end), the last closed wave's record `docs/tasks/wave-56.md`.

## Now

- **Wave 57: all seventeen planned tasks merged** (last T480 at dccb24d8), plus this PC's launch budget (e7a6b724).
- **T489 pushed, not verified** (branch `task/T489` at bdc84fb6, worktrees `dystopo-wt/T489` and `dystopo-wt/T489-verify`, AVD `dystopo35-T489`). Its implementer ran `verify-task -SweepParts features-routes -Checks`; attempt 1 (kept in `out/w57/T489/verify-attempt1/` [no-check: on this PC only]): check green (8250 tests), features-routes **green** in 2327 s (`failed: none`), the Checks green, then `guard` red: the emulator reached 12.0 GB private against the 12 GB guard (the known features-routes memory ceiling, not T489's code). Attempt 2 (`out/w57/T489/verify` [no-check: on this PC only]): guard ok (8.2 GB), T489's poll passed (done 2371 of 2406), but `route-build-notified` failed later on T473's assertion that the notification's "Building routes: N of M pieces" rises: `[0, 1, 0, 3, 4, ...]`, a dip to 0. Implementer report: `out/w57/T489/implementer-report.md` [no-check: on this PC only]; the agent is done, nothing running.
- **Known on this PC:** features-routes peaks at 11.5 to 12.1 GB private against the 12 GB guard. The montblanc pack pair is absent here.
- Cleanup pending: `dystopo-wt/T476` held by an unnamed process (retry after this reboot, then `git branch -d task/T476`). Held branches `T402`, `T412`. No hold on `main`.

## Next

1. **T489:** a Haiku verifier (one, on the Checks) reads `out/w57/T489/verify-attempt1/verify-summary.txt` and `judge-input.md`, reruns `python -I tools/test_android_ui.py` in the T489 worktree, reads the diff (Owns: `tools/android-ui.py`, `tools/test_android_ui.py`), and judges the guard red as the known memory ceiling. The count dip is **not a missed read**: `_rb_watch` appends a count only when a notification's text matches "Building routes: N of M pieces", so a real "0 of M" was on screen after "1 of M" (read 2026-12-13). Either two notifications carried the line at once (the watch interleaves every matching note), or the app restarted the build. Merge T489 on attempt 1 (the dip is T473's check, passed in attempt 1); a Sonnet chore reads attempt 2's saved notes and logcat to tell which, then a finding and, for the closing sweep, a `tools/sweep-known.json` entry if it can recur. The merge body is the commit message in `out/w57/T489/msg.txt` plus the attempt-1 results; `merge-log.py T489`. Cleanup: both worktrees, the branch, the AVD.
2. The wave's close (`wave` skill, Close): README status; the closing sweep under `hold/main` (`sweep` skill; `tools/sweep-known.json`; exit 3 means tool reds only, a counted rerun; features-routes may need its retry at the memory guard); `tools/startup-judged.json`; release v0.1.57-alpha (`release` skill); the wave record chore; brainstorm offer; the update from the base (nine base commits, ADR 0039 git-guard work, `389844ab..7ffada30`, read 2026-12-13) after the release.
3. **Costs (read 2026-12-13, `agent-cost.py`):** wave 57's agents took about 7.3M fresh tokens over 17 tasks (about 0.43M a task; T473, T474, T475, T482 and T486 lower bounds; three cleanup chores counted under two tasks each); the 7-day meter went 1 to 58 over the wave (other work shared it). Revise the per-task figure from the token sums at the close.
4. **Wave 58 is planned by a peer session (D58, draft `out/w58/plan-draft.md` [no-check: on this PC only]):** the Panorama camera passes, the startup disk read and the look-down flights/sun fix. D58 keeps off `docs/TASKS.md` until the wave-57 record commit lands, and waits for the sweep. Message D58 at the close: the closing sweep's a11y JSON path; the revised per-task figure; the record commit's sha; when `hold/main` is cleared.
5. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome (held) and a pointer to 0083.
6. Later: a leftover stash entry `adr0083` (the owner's to drop); on the first PC the chores in the handoff at d0d3487a (Next 6) and wave 54's costs; a chore for `test-hooks.js`'s ceiling and `verify-task.ps1`'s default `-Out`.

## For the owner

- **After the next release:** the compact route card and folded column (T479), Fit folding an expanded card at large text and the readout hiding while you plan at rest (T485), "Avoids US 12 (closed to bikes here)" on bike and foot routes (T480), the "Routes: …" and Background work lines (T478), the pressure warning (T477).
- **Strings to adjust:** T471's, T443d's, T473's, T477's, T478's, T479's and T480's, in their log entries and merge commits (2026-12-08 to 2026-12-13).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (wave 58), `docs/findings/2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`, `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`, `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md`.
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
