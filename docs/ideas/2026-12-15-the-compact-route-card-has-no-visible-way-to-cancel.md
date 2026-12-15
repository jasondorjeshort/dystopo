---
date: 2026-12-15
kind: bug
related: []
---

# The compact route card has Go and Save but no visible way to cancel

Source: the owner, from the last alpha's reports (a drive route planned and showing, the card compact); the cause was read from the code by the coordinator, not yet reproduced on a device.

With a route made, the card opens compact: the headline, the mode chips (Walk, Hike, Bike, Drive, Line), Go, Save and "More". The owner could start the route but found no way to cancel or leave it from this screen. Clear is there, but only on the expanded card: `CardActions` lists `GO, SAVE, FIT, CLEAR, MORE` and the compact layout (`RouteCardLayout` in `app/routing/RouteControls.kt`, T479) keeps Go, Save and the "More" tap, folding Fit and Clear behind it. A user who does not guess that "More" holds Clear is stuck with a route on the map.

Anchor: `RouteCardLayout`, `CardActions.REST` and `CardActions.forPhase("route")`; the `Cancel` word already exists for phases where nothing is made yet (T265).

## Open
- Shape: Clear (or a close mark) shown on the compact card beside Go and Save, or a close mark in the card's corner, or a swipe down that clears.
- Whether Fit also belongs on the compact card.
