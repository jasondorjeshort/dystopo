---
date: 2026-12-29
status: resolved (T638)
area: android / contours, kept trips
promoted_to: docs/reference/android-online.md
---

# Contour lines vanish along a kept trip when its server has no elevation there

## Question
In the update test of T587 the contour lines around a kept trip were nearly gone, before the update and after it. Why, and since when?

## What was tried
- The share of line pixels in the same view was measured before the trip was kept, after it, and after the update; also in a view 13 km away.
- The same was measured on the released v0.1.61.

## Result
| View | Share of contour lines |
|---|---|
| at the trip, before it is kept | 9.3 % of the pixels |
| at the trip, after it is kept (v0.1.61) | 2.7 % of the pixels |
| at the trip, after the update | 2.7 % of the pixels |
| 13 km away, before and after the update | 9.4 % of the pixels |

- By reading: the trip's area notes "the source has none" for elevation, and that note is picked before the elevation of an offline map which covers the place.
- It is older than T587: v0.1.61 does the same.
- The test's server answers 404 to every tile. On a phone it takes a server without elevation there, and an offline map that has it.

T638, in unit tests over an offline map or another area with elevation and a newer kept trip with notes alone (before the change, red):
- The note was the block's pick, and `HeldTiles.find` gave it for the tile. So what is made from elevation on the phone had nothing to read: contour tiles,
  seen; by reading the shade tiles, the sun shade and the cliff sides, which take the same look (`PickedElevation`). After the change the shade tile is the same
  with the trip as without it, to the pixel. Climb figures were not looked at.
- The point read (`heldPoint`: the height readout) found no height there at all.
- The sky views' terrain read (`HeldFirst`) had the real height all along: it passes over a copy without bytes.
- A second cause: a trip's notes reach z15. Over a map to z13 the look ended at the notes' zoom, as if they were tiles, so the lines stay blank even with the first mended.

Mended: `find` passes over an elevation note to the next copy with the tile, and the look goes on to the wider zooms under a note. Where there is only the note it
is still held and not asked of the network.

On the emulator, offline map Rainier, a trip kept at Paradise while the server answered 404 to every tile (302 tiles, the trip `done`), the app restarted before each
pair of views; the step `area-readers` of `tools/areas-part.py`, which fails where a view after keeping differs by more than a twentieth:

| View | Before | Kept, offline | Kept, online |
|---|---|---|---|
| z14, the app before the change | 9.9 % | 1.9 % | 1.9 % |
| z14, mended | 9.9 % | 9.8 % | 9.7 % |
| z12, either app | 8.8 % | 8.8 % | 8.8 % |

- The lines were gone at z14 only; why z12 kept them was not looked into, so that view guards and shows nothing of this defect.
- In the frames the hillshade stood in both apps.

## Next
- Nothing open on the lines. Whether a route's climb figures took the note was not looked at; the height at a point, which did, is mended.
