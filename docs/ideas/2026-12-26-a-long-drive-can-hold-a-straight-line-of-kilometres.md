---
date: 2026-12-26
kind: bug
related: []
---

# A long drive between two maps can hold a straight line of kilometres

Source: coordinator (claude-opus-5-6), from T578d's replay on the PC and its first review; by reading and by replay, not seen on
a device.

A drive between two maps that lie apart joins each map to the major roads. Where the start's only way to them is missing on
the phone, the join falls back to a straight line (T435, the fallback in `JoinedRouter`): in the replay a line of 9 km, in a
route that costs less than the real one, so it is preferred.

When it is seen:

- while the missing part of the road network is being built (T578d); the real route then replaces it, even where it costs more;
- for good, where the ground beyond the map is not held, or the building was cancelled or refused (the card then has its line);
- suspected and rare: a short drive whose real road costs so much more than the line that the missing part is never asked for.

The root: a straight line costs less than the road it stands for, so more map can make the route dearer.

Mend, to decide: a straight line past some length (a few hundred metres) is no way to join a map; or it costs so much that a
real road always wins; and the card and the map show such a stretch as "no road known", not as road.
Test: the replay's case; the route is refused or marked, never shown as an ordinary road.
