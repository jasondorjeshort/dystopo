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
- **two-maps, step by step (T486, 2026-12-11):** traced on this PC from a fresh boot under each GPU mode (the table in
  `2026-11-05-emulator-private-bytes-grow-per-cold-launch.md`). No one step grows it: every collector does, under
  `host` 0.3 to 1.3 GB each, from 4.70 to a peak of 13.38 GB (+8.7) in 1076 s, so the sweep's 12 GB limit stops a
  fresh-boot run near `t368`; under `angle_indirect` and `swiftshader_indirect` 0.24 to 0.99 GB each, to 10.8 GB (+6.1).
  The part starts the app's process 18 times; the growth follows the starts, and two collectors with no start still
  grew (`rows-off` +0.46, `t354` +0.89 under `host`), so drawing new places adds to it. The largest under `host`:
  `rows-on` +1.31, `t341` +1.07 (three starts), `t342` +0.92, `t354` +0.89; `t359` (about 400 s) peaked at 13.38 GB
  and gave 1 GB back. The PC kept over 11.5 GB of RAM free in every mode (13.4 GB under `host`).

## Next

Done: T454 (a9fe45d4, 2026-12-05): the sweep restores the two-maps fixture before the part and after it whatever its
exit (`two-maps/restore.json`), `table.json` `memory` traces the emulator per collector, and `startup` reads a budget per
PC by a machine label, skipping with its reason for at most two closes (`tools/startup-judged.json`). T467 (a12c9d7a):
the two-maps red from a download's `inPacks` and the Panorama's sources. What remains open:

- This PC's own startup budget is unset: `tools/startup-judged.json` notes that wave 57's close is red here until it
  exists; the owner decides whether this PC runs closing sweeps at all.
- Two-maps still outgrows the sweep's 12 GB limit on this PC from a fresh boot (T486: every collector grows; above).
  How it is kept under the limit (a reboot between collectors, a split, or a stop on the PC's free RAM instead) is the
  board's entry "After T486" (Queued for later waves).
- The system ANR dialog ("Messages isn't responding") that cost two features steps once: dismiss it in the part or note
  it as noise.
