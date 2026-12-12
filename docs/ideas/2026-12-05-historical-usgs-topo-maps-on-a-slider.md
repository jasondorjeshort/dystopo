---
date: 2026-12-05
kind: feature
---

# Historical USGS topographic maps under today's map, on a slider

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm (an experiment run outside this tree, three offers from one commit); offered and accepted by the owner; not sanity-checked. Moonshot.

USGS's historical topographic map collection (scanned quadrangles back to the 1880s; USGS works, so public domain, to be
confirmed and given a `sources.json` entry before any fetch) shows old trails, mine roads, cabins and place names that
today's map has lost. A slider fades the georeferenced scan of a chosen edition over the current map, which helps
route-finding on abandoned lines and pairs with the lidar trail finder
(`2026-12-05-trails-cut-into-slopes-found-in-1-m-lidar.md`). Raster scans are large, so the first question is the
size per quadrangle and whether a tiled copy exists that may be read under its terms.

Question: take historical topographic maps as a new raster source, and how far? It is a new data source and a new overlay
kind (a georeferenced raster under a slider), so it is yours; nothing on the board covers it, and the licence,
the size and a tiled copy are unknown. (a) one read-only survey agent first (recommended: the collection's terms and
courteous-use limits, scan size and format per quadrangle, whether a tiled or georeferenced copy may be read, the
coverage at `rainier` and `glacier`; a finding with a draft `sources.json` entry; no code); (b) not now, left at rest;
(c) a proposal now for the overlay and storage shape, before any survey.

Answer: as recommended: a read-only survey agent first (the owner, 2026-12-11).
