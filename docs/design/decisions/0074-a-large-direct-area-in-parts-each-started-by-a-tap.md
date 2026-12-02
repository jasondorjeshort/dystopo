# 0074. A large area in direct mode is downloaded in parts, each started by a tap

Date: 2026-12-01
Status: accepted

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
