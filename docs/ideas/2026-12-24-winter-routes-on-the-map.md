---
date: 2026-12-24
kind: feature
related: [2026-12-07-snow-cover-from-satellite.md]
---

# Winter routes on the map: ski tours, snowshoe and nordic tracks

Source: coordinator (claude-opus-5-6), the owner asked for a brainstorm; offered and accepted by the owner; not sanity-checked.

OpenStreetMap holds winter routes as `piste:type`: `skitour`, `hike` (snowshoe and winter walks), `nordic`, `sled` and
`downhill` (https://wiki.openstreetmap.org/wiki/Key:piste:type). Nothing here reads the tag: the outdoors profile keeps
the summer classes only (`TRAILS` in `tilebuild/.../OutdoorsProfile.kt`). A layer of its own in the profile, drawn by a
"Winter routes" row under Layers that is off by default, would show them.

The US is thin. Counted on 2026-12-24 (Overpass, ways tagged `hike`, `skitour` or `nordic`): 8 in a box around Mount
Rainier, 413 in one around Mont Blanc. In the whole world (taginfo): `nordic` 183,951, `downhill` 122,941, `hike`
11,913, `skitour` 8,179, `sled` 5,176. Only maps built with the outdoors profile would show them; the public online map
has no layer for them. To count again, name a User-Agent: Overpass answered 406 to curl's own.

Outranks `2026-12-07-snow-cover-from-satellite.md`: the data is already in the extract the server builds from, with no
new source, no clouds and no band maths.

Waits: at rest — "Yeah, do that please. Interesting ideas." (the owner, 2026-12-24)
