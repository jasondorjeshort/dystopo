---
date: 2026-12-02
kind: feature
related: [2026-11-21-the-view-from-a-routes-high-point.md, 2026-11-22-where-to-stand-as-a-map-tint-for-a-sky-event.md]
---

# View from here offers the highest point nearby

The owner, 2026-12-02: "When choosing view from here we should have the option to auto move to the highest or lowest nearby point in the topo."

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: not built; no known app does it. The highest point within a radius depends on the radius and is often not where one would stand; "lowest" has little use. If done: "Highest within 1 km" as an offered suggestion with its distance and climb, never a silent move. The stronger form is "the best viewpoint for X", a viewshed, which the related ideas and the line-of-sight primitive cover.

Plan: one Opus-class pass (the owner, 2026-12-11, as recommended): View from here offers "Highest within 1 km" with its distance and climb, moved to only on a tap, never silently; no "lowest". Reuses T469's rule for standing on a chosen summit (`HorizonScreen.kt` `viewFrom`, `HorizonRoutes.kt`); a debug route reports the suggestion; sky goldens and a screenshot.
