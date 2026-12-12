---
date: 2026-12-02
kind: feature
---

# Distance shading: more distinctive in the Panorama, and in the Horizon view too

The owner, 2026-12-02: "the distance shading in pano mode is pretty cool. I think it could be made more distinctive and probably work in horizon mode also." Needs research.

Wanted: stronger, clearer depth cues (steps or a hue shift, as atmospheric perspective does in maps and landscape paintings) and the same cue on the Horizon view's skyline layers. Research first: how other topo, sky and terrain apps do depth cueing, and what reads on a phone in sunlight.

Anchors: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaPlot.kt` (where the shading is drawn), `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/LayeredSkyline.kt` (the layers by distance), `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/horizon/SkyViewParts.kt`. A setting may fit if users split (ADR 0044).

Question: how to go about stronger distance shading, which the owner said needs research? (a) one read-only survey agent first (ADR 0044, `brief`
skill: how topo, sky and terrain apps cue depth, what reads on a phone in sunlight), then a Plan from its report (recommended: the look is
unsettled and the owner asked for research); (b) skip the survey and have one implementer try two or three treatments as `devtool panorama` PNGs
for the owner to pick from; (c) not now. Note: the same layers carry the ridge-line fix (`2026-12-04-ridge-lines-vanish-where-two-ridges-share-a-shade.md`,
a Plan) and the water idea shades by distance too, so a changed shading ramp should land after or with them; no wave 56 task touches it.

Answer: as recommended: a survey agent first, then a Plan, landing with or after the ridge-line fix (the owner, 2026-12-11).
