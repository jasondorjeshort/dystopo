---
date: 2026-12-05
status: open
area: tools / sweep.ps1 on the second PC: startup budget, two-maps memory and restore
---

# A closing sweep on the second PC: startup can't meet its budget, and two-maps outgrows the guard and leaves its fixture behind

## Question

Wave 54's closing sweep ran on the second PC (48 GB) after the coordinator session on the first PC died:
`out/sweep-20261204-w54`, main 329672e2, 217 min (about double the usual), red in tour, startup, two-maps, features
and features-sky. Which reds belong to the machine?

## What was tried

The full sweep, a read-only classification of every red part, then counted reruns: `-Only tour,features,features-sky`
(`-rerunA`), `-Only two-maps -EmuLimitGB 14` (`-rerunB`) and `-Only features` (`-rerunC`), each `-RerunOf` the first.

## Result

- **startup:** every red median is 1.4 to 1.65 times the green references (T306's medians in
  `tools/launch-budget.json`, and the wave 51 sweep's first frame 3,529 ms and fully loaded 5,289 ms); here first
  frame 5,285 ms and fully loaded 11,078 ms (all nine launches between 10.7 and 13.7 s). The stages not red are 1.2
  to 1.3 times slower. No undeclared StrictMode kind. The budget was set on the first PC; it can't pass here and must
  not be re-set from these numbers. Ruled machine by hand at the v0.1.54 close.
- **two-maps:** the emulator's private bytes grow steadily over the part, from about 4.6 GB to the guard's limit:
  stopped twice at 12 GB in the first run; with `-EmuLimitGB 14`, stopped at 14.1 GB and passed on its retry
  (peak 13.98 GB). There is no per-step memory trace to blame a step.
- **two-maps leaves its fixture after a stop:** `tools/two-maps-part.py` calls `fx.restore` only at its end (about
  line 283), and the sweep kills the part's process by PID at a guard stop. The debug build kept `rainier-wide`
  and `rainier-fine` in its packs and the real maps aside, so later parts on the same emulator read the fixture:
  `features` (search-tiles, area-routes, roads-row, long-route) and `features-sky` (peaks-tiles, viewshed,
  peaks-online) all reported `pack: rainier-wide`. On a fresh emulator those steps were green, except the two
  with findings of their own (`2026-12-05-peaks-tiles-window-reaches-past-its-seeded-tiles.md`,
  `2026-12-05-sky-agree-flying-spread-over-tolerance-at-one-zoom.md`).
- **features in `-rerunA`:** two steps lost to an Android system dialog ("Messages isn't responding") over the map;
  `-rerunC` was green in all 24 steps.
- **tour:** a stale range-cache cell (`2026-12-05-range-cache-kept-pre-republish-blocks-after-t269.md`).
- **T454 (2026-12-05):** the sweep restores the two-maps fixture before the part and after it whatever its exit
  (`two-maps/restore.json`), `table.json` `memory` traces the emulator per collector, and `startup` reads a budget per
  PC by a machine label (this PC: `second`), skipping with its reason for at most two closes (`tools/startup-judged.json`);
  this PC's budget itself is still to be set.

## Next

- `sweep.ps1` (or `two-maps-part.py`) restores the two-maps fixture after a stop or a timeout, before the next part.
- The second PC either gets its own startup budget, or skips `startup` with a reason in `summary.json`; the owner
  decides whether this PC runs closing sweeps at all.
- Where two-maps' memory goes (a per-step private-bytes line in the part).
