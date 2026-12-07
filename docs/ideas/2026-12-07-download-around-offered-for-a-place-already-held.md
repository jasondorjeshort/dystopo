---
date: 2026-12-07
kind: bug
related: [2026-11-22-one-what-does-the-phone-hold-here-function.md]
---

# "Download around <place>" is offered for a place the phone already holds in full

Seen in the owner's screenshots on v0.1.55 (2026-12-07): a chosen search result inside a held area at Full detail
still shows "Download around <place>" under the search box. A read-only Opus reader found that the offer
(`aroundLine` in `androidApp/.../app/search/SearchOverlay.kt`, T414) shows for any chosen result near the view and
never asks whether the result's surroundings are already held. Suggested: hide the offer, or say "Already on this
phone", when the circle it would open is wholly inside held areas or packs at the detail it would fetch (a "what
does the phone hold here?" read, `2026-11-22-one-what-does-the-phone-hold-here-function.md`).

Plan: one implementer (Opus-class), after wave 56 merges (T445c rewrites `AreaPicker.kt`'s around flow and the offer
opens its editor circle; the chip this idea hides is the entry to it). Files: `app/search/SearchOverlay.kt` (`aroundLine`
and the offer at `:310-320`; `ui.selectedNear`), the search state that computes `selectedNear` (`app/SearchRoutes.kt`
reports the line, `:140`), a pure helper beside it `heldAround(circle, ledger)` that asks the cell ledger
(`app/areas/CellLedgerFormat.kt`, `packs/Holdings.kt`; the same read as `GET /areas/cells`) whether every cell the circle
would fetch is held at the detail it would fetch, packs counted. When held: the offer is replaced by a muted
"Already on this phone" line (ADR 0031: wording built and shown in the report). Tests: a JVM test for the helper (held,
partly held, held at a coarser detail, held by a pack) and an `aroundLine` case; verify on the emulator in
`rainier` held at Full and at a place outside it (screenshots of both, `GET /search` state). Out of scope: the general
"what does the phone hold here" function (the related idea), stale cells (T443c: held-but-old still counts as held).
