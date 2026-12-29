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

Plan: one Opus-class pass, the second mend: the line stays but costs so much that a real road wins. It is not refused, since
T465 and T613 need it for an end no major road reaches. It is marked already: the card says "that stretch is a straight line"
(`LongRoutes.straightSentence`, `noMapSentence`) and the map draws it dotted (`RouteOverlay.styleOf`), so no string changes.
(1) In `JoinedRouter.kt` the straight fallback's cost in the search gets a factor or a fixed charge above any real road of up
to `STRAIGHT_MAX_M`; the time shown stays at `CONNECTOR_KMH`. (2) `MetGaps` notes only pieces whose bound is under the route's cost,
so with the dearer line the pieces of a costly real road are noted and `RouteSteps` asks for them; that closes the rare third
case. Check that the cost used to compare rounds and the one a user reads do not mix. (3) The map-edge connector
(`EDGE_CONNECTOR_M`, 5 km) stays as it is, unless the replay shows the same fault there.
Verify: `JoinedRouterTest`, a case where the line costs less than the road today (red first) and the present cases of T465 and
T613; T578d's replay over its 68 drives, none worse and the pieces built not many more; on the emulator the `joined`
step of `tools/areas-part.py`.
Out of scope: ground that is not held at all, where the marked line is the answer.
Same files as T578e (`JoinedRouter.kt`, `MetGaps.kt`, `LongRoutes.kt`, `RoutesOnUse.kt`), open in wave 62: build after it.
