---
date: 2026-12-16
kind: feature
related: []
---

# A bike route names the trail's mountain-bike grade

Source: the coordinator's decision for T502 (2026-12-13: no grade line on bike routes in that pass, `sac_scale` and `mtb:scale` being different scales; this line filed at its merge), written by T502's implementer (claude-opus-5-5); not yet offered to the owner.

Since T502 the route card's Trip details names the trail's walking grade on foot ("1.00 km of demanding alpine hiking (T5), 2.68 km poorly visible"), but a bike route shows only the poorly visible and informal metres: OSM's `sac_scale` grades a walker's difficulty, and the trails a bike takes are graded, where at all, on `mtb:scale` (0 to 6, with `mtb:scale:uphill`). The tiles already carry it (`tilebuild/PROFILE.md`: `mtb_scale` on paths and tracks from z13, `OutdoorsProfile.kt`), but the routing graph does not: `WayAttrs` (`shared/.../routing/WayClass.kt`) packs `sac` alone, and `CostModel.sacWeight` prices a bike on the walker's scale.

Anchor: `WayAttrs.of` and the graph's packed byte (a format change: a DYSG version and a rebuild), `routing/TrailGrade.kt` (`TrailGrades.Builder` and `TrailGradeText`'s bike branch), `RouteControls.kt`'s `TrailGradeLine`, `devtool route`'s `gradeText`. The bike's weights could read it too (with the bike-weights work), separately.

## Open

- The words for the six grades a rider who does not know the scale reads, with the number (as "(T3)" on foot), and the card's threshold (S2? S3?); no other product names.
- Whether the uphill grade counts on a climb; how sparse `mtb:scale` is in the public areas (`rainier`, `mont-blanc`) before building.

Plan: one pass (Opus-class, alpha; a graph format change, ADR 0033), measurement first. (1) Count `mtb_scale` on the
paths and tracks of `rainier` and `montblanc` (the tiles carry it from z13); if under about 5 percent of the bike
graph's trail metres carry it, stop and write the figures in the report, since a line on a sparse tag misleads. (2)
Otherwise pack the grade beside `sac` in `WayAttrs` (`shared/.../routing/WayClass.kt`), bump the DYSG version and rebuild
the graphs, and give `TrailGrade.kt`'s bike branch and `TrailGradeLine` in `RouteControls.kt` a line such as "0.8 km of
technical riding (S3)", the words for the six grades written plainly, the card's threshold S2, and `devtool route`'s
`gradeText` the same; no other product names. The uphill grade is read only on a climb. Verify: `TrailGradeTest` cases
per grade, the graph round trip, a bike route on a public area with a graded trail viewed in the card at font 1.0 and
2.0, strings in the report (ADR 0031). Out of scope: the bike's weights reading the grade (the bike-weights work).
