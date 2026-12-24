---
date: 2026-12-24
kind: feature
related: [2026-12-05-historical-usgs-topo-maps-on-a-slider.md]
---

# Photograph the trailhead's map board and lay it over the map

Source: coordinator (claude-opus-5-6), the owner asked for a brainstorm; offered and accepted by the owner; not sanity-checked. Moonshot.

The board at a trailhead can show what no public map has: a new reroute, a closed loop, numbered posts, local names.
Photograph it, match a few points on the photo with the same points on the map, and the photo lies over the map at a
strength you choose. Later the app lines it up by itself from the trails it already knows. Both halves are here: the app
places a picture on the map by its four corners (`ImageSource` in `androidApp/.../app/viewshed/ViewshedOverlay.kt`) and
has one owner of the phone's camera (`androidApp/.../app/camera/CameraOwner.kt`).

Outranks `2026-12-05-historical-usgs-topo-maps-on-a-slider.md`: the same way of drawing, with no new data source.

## Open

- A board drawn as a bird's-eye view, or not to scale, never fits by its corners.
- The drawing is someone's work: the photo stays on the phone, never synced or sent.

Waits: at rest — "Yeah, do that please. Interesting ideas." (the owner, 2026-12-24)
