---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md]
---

# The pen grabs and drags route points precisely

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked.

With a stylus (tool type from `MotionEvent`), the hit area for a route's via points and line is tight, so close points can be told apart and a point can be placed on one switchback rather than the next; fingers keep the large targets. The editing is `RouteSession`'s (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/routing/RouteSession.kt`).

Plan: one Opus-class implementer, the phone only. Where `RouteSession.kt` hit-tests a tap or drag against the numbered via points and the line, read the pointer's tool type and use a tight radius for `TOOL_TYPE_STYLUS` (about a third of the finger's) while a finger keeps today's targets. Pure part: the radius choice and the nearest-point pick as a function in `shared` or the app's pure code, with a unit test that two points 12 dp apart are told apart by a pen and not by a finger. Debug: a route that replays a drag with a given tool type and reports which point moved. Verify: `./gradlew check`; emulator with injected stylus events (`adb shell input stylus`) on a switchback route in a public area; screenshots. Wording and sizes are the owner's to adjust afterwards (ADR 0031); the report names the radii. Out of scope: freehand drawing (its own idea), the eraser, hover.
