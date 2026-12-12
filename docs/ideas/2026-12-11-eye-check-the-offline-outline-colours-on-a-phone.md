---
date: 2026-12-11
kind: chore
related: [../findings/2026-11-23-outline-colours-by-map-detail.md]
---

# The owner's eye-check of the offline outline colours on a real phone

Source: a chore agent (claude-sonnet-5-5) for the coordinator, closing the finding `../findings/2026-11-23-outline-colours-by-map-detail.md`, whose build (T366) is merged and whose only open item is a look by the owner; recorded at a findings close, not yet seen by the owner.

T366 drew every Offline maps outline by its map's level (`androidApp/.../areas/DetailOutline.kt`): one indigo ramp, darker by day and lighter by night, width and dash rising with detail, grey and dotted for a map that is off, teal and filled for the area being drawn. ADR 0031 has the owner adjust a look afterwards. What the owner is to judge on a phone, outdoors if possible: whether four indigo steps read apart in daylight; the casing's weight; the widths and dashes; the draft's teal and the Off grey at night; the label's place and whether the key sits well on the picker card; the level names ("Less detail", "Medium detail", "Full detail", "Not used", "Area being drawn").

Anchor: the Offline maps list's Show on map and the picker card, `docs/reference/android-app.md` (Offline maps, T366). Done when the owner has looked and any change is a task.

Waits: the owner, 2026-12-11: "as recommended: the owner looks at the next phone session and writes the changes here". Trigger: the owner's next phone session; the owner's own look, no pass.
