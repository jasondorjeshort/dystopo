# Handoff

Coordinator state. Subagents follow their brief, not this file. Format from the Hatchery base.
Updated: 2026-12-05, after 8856cd3f, by the main session in the second PC's clone `dystopo 2` [no-check: a sibling folder]
Resume: this file, `docs/reference/machines.md` (The second PC), the `wave` skill, the board `docs/TASKS.md` (wave 55, "The second half, re-planned 2026-12-05" and its two rounds), the last closed wave's record `docs/tasks/wave-54.md`.

## Now

- **This clone's session coordinates wave 55** (the owner, 2026-12-05). A chores session in the main checkout also pushes the board and handoff, so run `main-news.sh` before every merge. Account: the owner's. The 7-day meter read 43% at planning; no 5-hour meter is shown.
- **Merged today:** T450 (12c29e1b) and T446b (f7b3e458), both logged and cleaned up. Round 1 of the second half passed its critic as "launch after edits". All objections are answered in the entries and in the 2026-12-05 amendments to ADRs 0049, 0057, 0060 and 0079. Round 2 is written (5e367a89) and has not had its critic.
- **In flight** (Opus implementers, pure lane; scratch in `out/wave55/` [no-check: gitignored]):
  - T444h: worktree `dystopo-wt/T444h`; no branch pushed, no report yet.
  - T443g: `origin/task/T443g` at 10e60450; running its Checks, no report yet.
  - T454c: pushed at 24145994 (no Gradle; `test_sweep_parts.py` 27 OK). Waits for a Haiku verifier.
- **Width on this PC** (the owner): at most two agents that use Gradle, and one of them always has no emulator. Verifiers and chores count. The live viewer on 8765 is not running.

## Next

1. A Haiku verifier for T454c now (no Gradle). As T444h and T443g report, a Haiku verifier for each (`-Checks`, no emulator), then the merge sequence.
2. The round-2 critic (the most capable model). It reads round 2's entries plus round 1's rewritten T443b, T443j, T443e, T444c, T454 and T454b. Then launch in the paragraph's order:
   - Pure lane: T455; T443h after T444h; the v0.1.54 debug APK chore; T443i; T456.
   - Emulator lane: T454b, T454, T443b, and the rest in order.
   - T459's proposal runs beside both lanes.
3. A Haiku chore starts the live server from the main checkout when a Gradle slot is free.
4. Triage (the scan): the ADR predictions due since 2026-12-01 (ADR 0043, ADR 0048 twice, ADR 0052) and the two review points of the context trim (6338df01).
5. On the first PC, when the owner is back there: the chores in `git show d0d3487a:docs/HANDOFF.md` (Next 6), and wave 54's per-task costs from `tools/agent-cost.py`, written into `docs/tasks/wave-54.md`.

## Waiting on user

- **v0.1.54-alpha on your phone:** a long drive between two downloaded areas, Main roads only in the picker, and search in a place you browsed but never downloaded. Tell me what you see.
- **This PC's startup budget** (a chore from T454) needs the PC otherwise idle for about an hour. It must run before the second skipped closing sweep, so say when. Still open: the tile-host letter, the flight's diagnostic report, v0.1.48 to v0.1.53 on the phone, wireless adb.

## Open findings

- New 2026-12-05 (T454, T454b and T455 answer them):
  - `docs/findings/2026-12-05-closing-sweep-on-the-second-pc.md`
  - `docs/findings/2026-12-05-peaks-tiles-window-reaches-past-its-seeded-tiles.md`
  - `docs/findings/2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`
  - `docs/findings/2026-12-05-range-cache-kept-pre-republish-blocks-after-t269.md`
- Also open: `docs/findings/2026-11-08-airport-gate-walking-routing.md`, and the `open` rows of `docs/findings/README.md`. The cold-start updater finding (2026-12-02) is fixed by T440 and waits to be marked resolved.
