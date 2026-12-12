---
date: 2026-12-07
kind: feature
related: [2026-12-07-a-paragraph-per-peak-offline.md, 2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md]
---

# Unnamed peaks found by true prominence, computed from the elevation model

Source: the owner, answering a brainstorm offer, 2026-12-07.

The owner: in some ranges many real peaks (300 m of prominence) are unnamed, so many maps leave them off. A
hand-built peak list the owner named records them better, but its data may not be public. "We'd LIKE this to be
available but from where?" The app has no true topographic prominence today. `horizon/PeakRim.kt` uses a local
stand-in (elevation over the median of nearby candidates; "no prominence in the map's peaks"). A source we can use
is the elevation model itself: compute each summit's prominence (the drop to the key col on the way to higher ground)
from the DEMs already in `sources.json` (Copernicus worldwide, the 1 m and 1/3 arc-second national products where
they exist), as a build step per region. Peaks above a threshold, named or not, then enter the pack, the unnamed ones
labelled by their height. The OSM `natural=peak` nodes give names where mapped; the computed ones fill the gaps. The
hand-built list is not fetched unless its terms allow it (not yet checked). Open: the threshold (a setting with a
researched default; 300 m was the owner's figure); the computation's cost at a range's scale (the key col can lie far
away); how the Horizon view's name rule uses the true figure.

Plan: a proposal (the owner, 2026-12-11: "Proposal first. But note in Colorado and California the prominence rule is 300 FEET, not meters... For most of the world it's 500m... Worst case we can pull it from the topo data but with a ~ aka ~13541."). It settles the key-col algorithm and its cost, the pack field for computed peaks, a regional threshold (300 ft in Colorado and California, 500 m elsewhere), how the Horizon name rule uses the true figure instead of `PeakRim.kt`'s stand-in, a source survey for unnamed-peak lists, and the fallback label ("~13541"). Settle it with the names rule research and the been-there summit log; check the map-data rework tasks first.
