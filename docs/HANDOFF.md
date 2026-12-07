# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-07, at commit 1c759121, by the main session in the second PC's clone `dystopo 2`, before a /clear, the gate rerun running [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill (A hold on main), the `sweep` and `release` skills, the board `docs/TASKS.md` (wave 55, T467, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** on the owner's account; the 7-day meter read 97% (the hold; resets 2026-12-10), no 5-hour meter shown. **A grant for the 7-day meter** (the owner, 2026-12-07: "Grant 7d until release"): `~/.claude/usage-gate-overrides/2026-12-07-dystopo-v0155-release.json`, until 2026-12-07 18:00 MST; delete it once the release is published.
- **The closing sweep was red** (`out/sweep-20261206-w55` in the `dystopo` clone, main 951484cb [no-check: gitignored]) in `features-sky` `sky-agree` (the known Flying spread, the values v0.1.54 shipped with; the owner: rule it known by hand again) and `two-maps`; T467 fixed two-maps (merged a12c9d7a, logged 1c759121; the owner chose "fix, then release"). **The gate's counted rerun runs** (a Sonnet agent, started about 01:30; a detached worktree `dystopo-wt/w55-gate` at 1c759121 of the `dystopo` clone, folder `out/sweep-20261207-w55-gate` there, 9 parts by `sweep-parts.py --range 951484cb..a12c9d7a`, `-EmuLimitGB 16`, about 3 h [no-check: gitignored]). Its report arrives as a message after the /clear.
- **A hold on `main` stands** (`hold/main` 91b8e7b0, set by this session for the release; clear, push, set again for this session's own pushes). **The wave 56 session works in the `dystopo` clone on this PC**: two local commits there (a7c22421, e2198c07: its wave 56 plan, T468 to T470) wait on the hold; never merge, rebase or reset that clone's `main`; agents work in worktrees.
- Live task branches: the older held `T402` and `T412`; `task/T467` with its worktree `dystopo-wt/T467` awaits the cleanup chore.

## Next

1. On the gate's report: green, or red only in `sky-agree` with the known values: the `release` skill, run by agents in a worktree at the tag (not the `dystopo` clone's `main`); cut the CHANGELOG under `## Unreleased` as 0860fe64 did, tag `v0.1.55-alpha`; the notes from the closing sweep (`changes.png`) and name T467, T465's long-drive fix, whole cells, the ledger and its first build, the cap's count across a resume, sky-agree as a known limit. Red elsewhere: ask the owner. Clear the hold and delete the grant when published or abandoned; then `tools/startup-judged.json` `lastClose` 55 (startup skipped, `judged` unchanged).
2. Cleanup chore (Haiku): `task/T467` (merged), the worktrees `dystopo-wt/T467`, `dystopo-wt/w55-gate` and the stray `dystopo-wt/T442`.
3. Emulator lane after the reset (2026-12-10; no allowance left): T443e, T444c, then round 2's series to the cut line after T445; cut T458 first. Wave 56's plan is the other session's.
4. Known on this PC: two-maps peaks about 14 GB, so sweeps here pass `-EmuLimitGB 16`; `sweep.ps1` does not copy `rainier-dem-small.pmtiles` into a worktree; a verify worktree's `upgrade` and `update` fail on the release key; `features` on a kept AVD fails four steps when a second pack covers Paradise; add to the closing-sweep finding.
5. Triage (the scan): ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
6. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.54-alpha on your phone:** Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 57's close: say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (red again in wave 55's closing sweep).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
