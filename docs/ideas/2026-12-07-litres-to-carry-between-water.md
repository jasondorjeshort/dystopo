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

Question: when should the litres-to-carry rows be built, given your note that a water-watching wave will come "at some
point"? (a) leave at rest until that wave (recommended: you said to file it for now, and it belongs with the other water
work, `2026-10-31-cross-before-noon-stream-timing.md` and the offline-water ideas); (b) one pass now: a range in litres
per dry gap from `routing/WaterAlong.kt` gaps (length, climb), a month-and-latitude temperature default, the `awc-metar`
reading when online, reasoning shown, short gaps left out, rows in `app/routing/RouteWater.kt`; the litres-per-hour rule
needs a survey agent first (ADR 0044); (c) fold it into the cross-before-noon task as a second water row. No wave 56 or
queued task overlaps.

Answer: as recommended: rest until the water-watching wave (the owner, 2026-12-11).
