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

## Next

The builder's own cause is not looked for yet. With T578a a phone's routes run over pieces, whose join finds these links; graphs
built as one before that, and a server's or a pack's own graph, keep the fault. Whether borders inside a piece (z14 tiles) have it
too is not measured. Task T596: the Rainier road as a test, the cause named, the missed links on the eight boxes counted before
and after.
