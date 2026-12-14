---
date: 2026-12-13
kind: feature
related: [2026-12-05-a-campsite-finder.md, 2026-11-21-a-viewpoint-finder-where-a-peak-can-be-seen-from.md, 2026-12-13-land-status-as-a-layer.md, 2026-11-22-where-to-stand-as-a-map-tint-for-a-sky-event.md, 2026-12-07-unnamed-peaks-by-true-prominence.md]
---

# Ask the terrain: one query over elevation, slope, aspect, water and land cover, shown as a tint

Source: coordinator (claude-fable-5-2), the owner asked; offered and accepted by the owner; not sanity-checked. Moonshot.

Several ideas are the same question with different terms: the campsite finder (flat, near water, no forest), the
viewpoint finder (ground that sees a peak), "where to stand" for a sky event. The idea: one query primitive in
`shared` that takes a handful of terms (height range, slope range, aspect, distance to water or to a trail, land
cover, sun at an hour, sight of a place, and land status once that layer exists), evaluates them over the
downloaded area and returns a tint and a ranked list of places. "Flat, within 200 m of water, morning sun, above
6000 ft" is then a saved query, and each finder is a named one.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/viewshed/` and the slope the renderer
already computes; the line-of-sight idea (`2026-11-22-one-line-of-sight-function-in-shared.md`) is one of its terms.
Why carry it: one primitive in place of a finder per question, and the finders already filed become `Use:` lines.

## Open
- The cost over a large area on a phone: a coarse pass first, or terms precomputed by the server-built pack.
- How a user writes a query: sliders per term, a few named presets, or words (the voice idea).
- Whether the filed finders fold into this file as uses, or stay and call it.

Question: let this primitive rest until one concrete finder (the campsite finder, which waits on land status) has been
built, and design the general query from that and a second use? Recommended: yes, at rest. A query language designed
before two working finders tends to guess the wrong terms and costs, the slope and viewshed pieces it would reuse
already exist where each finder needs them, and land status, one of its main terms, is not yet designed.
Answer:
