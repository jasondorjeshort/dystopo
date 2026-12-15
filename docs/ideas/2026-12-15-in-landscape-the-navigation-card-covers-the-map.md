---
date: 2026-12-15
kind: bug
related: [2026-12-13-the-trip-card-header-runs-under-the-top-row-at-font-2.md]
---

# In landscape the navigation card covers most of the map

Source: the owner, from the last alpha's reports (a screenshot of a phone in landscape, default font scale); the trip-card idea is the same family at font 2.0.

Navigating a route with the phone in landscape, the navigation card (turn arrow and instruction, "End" distance and time,
Heading up / Stop) spans nearly the full width and about half the height, centred over the map. The map shows only in thin
strips around it, so the route line and the position are mostly hidden. The card is built for portrait, where a band under
the top row leaves the map visible below it.

Anchor: `androidApp/.../app/nav/NavOverlay.kt` (`navCardCap`, `NavCard`, the `least` floor "landscape at font scale 2.0
leaves no band at all"), `CardBands.navBand`; `GET /nav` `layout.navCard` reports the band.

## Open
- Shape: a narrow card pinned to one side in landscape (map keeps the rest), or a compact one-line strip (arrow, instruction, distance) with the rest behind a tap.
- Which side, given the right-hand chips and the left-hand map row; whether the same applies to the free-tracking card.
