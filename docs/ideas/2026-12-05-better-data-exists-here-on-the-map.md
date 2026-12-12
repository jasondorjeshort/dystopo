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

Plan: one Opus-class report pass after T443e merges (T444c has) (the owner, 2026-12-11, as recommended): a devtool command and a debug route listing the cells where a finer registered source (`SourceRank`) now covers ground held coarser, as JSON and a PNG over a public area. Its numbers decide whether an overlay and one-tap fetch are worth a pass. No app change.
