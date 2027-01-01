---
date: 2026-12-29
kind: feature
related: [2026-11-01-share-links-carry-the-map-options.md, 2027-01-01-building-a-map-on-the-server-is-not-usable-yet.md]
---

# An area can be shared: a named outline that a server or a person offers, downloaded as any area

Source: the owner, 2026-12-29, answering T589's question whether the ready-made maps of the user's own server go with the old pack code.

The owner: "A named map drawn on your server that you download makes a lot of sense. But this is really just downloading an area. A means
of sharing areas would be real helpful."

What is there today:
- A server lists ready-made maps as files (`GET /catalog`, `docs/SERVER.md`), and the app downloads the file ("From server" in Offline
  maps, "Choose from server" at the first start). It is the last flow with a downloader of its own beside the areas.
- An area is already a small record: a name, an outline, a detail. `POST /area` reads one, and `docs/SERVER.md` documents its fields.
- A phone nearby can hand over its areas with their tiles (T586). There is no way to give only the outline, to somebody far away.
- A saved route has a link through the server (`POST /sync/share`), with a list and a way to take it back. An area has none.

What is shared is the name, the outline and the detail, not the tiles: the phone that receives it downloads them from its own source, with
the size shown first, as for an area drawn by hand.

## Open
- An outline tells where somebody lives or goes. Nothing is published by itself; each share is one act of the user, and can be taken back.
- What a changed or withdrawn area on the server does to the phones that took it.
- A server with elevation or map data the public sources lack: the area must then come from that server, and say so.

2027-01-01 (T634): `docs/design/proposals/0090-shared-areas.md` weighs the ways, reviewed by a critic twice. The owner answered its question 1 ("1a", a larger box).
`docs/design/decisions/0090-a-shared-area-is-a-small-file.md` decides the file. Nothing is built.

Plan:
- **Decided, to build (ADR 0090):** "Share" on an area's row gives a small file with the name, the outline and the detail; opening it opens the area editor. An area placed around a
  point goes out as a larger box. First the spike that settles the file's ending and type, then the record, opening, sharing.
- **Not decided, not to be built from this block:** the server's named areas under "From server" (the proposal's questions 3 to 5), a link (question 6), and whether "Share with a nearby phone" follows the same
  rules (question 2). They wait for the owner's answers. Until the server's list is built, `GET /catalog`, its client and `PackDownloader` stay.
- Verify: an area shared from a phone arrives on a second phone with the same name, detail and previewed outline; no share sends tiles, tracks or a position.
