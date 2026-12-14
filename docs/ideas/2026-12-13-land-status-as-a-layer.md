---
date: 2026-12-13
kind: feature
related: [2026-12-05-a-campsite-finder.md, 2026-12-11-aerial-imagery-as-a-layer.md, 2026-12-13-ask-the-terrain-one-query-over-elevation-slope-water-and-cover.md]
---

# Land status as a layer: public or private, which agency, wilderness or not

Source: coordinator (claude-fable-5-2), the owner asked; offered and accepted by the owner; not sanity-checked.

The owner, 2026-12-13, on the offer: one of the two the owner called "particularly interesting": "where are national wilderness or BLM land
around me?"

The map draws no land status. `docs/ideas/2026-12-05-a-campsite-finder.md` says so ("Where camping is allowed needs
land status, which the app lacks today"). The idea: a layer, and a line on the tap card, that say whether the ground
is public or private, which agency manages it (national forest, BLM, national park, state, tribal), and whether it
is designated wilderness; and a search that answers "the nearest wilderness" or "BLM land near here".

Source to survey: the US Geological Survey's Protected Areas Database of the United States (public domain as a
federal work; the licence and the attribution to confirm before the `sources.json` entry, which comes first:
`shared/src/commonMain/resources/sources.json`). OpenStreetMap's protected-area boundaries are already within reach
of `tilebuild/PROFILE.md` and cover other countries unevenly. Lever: it unblocks the campsite finder and answers
"may I be here" for dispersed camping, hunting and bushwhacks.

## Open
- Built into the map tiles (a `tilebuild` layer) or a separate overlay pack; its size for a state and for the US.
- How it draws without fighting the map: a tint, a boundary line with the agency's name, or only the tap card.
- The wording where the data is silent: "no record" is not "private", and a boundary is not a legal survey.
- Outside the US: which sources, or OpenStreetMap only.

Use: 2026-12-14, coordinator (claude-opus-5-5), a triage's offer: the route card says "crosses private land for 1.2 km", in the pattern of the avoided-road line (`routing/Avoided.kt`).

Plan: a survey and proposal pass, no build (a pack format phones read is a major choice: `proposal` skill, then a
critic and an ADR). One Fable-class agent, read-only on code: (1) the survey (`brief` skill, `benchmark.md`): PAD-US's
licence and attribution in its own words, its layers (fee, designation, easement) and fields (manager, GAP status,
wilderness), its size for one state and for the US, what OpenStreetMap's protected-area boundaries cover abroad, and
how other outdoor maps draw land status and word "no record"; (2) a proposal: the `sources.json` entry text, an overlay
pack of simplified polygons built by `tilebuild` or devtool against a `tilebuild` layer, how it draws (tint, boundary
and name, or the tap card only) and the tap card's wording where data is silent, and whether the geologic layer
(`2026-12-13-a-geologic-map-layer.md`) can use the same format. Deliverable: the proposal file and the survey's
figures in the report. Out of scope: any code, the campsite finder, "the nearest wilderness" search (after the layer).
