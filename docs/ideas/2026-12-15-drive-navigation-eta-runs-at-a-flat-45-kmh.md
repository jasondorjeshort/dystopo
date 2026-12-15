---
date: 2026-12-15
kind: bug
related: [2026-11-14-drive-speed-falls-on-winding-roads.md, 2026-12-03-drive-times-in-a-tile-area-from-road-class.md]
---

# The drive navigation card's time runs at a flat 45 km/h, far over the plan

Source: the owner, from the last alpha's reports (two drive screenshots); the cause was read from the code by the coordinator, not yet reproduced on a device.

The card's "End <distance> <time> (<clock>)" for a drive is slow: 45.5 mi shows 1:38 and 62.9 mi shows 2:15, both about 28 mph. The owner puts the first at about 1:15 at the posted limits and 1:05 at a reasonable speed, so the estimate is 1.5 to 2 times too high.

Cause: `Navigator.leg` (`shared/.../nav/Navigator.kt`) prices the remaining line with `CostModel.timeS(distance, climb)`, which for DRIVE is a flat `DRIVE_SUMMARY_KMH` of 45 km/h (`routing/Router.kt`: "used only for legs that have none"). The route planner's own time sums each road's speed (`edgeTimeS`), and `NavSession` keeps that as `planTimeS` but only uses it for `etaVsPlan`, not for the remaining time the card shows.

Wanted: the remaining time for a drive follows the plan's per-road times (for instance each leg's `timeS` along the line, or the plan's total scaled by the share of line left), so the card at the start equals the route card's total.

Anchor: `Navigator.leg` and `plannedTimeS`, `NavSession.planTimeS`, `RouteSummary` (leg times); check with `GET /nav` `path.plannedTimeS` against `routePlanTimeS`, which differ on a drive today if this is right. Hike and bike keep their model.

Evidence: the same 62.9 mi drive's route card, before Go, reads 1:37 (about 39 mph), and the navigation card after Go reads 2:15, so the two cards disagree on one route; the plan is also high against the owner's 1:05 to 1:15, so the planner's class speeds (tertiary 55, minor 40 km/h) may be low too.

## Open
- Whether the live ETA should also learn from the car's speed so far (the speed-limit ideas above stay separate).
