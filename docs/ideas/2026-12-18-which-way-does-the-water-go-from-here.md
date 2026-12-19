---
date: 2026-12-18
kind: feature
related: [2026-10-31-cross-before-noon-stream-timing.md, 2026-12-07-rockfall-runout-below-cliffs.md]
---

# Which way does the water go from here?

Source: coordinator (claude-opus-5-5), the owner asked for a brainstorm; offered and accepted by the owner; not sanity-checked.

Tap a point: the flow grid traces the downhill path from it to the first mapped stream, trail or road, and
marks where that path crosses a cliff. It is the lost walker's "follow water down" rule with its known trap
shown. Anchors: `shared/.../dem/FlowGrid.kt` and `Drainage.kt` (T165), `androidApp/.../app/CliffTiles.kt`.

Outranks `2026-12-07-rockfall-runout-below-cliffs.md`: both are safety guides drawn from terrain, and this
one reuses a grid the app already has.

Waits: at rest — "Record them all (at rest for now)" (the owner, 2026-12-18)
