---
date: 2026-12-05
kind: feature
---

# Phones share routing-graph partitions instead of each rebuilding them

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm during wave 55's planning; offered and accepted by the owner; not sanity-checked. Moonshot.

Once the graph is built by partitions on the phone (T457, one graph tile per z14 `osm` cell, ADR 0049's C and ADR
0079's amendment of 2026-12-05), a partition is derived data keyed by its cell and the cell's version. A peer that
already built a partition for a cell at a version can send it with the cell's tiles (the peer link, `app/share/`;
ADR 0060's cell transfer T2 is a Later line), so the receiver loads it instead of building it, falling back to its own
build on any mismatch of version or graph format, as a shipped pack graph does today (ADR 0049's B). The saving grows
with every download: building is the cost a large area pays. Long term, the owner's words: "Same with part sharing
across phones."

Question: build sharing of routing-graph partitions between phones, and when? (a) not now, left at rest until T457 (the routing graph by partitions on the phone, which T472 starts) has landed and ADR 0060's cell transfer (a Later line) exists, since a partition is only shareable once it is keyed by cell and version and a peer link moves cells at all (recommended: both prerequisites are unbuilt, the saving is only measurable once T457 gives real build times, and building the transfer first would fix a graph format T457 may still change); (b) fold it into ADR 0060's cell-transfer design now, as a stated requirement that a cell's graph partition travels with its tiles, so the transfer's format has room for it; (c) not wanted: each phone builds its own partitions (a no).

Answer: "At rest for now. When I get a second phone to test both adjacent we can start building things." (the owner, 2026-12-11).
