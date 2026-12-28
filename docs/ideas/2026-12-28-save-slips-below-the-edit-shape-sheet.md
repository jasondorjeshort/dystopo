---
date: 2026-12-28
kind: bug
related: []
---

# Save slips below the edge of the Edit shape sheet

On the owner's phone, v0.1.61-alpha, seen in a screen recording: while a saved area is reshaped, Save stands in view under "Working out
the sizes". When the sizes come and the area takes more than one tap from the public map source, three lines about the taps push Save
half out of the sheet. The user has to scroll, and every further drag of a corner moves the button up and down again.

The sheet is one scrolling column (`AreaPicker.kt`), Save included. To weigh: Save kept in place under the part that scrolls, or room
kept for the lines while the sizes are worked out.
