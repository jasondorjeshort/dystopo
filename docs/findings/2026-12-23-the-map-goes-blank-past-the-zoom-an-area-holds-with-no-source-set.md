---
date: 2026-12-23
status: resolved
area: android / vector and contour tiles, downloaded areas, no source set
promoted_to: docs/reference/android-online.md
---

# The map goes blank past the zoom an area holds, with no source set

## Question

The owner's report of 2026-12-02 (from an idea file, deleted with this finding): offline over a large lake, the water draws up
to about z12.9 and beyond it the map is blank or shows stray boundaries. Where does the water go?

## What was tried

On an API 35 emulator, v0.1.55's debug build against `task/T565b`'s, public lakes only.

- **The cut of a wider tile loses no water:** 7,833 cached tiles cut to deeper zooms, none without the water its parent had.
- **A lake seen earlier to z12, a server set**, then airplane mode, and a server that hangs, answers a web page, an error 500
  or nothing: both builds draw the water at z13 to z14.5 (the empty answer on v0.1.55 only). Not the cause.
- **Two areas on the phone, one held to z13 and one to z14, no server and no direct reading**, over a lake in the first
  (`rainier`): v0.1.55 draws it at z13.4 and z13.9 and is blank at z14.0 and z14.5, hillshade alone. Reproduced.

## Result

The style asks the map for tiles to the deepest zoom anything on the phone holds. With no source set, `TileService.osmTile`
cut a missing tile only from an offline map's ancestor (`packWider`), never from an area's: every deeper tile over the
shallower area answered 404, and the map drew nothing in its place. Contours went the same way.

T565b takes the ancestor from any copy the pick knows (`HeldTiles.read`) and makes contours and shade over the area's wider
elevation (`HeldTiles.makesOver`; `PickedElevation` since T568). The same four views then draw the lake, its name, the trails and the contours.

This is the one state found that gives the owner's symptom. Whether the phone was in it on that flight is not known; were it
seen again with a server set, it is another cause.
