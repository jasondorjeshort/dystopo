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

The owner, 2026-12-23: in mountaineering mitts (worn under about 30 F, wind chill included) "you simply cannot use a phone
with them", and in thinner gloves "I'd rather just take off the gloves", so larger buttons help neither case and are
dropped. "Zoom in/out though is already quite useful and is something we should definitely have. Yet there's also value to
actually being able to control the volume."

Plan: one Opus-class pass, for wave 62 (the owner, 2026-12-23, to the coordinator's proposal: "All of that sounds good").
It replaces the owner's 2026-12-11 "regardless of any settings". (1) The setting "Volume keys zoom the map" stays and is on
by default; a phone where the user has set it keeps its value. (2) With the map in front the keys zoom, as now; while the app
is speaking they change the volume (`NavSpeech.kt`, a new case in `VolumeKeyZoom.decide`); elsewhere they stay the system's,
as now. (3) `VolumeKeyZoomTest` for the new case and the default; a debug route run with speech under way; the help text says
all this. Out of scope: larger buttons, what a held key does (`2026-12-23-a-held-volume-key-steps-through-three-views.md`).
