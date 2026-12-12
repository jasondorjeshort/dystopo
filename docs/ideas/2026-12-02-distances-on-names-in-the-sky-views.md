---
date: 2026-12-02
kind: feature
related: [2026-10-29-viewshed-and-peak-labels.md]
---

# Distances on names in the Horizon view and Panorama, some of the time

Source: the owner, after a small-plane flight of 2026-12-02 (cloudy the whole way, so no visual check of the views).

The owner: "We probably need an option to show distances some of the time. On pano or horizon you can easily point at things far out of sight. Of course it cuts down the amount we can show at all." Options to weigh: on a tapped name only, on the farthest names, or a setting (ADR 0044 if users split).

Plan: one Opus-class pass (the owner, 2026-12-11: "Setting is good (off/far/all) but we always want tap to inspect."). A setting "Distances on names" in the sky views' Layers: Off, Far ones (default; names past about 30 km carry "34 km"), All; a tap on any name always shows its card with the distance. Files: `HorizonLabels.kt` (the wider box), `PanoramaPlot.kt`, `HorizonScreen.kt`, the setting and its help. Sky goldens and screenshots at each level.
