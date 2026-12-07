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
new data. The owner, 2026-12-07: "Yes this should go in wave 56 IMO, very simple." The volume keys are T471 on the
board (wave 56); the larger targets wait for a later pass.
