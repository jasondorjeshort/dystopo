---
date: 2026-12-28
kind: question
related: []
---

# Edit shape may count, and fetch, the map tiles an area already has

The owner's recording of v0.1.61-alpha: three larger shapes of one finished area said about 42,700, 49,000 and 60,000 map tiles. Worked out
from the shapes, that is all of each new shape's map tiles, the old shape's 26,000 included, while the gigabytes fit the new ground alone. If so
the taps are nearly twice what the new ground needs (20 against about 11).

Not known: whether `Reconciler.cost` takes the old map blocks as stale, unversioned or worse than the source's (then the fetch is an update,
and the sentence should say so), or miscounts blocks that are met. To find out: an area whose tiles an older app fetched, moved into
blocks, then widened; read `POST /areas/{id}/edit`'s dry answer against the store.
