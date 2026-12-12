---
date: 2026-12-05
kind: feature
related: [2026-10-29-trail-corrections-from-tracks.md, 2026-10-23-osm-trace-upload.md]
---

# Find unmapped trails and old roads in the 1 m bare-earth model

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm (an experiment run outside this tree, three offers from one commit); offered and accepted by the owner; not sanity-checked. Moonshot.

A trail or old road cut into a slope leaves a bench in bare-earth lidar: a narrow flat step with a cut above and a fill
below, running along the contour or in switchbacks. Flag such benches where no OSM path or track runs, offered as
"possible path" with the evidence shown, and optionally sent the way the trace upload sends tracks (ADR 0042) so a mapper
can check it. Unlike learning from tracks (`2026-10-29-trail-corrections-from-tracks.md`), it works before anyone has
walked the line. Sources: `3dep-1m` and the other 1 m products in `sources.json`. Two of the experiment's three
offers proposed it independently.

Question: build the unmapped-path finder, and in what shape? No board task covers it; it uses sources already registered
(`3dep-1m` and the other 1 m products), so it is not a new source, but a detector's false-positive rate is unknown and
sending a result to mappers is a new data flow (ADR 0042's trace upload). (a) a devtool experiment first (recommended:
a command that finds bench candidates in a public 1 m area such as `rainier`, draws them over OSM paths as a PNG and
reports counts, how many already have a path nearby and a hand-checked sample, no app change and no upload; the result
decides whether an overlay is worth a proposal); (b) a proposal first covering detection, display and the upload; (c) not
now, left at rest.

Answer: as recommended: a devtool experiment on a public 1 m area first (the owner, 2026-12-11).
