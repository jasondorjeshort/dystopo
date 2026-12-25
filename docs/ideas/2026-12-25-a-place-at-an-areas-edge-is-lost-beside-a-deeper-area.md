---
date: 2026-12-25
kind: bug
related: []
---

# A place at an area's edge is lost beside a deeper area

Source: coordinator (claude-opus-5-6), from T580's second device run and its judge.

With one downloaded circle near Paradise, search finds Bumping Lake, about 35 km away, from a z11 tile at the circle's edge.
With a second circle beside it, it does not. One place of 1,094 was lost that way in the test. v0.1.60 did not read z11
tiles, so it never had the place.

Cause, read from the code: `SearchShards.scan` takes as a copy's leaves only its deepest tiles in a block. Where the second
circle has a z12 edge tile in the same block, the z11 tile beside it is no leaf, and z11 is not one of the zooms read
above a z12 leaf. The same rule cuts a river outside both circles into three entries.

Mend: decide tile by tile whether anything deeper lies under it, in place of one depth for the whole block; about 15 lines and tests.
Every shard is built once anew after it, so it goes in before the block alpha or with another change of the shards' key.
Test: two copies in one block, one ending at z11 and one at z12 on other ground, give the names of both.
