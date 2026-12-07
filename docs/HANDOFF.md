# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-07, after v0.1.55-alpha was published, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill (Close the wave), the board `docs/TASKS.md` (wave 55), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **v0.1.55-alpha is published** (2026-12-07 18:01 UTC, pre-release, read back; tag on 7bf0c8a0). The gate rerun after T467 and the draft check were red outside the known `sky-agree`; the owner ruled `a11y`, `network`, `features` sync and `upgrade` create-data by hand as load and emulator faults (log entry of 2026-12-07, wave 55's close). The hold on `main` is cleared and the 7-day grant deleted.
- **The 7-day meter is at the hold** (97%, resets 2026-12-10; no 5-hour meter shown): no new agents without the owner's grant; merges and own doc edits go on.
- **The wave 56 session works in the `dystopo` clone on this PC**: its local commits (a7c22421, e2198c07: the wave 56 plan, T468 to T470) can push now; never merge, rebase or reset that clone's `main`. Its worktree `dystopo-wt/w55-gate` (detached at 7bf0c8a0) holds the gate and draft sweep folders [no-check: gitignored].
- Live task branches: the older held `T402` and `T412`; `task/T467` with its worktree `dystopo-wt/T467` awaits the cleanup chore.

- **Wave 56 is planned, not launched** (the first PC's session, 2026-12-06): `docs/TASKS.md` › Wave 56 (T468, T469, T470); its critic after the reset; T470 waits for T443d.

## Next

1. Wave 55's close, once agents can run (reset or a grant): the cleanup chore (Haiku): `task/T467` (merged), the worktrees `dystopo-wt/T467`, `dystopo-wt/w55-gate` and the stray `dystopo-wt/T442`; then Close steps 4 to 7 of the `wave` skill: costs by `agent-cost.py` into the allowance sentence, the wave record chore, the brainstorm offer, the base update check.
2. Emulator lane after the reset: T443e, T444c, then round 2's series to the cut line after T445; cut T458 first. Wave 56's plan is the other session's.
3. A finding for this day's emulator faults: the emulator's network to the host's LAN address failed in `network` (gate) and `features` sync (draft); `a11y` ran into its 1800 s ceiling; a "Bluetooth keeps stopping" dialog in `upgrade`. Add to the closing-sweep finding: two-maps peaks about 14 GB (pass `-EmuLimitGB 16`), `sweep.ps1` does not copy `rainier-dem-small.pmtiles` into a worktree, the Mont Blanc drive fixture missing.
4. Triage (the scan): ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
5. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice; a long drive from inside a large area. Tell me what you see. Still open: v0.1.54's Main roads only and search in a place browsed but not downloaded.
- **A grant or the reset (2026-12-10)** for the close's chores above.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 57's close: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (red again at v0.1.55).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
