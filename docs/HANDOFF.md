# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-07, wave 56 launched, by the main session in the main checkout
Resume: this file, `docs/reference/machines.md`, the `wave` and `brief` skills, the board `docs/TASKS.md` (Wave 56, Queued for later waves, the carried map-data section), the last closed wave's record `docs/tasks/wave-55.md`.

## Now

- **Wave 56 launched 2026-12-07** (the owner: "Lets execute wave 56"), one Gradle agent at a time on this 48 GB PC: the v0.1.55 debug APK is at `out/apk/dystopo-v0.1.55-alpha-debug.apk` (chore done; live viewer on 8765 restarted, PID in `out/coordinator-pids.txt`); T468's implementer runs in `dystopo-wt/T468`. It is a second map-focused release: T468, T469, T471, T472 (long routes inside one held area, from the owner's v0.1.55 report), and the store lane T444c, T443c, T443d. Two Fable critics ran (`launch after edits` both); every objection is answered in the entries and the wave paragraph. About 15.5 of allowance.
- **Queued for later waves** (a new board section): T470, Settings as a screen (high); wildfire, smoke and weather, a first pass (medium-high, no longer earmarked for wave 57).
- The 7-day meter read 13% (resets 2026-12-10); no 5-hour meter shown. Wave 55 is closed (v0.1.55-alpha published); the second clone's session needs nothing from this one.
- Live task branches: the older held `T402` and `T412` (origin pruned 2026-12-07). Two worktrees still stuck (Next 4).

## Next

1. Run wave 56 in series, one Gradle-using agent at a time (implementer, verifier, merge, next): T468 (running), T472, T469, T471, then the store lane T444c, T443c, T443d. Re-read each entry's line references against `main` in its brief.
2. At T472's merge: update `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md`; ask the owner to retry the long bike route in their large area.
3. Pre-wave chores done 2026-12-07: findings `docs/findings/2026-12-07-emulator-faults-at-the-wave-55-close-sweep.md` and `docs/findings/2026-12-07-tilecache-await-ready-test-times-out-under-load.md` (cfcd3331); triage of 79 ideas and the ADR scan (7f928677: 37 Plans, 42 owner Questions, six scan chores). The triage's nine brainstorm candidates were not filed.
4. After the next restart of this PC: re-run `worktree-remove.ps1` on `dystopo-wt/T442` and `w55-gate` (exit 4, holder unnamed), then `branch -d task/T442`; the empty `dystopo-wt/T223` and the loose scratch files at `dystopo-wt/`'s top can go [no-check: sibling folders].
5. Later: on the first PC the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6) and wave 54's costs.

## Waiting on user

- **v0.1.55-alpha on your phone:** an area download interrupted (kill the app, airplane mode) resumes with nothing fetched twice. Still open: v0.1.54's Main roads only, and search in a place browsed but not downloaded. (Long routes in a large area: answered, fails; T472.)
- **44 idea Questions** (42 from the 2026-12-07 triage): `node .claude/hooks/queue-list.js ideas`, rows marked `question`; fill in `Answer:` when you like, none blocks wave 56.
- **For the base: 10 kept here.** The base's queue reads this checkout if it sits beside the base's workshop; if it does not, say "list this checkout" once.
- **This PC's startup budget** (a chore, `dorje-pc`) needs the PC otherwise idle for about an hour before wave 56's close: say when. Still open: the tile-host letter, the flight's diagnostic report, wireless adb.

## Open findings

- `docs/findings/2026-10-26-routing-graph-build-runs-out-of-memory-on-the-phone.md` (T472 fixes its core).
- `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md` (resolve once this PC is budgeted) and `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md` (red again at v0.1.55).
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
