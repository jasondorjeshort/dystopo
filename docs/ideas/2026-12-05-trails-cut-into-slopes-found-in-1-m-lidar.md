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

Plan: one Opus-class devtool experiment (the owner, 2026-12-11, as recommended): a command that finds bench candidates in a public 1 m area such as `rainier` (`3dep-1m`), draws them over OSM paths as a PNG and reports counts, how many already have a path nearby, and a hand-checked sample. No app change, no upload; its result decides whether an overlay is worth a proposal.
