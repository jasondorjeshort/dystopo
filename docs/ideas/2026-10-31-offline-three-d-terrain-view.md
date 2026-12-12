---
date: 2026-10-31
kind: feature
related: [2026-10-29-viewshed-and-peak-labels.md]
---

# An offline three-dimensional terrain view from the pack

The DEM pack is a terrain mesh waiting to happen. MapLibre renders terrain from a raster-dem source and the app
already serves Terrarium tiles from the pack through the loopback server, so a tilted, draped view of the valley
ahead, with the route, the shade and the viewshed on it, may be a style change and a camera pitch rather than a new
renderer. A moonshot in polish rather than plumbing: the hillshade and contours must still read on the slopes, labels
must not swim, and the phone's cost at z14 with terrain on needs measuring. The first slice is a "3D" chip that tilts
the camera over the pack's DEM at one exaggeration, driven by a debug route, with screenshots at Paradise. Open:
MapLibre Native's terrain support on the pinned version; the exaggeration as a setting or one value.

Recorded 2026-10-31 at the close of wave 23 from the coordinator's list, moonshots included at the owner's invitation.

Waits: the owner, 2026-11-11: "use recommendations": wait for upstream terrain. Trigger: MapLibre Native for Android ships terrain (a `terrain` style property); then the first slice as the idea says (the "3D" chip, one exaggeration, a debug route, screenshots at Paradise). Our own renderer stays out unless the owner asks.
