---
date: 2026-12-11
kind: feature
related: [2026-12-11-the-route-card-names-the-trails-grade.md]
---

# Hard trails styled on the map

Source: coordinator (claude-opus-5-5), a triage; offered and accepted by the owner; not sanity-checked.

Trail stretches of `sac_scale` 4 and up (alpine hiking and harder) get their own line style, so a user sees the hard part before planning a route through it. The graph already keeps the grade (`shared/.../routing/WayClass.kt`); the route card's grade line (`2026-12-11-the-route-card-names-the-trails-grade.md`) leaves map styling out of its scope. Touches the style and the goldens (`StyleParityTest`).
