---
date: 2026-12-11
kind: bug
related: [2026-11-19-check-my-compass-beside-check-my-gps.md, ../findings/2026-12-02-the-views-read-different-positions-and-names.md]
---

# The Panorama's heading can be far off where the Horizon view's points right

Source: the owner, 2026-12-02, carried here by a chore agent (claude-sonnet-5-5) for the coordinator when the finding `../findings/2026-12-02-the-views-read-different-positions-and-names.md` was resolved; item 10 of that finding, never audited.

The owner: "Odd but even the compass seems different in pano vs horizon view. Horizon view actually points the right direction but pano can be way off. This may be an issue with accuracy at different phone orientations." The two views may read the heading from different sensors, or handle the phone held upright against flat differently (the Panorama is held upright, the Horizon view flat). Unaudited: ADR 0077 made position, sources and range one, and left the heading out.

Anchor: the heading reads in `androidApp/.../app/` for the Horizon view (`HorizonData.kt`) and the Panorama (`PanoramaData.kt`); `docs/reference/android-horizon-view.md` and `android-panorama-view.md`. A read-only audit of which sensor and which orientation handling each view uses comes first; then, if they differ, one heading holder like ADR 0077's one position. Differs from `2026-11-19-check-my-compass-beside-check-my-gps.md`, which checks the magnetometer's calibration, not why two views disagree.
