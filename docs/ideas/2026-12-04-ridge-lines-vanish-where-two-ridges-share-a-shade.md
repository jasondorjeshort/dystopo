---
date: 2026-12-04
kind: bug
related: [2026-12-04-density-settings-for-everything-the-sky-views-draw.md, 2026-12-02-panorama-camera-mode-with-a-take-picture-button.md]
---

# Ridge lines vanish where two ridges share a shade in the Panorama

Priority: **high** (the owner, 2026-12-04).

The owner, 2026-12-04: "Ridge lines aren't being shown when the shading is the same color. One ridge can pass just in front of another and they merge together. The black ridge line should show here. However it's tricky since you don't want the whole view covered with lines... some kind of research for an algorithm, or trial and error, is needed. We should have pano settings to turn this off or control the density."

Seen: where a nearer ridge passes just in front of a farther one and both bands get the same shade, no dark line marks the nearer ridge's crest, so the two read as one slope. Wanted: a crest line wherever one ridge occludes another, with a rule that keeps the view from filling with lines. Candidates for research: a line only where the distance jumps by more than a threshold across the crest (occlusion edges, as line-drawing renderers find silhouettes from a depth discontinuity); weight or opacity by the size of the jump and by nearness; a minimum length; and a cap per degree of azimuth. Then a Panorama setting: crest lines off, fewer, normal, more (ADR 0044 if apps split), and the same lines in the Horizon view where it draws ground (the owner's symmetry guideline). This also carries the camera mode, which may drop the shading and keep only these lines.

Anchors: `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/PanoramaScene.kt` (its layers, far to near), `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/horizon/LayeredSkyline.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaPlot.kt`, `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/panorama/PanoramaLayers.kt`; `devtool panorama` for PNGs to judge rules side by side.
