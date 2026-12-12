---
date: 2026-12-02
kind: feature
related: []
---

# A Show toggle for the terrain in the Horizon view and Panorama

The owner, 2026-12-02: "'Show' (layers) on pano and horizon mode might include terrain itself as toggleable. This has to be a significant portion of the expense ... Though of course the view may be pretty useless without them and it means skipping hidden checks."

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: `HorizonLayer` has Satellites, Peaks, Towns, Sun and Flights; ADR 0068 gives the one-show-key-per-view pattern. The horizon sweep is still needed to know which peaks, sun and satellites are hidden, so hiding the drawing saves almost nothing; as a "pure sky" display it is small. Not a speed-up.

Question: add a "Terrain" show key to the sky views, knowing it is no speed-up? (a) build it as a "pure sky" display, one pass (recommended: it
is the owner's ask and cheap, one more `HorizonLayer` entry and a show key per view by ADR 0068; the report says plainly it saves almost no time
because the horizon sweep still runs for the peaks, sun and satellites); (b) leave it at rest until a measured need (the cost the owner suspected
is the sweep, not the drawing); (c) a different shape: skip hidden checks for a sky-only mode, which is a design change to the sweep.

Answer: build it, as recommended: a Terrain show key in the sky views for a pure-sky display (the owner, 2026-12-11).
