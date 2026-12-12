---
date: 2026-10-31
kind: feature
related: [2026-10-29-viewshed-and-peak-labels.md, 2026-11-21-the-horizon-view-moves-with-you.md, 2026-11-22-skylines-along-a-planned-route-worked-out-at-the-start.md]
---

# Horizon profiles and day-shade shipped with a server-built pack

T182's viewshed and T188's shade pay a cold DEM read and a horizon sweep on the phone (50 s cold, 3 s warm at 30 km).
T189 made the routing graph derived data a server-built pack ships under a catalog `derived` entry. Do the same for
the terrain: a horizon layer (the highest elevation angle per bearing at a coarse grid, 32 bearings per cell) and a
sun-exposure summary per cell per month (hours of direct sun, terrain sunrise and sunset), built once on the server,
versioned and fingerprinted like the graph. The phone then answers "sun reaches here at" and draws a first viewshed
from the grid before refining locally, and the shade slider scrubs without a march. Open: the grid's cell size against
the bytes (the horizon at 1 km cells for a 0.5 degree pack is a few MB); whether the phone's own march stays as the
fallback with no server, as the graph builder did.

Recorded 2026-10-31 at the close of wave 23 from the coordinator's list, moonshots included at the owner's invitation.

2026-12-11: merged from 2026-11-22-horizon-skylines-shipped-inside-packs.md (a moonshot of the coordinator's, 2026-11-22): a second candidate form for the same measurement, a 360-degree far-layer skyline (`LayeredSkyline`) worked out every 250 to 500 m at pack build time and shipped in the pack, so the horizon is instant offline and costs the phone only the near layer; `tilebuild` writes no skylines today, they are swept on the phone only. Its first measure is the size: skylines per km2 times bytes per skyline against the pack's size, plus build time, over a public area such as Rainier; the figures decide whether it beats sweeping on the phone or the route pre-sweep (`2026-11-22-skylines-along-a-planned-route-worked-out-at-the-start.md`), which would read the same kept-skyline store. Like the horizon grid it is a pack format change and wants a proposal on the numbers.
2026-11-22, the owner, on that file's Question (measure first, a proposal on the numbers): "Answer: A, measure first, then a proposal on the numbers (the owner, 2026-11-22, multiple choice)." The one measurement pass can report both forms (the horizon grid and the skyline per grid point) side by side.

Plan: one measurement pass first (the owner, 2026-11-11: measure first, then decide): a devtool run that times the cold horizon and viewshed with and without a coarse precomputed grid at `rainier`, separating the DEM read (`Horizon.terrainAround`) from the sweep, and what such a grid would cost in pack bytes; a finding. A proposal for a shipped `derived` kind (`packs/PackDerived.kt`) only if the numbers show a gain.
