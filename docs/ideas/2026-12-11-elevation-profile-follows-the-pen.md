---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md, 2026-12-11-pen-hover-reads-the-point-under-the-tip.md]
---

# The elevation profile's cursor follows the pen along a route

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

Hovering the pen along a planned route or a recorded track moves the profile's cursor to the nearest point on it, with distance, elevation and grade there; the profile and its cursor are drawn by the track controls (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/TrackControls.kt`). A finger drag on the profile already does the reverse; this is the map-side half.
