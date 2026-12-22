# 0074. A large area in direct mode is downloaded in parts, each started by a tap

Date: 2026-12-01
Status: accepted
Superseded in part by 0089 (`0089-one-kind-of-map-download.md`): the fixed cut into parts; one tap a download stands.

Record: the owner's choice in chat, 2026-12-01; no proposal (a change to how ADR 0060's direct-mode rule is kept,
after the source's own terms changed).

## Context

ADR 0060 (2026-11-11) made direct mode keep to the public vector source's terms: each download at most 3,000 tiles
and 50 MB, larger areas through a server, and "a split that only evades the cap is not built", because the terms
then said nothing of splitting. The terms as read on 2026-12-01 (openfreemap.org/tos, recorded in ADR 0073's
Context) say: "larger areas or long routes can be saved as several separate downloads, each started by the user".

The owner, on v0.1.50 the same day: a large Less-detail area downloaded long ago is refused at the cap ("needs about
N map tiles, and the public map source allows 3,000 a download"), and asked "Surely we should just break the large
area up somehow to meet the tos." The cap counts every vector tile of the plan, held ones included, so a large area
can never be downloaded or refreshed whole in direct mode. Offered three ways to start the parts (a next-part button,
a list of parts, one tap queuing all), the owner chose the next-part button (2026-12-01).

## Decision

- **Parts.** In direct mode, an area whose plan exceeds 3,000 vector tiles or 50 MB (the estimate the cap already
  uses) is cut into parts, each within both limits with a margin: a row-major split of the area's tile range at
  its deepest vector zoom into rectangles, each part taking the shallower zooms' tiles that its rectangle covers (a
  shallower tile shared by two parts goes to the first). Parts do not overlap, so no tile is planned twice. The cut
  is a pure function in `shared` of the plan (bounds, zooms, detail) and is stable: the same area always gives the
  same parts, so a part's state survives restarts and updates.
- **One tap per part, in order.** The area's row reads "Part k of n saved" and offers one button, "Download part
  k+1". Each tap starts exactly one part as one download under the existing limits (3,000 tiles, 50 MB, 4 parallel
  requests, the app's User-Agent); finishing a part never starts the next. Update on a split area works the same
  way, part by part, for its vector tiles; elevation is not under this cap and updates as today (T407, T413, T416).
  Retry restarts the part that stopped.
- **One area to the rest of the app.** Search, routing (ADR 0073), the outlines, the budget and Remove see the
  area as one; a partly downloaded area is drawn and searched where its parts are held.
- **Unchanged:** the cap with a server set (none; a server has its own limits); an area within the limits (one
  download, no parts shown); the refusal sentence for a Download card request, which now adds that the area will
  download in n parts.
- **Out of scope:** a list of parts to pick from (the second option, not chosen; revive if the owner asks to choose
  which part first); one tap for all parts (not within "each started by the user"; revive only on the source's
  written leave, ADR 0060's request).

## Consequences

- A large area becomes possible in direct mode at the cost of n taps; n is the plan's vector tiles over about
  3,000, so a very large area takes many taps.
- The download record gains a part index and per-part state; old records migrate as one part (ADR 0033).
- ADR 0060's "a split that only evades the cap is not built" stands for automatic splitting; this split is the
  one the terms describe.

- Prediction, check by 2027-01-15: the owner's large area is held whole in direct mode through parts, and no
  report says a part started without a tap.

## Amendment 2026-12-05: a download stopped at the cap continues on its tap

The coordinator's technical choice, after T461's measurement, a read-only survey of published practice and a critic
(no proposal: the phone's download loop and its wording, not a format or an interface others read).

- **Why.** T461 measured a dense part against the estimate the cut uses (constant bytes per tile per zoom, sampled on
  sparse ground, `AreaManifest.estimate`): the part of the Netherlands holding central Amsterdam about 107.5 MB
  against 33.8 MB estimated, 3.2 times over (z14 34 kB a tile against 10, z13 49 against 10, z12 72 against 25; the
  figure's unit, wire or gunzipped, was not stated). The phone already stops a direct download at the cap by its
  counted bytes (T369: `AreaLimit.directBytesReached` reserves the requests in flight times the largest tile seen),
  so such a part ends partial at about half its tiles. The critic found the gap: the count lives in the job's memory
  only, and a part that stalls, pauses or restarts goes on by itself with the count back at zero, so one tap could
  fetch a dense part whole.
- **The rule.** T369's stop stays the one rule. A download's counted bytes (and the largest tile seen) are kept with
  its cursor, so a stall, pause or restart within one tap continues the count; a new tap starts a new count. A part,
  or an area not cut into parts, that ends at the cap waits for its tap and never goes on by itself; the tap
  continues it from its cursor as a new download, which the terms allow ("several separate downloads, each started
  by the user"). The cut and its n are unchanged; on dense ground a part takes more than one tap, and the wording no
  longer promises exactly n taps. The bytes counted are the gunzipped bytes the fetch hands over (the connection
  undoes gzip itself), at or above the wire bytes, so the count is conservative.
- **Not chosen.** Re-cutting the rest with a stored per-zoom correction (it breaks every reader that holds progress
  by part index, a per-area average is wrong in space, and the stop already guards the cap); a shipped density grid
  (no validated proxy for tile bytes; the population grids carry attribution terms); a lower part limit on dense
  ground (the same missing signal); raising the constants everywhere (over-splits sparse areas). An honest n on
  dense ground is given up; revisit with a local density signal (the held parent tile's bytes) if taps grow too many.
- Built by T464.
