---
date: 2026-12-07
kind: feature
related: [2026-10-13-s-pen-features.md, 2026-12-07-tap-a-point-to-read-its-slope.md, 2026-11-07-gross-elevation-gain-with-noise-handling.md, 2026-10-13-routing-modes-crow-bushwhack.md]
---

# Draw a bushwhack freehand with the pen, and see grade along its profile

Status: **untriaged** (the owner, 2026-12-07: build a bushwhack by hand, "simply drawing it with dots, we'd use the samsung pen", and see its vertical profile, as old hillmap.com did).

Most of it exists: the Line mode (`TravelMode.CROW`, `shared/.../routing/Crow.kt`, T108) takes a point per tap or long-press, drags a numbered point to move it, samples the DEM every 25 m and shows the profile on the route card (web: `tools/demo/trips.js`, hover marks the place). Missing:

- A freehand stroke (finger or stylus) as a draw mode, simplified into the same editable numbered points so the drag editing still works. Android pointer events report the tool type, so a pen-only stroke (the finger still pans) is possible.
- Grade along the profile: a colour band or a scrub readout of the grade at the cursor, the steepest stretch marked on the profile and the map, "steepest N° (P%)" on the card. Grade measured over a smoothed window, not per 25 m sample (the window is ours to choose; no source states one).
- Gross gain and loss updating as each point is added (the gain idea's planning-card line).

Survey, 2026-12-07 (read-only agent, ADR 0039; not committed elsewhere): most apps draw a point per tap with straight legs as a mode and show a profile whose cursor marks the map; grade is a scrub readout or line colouring, in degrees in some and percent in others; only two small iOS apps trace a freehand stroke (finger or pencil), and their reviews report stray loops and weak editing, so the simplified stroke needs a clean edit step. No app documented stylus specifics. The survey's suggestions: a "Grade units: degrees, percent, both" setting since practice splits (default both); neutral grade colours rather than bands at avalanche angles; one fixed caveat sentence on any slope reading, worded by the owner. Old hillmap's behaviour could not be confirmed from a public source.

Use: 2026-12-11, folded from the idea "erase a stretch of a drawn line" (2026-12-11) (claude-opus-5-5): moonshot, a drag with the pen's button held (or a pen's eraser end) erases the part of a freehand line it crosses and rejoins the ends with a straight leg, editing the same numbered points in `RouteSession.kt`; the coordinator's recommendation, not yet answered by the owner: rest it until this line ships and has been drawn with, since the first pass already undoes a whole stroke.
Use: 2026-12-11, folded from the idea "lasso an area to download" (2026-12-11) (claude-opus-5-5): a closed pen loop (or a finger in draw mode) chooses an offline area by its shape, simplified by this pass's `StrokeSimplify` and covered by the cells the area picker already plans (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/AreaPicker.kt`, ADR 0041), as the polygon editor's third way in; the coordinator's recommendation, not yet answered by the owner: a pass after this line ships.

Plan: one Opus-class implementer, the phone only, first pass = the stroke; the grade profile is a later pass. Taken in from the New line: a "Draw" toggle on the Line (crow) planner turns freehand on for a finger, and the first stylus touch or hover (the standard `MotionEvent` tool type and hover events, no vendor SDK or broadcast) turns it on by itself; with it on, a pen stroke draws and the finger still pans.
- `shared/.../routing/` gets a pure `StrokeSimplify` (Douglas-Peucker in metres on the `MercatorWindow` plane, a tolerance that grows with zoom, an upper cap on points) with a commonTest; a stroke becomes the same numbered `Crow` points `RouteSession` already edits, so dragging and deleting work unchanged.
- `androidApp/.../routing/RouteControls.kt` and the map's touch handling (via `RouteSession.kt`): the toggle, the pen auto-on, and one undo of the whole stroke; wording built and shown in the report (ADR 0031).
- Verify: `./gradlew check`; an emulator stylus stroke injected over adb (`input stylus swipe`) gives a numbered line with the profile on the card; a finger swipe still pans; screenshots in the report, public area only. A debug route (named by the implementer beside the routing routes in `RouteRoutes.kt`) takes a point list and returns the simplified points (agent-testable).
- Out of scope: the grade readout, its units setting and caveat (they belong to `2026-12-07-tap-a-point-to-read-its-slope.md`, whose smoothing window comes first), snapping to trails, the web page, S Pen air actions.
