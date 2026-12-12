---
date: 2026-12-02
kind: feature
related: [2026-11-21-the-view-from-a-routes-high-point.md, 2026-11-22-where-to-stand-as-a-map-tint-for-a-sky-event.md]
---

# View from here offers the highest point nearby

The owner, 2026-12-02: "When choosing view from here we should have the option to auto move to the highest or lowest nearby point in the topo."

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: not built; no known app does it. The highest point within a radius depends on the radius and is often not where one would stand; "lowest" has little use. If done: "Highest within 1 km" as an offered suggestion with its distance and climb, never a silent move. The stronger form is "the best viewpoint for X", a viewshed, which the related ideas and the line-of-sight primitive cover.

Question: offer the highest point nearby from "View from here"? (a) one pass: a suggestion, "Highest within 1 km", with its distance and climb, taken only by a tap, never a silent move; no "lowest" (recommended: the owner asked for it and the check found it unbuilt; the suggestion form answers the check's objection that the highest point is often not where one would stand); (b) fold it into the viewpoint-finder idea (`2026-11-21-a-viewpoint-finder-where-a-peak-can-be-seen-from.md`) and build one thing; (c) leave it at rest. If built, it comes after T469, which moves "View from here" (`HorizonScreen.kt` `viewFrom`, `HorizonRoutes.kt`) to stand on a chosen summit: the two share that code and the sky goldens, and T469's rule can be reused to pick the top.

Answer: as recommended: a "Highest within 1 km" suggestion in View from here, moved only on a tap (the owner, 2026-12-11).
