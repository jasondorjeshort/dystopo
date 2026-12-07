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
