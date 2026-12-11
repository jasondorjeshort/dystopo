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

Plan: one Opus-class implementer; the bike-weights question (`2026-12-10-bike-routes-shut-out-of-trunk-roads.md`) need not be answered first, and the card's line reads whatever weights are current; it edits the card in `RouteControls.kt`, so it goes in series with wave 57's route-build task and the route-planning-screen pass. The first pass covers the certain avoidances (a class closed to the mode, a private or no-access way), not the heavily weighted ones.
- `shared/.../routing/TileRouter.price` and its `--breakdown --against` table (T290): add a pure `Avoided` finder that routes the same ends with the mode's class closures lifted, and reports the named road (or its class and ref) when that route is under 70 percent of the length of the chosen one and uses a closed class; commonTest on a synthetic graph with a valley highway and a track pass.
- `PlannedRoute` (`shared/.../routing/`) carries `avoided` (name, reason, length saved); the card in `androidApp/.../routing/RouteControls.kt` shows one line, "Avoids <road> (closed to bikes here)", and a tap plans through it as a via (`PlannedRoute.via`); wording built and shown in the report with screenshots (ADR 0031).
- Verify: `./gradlew check`; `route --breakdown --against` on a public area (Rainier, a road a bike route avoids) printing the field as JSON; an emulator screenshot of the card; the tap re-plans through the road.
- Out of scope: weight changes, the "Avoid busy roads" setting, a second line when several roads are avoided (the longest saving only), the web page.
