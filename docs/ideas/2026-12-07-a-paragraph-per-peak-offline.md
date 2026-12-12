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

Question: which source for peak summaries, a new data source and so the owner's choice? (a) Wikidata only, short description, elevation and the like (CC0, no attribution burden), matched through the OSM `wikidata` tag, with a `sources.json` entry first (recommended: no share-alike text in every pack and small bytes per pack; the code does not read the `wikidata` tag yet, so tilebuild must keep it); (b) Wikipedia summaries (CC BY-SA, attribution shown with the text, share-alike on the packed text, larger packs, the languages question); (c) not now. Either way: a `sources.json` entry with licence and attribution comes first, then a Plan: tilebuild keeps the tag, the pack carries the text, a tap on a peak name in the four views opens it (anchor `shared/.../search/PlaceKind.kt` and the peak entries), a debug route reporting it. Overlap: none with wave 56; related to the prominence idea only through the peak records.

Answer: (b) Wikipedia summaries (the owner, 2026-12-11, against the recommendation): CC BY-SA text, so each pack carries the attribution and the share-alike notice; a sources.json entry first.
