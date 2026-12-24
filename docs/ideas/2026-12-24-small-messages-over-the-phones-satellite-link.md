---
date: 2026-12-24
kind: feature
related: [2026-10-30-mesh-breadcrumbs-for-search-and-rescue.md]
---

# Small messages over the phone's satellite link

Source: coordinator (claude-opus-5-6), the owner asked for a brainstorm; offered and accepted by the owner; not sanity-checked. Moonshot.

Where there are no towers, a phone on a carrier with satellite service can still pass a little data. Android keeps an
app off that link unless its manifest opts in (`android.telephony.PROPERTY_SATELLITE_DATA_OPTIMIZED`,
https://developer.android.com/develop/connectivity/satellite/constrained-networks). Dystopo would send only the smallest
things over it, a sealed position or a "back" note, and refuse everything large while that link is the only one: tiles,
downloads, flights, a whole sync. The way through is the relay that already carries sealed data between two phones
(`androidApp/.../app/share/RelaySession.kt`, ADR 0051); a session sends the phone's whole log today, so a small message
is a kind of its own. The online check to split is `hasNetwork` in `androidApp/.../app/online/OnlineOverlay.kt`.

It needs the relay's groups first (ADR 0051 stage 1b, not built).

Outranks `2026-10-30-mesh-breadcrumbs-for-search-and-rescue.md`: the same need, and nobody has to walk past.

## Open

- Which carriers and phones offer data and not only texts, and what it costs the user.
- The wording: it must never read as a way to call rescue.

Waits: at rest — "Yeah, do that please. Interesting ideas." (the owner, 2026-12-24)
