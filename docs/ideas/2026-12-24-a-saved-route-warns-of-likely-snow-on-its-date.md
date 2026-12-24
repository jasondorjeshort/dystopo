---
date: 2026-12-24
kind: feature
related: [2026-10-29-trail-corrections-from-tracks.md, 2026-10-30-season-aware-routing.md, 2026-12-07-snow-cover-from-satellite.md]
---

# A saved route warns of likely snow on its date

Source: coordinator (claude-opus-5-6), a triage; offered and accepted by the owner; not sanity-checked.

A saved route's card says when the route is likely to cross snow on the day it is walked, and about how much of it: "Snow
likely above 5,500 ft in late May: 2.1 mi of this route". It is a guess from the date, the height and the latitude, the same
rule the trail corrections' Plan adds to `shared/.../routing/TrailDivergence.kt`, and it says so; it never says a route is
clear or safe. Real snow data would replace the rule if it comes.

Anchor: `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/trips/TripControls.kt` (the saved route's card).

Outranks `2026-10-30-season-aware-routing.md`: it needs no change to the router, only a line on the card.

The owner, 2026-12-24, on the five ideas of this offer: "Sure, record them all. Pretty fringe!" So it is low in the queue.

## Open

- After the trail corrections' pass, which builds the rule.
- Which date: today, or one the user sets for the route.
