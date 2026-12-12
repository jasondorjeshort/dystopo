---
date: 2026-12-07
kind: feature
---

# Tap a point to read its slope, in degrees and percent

Status: **untriaged** (the owner, 2026-12-07, while looking at contours on the live web page: "to simply click a point and see steepness (% or angle or both) there"). The anchors below were found by a read of the code; nothing was measured.

Today the slope shows only as a shading (`slope=avalanche|steepness`, T104, `shared/.../render/Slope.kt`) and as one number for a whole route ("steepest slope N degrees" on Trip details, `androidApp/.../routing/RouteControls.kt`, from `routing/ExposureAlong.kt`). A tapped or long-pressed point has no reading: the phone's long-press card (`androidApp/.../tracking/LongPressMenu.kt`) offers routing, a waypoint and the known-heights pin, and the web page has no point click at all.

The want: press a point and read the elevation and the slope there, as an angle and as a grade (for example "32° · 62%"), and the direction it faces. On the phone a line on the long-press card; on the web page a click readout. The route profiles (the web card's SVG in `tools/demo/trips.js`, the phone's route card) could show grade along the line the same way, for example on hover.

## Open

- Over what distance the slope is measured: the per-cell gradient of a 1 m lidar grid reads rocks and steps, not the slope a walker meets (the same question the contour steep cut raised the same day). A fixed ground distance (10 m to 30 m?) would make the number the same on every DEM.
- Wording: an angle near 30 to 45 degrees reads as avalanche information; the slope shading's "not an avalanche forecast" line may belong beside it (ADR 0039 survey if in doubt).
- Survey, 2026-12-07 (in `2026-12-07-draw-a-line-freehand-with-the-pen.md`): the common practice is a point-info card on tap or long-press with elevation, slope angle and aspect, apart from the drawing tool; slope tools carry a caveat (one notes an error of about 4 degrees).
- Agent-testable: a devtool command and a phone debug route returning elevation, slope and aspect for a lat/lon.

Plan: one Opus-class pass (the owner, 2026-12-10: "20 m default, a config setting in the app; both units and the caveat as recommended"). A pure slope reading in `shared` over a window of 20 m on every DEM (a plane or 3x3 gradient), the window a setting; the long-press card shows "32° · 62%" with aspect and elevation and the slope shading's "not an avalanche forecast" sentence. commonTest on synthetic planes; a debug route; a screenshot.
