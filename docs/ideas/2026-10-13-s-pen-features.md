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
New: 2026-12-07, the owner (claude-opus-5-5): the pen as its own kind of click beside the finger (pen tap, tap with the side button held, hover), all from the standard Android tool type, button state and hover events; the drawn-route half is now the freehand line idea `2026-12-07-draw-a-line-freehand-with-the-pen.md`.

Question: keep this at rest, or pick one behaviour? Nothing here is anchored to a screen yet, hover cannot be checked on a real pen from here, and the vendor SDK is proprietary. Recommendation: if you want it parked, write a `Waits:` with your trigger; if you want one thing, hover to show a feature's name and elevation through the standard Android stylus hover events, which needs no SDK and fits one pass.
Answer: one behaviour, possibly drawing a route; not necessarily for the next wave (owner, 2026-10-29).
2026-10-29: drawing a route means a stylus stroke on the map turned into a route. The route editor of T60 (via points, dragging the line) and `RouteSession` are the anchors; whether the stroke snaps to trails or stays as drawn (a crow-like leg) is the task's first question, and it uses the standard Android stylus input, no vendor SDK.
