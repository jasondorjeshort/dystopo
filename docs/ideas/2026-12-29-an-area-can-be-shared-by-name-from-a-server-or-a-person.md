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

Plan:
- A proposal and a critic first (`proposal` skill): it is a format and a server route that other phones will read.
- Two steps. (1) The server keeps named areas and lists them; "From server" shows them, and a tap opens the area's sheet with its size.
  The files in `/catalog` stay served for older apps. (2) "Share" on an area's row gives a link or a small file that opens the same sheet.
- With (1) built, the catalogue's client and `PackDownloader` leave the app; until then T589 keeps them.
- Verify: an area made on a server and one shared from a phone arrive on a second phone with the same name, outline and detail; a link
  taken back answers no more; no share sends tiles, tracks or a position.

2027-01-01 (T634): the proposal is written, `docs/design/proposals/0090-shared-areas.md`, and reviewed twice; the owner answered its
question 1 ("1a"). `docs/design/decisions/0090-a-shared-area-is-a-small-file.md` decides step (2)'s file. Step (1), the server's list, and the link wait for the
proposal's questions 2 to 6. Nothing is built.
