---
date: 2026-12-26
status: open
area: android
---

# The faint light line in the shade past the Mont Blanc map's box shows in the first frame after the app's start; the elevation tiles do not cause it

## Question
Where does the faint light line in the shade along a z13 tile border past the Mont Blanc map's box come from? It was seen while T572d was tested.

## What was tried
T572d (ab9152d97) and main (83c4bc4b) on an API 35 emulator, seven rounds by turns. Each round installed one build over the other, then three times: the map off, the place viewed, airplane mode, the map on, a frame at z12. That is 21 frames a build.

## Result
- The first frame after the app's start had the line 7 of 7 times on both builds.
- Later frames had it 2 of 14 times on T572d and 0 of 14 on main, too few to tell the builds apart.
- The elevation tiles are the same with and without the line. The renderer (MapLibre) makes this shade itself.
- So the line is neither T572d's nor the elevation data's. The cause is unknown.

## Next
- Separate the app's start from the look at z11 before it: either may be what matters.
- Compare the order of the tile requests in the runs with and without the line; not read yet. All 42 logs, `frames.txt` (which frame had the line) and one frame of each kind are in `<repo>/out/t572d-seam/`, local to the PC this was run on.
