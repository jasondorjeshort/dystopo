---
date: 2026-12-23
status: open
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
- So a graph built today, for an area or a pack, can give a long detour, or no way, where a way crosses a z11 border
  (the pieces' own border, the only one this comparison can see).
- Why the builder's 1 m snap and its 3 m join (T524) miss these is not known. Inferred only: the ends are not the last
  node of their way, or the snap takes another node first.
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

## Next

The builder's own cause is not looked for yet. With T578a a phone's routes run over pieces, whose join finds these links; graphs
built as one before that, and a server's or a pack's own graph, keep the fault. Whether borders inside a piece (z14 tiles) have it
too is not measured. Task T596: the Rainier road as a test, the cause named, the missed links on the eight boxes counted before
and after.
