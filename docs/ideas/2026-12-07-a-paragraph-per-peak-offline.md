---
date: 2026-12-07
kind: feature
related: [2026-12-02-research-a-better-rule-for-which-names-the-sky-views-show.md, 2026-12-07-unnamed-peaks-by-true-prominence.md]
---

# A paragraph per peak, offline

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked. Moonshot.

Store a short summary of each named peak from Wikipedia (CC BY-SA, attributed; a `sources.json` entry first) in the
pack, matched through the OSM `wikidata` or `wikipedia` tag. Tapping a peak's name in any view (map, Horizon,
Panorama, List) shows it. The four views already draw peak names, and this gives them something to open. Anchor:
`shared/.../search/PlaceKind.kt` and the search index's peak entries. Open: the bytes per pack; languages.

Plan: Wikipedia summaries (the owner's (b), 2026-12-11, against the recommendation). First a `sources.json` entry (CC BY-SA, attribution and the share-alike notice). Then one Opus-class pass: tilebuild keeps the OSM `wikidata` or `wikipedia` tag on peaks, the pack carries the summary text with its attribution, a tap on a peak name in the four views opens it (anchor `shared/.../search/PlaceKind.kt` and the peak entries), a debug route reports it. The pack field is listed in the report as a data format change (ADR 0033). Out of scope: languages beyond English.
