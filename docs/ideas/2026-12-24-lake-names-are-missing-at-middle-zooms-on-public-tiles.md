---
date: 2026-12-24
kind: bug
related: [2026-12-21-name-the-water-you-see-in-the-sky-views.md]
---

# Lake names are missing at middle zooms on public tiles

Source: the triage of 2026-12-24, read in the code and in cached tiles, not yet seen on a screen.

The public vector tiles give lake names as lines up to z13 (counted in cached tiles). The `water-names` layer takes points
only (`shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/style/DefaultOsmStyle.kt`), and the phone's style
carries the same filter (`geometryFilter` in `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/maplibre/MapLibreStyle.kt`),
so on online maps and downloaded areas such a lake would show no name below z14. Our own packs are not affected:
`OutdoorsProfile.kt` writes a point.

To reproduce: online map, no pack, Lake Thun near `niederhorn` at z11 to z13, against z14.

Plan: one Sonnet-class pass. Confirm first with a render and a phone frame at z11, z13 and z14 near `niederhorn` on public
tiles; if the names show, report why and stop. Then a `water_name` line feature gets one horizontal label at the middle of
its line, in both renderers from the one style (`StyleParityTest` stays green), not a label along the curve, and a lake cut
by a tile edge is named once. `WaterAlong.kt` and the search index read points only: give them the same middle point through
one shared helper, or say in the report why not. Verify: unit tests with a line label, goldens unchanged for packs, frames
before and after. Out of scope: rivers, the sky views (their own idea).
