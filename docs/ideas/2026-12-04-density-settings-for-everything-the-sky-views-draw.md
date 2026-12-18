---
date: 2026-12-04
kind: feature
related: [2026-12-04-ridge-lines-vanish-where-two-ridges-share-a-shade.md, 2026-12-02-flights-crowd-the-map-near-a-busy-airport.md]
---

# A density setting for everything the views draw

Priority: **high** (the owner, 2026-12-04).

The owner, 2026-12-04: "Really we should have settings for density of everything being shown."

Wanted: one consistent way to say fewer or more for each thing a view draws: peak names (a Fewer / Normal / More control, built by T514 and T515), crest lines (the ridge-line idea), roads (ADR 0080's classes and distances), flights, satellites and labels on the map. One control shape across them (off, fewer, normal, more, where off makes sense), one synced key per layer, shared by sibling views (ADR 0068's one owner for the sky views; the owner's symmetry guideline), each with a researched default (ADR 0044). Open: whether one master "busy / normal / sparse" control scales every layer at once with per-layer overrides, or per-layer controls only; a benchmark of how the topo and sky apps do it.

Anchors: the settings registry and the Layers panels of the Panorama and the Horizon view (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaLayers.kt`); `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/HorizonLabels.kt` for the names' density rule.

Peak names built (T515, 2026-12-18): `skyPeakNames` (fewer, normal, more; synced, one key for both sky views) with Settings › Navigation and tracking › Peak names and `NamesLevelToggle` in `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/horizon/HorizonScreen.kt` (LookToggle's segments, the shape the other layers copy); Off stays the separate Peaks toggle, not a fourth level.

Plan: three steps (the owner, 2026-12-11, as recommended; priority high). 1. A read-only survey (`brief` skill, `benchmark.md`): how topo and sky apps expose density, a master control against per-layer. 2. One proposal (ADR 0044 and 0068) choosing master or per-layer. 3. Pass one for peak names only, on the Fewer/Normal/More key, which lands first; the other layers copy its shape.
