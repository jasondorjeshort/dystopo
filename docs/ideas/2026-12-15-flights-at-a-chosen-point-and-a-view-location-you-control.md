---
date: 2026-12-15
kind: feature
related: [2026-12-07-flights-and-the-sun-below-you-in-the-look-down-view.md, 2026-12-13-the-view-location-marked-on-the-map.md, 2026-11-20-the-view-from-that-plane.md, 2026-12-01-a-recorded-flight-replayed-through-the-look-down-view.md, 2026-11-21-moonshot-which-flight-am-i-on.md]
---

# Flights at a chosen point, and a view location you control (height, in the air, following a flight)

Source: the owner, 2026-12-15 (alpha 57 report, a Horizon view screenshot at a chosen point 3,300 mi away): in earlier
alphas aircraft showed at another place; now the layer is refused with only "Satellites and flights show only at your
location." and no reason. "Showing satellites is useless", and a phone cannot have the same signal data there anyway.
"Showing flights is something I definitely want": the use is to send a friend a screenshot of the aircraft she should
see in the sky at her place. Tied to this: the view location should be more controllable, with its height settable,
forced into the air on a flight, or following a given flight.

What the code does now (read 2026-12-15, `docs/reference/android-horizon-view.md`, "from another place", T321):
- At a chosen point `HorizonPlace.layers` turns Satellites and Flights off and `disabled` mutes their buttons; the reason
  given is that satellites are what the phone hears and the flight poll is centred on the phone's fix. For satellites
  that holds. For flights it is a plumbing limit: the feed is geographic, so the poll centre could be the viewed point.
- The chosen point's height is the ground there (debug only: `POST /horizon/ui?lat=&lon=&altM=`); a user cannot set it.
- Wave 57's 2026-12-07 idea makes a tapped greyed button say why, and keeps flights gated at a chosen point.

Wanted:
1. **Flights at a chosen point**: the poll centres on the viewed point (or both centres when the point is far from the
   fix); aircraft draw on the Horizon, Panorama and Sky list as at the fix. Satellites stay off there, and a tap on the
   muted button says why ("satellites are the ones your phone hears").
2. **The view location is the user's to set**: a height (ground, eye height, or a number; a flight level), "in the
   air" as a switch (the look-down mode of T408 without a phone in the air), and following a given flight (the view
   stands at an aircraft and moves with it: the view-from-that-plane idea, as a state of the view location, not a
   one-off).
3. **A shareable result**: the screenshot is the point of the use case; the place line says what the view is from
   (a chosen point, its height, the time the aircraft positions are from).

Open (for the critic):
- **Fair use of the feed** (`CLAUDE.md`, shared sources; `sources.json`): a second poll centre doubles requests while
  the point is far from the fix. Poll only while a flight layer is shown at that point, one centre at a time (the
  viewed point replaces the fix's), the same interval and caching; whether the map's own flight layer keeps the fix's.
- Replace or add: the fix's poll replaced by the viewed point's while it is chosen, so "Back to here" restores it.
- Aircraft positions are live only: a screenshot is "now", a future time at the point has no data (name that in the
  place line).
- Whether the height and in-the-air settings fold into the existing `viewFrom` (T469) or are a second control.
- A major choice? It touches the flight data flow, so a proposal and critic per the decisions rule, ADR 0078 (one show
  switch for flights) and ADR 0077 (every view reads the same inputs) being the ones to check it against.

Built since: the owner's answer of 2026-12-18 to this file's Question ("Proposal first, whole idea") became proposal 0086
and ADR 0085's Amendment, and wave 60 built all but following: flights at a chosen point and the place line (T530, T531),
the view location's height with "In the air" (T532, T533). Left: following a given flight, passes P3a and P3b of
`docs/design/decisions/0085-following-and-the-place-line.md`, on the board's Later.

Waits: the owner, 2026-12-23: "Following an aircraft really isn't a priority I guess". Trigger: the owner raises it again; then P3a and P3b as ADR 0085's sibling file has them.
