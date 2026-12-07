# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-06, at commit 78792d19, by the main session in the second PC's clone `dystopo 2`, T467 running before the v0.1.55 release [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill (A hold on main), the `sweep` and `release` skills, the board `docs/TASKS.md` (wave 55, T467, "The second half, re-planned 2026-12-05" and its Round 2 paragraph), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** on the owner's account; the 7-day meter read 89% (hold 97, resets 2026-12-10), no 5-hour meter shown. The wave 56 session (the first PC) may also push `main`: run `main-news.sh` before every merge.
- **The closing sweep was red** (`out/sweep-20261206-w55` in the `dystopo` clone, main 951484cb, 210 min [no-check: gitignored]): `features-sky` `sky-agree` (the known Flying spread, the same values v0.1.54 shipped with; the owner: rule it known by hand again) and `two-maps`. The counted rerun (`-rerunA`, `-EmuLimitGB 16`, peak 12.2 GB, no guard stop) is red on two product checks: `T356:download-skip` (`inPacks` 0) and `T340:same-source` (the Panorama names the map viewed earlier). The owner chose "fix, then release" tonight.
- **T467 runs** (an Opus implementer, brief `out/wave55/T467-implementer-brief.md` here [no-check: gitignored], worktree `dystopo-wt/T467` of the `dystopo` clone, emulator console 5650, sweep ports base 8970). **A hold on `main` stands** (`hold/main` cfba1ef2, set by this session for the release; clear, push, set again for this session's own pushes).
- Merged this session: through T443j (ec09166a). Live task branches: the older held `T402` and `T412`, and `T467`.

## Next

1. On T467's report: a Sonnet verifier (`-Only two-maps` again on a fresh emulator, `check`), merge, then the gate's counted rerun per the `wave` skill (Close, step 3: `sweep-parts.py --range 951484cb..<main after T467> --red two-maps,features-sky --rerun-of out/sweep-20261206-w55`); green with sky-agree ruled known by hand: the `release` skill from the `dystopo` clone, tag `v0.1.55-alpha` (cut the CHANGELOG under `## Unreleased` as 0860fe64 did; `-Prev` for notes: this sweep). Clear the hold when published or abandoned, then `tools/startup-judged.json` `lastClose` 55 (startup skipped, `judged` unchanged).
2. Emulator lane after the release: T443e (brief to rebuild from the `brief` skill), T444c, then round 2's series to the cut line after T445. Two Gradle agents, one always without an emulator; `-Out` on every `verify-task.ps1` run.
3. The allowance: 89 of 97 leaves about six tasks before the reset (1.0 a task); cut T458 first.
4. Known on this PC, not yet fixed: a verify worktree's `upgrade` and `update` fail on the release APK's signing key; `features` on a kept AVD fails four steps when a second pack covers Paradise; two-maps' emulator peaked 14.1 GB in the closing sweep, 12.2 GB in the rerun; add to the closing-sweep finding.
5. Triage (the scan): ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
6. Later: a finding for `TileCacheTest > awaitReadyDoesNotTimeOutWhileTheWalkIsHeld`; on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs; the stray worktree `dystopo-wt/T442`.

## Waiting on user

- **v0.1.54-alpha on your phone:** Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 57's close: say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (red again in wave 55's closing sweep).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
