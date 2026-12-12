---
date: 2026-12-11
kind: feature
related: [2026-12-11-a-been-there-index.md, 2026-12-07-unnamed-peaks-by-true-prominence.md]
---

# A summit register between phones

Source: coordinator (claude-opus-5-5), a triage; offered and accepted by the owner; not sanity-checked. Moonshot.

When two phones have logged the same summit in their summit logs (the been-there index), they exchange register entries over peer sync (`androidApp/.../app/sync/AppSync.kt`), like the paper register book at the top: who signed, when, a line of text. Only between phones that already sync; nothing goes to a server.

Question: rest this until the summit log is built, then build it as one pass on the summit log's record? Recommendation: yes, rest it: the summit log does not exist yet (the been-there index's answer, 2026-12-11, puts the index and our own summit log first, not yet on the board), and the register is a reader of it. Checked at triage: `app/sync/AppSync.kt` syncs between paired phones in pages over HTTP and the LAN listener, so the exchange has a carrier; the been-there index's own line keeps its record phone-local "never synced or uploaded without a separate choice", so the register is that separate choice: an opt-in per sync pair, sending only the summit, the date and the line of text, never the track.
Answer:
