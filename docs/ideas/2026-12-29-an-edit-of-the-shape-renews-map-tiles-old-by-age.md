---
date: 2026-12-29
kind: question
---

# Widening an area also fetches again its map tiles that are only old

Found in T619, by the owner's remark that a wider shape costs too much. The public map source gives its tiles no version, so the app calls them
stale after 30 days (`BlockPlan.newer`), and Save in Edit shape fetches every stale block of the area again beside the new ground
(`Reconciler.look`). An area widened to twice its size so costs about twice the taps of the new ground alone. Nothing says that the source has
newer tiles, only that ours are old. On the public source no refresh runs by itself: only a tap (Update, or this Save) brings them. Since T619
the sheet says how many there are: "Includes 348 tiles that replace older ones on this phone."

Tiles that the source names a newer version of (a server of one's own) are another case: they are known to be out of date.

Question: should a changed shape also renew the map tiles that are only old?

- A (recommended): no. An edit fetches the new ground alone; Update renews the old tiles when the user asks. Fewest taps, and kind to the free
  source. An area can then hold old and new map data side by side until an Update.
- B: yes, as today, with the sentence that says how many. One Save leaves the whole area equally new, at about twice the taps.
- C: ask in the sheet, with a switch "Also update older tiles", off at first. One more control to read.

Answer: A (the owner, 2026-12-29: "A.")
