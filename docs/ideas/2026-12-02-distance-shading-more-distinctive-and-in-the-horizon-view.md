---
date: 2026-12-02
kind: feature
---

# Distance shading: more distinctive in the Panorama, and in the Horizon view too

The owner, 2026-12-02: "the distance shading in pano mode is pretty cool. I think it could be made more distinctive and probably work in horizon mode also." Needs research.

Wanted: stronger, clearer depth cues (steps or a hue shift, as atmospheric perspective does in maps and landscape paintings) and the same cue on the Horizon view's skyline layers. Research first: how other topo, sky and terrain apps do depth cueing, and what reads on a phone in sunlight.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaPlot.kt` (where the shading is drawn), `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/LayeredSkyline.kt` (the layers by distance), `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/horizon/SkyViewParts.kt`. A setting may fit if users split (ADR 0044).

Use: 2026-12-20, T547 (claude-opus-5-5): the ramp shared with water in the sky views (ADR 0087 item 5, built in T546, `app/horizon/SkyWater.kt`): water is the class's colour faded toward its layer's grey, never toward the sky, by `FADE_AT_RANGE` (0.6 at the view range) times (distance / range) to the `RAMP_POWER` (1, linear), in `SHADES` (24) steps, keeping the night palette's dimming; T546 found water faint at that fade, most on the Horizon view's narrow band, so the stronger depth cue built here takes water's ramp with it (the constants stay in `SkyWater`; the debug `POST /panorama?tint=...,fade:<0..1>,power:<x>` tries a ramp at run time without a rebuild).

Plan: one read-only survey agent first (the owner, 2026-12-11, as recommended; ADR 0044, `brief` skill, `benchmark.md`): how topo, sky and terrain apps cue depth, and what reads on a phone in sunlight. The coordinator writes the build Plan from its report; the build lands with or after the ridge-line fix (`2026-12-04-ridge-lines-vanish-where-two-ridges-share-a-shade.md`) and shares its ramp with water in the sky views.
