---
date: 2026-12-05
kind: feature
related: [2026-11-22-a-downloaded-map-must-never-make-the-view-worse-than-online.md, 2026-11-04-areas-update-themselves-by-how-you-use-them.md]
---

# "Better data exists here": shade where the phone holds coarser elevation than a source offers

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm (an experiment run outside this tree, three offers from one commit); offered and accepted by the owner; not sanity-checked. Moonshot.

Compare what the phone holds (`packs/Holdings.kt`, the cell ledger in `areas/CellLedgerFormat.kt`) with the
coverage masks (`sources/Footprint.kt`) and the ranking (`sources/elevation/SourceRank.kt`), and shade the cells
where a finer source now covers ground the phone holds at a coarser one; one tap fetches just those cells. It turns
ADR 0060's cell refresh into something a user can see. Kin to
`2026-11-22-a-downloaded-map-must-never-make-the-view-worse-than-online.md`, which picks the finest source silently
at view time; this one shows the gap and upgrades the download itself.

Question: build the "better data here" shading, and when? It reads the cell ledger and `SourceRank` for a coarser-held
cell, which is not what T443c builds (T443c is staleness: a newer version of the same source), and it draws on the map
overlays T443e (held-back cells, `DetailOutline.kt`) and the want's per-cell progress (T444c) are about to change, and
its one-tap fetch rides T443i's plan and T444e's difference. (a) a devtool or debug-route report first, after T443e and
T444c merge (recommended: the list of cells where a finer registered source now covers ground held coarser, as JSON and a
PNG, shows whether the gap is large enough to be worth an overlay, and touches none of the wave's files); (b) the
overlay and the fetch together after those merge, one pass; (c) not now, left at rest.

Answer: as recommended: a devtool or debug-route report first, after T443e and T444c (the owner, 2026-12-11).
