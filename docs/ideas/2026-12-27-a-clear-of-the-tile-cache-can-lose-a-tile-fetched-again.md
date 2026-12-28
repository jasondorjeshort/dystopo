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

Plan: one Opus-class pass in `TileCache.kt`. The same gap stands wherever an entry leaves the index under `lock` and `deleteFile`
follows outside it: `clearWhere`, `clear`, `trim`, `remove` and the two other callers of `deleteFile`. (1) One helper for all of them deletes a removed
key's file under a lock for that key (a fixed number of locks by hash), and only if the index does not hold the key again and no
`put` of it is under way (`putting`). (2) `put` holds the same lock while it moves its file into place; one that fails after
a delete was skipped for it removes the old file itself. (3) `lock` and the journal's lock are never held while waiting for a
key's lock, and no disk work moves under `lock`: a clear of many tiles must not hold up the map.
Verify: `TileCacheTest`, through the seams `putHook` and `removeHook`: a `put` between the index removal and the delete keeps its
file, red first, for `clearWhere`, `trim` and `remove`; a failed `put` leaves no file without an entry; the clear's time over a large cache
is as before.
Out of scope: the two smaller things above; they lose nothing. No open task of wave 61 owns `TileCache.kt`.
