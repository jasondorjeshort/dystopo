---
date: 2026-12-26
kind: bug
related: []
---

# The ground stays coarse after an offline area is removed with a source online

Source: coordinator (claude-opus-5-6), from T568's device frames.

With a map source online, ground that was fine before an area was added is coarse after the area is removed. It was still
coarse at the step's last frame, 50 to 60 s after the removal. Seen on the emulator with T568's branch; main was not run for the ground.

Likely cause, by reading only: `OnlineTiles.fetchBehind` returns at `if (!behind.add(path)) return`. A tile that has landed
stays in `behind` for the whole run of the app, also when its copy goes with the area, so it is never fetched again before
the app restarts. The line dates from T341.

A vector tile at a map's edge loses its online half in the same way: `osm/8/41/90` is 113010 bytes before the area is
removed and 27621 after. There main's own run shows the same loss, so the fault is older than T568.

Mend: a landed tile leaves `behind`, or the set is asked against what the phone still holds. A tile the source does not
have stays in it, so it is not asked for again and again.
Test: a tile lands, its copy is removed, the next view of it asks once more; a missing tile is not asked twice.

## Open

The `area_online` part counts 0 red with this in it: its check allows a coarser tile and leaves it to the frames. It needs a
check that the tiles after the removal are as deep as before the area came.
