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
