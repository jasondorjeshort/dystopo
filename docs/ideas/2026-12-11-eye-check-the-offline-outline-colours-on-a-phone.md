---
date: 2026-12-11
kind: chore
related: [../findings/2026-11-23-outline-colours-by-map-detail.md]
---

# The owner's eye-check of the offline outline colours on a real phone

Source: a chore agent (claude-sonnet-5-5) for the coordinator, closing the finding `../findings/2026-11-23-outline-colours-by-map-detail.md`, whose build (T366) is merged and whose only open item is a look by the owner; recorded at a findings close, not yet seen by the owner.

T366 drew every Offline maps outline by its map's level (`androidApp/.../areas/DetailOutline.kt`): one indigo ramp, darker by day and lighter by night, width and dash rising with detail, grey and dotted for a map that is off, teal and filled for the area being drawn. ADR 0031 has the owner adjust a look afterwards. What the owner is to judge on a phone, outdoors if possible: whether four indigo steps read apart in daylight; the casing's weight; the widths and dashes; the draft's teal and the Off grey at night; the label's place and whether the key sits well on the picker card; the level names ("Less detail", "Medium detail", "Full detail", "Not used", "Area being drawn").

Anchor: the Offline maps list's Show on map and the picker card, `docs/reference/android-app.md` (Offline maps, T366). Done when the owner has looked and any change is a task.

Question: do you want to take this look yourself, and when? It is yours alone (a pass cannot judge four indigo steps in daylight), so the choice is only whether it waits on you or is closed as accepted. Recommendation: the first option, because ADR 0031 has you adjust a look afterwards and the finding stays open until someone has looked.
Options: (a) you look at the next phone session and write what to change under Answer, which becomes a task; (b) `Waits: at rest`, looked at when you next use the Offline maps picker outdoors; (c) accept the colours as built and close the finding.
Answer: as recommended: the owner looks at the next phone session and writes the changes here (the owner, 2026-12-11).
