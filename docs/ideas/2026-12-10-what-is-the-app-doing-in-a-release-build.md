---
date: 2026-12-10
kind: feature
related: []
---

# A release build says what the app is doing and what is ready

Source: coordinator (claude-opus-5-5), a spark from a wireless adb session on the owner's phone; offered and accepted
by the owner 2026-12-10; not sanity-checked.

On 2026-12-10 the only way to tell that the area's route network was building, and how far, was adb: a release build
has no debug routes, the build's progress (`AreaRouting.kt:105`, partitions done of total) is shown nowhere, and its
staging is in private storage. A notification covers work while it runs (the wave 57 entry on the board); this covers
the before and after: a line or small page (Settings › Data, or the area's row in Offline maps) listing the app's
background work with its progress (route network, search index, downloads, the tile cache's upkeep) and what is ready
for each held area ("Routes: ready", "Routes: building 40 %", "Routes: not built"). The same figures go into the
diagnostics dump so a report from a release build carries them.
