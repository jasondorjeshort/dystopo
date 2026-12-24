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

Plan: one Opus-class pass, low in the queue, after the snow pass of `2026-10-29-trail-corrections-from-tracks.md`, whose table this reuses.
(1) `shared/.../routing/`: that pass's rule is set wide (snow possible), which would warn too often here, so the same table also gives a
"likely" height for a date and a latitude, in both hemispheres; a pure function takes a route's `ProfileSample`s and a date and answers that
height, the metres of route above it and the metres with no height known. (2) `TripControls.kt`: one line under the profile of a saved Walk,
Hike or Bike route, for today's date on the phone, in the user's units, the height rounded: "Snow likely above 5,500 ft in late May: 2.1 mi of
this route", and that it is a guess from date and height. No line when nothing is above it, and nothing that reads as "clear" or "safe". Not on
a drive (`2026-12-13-seasonal-road-closures-on-drives.md`) or a straight line. (3) `GET /routes/{id}` reports the answer and takes a `date`;
a devtool command does the same for a GPX route. Verify: unit tests (winter, late spring, August, the southern half, all above, none above, no
heights); `./gradlew check`; an emulator frame of the card near `rainier`. Out of scope: a date the user sets (it comes with
`2026-11-01-pre-trip-briefing-for-a-route-and-a-date.md`, which has the date picker), the router, real snow data, a notification.
