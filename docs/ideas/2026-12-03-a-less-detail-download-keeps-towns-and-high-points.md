---
date: 2026-12-03
kind: feature
related: [2026-12-02-next-part-starts-without-38-taps.md]
---

# A minimal-detail download keeps the towns, cities and high points

Source: the owner, notes after the first flight of 2026-12-02 (item 11), recovered at the 2026-12-03 audit of the flight notes.

The owner, in flight over a minimal-detail download: "no towns, cities, state high points? It seems. Maybe I'm flying across nothing though." T419 names towns in the sky views and T425 reads names from the map viewed earlier, but what a low-detail area holds was not checked. To settle: list the place and peak layers a Less-detail (low zoom) area keeps at its deepest zoom against the map's own rank rules, at rainier and montblanc; if towns and the main summits drop out, keep a names-only layer to the area's full zoom (small) so the sky views and search still name them.

Plan: a read-only measurement pass by one implementer (Sonnet-class), then a finding; the fix is not in this pass.
Measure what a Less-detail area keeps: read the detail ladder in `androidApp/.../app/areas/AreaPicker.kt` and
`AreaDownload.kt` (the layers and zooms the lowest rung fetches) and the `places` and `peaks` layer rules in
`tilebuild/PROFILE.md` (places thinned below z13, ranks by class). With the devtool (`docs/reference/devtool-commands.md`)
or the debug routes, at `rainier` and `montblanc` list the place and peak features at the rung's deepest zoom against the
map's own rank rules; check what the sky views (T419) and search read. Output: `docs/findings/` via the `finding`
skill, with counts and a size estimate for a names-only layer to full zoom. Out of scope: any code change (wave 56's
T444c, T443d and later T444g own `AreaDownload.kt`); if towns and main summits do drop, the finding ends in a new
idea for the names-only layer, which is then a Plan for one pass.
