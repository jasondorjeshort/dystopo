---
date: 2026-12-10
kind: feature
related: [2026-12-10-bike-routes-shut-out-of-trunk-roads.md, 2026-11-15-the-card-offers-the-other-route.md]
---

# The route card says which road it avoided, and offers to use it

Source: coordinator (claude-opus-5-5), a spark from the owner's long bike route on v0.1.56-alpha; offered and accepted
by the owner 2026-12-10; not sanity-checked.

A bike route that went over a pass rather than along the valley highway gave no hint why: the highway was closed to
bikes by its class or priced 2.5x (`2026-12-10-bike-routes-shut-out-of-trunk-roads.md`). Wanted: when the route avoids
a named road that would have been much shorter (a closed class, a private or no-access tag, a heavy weight), the card
says so in one line, e.g. "Avoids Highway N (closed to bikes here)", with a tap to plan through it anyway. Even after
the weights are fixed this lets the rider see and overrule the choice. Starting points: `TileRouter.price` and
`route --breakdown --against` (the cost table of T290), `PlannedRoute.via`, the card in the phone's
`routing/RouteControls.kt`. Wording built and shown in the report (ADR 0031).

The first pass is built (T480): the card's line "Avoids <road> (closed to bikes here)" in the expanded card, its tap
opening the help, and `avoided` in devtool's `route` JSON, for the roads a mode's class closes (trunk and motorway for
bike and foot, a road closed to cars for a drive), reported under 70 percent of the chosen route's cost. What remains:
the tap that plans through the road (a re-plan through it as a via), which waits for the bike-weights work
(`docs/findings/2026-12-11-bike-weights-survey.md`); and on foot the lifted trunk at weight 1.0 is cheaper than the
foot model's own road weights (minor 1.6, tertiary 2.5), so a foot route can name a trunk road that saves little
distance (a Mont Blanc valley walk: 1.1 km of 8.2, ratio 0.65).

Plan: one pass (Opus-class), after the bike and foot weights pass (`2026-12-10-bike-routes-shut-out-of-trunk-roads.md`,
wave 59) has merged, since that pass changes which roads are closed and re-reads the `avoided` threshold (its item 5,
which also settles the foot-weight follow-up above). (1) `Avoided.Check` (`shared/.../routing/Avoided.kt`) keeps the
lifted `PlannedRoute` it found beside `avoided`; `SessionAvoided` (`app/routing/RouteSession.kt`) holds it. (2) The
card's avoided line (`app/routing/RouteControls.kt`, the T480 row) gains a "Use <road> anyway" button beside the help
icon; it shows the kept lifted plan as the plan (no second search), its card line reading "Uses <road>, closed to
bikes here" (walkers, cars as T480's words), and a reroute from it keeps the lift; planning again from the start drops
it. (3) `GET /route` reports `lifted: true` and the road; `POST /route/avoided/use` triggers it. Verify: a unit test
that the kept route is the lifted one; the `route-avoided` step extended with the tap, frames of both card states at
font 1.0 and 2.0, strings in the report (ADR 0031). Out of scope: several avoided roads, weighted-but-open roads,
private ways, the web page. The pass deletes this file.
