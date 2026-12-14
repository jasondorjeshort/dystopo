---
date: 2026-12-13
kind: bug
related: []
---

# The trip card's header runs under the top row at font 2.0

Source: wave 57's closing sweep (`a11y` part, screen `trip-offer:2.0`), T470's follow-up; filed by T491, not baselined as a settled thing.

At font scale 2.0 the trip card (`scr_trip_offer` in `tools/android-a11y.py`: a trip planned in direct mode, open in the editor)
is tall enough that its header row (the trip's name, "Zoom to route", "Done") sits at the top of the screen, level with the
status bar, where the map's top row (Search places, the gear, Offline maps) is drawn over it. In the frame
(`a11y/100-trip-offer-2.0.png` of the sweep) the title and the distance line are half hidden behind the search field, and
"Zoom to route" and "Done" overlap the top row's controls: the tool reports them as `overlap` (bounds 163,40 to 320,78 and
334,40 to 391,78 dp), and they are the entries `trip-offer:2.0` "Zoom to route" and "Done" in `tools/a11y-baseline.json`,
there as known findings, not as accepted design. At 1.0 the card fits below the row.

Anchor: the trip card in the route editor (`routing/` card layout, `app/MapInsets.kt` for the top inset the card is given),
the top row's overlay. The fix is a layout one: the card caps its height at the space under the top row and scrolls its
body (header pinned), or the top row hides while a card of that height is open.

## Open
- Which of the two: a capped, scrolling card (keeps the search field) or a hidden top row (more room). The route card at
  font 2.0 may already have a rule the trip card should share.
- Whether the same holds for the other tall cards at 2.0 (route-details, the download card): the replay lists only this one.
