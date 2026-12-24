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

Added 2026-12-24 (coordinator, claude-opus-5-6; offered and accepted by the owner): wind, for the avalanche half. It
moves snow onto lee slopes and builds cornices on ridge edges, so a start zone is more than a steep slope. The terrain
side is here: `shared/.../routing/ExposureAlong.kt` finds ridges (`RidgeRule`) and reads slope and aspect. The wind side
is not: the only weather in `sources.json` is airport reports, far from most ridges. An unmarked slope must never read
as a safe one.

Plan: one proposal covering rockfall runout and avalanche terrain together, avalanche at top priority (the owner, 2026-12-11: "Avalanche risk areas is 100% a priority and something we cannot fuck up. Proposal first though."): start zones, wind-loaded lee slopes and cornices (a wind source, and what may be said about them), runouts, the rule (slope cutoff against a travel angle), `dem/FlowGrid.kt` gullies with the cliff layer, and the wording near a hazard, held to the highest bar with a critic. It is the trigger of `2026-12-11-avalanche-terrain-along-a-route-on-the-route-card.md`.
