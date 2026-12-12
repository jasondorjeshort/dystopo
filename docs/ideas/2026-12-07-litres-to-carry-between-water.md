---
date: 2026-12-07
kind: feature
related: [2026-10-31-cross-before-noon-stream-timing.md]
---

# Litres to carry: how much water each dry stretch of a route needs

Source: coordinator (claude-opus-5-5), the owner's request for a brainstorm; offered and accepted by the owner; not sanity-checked.

`shared/.../routing/WaterAlong.kt` already lists the water along a route. The gaps between sources are the dry
stretches. Give each gap's row a range in litres, from its length, its climb and the day's temperature (the
`awc-metar` source when online, a month-and-latitude default otherwise), with the reasoning shown. Leave out a gap
shorter than a set length. The owner, 2026-12-07: "We'll probably do a water-watching wave at some point; file this for now."

Waits: the owner, 2026-12-11: "as recommended: rest until the water-watching wave". Trigger: the water-watching wave is planned.
