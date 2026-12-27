---
date: 2026-12-27
kind: bug
---
# A clear of the tile cache can lose a tile that is fetched again at the same moment

Read in the code while the wave 61 sweep's first red was placed (T583a), never seen on a device; v0.1.60 reads the same.
`clearWhere` in `TileCache.kt` drops the index entry under the lock and deletes the file outside it. A `put` of the same key
in between (a tile no area held at the check, then pinned and fetched again by a download that starts during the clear)
loses its new file. The next read repairs the index, so online it is fetched again; offline the tile is missing until then.

Two smaller things of the same clear: it cancels no fetch under way, so a few tiles of the last view can land after it (counted,
and taken by the next clear); and `configure` in `OnlineService.kt` makes a new fetcher without cancelling the old one's requests.
