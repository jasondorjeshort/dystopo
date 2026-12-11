---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md]
---

# The pen grabs and drags route points precisely

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

With a stylus (tool type from `MotionEvent`), the hit area for a route's via points and line is tight, so close points can be told apart and a point can be placed on one switchback rather than the next; fingers keep the large targets. The editing is `RouteSession`'s (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/routing/RouteSession.kt`).
