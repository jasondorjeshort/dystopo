# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-07, after wave 56's re-plan, by the main session in the main checkout (the planning session; wave 55 was closed from the second clone)
Resume: this file, `docs/reference/machines.md`, the `wave` and `brief` skills, the board `docs/TASKS.md` (Wave 56, Queued for later waves, the carried map-data section), the last closed wave's record `docs/tasks/wave-55.md`.

## Now

- **Wave 56 is planned, reviewed and not launched.** The owner, 2026-12-07: "Hold off implementation for next session." It is a second map-focused release: T468, T469, T471, T472 (long routes inside one held area, from the owner's v0.1.55 report), and the store lane T444c, T443c, T443d. Two Fable critics ran (`launch after edits` both); every objection is answered in the entries and the wave paragraph. About 15.5 of allowance.
- **Queued for later waves** (a new board section): T470, Settings as a screen (high); wildfire, smoke and weather, a first pass (medium-high, no longer earmarked for wave 57).
- The 7-day meter read 13% (resets 2026-12-10); no 5-hour meter shown. Wave 55 is closed (v0.1.55-alpha published); the second clone's session needs nothing from this one.
- Live task branches: the older held `T402` and `T412`. The worktrees `dystopo-wt/T442` and `dystopo-wt/w55-gate` could not be removed (an unnamed process holds each; exit 4); retry after a restart [no-check: sibling folders].

## Next

1. Launch wave 56 by the board's order, one Gradle-using agent at a time: a chore builds the v0.1.55 debug APK from tag `v0.1.55-alpha` (T444c's downgrade run); T468 and T472 first (Opus implementers, `brief` skill); then T469, T471; the store lane T444c, T443c, T443d in series. Re-read each entry's line references against `main` in its brief.
2. At T472's merge: update `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md`; ask the owner to retry the long bike route in their large area.
3. A finding for 2026-12-07's emulator faults (from the wave 55 close): the emulator's network to the host's LAN address failed in `network` and `features` sync; `a11y` hit its 1800 s ceiling; a "Bluetooth keeps stopping" dialog in `upgrade`; two-maps peaks about 14 GB (pass `-EmuLimitGB 16`); `sweep.ps1` does not copy `rainier-dem-small.pmtiles` into a worktree; the Mont Blanc drive fixture is missing.
4. Triage (the scan): ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01). Ten idea files from today's brainstorm are untriaged.
5. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice. Still open: v0.1.54's Main roads only, and search in a place browsed but not downloaded. (Long routes in a large area: answered, fails; T472.)
- **For the base: 10 kept here.** The base's queue reads this checkout if it sits beside the base's workshop; if it does not, say "list this checkout" once.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 56's close: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (T472 fixes its core).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (red again at v0.1.55).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
