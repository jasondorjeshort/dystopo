# Waves

Updated: 2026-12-13, at commit 9c579570, by the main session in the main checkout
Summary: active; the waves of the board, `docs/TASKS.md`; wave 57 closing: v0.1.57-alpha tagged, its draft being checked
Resume: `docs/reference/machines.md` (the second PC, label `dorje-pc`, 48 GB; its JDK is `C:\Program Files\Java\jdk-21`, never the first PC's path), the `wave`, `brief`, `sweep` and `release` skills, the board `docs/TASKS.md` (## Wave 57; T490 at its end), the last closed wave's record `docs/tasks/wave-56.md`.

## Now

- **Wave 57: all tasks merged**, the last T490 (1f1eeed9): the closing sweep's two stale steps (device-tour's strip check after T485, features-sky's Settings row bound after T470).
- **The gate:** closing sweep `out/sweep-20261213-w57` red (device-tour, features-sky, network, update; diff a tool red); counted rerun after T490 `out/sweep-20261213-w57-rerunA` read device-tour flaked, features-sky known-red, network and update red again. Both passed alone at 1f1eeed9 (`out/inv-w57-net`, `out/inv-w57-bg`); the owner ruled them green by hand ("Release now", 2026-12-13); the finding is `docs/findings/2026-12-13-network-and-update-red-only-inside-a-full-sweep.md`. [no-check: sweep folders are on this PC only]
- **v0.1.57-alpha tagged** on 9c579570 (the changelog cut); `hold/main` stands for the release. A Haiku agent watches `release.yml`, checks the draft (certificate `47:31:38:10...`, version, `SHA256SUMS.txt`) and runs `sweep.ps1 -FromDraft` into `out/sweep-20261213-rel57` [no-check: not yet written]. No changes sheet this release: `tools/sweep-diff.py` times out loading a page of 279 changed and 57 added pairs (30 s `page.goto`); the notes take the no-sheet line.
- Account: the owner's; the 7-day meter read 62 at T490's launch (hold 97).

## Next

1. **When the draft agent reports green:** the notes (`release` skill step 4: `tools/release-notes.py v0.1.57-alpha --sweep out/sweep-20261213-w57`, the no-sheet line, the known limits: the sky-agree spread, the network/update red finding), `gh release edit ... --draft=false`, `gh release view`; then clear `hold/main`, the README status line, the release in the planning log. Red: read it before anything else.
2. **Costs:** `python -I tools/agent-cost.py T489` and `T490` (the wave's other 17 tasks: about 7.3M fresh tokens, 0.43M a task, read 2026-12-13); the meter at the close in the allowance sentence; revise the per-task figure in the `wave` skill from the token sums.
3. **The wave record chore** (Haiku; `docs/tasks/README.md` recipe), then commit the board, the record and the index.
4. **Message D58** (the peer session planning wave 58, draft `out/w58/plan-draft.md` [no-check: on this PC only]): the a11y JSON `out/sweep-20261213-w57/a11y.json` [no-check: on this PC only] (116 screens, green), the per-task figure, the record commit's sha, `hold/main` cleared. Two queued items for wave 58 are on the board: the network/update bisect and the sweep-diff page timeout.
5. The brainstorm offer (`brainstorm` skill), then the update from the base (nine base commits `389844ab..7ffada30`, read 2026-12-13; `update-from-hatchery` on `task/hatchery-<sha7>`).
6. Triage (the scan): an ADR prediction dated 2026-12-01 still has no Outcome; ADR 0064's last prediction is due an outcome and a pointer to 0083.
7. Later: the SyntaxWarning at `tools/android-ui.py` about line 7552 (an invalid escape `\)`); the stash entry `adr0083` (the owner's to drop); the first PC's chores in the handoff at d0d3487a (Next 6).

## For the owner

- **After this release:** the compact route card and folded column (T479), Fit folding an expanded card and the readout hiding while you plan at rest (T485), "Avoids US 12 (closed to bikes here)" (T480), Settings as a screen from a gear on every view (T470), the "Routes: …" and Background work lines (T478), the pressure warning (T477).
- **Strings to adjust:** T470's, T471's, T443d's, T473's, T477's, T478's, T479's and T480's, in their log entries and merge commits (2026-12-08 to 2026-12-13).
- **Idea Questions:** `node .claude/hooks/queue-list.js ideas`, rows marked `question`. The slow-releases idea has your `New:` line on how much the release tests (triage reads it).

## Open findings

- `docs/findings/2026-12-13-network-and-update-red-only-inside-a-full-sweep.md` (wave 58's bisect), `docs/findings/2026-12-13-route-build-notification-count-dip.md` (a known-red entry until wave 58), `docs/findings/2026-12-13-startup-composition-disk-read-intermittent.md` (wave 58).
- The rest: `node .claude/hooks/queue-list.js findings --status open`.
