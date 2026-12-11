---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md, 2026-12-07-tap-a-point-to-read-its-slope.md]
---

# The pen's hover reads the point under its tip

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

While a stylus hovers over the map (the standard Android hover events, no vendor SDK), a small tag under the tip shows the point's elevation, its slope (the slope idea's window and units) and the nearest feature's name, with no tap; it is what the long-press menu reads (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/LongPressMenu.kt`), lighter and live. The emulator can inject hover; a real pen cannot be checked from here.

Use: 2026-12-11, folded from the idea "elevation profile follows the pen" (2026-12-11) (claude-opus-5-5): after this pass merges, on its hover seam: with a route or recorded track's profile showing (`ProfilePanel`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/TrackControls.kt`), a stylus hover within a tight distance of the line moves the profile's cursor to the nearest point (a pure nearest-point-on-polyline in metres on the `MercatorWindow` plane, unit-tested) with distance, elevation and grade there; the finger drag on the profile untouched; a debug route reports the cursor's index and values.

Plan: one Opus-class implementer, the phone only; the first pass of the pen's hover family. Standard hover events (`ACTION_HOVER_MOVE`, tool type stylus; none are handled in `androidApp` today) drive a small tag under the tip with the elevation (the DEM read the long-press card in `LongPressMenu.kt` uses), the nearest feature's name, and, once `2026-12-07-tap-a-point-to-read-its-slope.md` has landed, its slope line (omit until then). Throttle to the frame rate, hide on hover exit or any touch, and read nothing while the tile cache gate is shut (ADR 0071). Make the hover plumbing a small reusable seam, since the profile cursor (the Use line above) builds on it. Verify: `./gradlew check`; the emulator injects hover (`adb shell input stylus`/motion events), screenshots of the tag at a public peak; real-pen behaviour cannot be checked here, so the report says so and the owner looks. Debug route: hover at a lat/lon and return the tag's text as JSON. Wording is the owner's to adjust (ADR 0031). Out of scope: the elevation profile's cursor, vendor SDK.
