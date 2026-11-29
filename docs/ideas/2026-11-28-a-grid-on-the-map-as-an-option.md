---
date: 2026-11-28
kind: feature
related: [2026-11-22-a-slope-meter-the-phone-as-an-inclinometer.md, 2026-11-28-type-or-paste-a-coordinate-into-search.md]
---

# A grid on the map, as an option

Source: coordinator (claude-fable-5-2), a wave close; offered and accepted by the owner; not sanity-checked.

The owner, 2026-11-28, accepting it: "#4 should be an option for a grid."

The idea: an option, off by default, that draws a grid over the map in the chosen coordinate format: UTM
kilometre lines (finer or coarser with the zoom) when the format is UTM, a latitude and longitude graticule
otherwise, with the values labelled where the lines meet the screen's edges. A grid reference read from a paper
map, a guidebook or a radio call can then be matched by eye, and the square you stand in can be read off.

Anchors: `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/geo/CoordinateFormat.kt` (the formats and
the UTM zone arithmetic), the map's own layers, and `androidApp/.../app/tracking/MapMarks.kt` so that a long press
on a grid line names it. The printed sheet has corner labels only (T167).

Lever: the usual way a topographic map is used with a compass and a second map; the formats it needs exist.

## Open

- Where the option lives (the map options beside the scale bar's, or Units and display) and whether it is synced.
- UTM zone edges, where two grids meet at an angle; the line spacing per zoom; the labels at large text sizes.

Plan: one implementer (Opus-class), built and shown (ADR 0031), after the coordinator's read-only survey (ADR 0039,
the `brief` skill's `benchmark.md`): where established topo apps put a grid switch, their line spacing per zoom, where
the labels sit and what they draw at a UTM zone edge. (1) `shared/.../geo/`, pure and beside `CoordinateFormat.kt`: a
grid for a view's box, zoom and format: UTM lines by zone (the inverse of `CoordinateText.utm`, which the pass adds),
cut at the zone's edges so each zone draws its own grid, at 100 km, 10 km, 1 km or 100 m so that four to ten lines
cross the screen; a latitude and longitude graticule for the three degree formats at steps from 1 degree down to
seconds by the same count; each line with its label as the format writes it. Tests: at Rainier the 1 km lines are
1 km apart within a metre and labelled; a view across a zone edge; a view near a pole and across the antimeridian
draws nothing wrong. (2) The app: one line layer and one label layer from a source rebuilt when the camera rests,
under the app's marks; a row in `androidApp/.../app/tracking/MapMarks.kt` so a long press names the line, since
`MapMarksTest` refuses an unnamed layer; the labels follow the map's text scale and stay clear of the controls by the
layout rule's insets. (3) The setting: "Grid", off by default, a synced key through the controls manifest (ADR 0053),
its row where the survey puts it, and beside "Coordinate format" in Settings if the survey splits, because the grid
follows that format; a help sentence; `POST /settings`. ADR 0044: a setting because a grid is clutter for most walks
and the tool for some. (4) Agent-testable: `GET /grid` (the format, the spacing, the line count, the labels) and a
`features` step with frames at Rainier z13 in UTM and in degrees. The report carries the strings and the frames.
Out of scope: grid references of other systems, the printed sheet (T167's corner labels stay), the web viewer.
