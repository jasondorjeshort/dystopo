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

Question: is the freehand route now this idea's "one behaviour" (it is its own file, `2026-12-07-draw-a-line-freehand-with-the-pen.md`, with a Plan), leaving this file for the pen as a second kind of click? Recommendation: yes; then this file rests under a `Waits: at rest` written from your word, and hover or button-tap come back only when you ask, since hover cannot be tested on a real pen from here. The earlier answer's route-snapping question is answered there too: the stroke stays as drawn (a crow-like leg), snapping is out of scope for that pass.
Answer: "Brainstorm this." (the owner, 2026-12-10)
