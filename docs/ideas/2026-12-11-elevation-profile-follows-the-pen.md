---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md, 2026-12-11-pen-hover-reads-the-point-under-the-tip.md]
---

# The elevation profile's cursor follows the pen along a route

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

Hovering the pen along a planned route or a recorded track moves the profile's cursor to the nearest point on it, with distance, elevation and grade there; the profile and its cursor are drawn by the track controls (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/TrackControls.kt`). A finger drag on the profile already does the reverse; this is the map-side half.

Plan: one Opus-class implementer, the phone only, built after `2026-12-11-pen-hover-reads-the-point-under-the-tip.md` (it reuses that pass's hover seam; the pass order is oldest first, so take this one only when that one is merged). With a route or recorded track's profile showing (`ProfilePanel`, `TrackControls.kt`), a stylus hover within a tight distance of the line moves the profile's cursor to the nearest point and shows distance, elevation and grade there; the finger drag on the profile is untouched. Pure part: nearest point on a polyline in metres on the `MercatorWindow` plane with a unit test. Verify: `./gradlew check`; emulator hover injected along a planned route in a public area, screenshots; debug route reporting the cursor's index and values. Out of scope: the grade units setting (the slope idea owns it), editing points.
