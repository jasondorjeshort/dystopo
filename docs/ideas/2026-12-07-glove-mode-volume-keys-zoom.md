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

Question: T471 (wave 56) builds the volume-key half only (a synced setting "Volume keys zoom the map", off by default, map view in front); for the second half, larger touch targets for the map's buttons (the position column in `androidApp/.../app/controls/RecenterButton.kt`, the layers control, the activity chip `app/activity/ActivityChip.kt`, the Flights toggle `app/aircraft/FlightsToggle.kt`, all 48 dp today), what shape? (a) one setting "Large map buttons" on the Settings page `map`, off by default, growing those buttons to about 64 dp and their text with it, built in one pass after T471 and T470 merge (recommended: gloves are an occasional need and a layout that crowds the map for everyone would be a cost, the setting follows T471's pattern so it reuses its control, help-text and baseline work, and a survey for the size is one question inside the pass under ADR 0044); (b) one setting "Glove mode" that turns on both the volume keys and the large buttons together, replacing T471's row (a rename of what T471 builds, so only if the owner wants a single switch); (c) not now, left at rest after T471 (the volume keys alone may be enough).

Answer: "Volume buttons should zoom regardless of any settings - or do something else logical on other screens, one day, if there is anything else logical. Large buttons should be a setting but it also means reducing the number of things on the screen to make room for them, perhaps." (the owner, 2026-12-11). So: T471's "Volume keys zoom the map" setting goes (always on, map in front); "Large map buttons" is a setting, and its pass also decides what leaves the screen to make room.
