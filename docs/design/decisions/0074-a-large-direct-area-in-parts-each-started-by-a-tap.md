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

## Amendment 2026-12-05: a part is held to the cap by its real bytes

The coordinator's technical choice, after T461's measurement and a read-only survey of published practice (no
proposal: the cut's algorithm, not a format or an interface others read).

- **Why.** T461 measured a dense part against the estimate the cut uses (constant bytes per tile per zoom, sampled
  on sparse ground, `AreaManifest.estimate`): the Netherlands at z8 to z14 cut into 11 parts, the part holding central
  Amsterdam about 107.5 MB against 33.8 MB estimated, 3.2 times over (z14 34 kB a tile against 10, z13 49 against
  10, z12 72 against 25). The cut's 10% margin cannot absorb that, so a dense part would pass the source's 50 MB,
  which the terms set per download. The survey found no published model that predicts tile bytes from density;
  vendors cap by tile count and read the real size afterwards.
- **The rule.** A part never passes the cap in real bytes. The download counts each fetched vector tile's bytes (the
  same gunzipped bytes the estimate and the store use, which stays under the wire bytes the terms can count) and
  ends the part at a tile boundary before the next tile could pass the cap. The tiles the part did not reach stay
  lacking; the next tap's part is cut from the lacking tiles with a per-zoom correction (measured over estimated, from
  the area's own fetched tiles, never below 1), which the area's record keeps, so the cut stays a pure function of
  the plan, the held tiles and the stored correction and survives restarts. A part ended at the cap reads as saved;
  the row's n may grow ("Part k of n" counts the parts the current cut gives).
- **Not chosen.** A shipped density grid (no validated proxy for tile bytes, and the population grids carry
  attribution terms); a lower part limit on dense ground (needs the same missing signal, wrong on sparse ground
  the other way, no guard on a miss); raising the constants everywhere (over-splits sparse areas).
- **Stability** (the Decision's "the same area always gives the same parts") now reads: the same plan, held tiles
  and stored correction give the same parts. Progress is by tiles held (T461's `lacks`), not by part index.
- Built by T464 (the pure correction and re-cut) and T444g (the phone counts bytes, ends the part and stores the
  correction).
