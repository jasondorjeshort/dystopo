---
date: 2026-12-02
kind: feature
related: []
---

# A Show toggle for the terrain in the Horizon view and Panorama

The owner, 2026-12-02: "'Show' (layers) on pano and horizon mode might include terrain itself as toggleable. This has to be a significant portion of the expense ... Though of course the view may be pretty useless without them and it means skipping hidden checks."

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: `HorizonLayer` has Satellites, Peaks, Towns, Sun and Flights; ADR 0068 gives the one-show-key-per-view pattern. The horizon sweep is still needed to know which peaks, sun and satellites are hidden, so hiding the drawing saves almost nothing; as a "pure sky" display it is small. Not a speed-up.

Plan: one Opus-class pass (the owner, 2026-12-11, as recommended): a "Terrain" show key in the sky views for a pure-sky display, one `HorizonLayer` entry and a show key per view by ADR 0068. The report says plainly it saves almost no time (the sweep still runs for peaks, sun and satellites). Sky goldens updated and viewed; screenshots of both views with terrain off.
