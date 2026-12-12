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

Question: how to get unnamed prominent peaks, which is a data build (a prominence pass over the DEMs, a pack field, a threshold setting) and not one pass? (a) a proposal first (`proposal` skill, critic, ADR 0064-style) that settles the algorithm (key col search, cost at range scale, per-region build step), the pack field for computed peaks and how the Horizon name rule uses the true figure instead of `PeakRim.kt`'s local stand-in (recommended: a pack format and a tilebuild step are major choices, and the rule idea `2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md` should be settled with it); (b) a cheap interim: a survey agent only, measuring how many 300 m peaks are unnamed in two public ranges (Mont Blanc, Glacier/Waterton) to see whether the work earns its cost; (c) not now. No new source: the DEMs are already in `sources.json`; the hand-built list is not fetched. Check against the Map-data rework tasks on the board before building, since they change the pack build.

Answer: "Proposal first. But note in Colorado and California the prominence rule is 300 FEET, not meters. This is intentionally incredibly low because people want to climb as much as they can. For most of the world it's 500m. This links in to our peak bagger been-there list from earlier (not sure which is first or second, could be same wave though). We also may find sources for unnamed peaks (including or better than listsofjohn which is paid). Worst case we can pull it from the topo data but with a ~ aka ~13541." (the owner, 2026-12-11). So: a proposal; the threshold is regional (300 ft in Colorado and California, 500 m most elsewhere); a source survey for unnamed-peak lists; fallback a peak from the DEM labelled by its height with a tilde ("~13541"); linked to the been-there index and summit log (2026-12-11-a-been-there-index.md), possibly the same wave.
