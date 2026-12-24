---
date: 2026-12-07
kind: feature
related: [2026-10-13-s-pen-features.md]
---

# Glove mode: the volume keys zoom the map, and the main controls grow

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked.

In the cold, gloved fingers miss small targets and pinching barely works. Two parts. First, the volume keys zoom
the map view in and out by one step, as a setting (nothing in `androidApp/src/main/kotlin` reads `KEYCODE_VOLUME`
today). Second, larger touch targets for the map's own buttons (recenter, layers, the activity chip). Neither needs
new data. The owner, 2026-12-07: "Yes this should go in wave 56 IMO, very simple." The volume keys are built (T471,
merged 2026-12-08: "Volume keys zoom the map", Settings › Map options, off by default); the larger targets wait for a later pass.

New: 2026-12-23, the owner: in mountaineering mitts (worn under about 30 F, wind chill included) "you simply cannot use a phone with them", and in thinner gloves "I'd rather just take off the gloves"; so larger buttons help neither case, and the coordinator (claude-opus-5-6) recommends dropping that half of the Plan and keeping the volume keys that always zoom. Controls that work in mitts are ideas of their own, dated 2026-12-23.

Plan: one Opus-class pass after T470 merges (the owner, 2026-12-11: "Volume buttons should zoom regardless of any settings... Large buttons should be a setting but it also means reducing the number of things on the screen to make room for them, perhaps."). T471's setting "Volume keys zoom the map" goes: the keys always zoom with the map in front. A new setting "Large map buttons" grows the position column, the layers control, the activity chip and the Flights toggle to about 64 dp, and the pass decides which of them leave the screen to make room, shown in screenshots (ADR 0031).
