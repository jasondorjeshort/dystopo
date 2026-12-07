# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-07, after wave 55's close, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the board `docs/TASKS.md` (Wave 56, the carried map-data section), the last closed wave's record `docs/tasks/wave-55.md`.

## Now

- **Wave 55 is closed** (2026-12-07): v0.1.55-alpha published (tag on 7bf0c8a0); the record `docs/tasks/wave-55.md` with its close paragraph (26.4M fresh tokens over 30 tasks, 0.88M a task, the figure of 1.0 kept); its 17 unlaunched tasks stay on the board under "Map-data rework, carried from wave 55"; the base updated to Hatchery dc4c6389 (merge 98ffd5ba); the update's offer recorded (607543a5). No wave is open in this session.
- **Two sessions on this PC**: this one (wave 55's, now closed) and the planning session in the `dystopo` clone, which drew wave 56 (T468 to T471, not launched; its critic next) and plans the waves after it, the carried tasks included. Never merge, rebase or reset that clone's `main`.
- The 7-day meter read 13% after the close (resets 2026-12-10); no 5-hour meter shown.
- Live task branches: the older held `T402` and `T412`. The worktrees `dystopo-wt/T442` and `dystopo-wt/w55-gate` (and the local branch `task/T442`, merged) could not be removed: an unnamed process holds each folder (exit 4); retry after a restart [no-check: sibling folders].

## Next

1. Wave 56 is the planning session's to launch; this session coordinates only if the owner says so.
2. A finding for 2026-12-07's emulator faults: the emulator's network to the host's LAN address failed in `network` (gate) and `features` sync (draft); `a11y` ran into its 1800 s ceiling; a "Bluetooth keeps stopping" dialog in `upgrade`. Add to the closing-sweep finding: two-maps peaks about 14 GB (pass `-EmuLimitGB 16`), `sweep.ps1` does not copy `rainier-dem-small.pmtiles` into a worktree, the Mont Blanc drive fixture missing.
3. Triage (the scan): ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
4. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice; a long drive from inside a large area. Still open: v0.1.54's Main roads only and search in a place browsed but not downloaded.
- **For the base: 10 kept here.** The base's queue reads this checkout if it sits beside the base's workshop; if it does not, say "list this checkout" once.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 57's close: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (red again at v0.1.55).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
