---
date: 2026-12-21
kind: feature
related: [2026-12-02-water-in-the-horizon-and-panorama.md]
---

# Where the sun will glint on the water

Source: coordinator (claude-opus-5-5), a wave close; offered and accepted by the owner; not sanity-checked Moonshot.

For a chosen time, the Panorama marks the place on a seen lake or the sea where the sun's reflection falls: for
photographers, and for glare on a route along a shore. The sun's position and the record of visible water are both in
the app already. Anchors: `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/nav/Sun.kt`,
`shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/SkyGround.kt`.

Plan: one Opus-class pass. On flat water the reflection lies at the sun's bearing, about as far below the level as the sun stands above it,
whatever the height of the eye: a lookup in the spans already kept. (1) `shared`, a pure function beside `SunPath.kt`: for now and each
sample of the day, that angle with the earth's curve counted, kept when a water span (`SkyGround.Spans`) holds it and the sun clears the
land as seen from that water (one `RayMarch` ray), with its place and distance. (2) App: with Sun and Water on, both sky views draw a
bright patch for now and a thin line with hour marks for the day, so the time is read off the line (`drawSunOnLens` in
`PanoramaLayers.kt`, `drawSunPath` in `HorizonScreen.kt`); no new switch; the help says calm water is assumed. (3) `glint` in both views'
GETs, driven by the debug `sunAt=`, and on `devtool panorama --water`. Verify: unit tests (a flat sea, a far point, a ridge shading the
lake, land at the angle, sun down); frames at `niederhorn` and, late in the day, `cannon-beach`. Out of scope: glare along a route, the
moon, and another day's date, which comes with `2026-11-21-one-clock-for-the-whole-app-past-and-future.md`.
