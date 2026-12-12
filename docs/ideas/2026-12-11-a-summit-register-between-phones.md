---
date: 2026-12-11
kind: feature
related: [2026-12-11-a-been-there-index.md, 2026-12-07-unnamed-peaks-by-true-prominence.md]
---

# A summit register between phones

Source: coordinator (claude-opus-5-5), a triage; offered and accepted by the owner; not sanity-checked. Moonshot.

When two phones have logged the same summit in their summit logs (the been-there index), they exchange register entries over peer sync (`androidApp/.../app/sync/AppSync.kt`), like the paper register book at the top: who signed, when, a line of text. Only between phones that already sync; nothing goes to a server.
