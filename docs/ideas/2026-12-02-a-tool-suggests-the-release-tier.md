---
date: 2026-12-02
kind: chore
related: []
---

# A tool suggests the release tier from the parts reached, their run times and the deadline

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked.

On 2026-12-02 the owner needed a release by a departure; the tier (ADR 0076) and the finish time were judged by hand, and the fast sweep ran 25 minutes past its estimate. Wanted: `tools/sweep-parts.py` (a new flag) takes the range and a deadline, reads each gated part's past seconds from recent `summary.json` files, adds the tag build and the draft check, and prints per tier the expected finish and whether it meets the deadline. Outranks "Releases are getting very slow": it acts on the time instead of recording it.
