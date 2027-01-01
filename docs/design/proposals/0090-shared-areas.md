# 0090. Shared areas: one small record that a server lists, a link opens or a file carries

Date: 2027-01-01
Status: under review

Task T634, design only. Idea: `docs/ideas/2026-12-29-an-area-can-be-shared-by-name-from-a-server-or-a-person.md`. Read against `main` at
2bc3d5c51. T608 (what a public server tells strangers) had no branch on the remote that day; this is read against its board entry, last section.

## Question

The owner, 2026-12-29: "A named map drawn on your server that you download makes a lot of sense. But this is really just downloading an area. A means
of sharing areas would be real helpful." What travels when an area is shared, by which ways, how is a share taken back, and what happens to the phones
that took it when it changes, goes, or rests on data only one server has? It is a format and a server route that other phones will read, so it is
settled before it is built. In ten years a record written today should still open, on any app that reads it, with no server of ours in the way.

## Constraints that matter here

- **Only the name, the outline and the detail travel**: never tiles, tracks or a position (T634).
- **Nothing is published by itself.** An outline can tell where somebody lives. Each share is one act of the user; what can be taken back says so, and
  what cannot says that before it is sent.
- ADR 0089: an area is the only stored intent (item 1); the phone has one source, a setting (item 2); a delete needs an act of the user (item 7); one
  editor is the entrance (item 12).
- ADR 0059: no built-in server address. Sharing between two people must work with no server at all.
- ADR 0041: a reader checks the version, then the kind, then the fields, and refuses what it cannot read.
- `shared` stays pure Kotlin; every feature has a devtool command or a debug route; no other product's name in user-visible text.

What the code has today, by reading:
- `PeerRecord` (`share/PeerBlocks.kt`, T586) already sends exactly this between two phones: `{"name", "area"}`, where `area` is
  `AreaOfInterest.json()`, the body of `POST /area`. It travels only with tiles there.
- `ShareLinks.kt` (T67) has links for saved routes: a 128-bit token, `/s/<token>`, no-store, no-referrer, noindex, hidden in the log, a list, a
  take-back, all of a removed user's links revoked. The route is read from the owner's synced replica; areas are not synced, so a link must hold its own copy.
- `dystopo://map` and `dystopo://share` links exist; no https filter does. `OpenWith.kt` tells a file by its first bytes, then its name, then its type.
- "From server" reads `GET /catalog` and downloads files with a downloader of its own (`PackCatalogClient`, `PackDownloader`).
- **Some shapes hold a position.** "Download around here" is stored as its centre and a radius; the first start's map is a box whose middle is the
  phone's location (`FirstRun.kt`, `boxAround(fix)`). A trip's corridor is the line of the route. Sent as stored, these three break the first constraint.

## Prior art

One pass, 2027-01-01. Pages read: the CalTopo, Esri and Android ones and RFC 7946; the rest is from search results only.

