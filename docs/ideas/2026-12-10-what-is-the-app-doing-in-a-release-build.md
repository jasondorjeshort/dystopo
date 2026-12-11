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

Plan: one Opus-class implementer, after the wave 57 notification task for the route-network build lands (it adds the progress state this reads; rebase on it, `AreaRouting.kt:105` and its `progress` map are the source).
- A "Background work" status for each held area, shown on the area's row in Offline maps (`androidApp/.../areas/AreasScreen.kt`) and as a short list on Settings > Data: Routes (ready, building N %, not built), Search index, Downloads, the tile cache's upkeep, each a line of text from existing state (no new polling; read what `AreaRouting`, the download worker and the index already keep). Strings built and shown in the report (ADR 0031).
- The same figures go into the diagnostics dump (`docs/reference/diagnostic-dump.md`) so a report from a release build carries them, and a short non-debug read for the owner's adb use stays out of scope (no debug routes in release).
- Verify: `./gradlew check`; a debug emulator with a route network mid-build shows "Routes: building N %" and then "ready"; a held area without a graph shows "not built"; screenshots of the row and the list, public area only; the dump carries the fields.
- Out of scope: the notification itself (its own task), cancelling work from this list, a log screen, and any new background work.
