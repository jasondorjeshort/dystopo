---
date: 2026-12-02
kind: feature
related: [2026-10-29-viewshed-and-peak-labels.md]
---

# Distances on names in the Horizon view and Panorama, some of the time

Source: the owner, after a small-plane flight of 2026-12-02 (cloudy the whole way, so no visual check of the views).

The owner: "We probably need an option to show distances some of the time. On pano or horizon you can easily point at things far out of sight. Of course it cuts down the amount we can show at all." Options to weigh: on a tapped name only, on the farthest names, or a setting (ADR 0044 if users split).

Question: how should the Horizon view and Panorama show distances on names? A tapped name already shows its distance (the peak card: height, distance, compass point and bearing, `docs/reference/android-horizon-view.md`), so this is about distances on the plot itself. (a) a three-level setting "Distances on names" in the sky views' Layers (Off, Far ones, All), default Far ones: names past a range (about 30 km) carry "34 km" after the name, the only ones the user cannot judge by eye, so the cost in room is small (recommended: it answers the owner's "some of the time" with a researched default, ADR 0044, and shares the Fewer/Normal/More control shape of the density idea); (b) tap-only, as built, plus a longer press that pins the distance of every name for a few seconds (no persistent clutter, but a new gesture); (c) not now, left at rest. A build of (a) is one pass (`HorizonLabels.kt` for the wider box, `PanoramaPlot.kt`, `HorizonScreen.kt` after T468, T469, T470, the `horizonNameDistance` synced key, help, tests that the wider boxes still collide-check) and a placement check for the names it removes.

Answer: "Setting is good (off/far/all) but we always want tap to inspect." (the owner, 2026-12-11): the setting Off / Far ones / All, default Far ones, and a tap on any name always shows its distance.