- **No app was found that documents sharing the outline of an offline map.** What people share is places, routes and folders; the offline map stays a
  separate act on each phone. For Gaia GPS the [forum's advice](https://help.gaiagps.com/hc/fr/community/posts/1500000868422-Sharing-maps) is to share
  a folder by link. Nothing here settles the question by common practice.
- **The nearest case is an organisation's map.** In ArcGIS the author [defines named areas ahead of
  time](https://www.esri.com/about/newsroom/arcuser/prepare-offline-maps-ahead-of-time) and workers pick one from a list. Data is refreshed on the
  device, but a changed definition means [making and downloading the area again](https://doc.esri.com/en/arcgis-field-maps/latest/use-maps/download-maps.html?pivots=mobile-ios).
  The page does not say what a phone does when the author deletes one.
- **Links have levels.** [CalTopo](https://blog.caltopo.com/2024/01/14/map-sharing-and-visibility/): public (listed and searchable), by URL, secret (a
  long code), private. Made private, everyone who had it loses access. It calls its own short code not much security.
- **Files are the way without an account.** [Organic Maps](https://organicmaps.app/faq/bookmarks/how-to-export/) exports a list as KML, KMZ or GPX;
  [OsmAnd](https://osmand.net/docs/user/personal/import-export) has its own `.osf`.
- **On Android a web link of a host the app cannot prove it owns [opens in the browser](https://developer.android.com/training/app-links/create-deeplinks)**
  (12 and later). Servers here are anybody's, so their hosts cannot be in the manifest. Messaging apps mostly make only `https` text tappable
  ([one vendor's documentation](https://documentation.onesignal.com/docs/en/deep-linking.md)), so a bare `dystopo:` link is not enough either.
- [GeoJSON (RFC 7946)](https://www.rfc-editor.org/rfc/rfc7946.txt) gives extra members no meaning, and has no circle.

Taken from this: a list and a secret link are two different things and never turn into each other; the link leads to a page; a file is there for
everybody without a server; a changed definition is the receiver's choice.

## Options

### A. A file only

"Share" on a row writes a small file and opens the system's share sheet. The receiver opens it with the app. No server work.
Meets: no server, offline, nothing published anywhere. Fails: the owner's first wish (a map named on the server), and nothing can be taken back.
Cost: about 1.5 passes. Risk: some messengers refuse file types they do not know. Setting: none.
Exit cost: none; a reader of the format stays. Moving parts: one file type.

### B. The server only: a list and links

The server keeps named areas and links; the phone reads both. No file.
Meets: take-back, a list. Fails: two people without a server cannot share, against the spirit of ADR 0059. The link for strangers needs a server the
internet reaches; a home server on Wi-Fi gives a link that works only at home. Cost: about 3.5 passes. Setting: none.
Exit cost: links in people's messages die with the server. Moving parts: two stores on the server, a page, two routes.

### C. One record, three ways to carry it: list, link, file (recommended)

The record is the same bytes everywhere, and every way ends in the same place: the area editor, opened on the shared shape, with its live size line
and Download. Nothing is fetched until that tap.
Cost: about 5 passes in six tasks (below). Risks: three ways must stay one reader (they share one parser and one entry function); more words on the sheet.
Setting: none; each choice is made on the sheet, once per share.
Exit cost: either server part can be dropped and the file remains. Moving parts: as B, and a file type.

### D. A live shared area

Followers' phones hold a reference; the sharer's edits arrive by themselves. The sharer's phone syncs areas to the server as it does routes.
Meets: always up to date. Fails: somebody else's edit would spend the follower's data and storage, or delete maps, without an act of theirs (ADR 0089 item 7),
and an edit at home would publish itself. It needs areas in the sync log, which they are not. Cost: 8 passes or more. Setting: follow or not, per area.
Exit cost: every follower's area must be turned into an ordinary one. Moving parts: a new synced type, a follower's poll.

## Recommendation: C

It gives the owner's server list, works between two people with no server, and reuses what exists: `AreaOfInterest`, T67's links, the editor, `OpenWith`.
D is refused for what it does to other people's phones; A and B are both parts of C.

### 1. The record

```
{"format": "dystopo-area", "version": 1, "name": "Mount Rainier",
 "area": {"kind": "polygon", "rings": [[[-121.86, 46.78], [-121.66, 46.78], [-121.7, 46.93], [-121.86, 46.78]]], "bufferM": 0,
          "minZoom": 8, "maxZoom": 14, "demMaxZoom": 13}}
```

- `area` is `AreaOfInterest.json()` without its name: one parser, already used by the phone, the server and T586. The detail is its zooms, as everywhere.
  Coordinates keep the 7 decimals of the stored form, so a polygon keeps its content id and "already on this phone" is known at once.
- **Nothing else is written**: no sender, phone, server address, date, size, source, link token or reason. A writer that has more leaves it out; a test
  pins the exact key set. A reader ignores keys it does not know.
- `version` rises only when an older reader would misread the record. A newer one shows today's "This phone runs an older Dystopo; update it to use this area."
- Limits for a reader: 256 KiB; a name cut to 120 characters, control characters dropped (as `PeerRecord`); `AreaOfInterest`'s own checks. Measured with the
  form above: a box 153 bytes, 48 points 1.4 kB, 500 points 13 kB, 2,000 points (what writers simplify to) 52 kB.
- File: `<name>.dystopo-area`, sent as `application/octet-stream`, which the app's filters take already. `OpenWithRule` tells it by its content first.
- Rejected: **GeoJSON** (the circle, the buffer and the zooms would be extra members without meaning to others; one shape in two places, which may disagree;
  reading other programs' outlines is its own later feature); **KML or GPX** (no detail, and a GPX opens as a route or a track).

**What may be shared.** The user's own areas that are a polygon (a country's too), a circle or a box, at one of the four details. Not offered: a trip's corridor and
any other line (it is the route, which has a link of its own), the app's own rows, an area of an imported file (its content is the file), a record this app cannot read.
Writers refuse them, and the server answers 400 to a line of more than one point.

**Circles and boxes are sent rounded outward** (question 1). The app made their middle, often from where the phone was. A circle's middle moves to a fixed
grid a quarter of its radius apart, and the radius grows by 0.18 so that all the ground is still inside; a box's four sides each move out to a grid an
eighth of its side. The grid is fixed to the earth, so sharing twice tells no more. A 5 km circle goes out as 5.9 km, 38% more ground at most. The sender
sees that outline on the map before sending. An upright rectangle of four corners
(a box that was opened in the editor) counts as a box, the 48-point circle of over 20 km as a circle. Hand-drawn polygons go as drawn. This hides the exact spot, not the neighbourhood, and the sheet does not claim more.

**The name.** Automatic names ("Around here 1 Jan", "Drawn area ...") say when somebody was there: the sheet's name field is then empty, and "Map area" goes if left so.

### 2. The server's routes

| Route | Who | Does |
|---|---|---|
| `GET /areas` | anyone who reaches the server (question 2) | the list: `{"version": 1, "server": "<its id>", "mayList": false, "areas": [{"id", "rev", "changedAt", "share": <record>, "own": ["elevation"]}]}`, with an `ETag` |
| `POST /areas` | the keeper | adds a record; answers its entry. `id` is random (`n` and 16 hex digits), so it survives a change of shape |
| `PUT /areas/<id>` | the keeper | replaces the record; `rev` goes up by one if it differs |
| `DELETE /areas/<id>` | the keeper | withdraws it |
| `POST /sync/share`, body `{"area": <record>}` | any sync user | makes a link of this copy; answers `token`, `url`, `name`, `createdAt` |
| `PUT /sync/share/<token>`, same body | its user | replaces the copy behind the link |
| `GET /sync/share`, `DELETE /sync/share/<token>` | its user | as now; an area's entry has `"kind": "area"` |
| `GET /s/<token>`, `/s/<token>.json` | anyone with the link | the page; the record |

- **The keeper** is the admin token, or the single `token`, or anyone on a server with no token (as `/build` is there). A `users` token gets 403 on
  writing the list: one person's area must not appear in everybody's list. `mayList` tells the phone whether its token may.
  `Gate.isProtected` looks at paths only, so this needs the method too: the one change to the gate's shape.
- The list holds only what the keeper put there. It starts empty. A link never appears in it, and a listed area has no token.
- Two new files beside the replicas, never under `out/`: `listed-areas.json`, `area-links.json`. Not in `shares.json`: an older server reading that file fails on an
  entry without a route, so going back a version would lose every link.
- Limits: 256 KiB a record (413), 500 listed areas, 200 area links a user (409 with a sentence). No counts of who opened or took what are kept.
- A server from before this answers `POST /sync/share` without `route` with 400 "route=<id> required", and `/areas` with 404: the phone then offers the file only.

**The page** shows the outline on the map, the name, the size of the ground, the detail, "Open in the app" and "Download file". "Open in the app" is
`dystopo://area?d=<the record, base64url>`: the record itself, so the receiver's app never contacts an address a stranger sent it. 2,000 points make a link of
69 kB; over 96 kB the page offers the file only. Its title is "Shared map area", without the name, since messengers fetch links for a preview.

### 3. Sharing from the phone

"Share" among the row's actions opens a sheet: the name, the outline on the map behind it, what is sent, then **Copy link** and **Send as a file**. Strings below.
- The link needs a server the phone syncs with. Without one that button is not there and a line says why; the file always is.
- The link holds the copy made at that tap. Editing or renaming the area publishes nothing; the row then says the link has the earlier outline and offers
  "Update link".
- "Add to the list on <server>" is there when the map source and the sync server are one server (the phone sends its token nowhere else) and `mayList` says so
  (question 3).

### 4. Taking a share back

- **Link:** "Stop sharing" on the row. From then on every form of the link is a 404. It lasts until taken back, as a route's link does.
- **If the server cannot be reached the link still works, and the row says so.** The phone keeps the take-back and repeats it at each contact with that server.
- **Removing the area** takes its link back too, and the confirmation says it. If that cannot be done at once, the take-back is kept after the row is gone, and
  the Sync status page shows "1 link still to be taken back". `GET /sync/share` shows a user's links from any device.
- **File:** cannot be taken back. The sheet says it beside the button.
- **Listed area:** "Take off the list" on the row, or `DELETE /areas/<id>`.
- Taking back never reaches into a phone that has the area. The words say that.

### 5. A changed or withdrawn area, on the phones that took it

**From a link or a file: nothing, ever.** It was a copy; the area is the receiver's own. No tie is kept and nobody is asked.

**From a server's list:** the area keeps a small tie in its stored record, `"from": {"server": <id>, "area": "n...", "rev": 3}` (`Want` keeps keys an older app
does not know). The server is known by its id from `GET /version`, so a new address breaks nothing. The phone asks `GET /areas` when "From server" is opened, and at most once
a day when the Offline maps list is opened, only if that server is its source. No background request is added.
- **Changed** (`rev` is higher): the row says so and offers "Review change", which opens the editor on the new outline with its usual line of what Save
  fetches and frees. Save is the act that ADR 0089 item 7 asks for. Until then the phone's area stays as it was.
- **Only the name changed:** the same, with nothing to fetch. The name on the phone is the user's.
- **Withdrawn** (a readable list from the same server id without it): one line in the row's details; the area and its maps stay, and the tie goes.
  An error, a 404 or another server's answer is not a withdrawal.
- **The user edits the shape or the detail:** the area is theirs from then on; the tie goes. Renaming keeps it.

### 6. Data that only that server has

The phone has one source (ADR 0089 item 2), and this does not add a second.
- **From the list:** the list is the source's own, so the tiles come from that server and its better data arrives by itself. `own` names the layers (`elevation`,
  `map`) for which the server holds an offline map of its own that touches the area, or renders its own elevation. The editor says "With this server's own elevation".
- **From a link:** the page is on that server and shows the same line. The app opens the record without the server's address, so it downloads from the
  receiver's source, and the editor names that source as it does now. Whoever wants that server's data sets it in Settings › Sources; the page says so.
- **From a file:** the sheet says to the sender, where `own` is not empty for the area, that the receiver will not get this server's data. The file says nothing:
  the address of a home server is private (`PeerBlocks.sourceHash` hides it for the same reason).
- After a change of source ADR 0089 holds as for any area: ground that would get worse keeps its age, and "Update from ..." is the user's.

Rejected: a source per area (every reader, budget and refresh rule would need it; ADR 0089 item 2 stands), and a link that switches the source (a stranger could
point a phone at their server and see every tile it asks for).

### 7. What users would see (strings; adjusted afterwards, ADR 0031)

| Where | Text |
|---|---|
| Row action | Share |
| Sheet title | Share this area |
| Sheet | Sends the name, the outline and the detail. No maps, tracks or location are sent. Whoever opens it downloads the map from their own source. |
| Sheet | An outline can show where you live or where you are going. |
| Circle or box | The outline sent is a little larger than yours, so its middle is not the exact place you chose. |
| Buttons | Copy link · Send as a file · Add to the list on maps.example.org |
| Under the link | Anyone with the link can open it until you stop sharing. |
| Under the file | A file cannot be taken back. |
| Under the list | Everyone who uses this server sees it. |
| No server | A link needs a sync server. A file does not. |
| Own data | maps.example.org has its own elevation here. Others get what their own source has. |
| Row, shared | Shared by link since 3 Jan |
| Row, edited since | The link still has the earlier outline. · Update link |
| Row actions | Stop sharing · Take off the list |
| After it | The link no longer works. Phones that already have the area keep it. |
| Not reached | The link still works: maps.example.org could not be reached. This phone will try again. |
| Sync status, after a removal | 1 link still to be taken back |
| Remove's question, added | Its link stops working too. |
| Editor, opened from a share | Shared area |
| Unreadable | This is not a map area this app can read. |
| From server | 3 areas on maps.example.org · No areas on maps.example.org. |
| Row, changed | Changed on maps.example.org · Review change |
| Row, withdrawn | No longer on the list of maps.example.org. Your copy stays. |
| Page | Shared map area · Open in the app · Download file · This link does not work any more. |

### 8. Migration

| Who | What happens |
|---|---|
| A phone with maps from the catalogue | Nothing: they are areas already (T585, T589). No tie is made for them. |
| A catalogue download under way when its downloader goes | Becomes an area of that map's box; its half file is deleted only after the area is on the list. |
| A new app, an older server | `/areas` is 404: the app shows the `/catalog` entries as areas (name, box, full detail). One small reader stays, no downloader. |
| An older app, a new server | `/catalog` and `/out/` stay served, as the idea's Plan says. |
| A server with ready-made maps | The list starts empty; `server --list-from-catalog` shows the names and adds them on a second word. Not by itself: see T608 below. |
| An older app given a file or a link | "Not a GPX file or offline map: ..." for the file; the page's button does nothing, and the page says which version is needed. |

### 9. Build tasks, for a later wave (sizes in passes)

1. **S1, the record** (0.5): `SharedArea` in `shared/.../areas/` (write, read, limits, what may be shared, the rounding), `PeerRecord` over it with its wire form
   unchanged, `devtool area-share`. Tests: the exact keys, round trips of every shape, a line refused, the middle not recoverable from a rounded circle or box.
2. **S2, the server** (1.0; after T608, which edits the same files): the routes, both stores, the gate by method, the page, `docs/SERVER.md`.
   Tests: each route as stranger, user and keeper; a link taken back is 404 in every form; nothing of it in the log or under `out/`.
3. **S3, receiving on the phone** (0.8; after S1): `dystopo://area`, the file in `OpenWith`, one entry into the editor; several rings open without handles, as a country does.
   Debug: `POST /areas/shared`. Nothing is fetched before Download, shown by the request log.
4. **S4, sharing from the phone** (1.0; after S2, S3): the sheet, the link's life, the kept take-back. Device step: two emulators, the same name, outline
   and detail on the second; a take-back with the server down, then up.
5. **S5, the server's list** (1.0; after S2, S3): "From server" and "Choose from server" over `/areas`, the tie, changed and withdrawn, the older server.
6. **S6, the old flow goes** (0.7; after S5 has been in a release): `PackCatalogClient`'s downloads, `PackDownloader`, `CatalogOverlay` leave the app; the download under way moved.

Useful by themselves: S1 and S3 with the file half of S4; S2 with S5. Deferred: drawing and naming an area on the web page (trigger: the web map's waves; until then the
keeper lists from the phone or by `devtool area-share --list`); the record as a QR code (trigger: two people side by side without network ask for it; T586 covers
phones nearby); reading GeoJSON outlines (trigger: a user has one).

### 10. Against T608

- Its (1) and (4), nothing about visitors: `/areas` holds only what the keeper listed, and no count or time of a taker is stored. `own` tells of the server's offline maps, which
  `/catalog` lists anyway, never of cached tiles.
- Its (3), private files outside `out/`: the two new files go where T608 puts the replicas. Its (5): the page loads nothing from outside hosts, as T608 makes
  the trip page do. Its (7): `/s/...` and `/sync/share/...` are already hidden in the log.
- **Found while reading, not in T608's entry:** `GET /catalog` is open and gives the name and box of every offline map. Apps before v0.1.62 built such a map on the
  server for each box a user downloaded (`POST /area`, `pack=1`), under the area's name. So a server of several people may already list their outlines to
  strangers, against "nothing is published by itself". Proposed for T608: with a token set, a map built by `/area` is not in the open catalogue.

## Questions for the owner

1. **A circle, or the first map around you, has its middle where you stood or tapped. How is it shared?**
   (a) Rounded outward, so the exact middle stays on the phone; the area is up to 38% larger for a circle, 56% for a box (recommended).
   (b) Exactly as drawn, with a sentence that its middle is the place you chose.
   (c) Circles and boxes cannot be shared, only drawn outlines.
2. **Who sees the list of named areas on a server?**
   (a) Everyone who can reach the server, as with its maps; it holds only what the keeper put there (recommended).
   (b) Only phones with a token of that server.
3. **How does an area get onto the server's list at first?**
   (a) From the phone, on the Share sheet, for the keeper's phone alone; drawing on the web page comes with the web map's waves (recommended).
   (b) Only by a command on the server until the web page can draw one; the phone shares links and files.
4. **The keeper changes a listed area that your phone has. What happens?**
   (a) The row says so, and you look at the change before anything is fetched or removed (recommended).
   (b) It is applied by itself on Wi-Fi.
   (c) Nothing is said; your copy is yours from the start.

The rest is technical and the coordinator's after the critic. A link that lasts until it is taken back follows the route links; it is named here so that it can be objected to.

## What would change this recommendation

- Messengers in common use drop or refuse the `.dystopo-area` file (S3 tests two or three on the owner's phone): then `.json` with `application/json`, and the filter added.
- `dystopo://area` links of tens of kilobytes do not reach the app from a browser: then the button fetches the record from the page's own address, after asking.
- The owner wants several people to keep one area together: then D, over the sync log, as its own proposal.
- Per-area sources come for another reason (ADR 0089 item 2 superseded): then section 6 is written again.

## Claims to verify

- `Want` writes unknown keys back (`Want.kt`, `extra`), also through an edit's `rekey` in `AreaEdit.kt`, where the tie must go.
- `ShareLinks.load` fails on an entry without `route` (`m["route"] as String`); `SyncRoutes.share` answers 400 without `route`.
- `Gate.refuse` lets any known token through on `/build`; only `/admin` tells keeper and user apart today.
- A box's or circle's rounding holds all the original ground: the largest shift on a grid of `r/4` is `r/4 × 0.707 = 0.177 r`, area × 1.38. For a box,
  each side moves at most an eighth of its length: up to × 1.56 for both directions, 1.27 on average. Question 1's 38% is the circle's.
- The editor opens on a given ring (`AreaPicker.startEdit`) but for an area not on the list it has no entry yet; several rings are refused there
  (`EDIT_OUTLINES`) and must open as in `Mode.Country`.
- Chrome passes a custom-scheme link of 69 kB to an app, and messengers keep an unknown file ending: not tested, S3's first step.
- `DiagnosticDump` must leave out link tokens and ties; not read for this.
- Prior art: the absence of a documented app that shares an offline outline is from one search pass, not proof.

## Critic's objections and responses

(none yet)
