---
date: 2026-12-04
kind: feature
related: [2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md, 2026-12-04-ridge-lines-vanish-where-two-ridges-share-a-shade.md, 2026-12-02-flights-crowd-the-map-near-a-busy-airport.md]
---

# A density setting for everything the views draw

Priority: **high** (the owner, 2026-12-04).

The owner, 2026-12-04: "Really we should have settings for density of everything being shown."

Wanted: one consistent way to say fewer or more for each thing a view draws: peak names (a Fewer / Normal / More control, now in the Plan of `2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md`), crest lines (the ridge-line idea), roads (ADR 0080's classes and distances), flights, satellites and labels on the map. One control shape across them (off, fewer, normal, more, where off makes sense), one synced key per layer, shared by sibling views (ADR 0068's one owner for the sky views; the owner's symmetry guideline), each with a researched default (ADR 0044). Open: whether one master "busy / normal / sparse" control scales every layer at once with per-layer overrides, or per-layer controls only; a benchmark of how the topo and sky apps do it.

Anchors: the settings registry and the Layers panels of the Panorama and the Horizon view (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaLayers.kt`); `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/HorizonLabels.kt` for the names' density rule.

Question: how to build a density control for everything the views draw (priority high, the owner)? (a) a survey agent first (read-only, `brief` skill, `benchmark.md`: how topo and sky apps expose density; master control against per-layer), then one proposal (ADR 0044 and 0068) and pass one for peak names only, the shape the rest copy (recommended: the peaks' control is already specified, `2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md` has a Plan-ready Fewer/Normal/More key, and the master-or-per-layer fork decides everything after it); (b) per-layer controls only, built one layer at a time in the order peaks, crests, roads, flights, satellites, map labels, with no master (cheapest, each its own pass, risks six rows of Settings, which T470's Settings screen reorganises, queued after wave 56); (c) not now, left at rest. Overlaps: the names rule research (`2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md`, which should land first, since Fewer/More scale its score cut-off), and the distances idea; wave 56's T468 and T469 edit `HorizonScreen.kt` first, and T470 (queued) moves the Settings rows, so no build starts before them.

Answer: as recommended: a survey, then one proposal (master or per-layer), then pass one for peak names (the owner, 2026-12-11).
