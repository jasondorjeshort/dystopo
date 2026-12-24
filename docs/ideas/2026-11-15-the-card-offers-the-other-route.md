---
date: 2026-11-15
kind: feature
related: [2026-11-14-drive-speed-falls-on-winding-roads.md, 2026-11-14-drive-stops-and-signals-cost-time.md, 2026-11-16-the-clock-time-at-each-point-of-a-route-and-the-sun-there.md]
---

# The card offers the other route: pick the trade on the card, not in Settings

Since T285 a least-fuel drive plans the least-time route as well, in the background, only to print "about N % less
fuel than the least-time route, M min longer" (`FuelComparison` in the phone's `routing/RouteControls.kt`,
`RoutePlanner.planLeastTime`). The second route is thrown away. Wanted: both on the card and on the map (the other
one drawn faint), each with its time and its fuel against the other, and a tap chooses; Plan drives for becomes the
default the card opens on. The owner, 2026-11-15: do it, definitely.

## Open

- Under Least time the second plan (least fuel) would run for every drive: its cost on a long route, and whether
  it runs at once or on a tap.
- When the two are the same road the card says nothing, as now under 3 %.
- A route the server planned: the server would have to return both.
- 2026-11-15 (T290, from the idea "the route card says why this route", deleted with that task, whose cheap half it
  built): when the routes differ, each row may say why in the words of the cost table, such as "2 turns fewer, 300 m
  longer". The table is `TileRouter.price` (devtool `route --breakdown --against`, the phone's `GET
  /route?breakdown=1`); the survey of 2026-11-15 found no app that says in words why a route was chosen.
- 2026-11-16, the owner, on whether Plan drives for is a setting at all: "Rather than have this option it'd be better
  to give the user several options for the route choice itself. This path: +1% gas -1% time, or something. So
  probably this setting could go away once that's done." And yes to a tap on the fuel line that shows where the
  saving comes from (the bullet above). Read against the Plan below (the coordinator): its two rows, each with its
  trade against the other, are the first step and stand. Removing the setting and offering more than two routes come
  after it and are not in the Plan: where a third route comes from when there are two metrics is research (ADR
  0044). The percentages must be the profile's first (finding
  `docs/findings/2026-11-15-a-drive-as-a-speed-profile.md`: by the profile least fuel adds about -3 to 3 % of time
  on the two town drives, so many trades will read as next to nothing).

Use: 2026-12-10, the owner (claude-opus-5-5): a long bike route given at twice the highway's length and about 10,000 ft of climb (`2026-12-10-bike-routes-shut-out-of-trunk-roads.md`) wants the card to offer the other route for bikes too; the owner: "our 'weighting' isn't actually cheapness", so each route is named by a measure the rider reads (shortest, least climb, quieter roads), never as the cheaper one.

2026-12-11: merged from 2026-11-15-a-drive-is-a-speed-profile.md, whose Plan is spent (pass one built as T291: `routing/SpeedProfile.kt`, devtool `route --profile`; finding `docs/findings/2026-11-15-a-drive-as-a-speed-profile.md`). Its remainder: the amendment of ADR 0063 (fuel charged from the profile, not the full regain from 20 km/h at every priced turn) and the card's line from the two routes' profiles (the board's Later, T291's line), after the build-process wave the owner picked for next; the card's percentages must be the profile's. The owner, 2026-11-15, on the profile (a moonshot): "Sure?". Ideas standing on the profile: `2026-11-16-the-clock-time-at-each-point-of-a-route-and-the-sun-there.md`, `2026-11-16-a-warning-before-a-sharp-bend-while-driving.md`, and how the limits could be fitted to a driver in `2026-11-15-drive-and-hike-pace-learn-from-your-own-tracks.md`; the winding-roads and stops-and-signals ideas feed the profile as inputs.

Came up again: 2026-12-23, the owner (claude-opus-5-6): a walk in winter sent over a pass with 5,000 ft of climb where a road leads round to the next valley (`2026-10-30-season-aware-routing.md`). On foot the other route would be the least climb, or the one that keeps to roads; the Plan below leaves walks out.

Plan: drives first, one implementer, phone only, after ADR 0063's amendment has settled the fuel percentages (T291, `docs/tasks/later-to-t299.md`).
Build: the second plan is kept, not dropped (`RouteSession.compareLater`; `RoutePlanner.planLeastTime` becomes "the other preference", so a
Least time drive plans least fuel in the background). `RouteOverlay.kt` draws it faint under the first. The card shows two rows, Least time
and Least fuel, each with its time and "about N % less fuel" or "M min longer", the chosen one marked; a tap on a row or the faint line
swaps them for this trip. The rows take any pair of measures, so walks and bikes reuse them. One row, as today, when the two differ by under
3 percent and a minute, for a server's plan, or under Quicker planning; a "working" row meanwhile. Debug: `GET /route` carries both,
`POST /route/choose`. Done when: unit tests of the rows and the swap; the sweep's `drive` step captures both lines; the second plan's ms and bytes on
the public drives, cold and warm; strings in the report. Out of scope: a server returning two routes, a third route, hike and bike.
On landing, keep the file with walks as its next Plan: Fastest beside Least effort, effort a cost for choosing the route only, never its time.
The owner, 2026-12-23: "it's 'faster' yet takes more energy and is fatiguing", then "We can ignore it for now...but the option may still be a
good idea": no hurry, and today's choice on foot stands. An ADR 0044 survey picks the model (energy per metre climbed against walked, where
`CostModel.slopePenalty` weighs time alone, by Naismith or the walker's `PaceFit`), and whether it is a row, a setting or both; then bikes.
