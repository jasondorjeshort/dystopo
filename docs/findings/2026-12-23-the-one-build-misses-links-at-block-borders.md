---
date: 2026-12-23
status: resolved (T596)
area: shared / routing (the graph builder)
---

# The one graph build leaves some real ways cut at z11 borders

## Question

T577 compared routes over routing pieces with routes over one graph of the same tiles. Where they differed, which was right?

## What was tried

All 1,385 pairs of piece ends within 2 m of each other were traced against the source tiles of eight cached boxes (Rainier, two
overlapping; Mont Blanc, Sea-Tac, Spokane, Portland, Yakima, London), and the routes that differed were traced (two bike rides,
in London and Portland, read as near ties; costs not compared).

## Result

- Pieces join some ways that the one build leaves cut, and those traced are real ways. Near Rainier the two tiles' copies of one
  unpaved minor road cross the border and lie within 0.15 m of each other, yet the one graph does not join them: a walk of 12.1 km is
  given as 35.2 km. In Portland steps and a service road are missed, up to 1.6 km longer; in Spokane a footway junction 0.4 m
  from the border; in London a trunk road's junction.
- So a graph built then for an area kept as tiles (T596: not a pack's or a server's, which are built in one pass) could give a long detour, or no way, where a way crosses a z11 border
  (the pieces' own border, the only one this comparison can see).
- Why the builder missed these was not known then; the next section has it.
- The other way round, one false pair was found in London (a road's end 1.9 m from a footway it never meets); T577's rule refuses it.

## The cause (T596)

One cause for all of them, and it is not the snap or the 3 m join: both do their work. The **build by z11 partitions**
(`PartitionedGraphBuild.build`, what a phone uses for every area kept as tiles, and what T577 compared with) throws away the last piece of the road.

1. The tile built first has a point of the road up to 1 m short of the border; the road's cut end at the border snaps onto that
   point (`SNAP_M`). Near Rainier the point is 0.84 m short, in block 333/721.
2. The neighbour, built next, gets that point as a seed, and its own cut end (0.98 m away) snaps onto it, as it should: its road now
   starts 0.84 m inside the first block.
3. `GraphTiler.split` cuts that edge at the border and files the stub, 0.84 m long, under the first block's tile. The partition kept
   only its own tile (`own`), and the first block's tile was already written without the stub. So the road ends at the border, the
   first block's ends 0.84 m short, and within one file only nodes at the same microdegree join. The two components were not united either.

Evidence: a build of the same tiles in **one pass** (`RoutingGraphBuilder.build`) routes over every one of these roads; the build by
partitions of the two tiles alone reports `spilledEdges` 1 and "separate networks" (`PartitionedGraphBuildTest`, red before the fix, with the
tiles' own points):

| Place | The point the end snaps to | One pass | By partitions |
|---|---|---|---|
| Rainier, minor road | its own, 0.84 m short | 179 m | none |
| Portland, steps | the footway's end, 0.82 m short | 291 m | none |
| Spokane, tertiary | a junction, 0.82 m short | 227 m | none |
| London, minor road | a cycleway's end, 0.71 m short | 189 m | none |
| Portland, a service aisle | none: the aisle runs almost along the border, and rounding its cut end to microdegrees puts it 0.04 m across, so the stub is 1.7 m long | 106 m | none |

On the eight boxes 50 links were missed (99 steps, both ways counted), and in all 50 the node off the border lies in the
block built first or the two ends differ by the rounding alone. Where no edge was spilled (rainier-park, the Rainier pack) the file is
the one pass's byte for byte.

**Borders inside a z11 tile do not have the fault:** nothing is split or dropped at them; a partition's z14 tiles are read in one pass.
Neither has a graph built in one pass (a pack's, an end disc's).

## The fix (T596)

A partition keeps every edge whole in its own tile, also where its end lies a little across the border: that end is the neighbour's own
node to the microdegree, so the router steps over there, and the two components are united as at any other join. Left out are only the
edges that run along the partition's edge and belong to the neighbour, which has the same line. No distance is wider than before: a bridge
beside a ground-level road, a dead end short of the border and T577's false pair in London stay apart (`PartitionedGraphBuildTest`).

Links only the pieces make (steps, both ways counted) and routes that differ by more than 10 m between one graph and pieces
(hike/bike/drive), before and after:

| Box | Links | Routes differing |
|---|---|---|
| Rainier, all | 2, 0 | 7/12/2, 0/0/0 |
| Rainier, park | 0, 0 | 0/0/0, 0/0/0 |
| Mont Blanc | 4, 0 | 0/8/0, 0/8/0 (at most 16.6 m: heights at the block edges, T577) |
| Sea-Tac | 2, 0 | 0/0/0, 0/0/0 |
| Spokane | 16, 0 | 6/3/2, 4/0/0 |
| Portland | 6, 0 | 7/15/0, 0/1/0 |
| Yakima | 0, 0 | 0/0/0, 0/0/0 |
| London | 69, 0 | 6/9/5, 0/1/1 |

What still differs: the Spokane walks (next section); near ties, the Portland and the London bike ride (costs 2,755.3 and 2,754.7; 18,270.3
and 18,272.1), and the London drive (0.7 s of 360 apart where it parts; its one graph route is the one pass's). That drive was traced under T578a: two ends of one
trunk road lie 1.4 m apart on the border at longitude 0. One pass links them by an edge of 1.4 m along the border, so a turn of 47.6 degrees
between four roads is priced there (2.05 s); the pieces step across the gap by the join rule, so it is a bend of 28 degrees, which costs nothing. The ground
is the same, no link is false or missing; a turn at such a gap may be priced up to a few seconds differently.

No route of the comparison costs more than before by the planner's own measure. A few are longer in metres and cheaper: the road that is
now whole is the better one (a bike ride in Portland 3.6 km before, 5.0 km now; one near Rainier 24.0 and 28.1 km).
Two drives near Rainier that found no way now find one.

## Next

A line that passes a vertex of the block built before it, without ending there, gets a node there, but the earlier block's edge is not
split: the one pass has a junction where this build has none (`interiorJoins`: London 19, Portland 1, Spokane 1). It was so before T596 and
is not a missed link of a cut road. It makes the four walks in Spokane up to 33 m longer than the one pass's (a footway junction
0.4 m from the border), and eight bike rides of 531 in London dearer by at most 66 of the planner's metres.
A fix would split the earlier block's edge when its body is written.

An edge along the east or south edge of a partition whose neighbour is not in the area is written by neither side, as before T596. The
smallest mend: drop an edge only when `index` holds the neighbour.

Graphs already on a phone keep the fault until they are built again.
