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

Plan: one Opus-class pass that starts as a diagnosis; the cause is not known. The default shade is the map library's own
`hillshade` layer over our elevation tiles (`MapLibreStyle.kt`), so a border between tiles is filled by the library, not by us.
(1) Compare the elevation bytes the phone serves for the z9 tiles on both sides of the edge, in the first and the second
answer: a step in the data itself, or a 200 that brings other heights than the first answer did, is ours to mend in
`TileService.kt`. (2) With the same bytes, a stub delivers the neighbours in a fixed order, both ways round, and once with a
second answer of 200 and once of 304; five clean starts each, the step across the border measured as above. (3) If the order
or the second answer decides it, try one refresh of the elevation source once the view's tiles are in (`DemSourceRefresh`),
and keep it only if the step goes and no frame is blank or drawn twice in sight. (4) If nothing on our side changes it, write a finding with the
numbers and close this: it is barely visible, and not worth a patched library.
Read first `docs/findings/2026-12-26-a-light-line-in-the-shade-past-a-maps-box-in-the-first-frame.md`: the same layer, also of
unknown cause; run its next step in the same pass.
Verify: the test above, with the frames viewed. Out of scope: the edge at a map's box at z13.6 (T568's follow-up) and our own
shade tiles (`ShadeTiles.kt`). No open task of wave 62 owns these files; wave 63 takes the shade bugs.
