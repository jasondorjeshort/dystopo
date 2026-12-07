---
date: 2026-12-02
kind: question
related: [2026-10-29-viewshed-and-peak-labels.md, 2026-12-01-towns-below-named-in-the-look-down-view.md]
---

# Research a better rule for which names the Horizon view shows

Source: the owner, after a small-plane flight of 2026-12-02 (cloudy the whole way, so no visual check of the views).

The owner: "The algorithm to decide what to display in horizon isn't very good. Let's do a full research pass sometime and find a better one. Currently it seems to prioritize stuff near the horizon versus things with better view. And it doesn't just seem area based. Things right below us (looking down) rarely or never show." A read-only research pass (published label placement for sky and terrain views, prominence and visibility weighting) before any change; the look-down case is a test.


Plan: first one read-only survey agent (Opus-class: this is a design benchmark; `brief` skill, `benchmark.md`, ADR 0039; no code, no edits outside a finding the coordinator files). Deliverable: published practice for naming peaks in sky and terrain views (PeakFinder-style panoramas, label placement literature: priority by prominence and visibility, angular-density limits, importance-weighted greedy placement) and a measurement on the current rule. Measure with the existing tooling, not a new build: `GET /horizon` `peaks` candidates (`score`, `order`, `named`) from a public aloft position (`POST /location` aloft over `rainier` or `montblanc`, about 8,000 m), the Panorama's names, and `devtool` panorama output; report where the score `4.0 Dn + 2.5 Hn + 1.5 An + 1.0 Pn + 0.5 En` and the density gap (`HorizonLabels.kt`, `docs/reference/android-horizon-view.md`, the names section) put names against the "better view" (visible area, prominence, sight clearance) the owner wants; whether the look-down case lacks names in the inner circle because there are no peaks there (at 8,000 m the -60 degree ring is about 4.6 km from the ground track, so few peaks can stand inside) or because of a rule (`LookDown.NAMES_M`, the ring placement); and a recommended rule with a replay of it on three public viewpoints (Paradise, Columbia Crest, Mont Blanc), as PNGs. The build is a later pass on the finding's result, a Question to the owner only if the finding turns up a choice of how many names or of what is shown. Overlaps: T468 (the mark snap, not the choice of names) and the density idea (`2026-12-04-density-settings-for-everything-the-sky-views-draw.md`, Fewer/Normal/More over the same rule): the finding feeds both.
