---
date: 2026-12-02
kind: feature
related: [2026-11-20-horizon-view-from-another-place-and-saying-where-it-is.md, 2026-11-22-the-views-as-equal-tabs-the-map-is-not-home-and-settings-is-a-view.md]
---

# View sets: the four views again with another origin or other overlays

The owner, 2026-12-02 (moonshot, "needs a lot of sanity checking"): duplicate views, a Map with one track and another with a different track, a Panorama from here and another from a peak top; or "viewsets", the four views with different overlays or origin points (GPS, a peak top, a trailhead), with a second toggle above the view; a power-user feature, off by default.

An independent read-only check (2026-12-02, after the owner asked for one) read the code at 79eda248: one instance of each view; other origins exist (View from here, Sky from here, `ViewSwitch.openAtSelection`). Most topo apps have a single map; multiples are a GIS and desktop pattern. Each instance multiplies memory (MapLibre views, horizon sweeps), state and sync, while heap and slowness reports are open. Verdict: weak for now; the cheaper 80% is a pinned second origin or a hop history (the 2026-11-20 idea). Shelved.
