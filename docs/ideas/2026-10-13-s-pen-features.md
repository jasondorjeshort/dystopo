---
date: 2026-10-13
kind: feature
related: [2026-12-07-draw-a-line-freehand-with-the-pen.md, 2026-12-07-tap-a-point-to-read-its-slope.md]
---

# S Pen features (niche)

Eventually, give the Samsung S Pen some useful behaviour. The owner has one; this is a niche idea
for later, not a priority.

## Open

- Candidates to brainstorm: hover to preview a feature's name and elevation, button-and-tap to
  drop a waypoint, draw a route or an area directly on the map, air actions (remote button for
  next instruction or recentre), handwriting into the search box.
- What the platform offers without a proprietary SDK: stylus hover and button events are in the
  standard Android input API; the Samsung SDK is proprietary, so check its licence against the
  project's rule on dependencies before considering it (`.claude/rules/dependencies-and-sources.md`).
- Testing: the emulator can inject stylus events; hover cannot be checked on a real pen from here.

Came up again: 2026-12-07, the owner (claude-opus-5-5), asking in chat how S Pen integration would work: drawn routes, or pen input as "slightly different forms of a click".

Plan: (the owner, 2026-12-14: hover preview, button-tap waypoint and the remote button all wanted; "I think we'll
need to allow samsung and google proprietary libraries, unfortunately. No other way around it?"; then "Survey first")
two steps. (1) One read-only survey agent (`brief` skill, `benchmark.md`) before any build: whether the pen's remote
button reaches an app through manifest metadata and key events alone, with no Samsung SDK jar, and what Samsung's terms
say; a finding in `docs/findings/`. No change to the licence rule unless the survey finds no other way, and then a
`proposal` before an ADR. (2) One Opus-class implementer, the phone only, standard `MotionEvent` stylus input in
`app/MapLayout.kt` (no library): hover shows a small card with the point's elevation, slope and feature name, which
follows the pen and clears on hover exit; pen-button plus tap drops a waypoint at that point. The remote button joins
this pass only if the survey's route needs no dependency, otherwise it gets its own Question. Shares the stylus
detection with the freehand pass (`2026-12-07-draw-a-line-freehand-with-the-pen.md`), whichever lands first. Verify:
the emulator's injected stylus hover and button events through a debug route, with screenshots; unit tests for any
`shared` reader. Hover on the real pen is the owner's check. Out of scope: handwriting, Google libraries.
