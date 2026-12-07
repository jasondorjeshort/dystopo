---
date: 2026-12-01
kind: feature
related: [2026-11-10-window-seat-mode-with-the-fix-moved-up-to-now.md]
---

# Towns below named in the look-down view, and at night by their lights

Source: coordinator (claude-opus-5-5), the owner's brainstorm request after a release (v0.1.49-alpha, wave 52); offered and accepted by the owner; not sanity-checked. Moonshot.

Offered as the moonshot "the window at night: the towns below named by the pattern of their lights". The owner,
2026-12-01: "Naming towns should already be a thing...but maybe it needs to be added." It is not: T408's look-down view
names peaks only (lakes, glaciers and aircraft below are in wave 52's Later). The first step is towns and cities below,
named from the place labels of offline maps and downloaded areas, ranked by population or place rank as peaks are by
prominence (`shared/.../horizon/PeakRim.kt`, `LookDown.kt`). The moonshot past it: at night, the look-down view drawn
as the lights' pattern, so a passenger can match what they see to the names.

Came up again: 2026-12-01, the owner, for the flight: "the option for towns and cities to show on the horizon and pano views"; chose to hold v0.1.51 for it (T419), in the Horizon view, the look-down view and the Panorama, as an option.

Question: the first step (towns and cities named in the Horizon view, the look-down view and the Panorama) is built as T419 (`docs/reference/android-horizon-view.md`, Towns and cities; `TownRim`, `HorizonLayer.TOWNS`); only the night moonshot remains, so: build it, and in which shape? (a) a survey pass first (read-only, `brief` skill): which night-light sources exist, their licence and size (a new data source needs a `sources.json` entry, and a raster of lights is a new offline download), and whether a passenger can match lights to names (recommended: the data flow is new and the owner's to approve, and the cheap shape may be enough); (b) a no-new-data shape in one pass: at night (`Sun.dayAt`), the look-down view draws the towns it already reads as glowing dots sized by place rank, named as now (cheap, but a rank is not the real pattern of lights); (c) leave it at rest. No overlap with wave 56 (T468 and T469 edit `HorizonScreen.kt` in series first, so any build waits for them).

Answer:
