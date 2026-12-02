---
date: 2026-12-02
kind: chore
related: []
---

# A fast release's notes catch up with its checks

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked.

ADR 0076's fast and urgent tiers publish with the line "Fast release: checked on the parts these changes reach and from the draft; the full checks follow." When the full sweep on the tag comes back, `tools/release-notes.py` (a new mode) rewrites that line in the published notes: green, "The full checks passed on <date>"; red, the parts that failed and the follow-up release that fixes them. The published notes stay true without anyone remembering. Outranks "One release sheet from a sweep and its reruns".
