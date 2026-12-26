---
date: 2026-12-26
kind: bug
related: []
---

# A faint straight edge in the shade at z8 where elevation tiles meet

Source: coordinator (claude-opus-5-6), from T568's device frames.

At z8 a faint straight edge runs through the shade south of the Rainier map, where elevation tiles of zoom 9 meet. It is
barely visible. The step in brightness across it, on a scale of 0 to 255, where rows nearby differ by about 9: 17 in two
runs of main; with T568 17 in one run and 28 in another, and 28 once on an earlier head of T568. The stronger form was not
seen on main, in too few runs to say it never has it. The frames differ only in the 1 to 4 pixels beside tile borders.

Unproven cause: the shade's border filling between neighbour tiles depends on the order the tiles arrive in. In the run
with 28 the map's second ask for the neighbour tiles was answered 200, in the runs with 17 it was 304.

Test: the same view from a clean install, the neighbours delivered in a fixed order, both ways round; the step across the
border is no larger than between rows inside a tile.
