---
date: 2026-12-11
kind: feature
related: [2026-10-13-s-pen-features.md]
---

# Handwritten ink notes on the map

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for on the S Pen idea; offered and accepted by the owner; not sanity-checked. Moonshot.

Sketches and handwritten notes drawn on the map (an arrow to the spring, "snow here", a ring round a camp) are kept as vector ink in map coordinates, attached to a trip or a waypoint, drawn at every zoom and synced the way tracks are (`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/trips/Trips.kt`). A new kind of user data: its format goes through the data-format rule (ADR 0033).

Question: do you want ink notes on the map, which is a new kind of user data (vector strokes in map coordinates, attached to a trip or waypoint, synced like tracks) and so too big for one pass? Recommendation: not yet; if wanted, start with a proposal and a critic for the format (ADR 0033, `Trips.kt` holds the trip data it would join) after the freehand line shows what a stroke is in this app, and until then keep it at rest. A moonshot with no stylus code in the tree today.
Options: (a) proposal after the freehand line ships; (b) `Waits: at rest`; (c) not wanted, delete it.
Answer:
