---
date: 2026-12-07
kind: feature
related: [2026-11-21-sun-warmed-slopes-as-a-thermal-guide.md]
---

# Rockfall runout below cliffs, as a rough guide for scrambles

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked. Moonshot.

Rock that falls from a cliff runs down the gullies below it. Combine the cliff layer the app already draws with the
flow directions in `shared/.../dem/FlowGrid.kt` to trace the steep gullies below each cliff, and shade them as a
rough guide, with a "not a hazard assessment" line like the avalanche shading's. Open: how far a runout is drawn
(a slope cutoff, a travel-angle rule); whether a route crossing one gets a note.

Question: build the rockfall runout shading, and in which shape? (a) a proposal first (recommended: a moonshot whose
rule (slope cutoff versus a travel-angle) and whose wording near a safety hazard need a decision and a critic, and the
cliff layer and `dem/FlowGrid.kt` gullies have not been combined before); (b) one pass, a conservative shading of
FlowGrid paths from cliff cells down to a fixed slope cutoff as one overlay (one data switch and one show key per view,
ADR 0068), with "not a hazard assessment", no route notes; (c) not now, left at rest. No new data source; the related
sun-warmed-slopes idea stays separate; no wave 56 or queued task overlaps.

Answer: "Rockfall runout and avalanche risk seem related. Avalanche risk areas is 100% a priority and something we cannot fuck up. Proposal first though." (the owner, 2026-12-11). So: one proposal covering rockfall runout and avalanche terrain together (start zones, runouts), avalanche at top priority, held to the highest bar for correctness and wording.
