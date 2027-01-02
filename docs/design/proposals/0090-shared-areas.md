# 0090. Shared areas: one small record that a server lists, a link opens or a file carries

Date: 2027-01-01
Status: part 1, the file, promoted to ADR 0090 (`../decisions/0090-a-shared-area-is-a-small-file.md`): the owner answered question 1 on 2027-01-01, "1a". Questions 2 to 6 are open; the server's list and the links are not decided

Task T634, design only. Idea: `docs/ideas/2026-12-29-an-area-can-be-shared-by-name-from-a-server-or-a-person.md`. Read against `main` at
2bc3d5c51. T608 (what a public server tells strangers) had no branch on the remote that day; this is read against its board entry (section 10).
Revised the same day after both rounds of the critic (`0090-critic-review.md`; the answers are the last section).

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
  `AreaOfInterest.json()`, the body of `POST /area`. It travels only with tiles there, for any whole area.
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
everybody without a server, and comes first; a changed definition is the receiver's choice.

## Options

### A. A file only

"Share" on a row writes a small file and opens the system's share sheet. The receiver opens it with the app. No server work.
Meets: no server, offline, nothing published anywhere. Fails: the owner's first wish (a map named on the server), and nothing can be taken back.
Cost: about 3 passes with the rounding and a spike. Risk: some messengers refuse file types they do not know. Setting: none.
Exit cost: none; a reader of the format stays. Moving parts: one file type.

### B. The server only: a list and links

The server keeps named areas and links; the phone reads both. No file.
Meets: take-back, a list. Fails: two people without a server cannot share, against the spirit of ADR 0059. The link for strangers needs a server the
internet reaches; a home server on Wi-Fi gives a link that works only at home. Cost: about 6 passes. Setting: none.
Exit cost: links in people's messages die with the server. Moving parts: two stores on the server, a page, two routes.

### C. One record, three ways to carry it: list, link, file (recommended)

The record is the same bytes everywhere, and every way ends in the same place: the area editor, opened on the shared shape, with its live size line
and Download. Nothing is fetched until that tap.
Cost: about 8 passes in nine tasks, in three parts that are each useful alone (section 9). Risks: three ways must stay one reader (they share one parser and one entry function); more words on the sheet.
Setting: none; each choice is made on the sheet, once per share.
Exit cost: either server part can be dropped and the file remains. Moving parts: as B, and a file type.

### D. A live shared area

Followers' phones hold a reference; the sharer's edits arrive by themselves. The sharer's phone syncs areas to the server as it does routes.
Meets: always up to date. Fails: somebody else's edit would spend the follower's data and storage, or delete maps, without an act of theirs (ADR 0089 item 7),
and an edit at home would publish itself. It needs areas in the sync log, which they are not. Cost: 8 passes or more. Setting: follow or not, per area.
Exit cost: every follower's area must be turned into an ordinary one. Moving parts: a new synced type, a follower's poll.

## Recommendation: C, the file first

**What is recommended for building now is part 1 alone: the record and the file** (section 9, S0 to S3). The server's list and the links are described so
that the record need not change for them; each is decided later, on its own: the list on the owner's answers to questions 3 to 5, the links when their trigger fires.

C works between two people with no server, leaves room for the owner's server list, and reuses what exists: `AreaOfInterest`, the editor, `OpenWith`, later T67's links.
D is refused for what it does to other people's phones; A and B are both parts of C. Links are the dearest part and the least widely useful (they need a server the internet reaches), and nothing in the record depends on them.

### 1. The record

```
{"format": "dystopo-area", "version": 1, "name": "Mount Rainier",
 "area": {"kind": "polygon", "rings": [[[-121.86, 46.78], [-121.66, 46.78], [-121.7, 46.93], [-121.86, 46.78]]], "bufferM": 0,
          "minZoom": 8, "maxZoom": 14, "demMaxZoom": 13}}
```

- `area` is `AreaOfInterest.json()` without its name, the form the phone and the server already read. The detail is its zooms.
- **Nothing else is written**: no sender, phone, server address, date, size, source, link token or reason. A test pins the exact key set.
- Measured with the form above: a box 153 bytes, 48 points 1.4 kB, 500 points 13 kB, 2,000 points 52 kB.
- The file's ending (`.dystopo-area`) and type (`application/octet-stream`, which the app's filters take today) are **provisional until the spike, S0**.
- Rejected: **GeoJSON** (the zooms would be extra members without meaning to others; reading other programs' outlines is its own later feature); **KML or GPX**
  (no detail, and a GPX opens as a route or a track).

**What a reader takes.** Stricter than `AreaOfInterest.parse`, which is lenient for our own writers (it guesses a missing kind and defaults missing zooms):
- Text that starts with `{` is parsed, and `format` decides, wherever the key stands. `format`, `version` and `kind` are required and exact; numbers are numbers.
- Shapes: `box`, and `polygon` with `bufferM` absent or 0 to 20,000 (six of the usable bundled countries and every state carry one). **Any line or circle is refused**, a one-point line too; the app's writer never makes one (below).
- At most 96 KiB, 4,000 points and 200 rings. Box sides are rounded to 7 decimals; each ring is closed, has three points and does not cross the 180th meridian. Rings that cross
  are taken, inside by even-odd: the editor lets a user draw one, and three bundled countries and 105 states have them. **The writer keeps the same limits** (it drops its smallest rings, then
  simplifies until points and bytes fit) and reads its own bytes back before it offers the file. Every bundled country and state that an area can hold (all but Antarctica) fits
  unchanged: countries at most 2,000 points, 141 rings, 46 kB; states 3,250 points, 154 rings, 58 kB (Nunavut).
- Zooms that are not one of the four details become the deepest detail that is no deeper in either layer, and "Main roads only" where none is; never a refusal, never deeper.
- An unknown key at the top is ignored. **An unknown key inside `area` is refused as newer** ("This phone runs an older Dystopo; update it to use this area."): the
  next `demMaxZoom` must not be read past. `version` rises when an older reader would misread the record.
- The name loses control, format and bidirectional characters and is cut to 120.

**What the app offers to share.** The user's own areas that are a polygon (a country's too), a circle or a box. Not a trip's corridor or any other line (it is
the route, which has a link of its own), the app's own rows, an area of an imported file, a record this app cannot read. Two things this does not cover:
- **A polygon somebody traced around a route tells the route**, as closely as it was traced, and a small one around a house tells the house. Nothing can recognise
  that. The sheet shows the outline and says what an outline can tell.
- **The nearby-phone path sends more today.** For any whole area, trip corridors and exact circles included, a phone that has the share code and taps Get receives the name and
  the exact stored shape (`PeerBlocks.shared`, `PeerRecord`), with the tiles. It stays as it is until the owner answers question 2.

### 2. Areas placed from a position

The first start's map has the phone's position as its middle. So, but for the height of the controls, has the outline that "Download this area" and "Draw an area" open
with, when the map follows the position (`AreaDraw.fromView`; the judge of ADR 0090 found this one). "Download around here" has the long-pressed point, and a
search result's circle has the result's. So:

- **The mark.** An area the app places is stored with `"placed": {"at": [lon, lat], "by": "position" | "point" | "unknown"}`, the point it was made around; any other with `"placed": false`. **Which ways of making an area are placed is one table, in ADR 0090
  item 5.** An outline made from the view is placed when the map follows the position or the last known position lies within 500 m of the view's middle; the mark
  is then the position, not the view's middle. Every other view goes as drawn. Every drawing starts from the view, so this is decided when the editor opens.
- **An edit of the shape, the size or the name keeps the mark**, also when every corner was moved by hand (the coordinator's reading of "1a"): after one corner is moved the others still tell the middle, and the
  app cannot tell a nudged corner from a chosen one. A record that came from a file, a list or a link is not placed: it was rounded before it left, or drawn. The mark is
  never sent and stays out of the diagnostics.
- **Areas without either mark** (made by an older app, or sent by a nearby phone). A country or a state is recognised by its outline (`EditRules.namedOf`), is public, and goes
  as it is. Any other counts as placed, with the middle of its box, written down once. The sheet says that in its own sentence (section 7).
- **What is not caught:** no position known (no permission, no fix yet), a known one that is out of date or more than 500 m off, a view of a home looked at from elsewhere.
- **The share of a placed area is a box of whole steps of one fixed ladder**, whatever its shape, around a square of the ladder. **Every circle therefore arrives as a box.**
  - The ladder is the map's own squares in Web Mercator, each zoom's square cut in four by the next, so the grids are nested exactly.
  - Each side of the area counts by its **distance from the original middle**, in metres on the ground (a polygon's `bufferM` added), made
    floor((d + 6.3) / 10) × 10 + 10, so 6.3 to 16.3 m more; **never by its place on the map**, moved by hand or not. "Middle" here and below is the mark, which need not be the outline's own.
  - The square is the one that holds the original middle, at the deepest zoom where its side is at least 1 km on the ground and at least a sixteenth of the largest distance.
  - The box has that square's middle as its own. Its half width is the larger of the west and east distances, taken from **any** place in the square (half a square more),
    rounded up to a quarter of the square; its half height likewise.
  - Every scale is taken at the edge of the zoom 8 square around, never at the middle itself. So the answer depends on the square and the distances alone.
  - A box that already lies on the ladder is left as it is.
- **Checked with a throwaway script** (seeded; 3,000 places between 72° south and north, 620 sizes each from 100 m to 80 km; 1.86 million shares, 1.49 million of
  them with one to four sides pulled in or out, by 5 m to 1.5 km, from where that middle had placed them). Each share was made again from six other middles in the same smallest square, its
  four corners among them, each with its own sides and the same pulls.
  - **101 of 11.16 million comparisons differed (1 in 110,000)**, each where the 7 decimals in which a shape is stored (1.4 cm at most here) tipped a distance over a rounding step.
  - The critic's cases, 64 middles over one square, one to four sides out by 5, 100, 400 and 1,500 m at four sizes: one box in each of 96,000 squares, whether the sides were
    pulled by the same metres or by the same stretch of the map.
  - So the shares of one middle, at all sizes and after any such pulls, say which smallest square it is in: **a square with sides of 1.0 to 2.0 km**. Sharing a share on, twice: no
    change. Every box held its whole area.
  - **With a mark that is not the outline's middle** (a second script; 4,000 squares a run, 64 marks over each, outlines of 1 to 80 km half height, turned or not): set off by the layout by up to 15% of the
    outline's height, or by up to 500 m, or by the layout with one to four corners then pulled 5 m to 1.5 km. No second box in 252,000 comparisons a run, and every box held its whole outline.
  - **Where it does tell more:** a reader who knows to the metre where the sides lie on the map. The same outline around every mark of a square gave up to 28 boxes. One such share leaves ground
    of about 440 m a side in the median, five different ones 120 m, twenty under 40 m. The rule cannot be closed for a guessed pull and a guessed place at once; the pull is the likelier guess.
  - Two earlier rules failed. The first draft's left 125 m in the median on one axis after 21 sizes, 31 m at worst. The second measured moved sides from the square, and a
    guessed pull then told the middle to 250 to 500 m; its script had not tried that (the critic's R1).
- **The cost**, ground of the box sent against the area's own: a 5 km circle 1.7 times in the median, 2.2 at most; the first start's box (16 km a side) 1.2 and 1.5; a 20 km
  circle 1.5 and 1.6. A 400 m circle becomes a box of some 2 to 3.5 km a side. The download grows less, since it takes whole squares: for the first start's box
  the elevation squares are 1.2 times as many in the median, 2.3 at most; the map squares are the same in the median, 4 times at most. An area moved far from where it was
  placed goes as a box that still reaches around the mark; the sheet shows it. A view's outline grows to 1.3 to 1.5 times its own box in the median, up to 4.7 at the 99th percentile.
- **Several areas placed at one spot**, each from its own position fix, can fall on two sides of a square's edge, which tells that the spot is near that edge. With five areas that
  is so at 2% of spots for fixes within 10 m, 17% within 100 m and 46% within 300 m. So an area placed within 500 m of an earlier placed middle takes that middle: 0%, 0% and 6%.
  - **The rule outlives a removal**: the middles are kept in a file of their own, `no_backup/placed-middles.json`, coordinates only, no name and no date. It is never sent, synced,
    backed up or carried to a new phone, and is out of the diagnostics. It goes when the app's data is cleared. The price is that a removed area leaves its middle on the phone.
  - Two phones at one spot, or one phone after its data was cleared, do not know each other's middles; that case stays.
- **What else it does not hide:** the neighbourhood, and what the name tells. The box is centred on the mark's square, so an outline drawn while the map followed the phone and then
  moved far away still tells the neighbourhood the phone was in. The sheet claims only what holds.

**The name.** Automatic names ("Around here 1 Jan", "Drawn area ...") say when somebody was there: the sheet's name field is then empty, and "Map area" goes if left so.

### 3. Sharing and opening a file (first part)

"Share" among the row's actions opens a sheet: the name, the outline that will be sent on the map behind it, what is sent, and **Send as a file**, which opens the system's share sheet.
Opening one goes to the area editor with its live size line and Download. Nothing is fetched and nothing is stored before that tap.
- The very area is here already (same content id): its row opens. The same outline at another detail: "Edit shape" of that area opens with the shared detail chosen. The
  editor refuses twins today, so neither may reach it as a new area.
- A file cannot be taken back; the sheet says so beside the button. What was received is a copy and the receiver's own: no tie, nobody is asked, no change ever arrives.

### 4. The server's list (second part)

| Route | Who | Does |
|---|---|---|
| `GET /areas` | as the keeper's setting says (question 3) | summaries: `{"version": 1, "server": "<its id>", "kept": true, "mayList": false, "areas": [{"id", "rev", "name", "bounds", "detail", "bytes", "own"}]}` |
| `GET /areas/<id>` | the same | one record, with its `rev` |
| `PUT /areas/<id>` | a keeper | adds or replaces; `rev` goes up by one if it differs. The writer chooses the random id, so a repeat after a lost answer lists nothing twice |
| `DELETE /areas/<id>` | a keeper | withdraws it |

- **Who is a keeper.** The holder of the single `token`, of the admin token, or a user named in the new config key `areas.keepers`: with `users`, a phone holds a user's token and never the
  admin's, so without that key no phone could list. **On a server with no token the list is written only from the loopback address or by the command**; being open to build a
  map is not being open to write what every visitor reads. Each 403 says who may.
- `areas.list` is `token` or `open`. `kept` is false until the list was first written. Answers carry `Vary: Authorization`, and the `ETag` covers `mayList`.
- Caps are config keys, named in the 409 and 413: `areas.maxListed` (500), `areas.maxRecordKb` (96). The gate looks at paths only today and needs the method too; its preflight must
  allow `PUT`; `Metrics.group` gets `/areas`.
- The store is `listed-areas/`, a file per area, beside the replicas and never under `out/`. No count or time of who read what is kept.
- The phone's debug server has an `/areas` of its own for another thing (`AreaRoutes.kt`); `docs/SERVER.md` and the debug routes' page say so.

**A changed or withdrawn area on phones that took it from the list.** The area keeps a small tie in its stored record, `"from": {"server": <id>, "area": "n...", "rev": 3}`. The phone asks
`GET /areas` when "From server" is opened, and at most once a day when the Offline maps list is opened, only if that server is its source. No background request is added.
- **Changed:** the row says so and offers "Review change" (the editor on the new outline, with its line of what Save fetches and frees) and "Keep mine", which quiets it until
  the next `rev`. Until Save the area stays as it was: a delete needs an act of the user (ADR 0089 item 7). Question 5.
- **Withdrawn** (a readable, kept list of the same server id without it): one line in the details; the area and its maps stay and the tie goes. An error, a 404 or another server's answer
  is not a withdrawal. A server restored without its list looks like one; nothing is lost by it.
- **The user edits the shape or detail:** the area is theirs and the tie goes. Renaming keeps it. A tie whose server was not met for 180 days goes silently.

### 5. Links (third part, its own task, when its trigger fires)

**Trigger:** the owner asks for it after using the file, or the spike shows that messengers in common use do not carry the file. The form is settled here so that the record need not change:
- `POST /sync/share` with `{"area": <record>}`, and `PUT`, `GET`, `DELETE` under it, by T67's rules (a 128-bit token, `/s/<token>`, no-store, noindex, hidden in the log, all gone with a removed
  user: a test). An older server answers 400 and the phone offers the file only. The server keeps its own copy, one file a link (`area-links/`), since areas are not synced and
  `shares.json` with an entry without a route breaks an older server. Caps: `areas.maxLinksPerUser` (200).
- The page shows the outline, the name, the detail, "Download file", and "Open in the app" (`dystopo://area?d=<the record>`) if the spike shows that it works. **The fallback is
  "Download file", never a fetch by the app**, which would contact an address a stranger sent. The title is "Shared map area", without the name.
- The link holds the copy of that tap. Editing the area publishes nothing; the row offers "Update link".
- "Stop sharing" makes every form a 404. If the server cannot be reached the row says that the link still works, and the phone repeats the take-back. Removing the area takes its link
  back too. **The Sync screen lists the account's links** from `GET /sync/share`, so a lost or reinstalled phone leaves none unseen, with the take-backs still to do. Changing the sync
  server while some are left says so first.
- The phone keeps its links in a file of their own (`area-links.json`), out of the stored area and out of the diagnostics, whose masking does not know a JSON string.
- How long a link lasts is question 6. The keeper of a sync server can read its users' shared outlines: one line in `docs/SERVER.md` and in the sheet's help.

### 6. Data that only that server has

The phone has one source (ADR 0089 item 2), and this does not add a second.
- **From the list:** the list is the source's own, so the tiles come from that server and its better data arrives by itself. `own` names the layers (`elevation`, `map`) for which the server
  holds an offline map of its own that touches the area, or renders its own elevation; never what is cached.
- **From a file or a link:** the receiver's own source is used, and the editor names it as now. Once the list exists (part 2), the sheet can tell the sender from `own` that the receiver will not get this
  server's data; nothing on `main` tells the phone that, so part 1 does not say it. The file says nothing: the address of a home server is private (`PeerBlocks.sourceHash` hides it for the same reason).
- After a change of source ADR 0089 holds as for any area: ground that would get worse keeps its age, and "Update from ..." is the user's.

Rejected: a source per area (every reader, budget and refresh rule would need it), and a link that switches the source (a stranger could
point a phone at their server and see every tile it asks for).

### 7. What users would see (strings; adjusted afterwards, ADR 0031)

| Part | Where | Text |
|---|---|---|
| 1 | Row action, sheet title | Share · Share this area |
| 1 | Sheet | Sends the name, the outline and the detail. No maps or tracks are sent. Whoever opens it downloads the map from their own source. |
| 1 | Sheet | An outline can show where you live, or the way you are going. |
| 1 | Placed area | This area was placed around a point. A larger box is sent, so it does not show the exact point. The neighborhood still shows. |
| 1 | First map, view around the phone | This area was made around your location. A larger box is sent, so it does not show the exact spot. The neighborhood still shows. |
| 1 | Older area | The app did not note how this area was made. A larger box is sent. |
| 1 | Under each of the three | To send an outline as you draw it, first move the map so that you are not in its middle, then draw a new area. |
| 1 | Button, under it | Send as a file · A file cannot be taken back. |
| 2 | Own data | maps.example.org has its own elevation here. Others get what their own source has. |
| 1 | Editor, opened from a share | Shared area |
| 1 | Unreadable | This is not a map area this app can read. |
| nearby | Share screen, by question 2 | Areas are sent exactly as they are, with their names. |
| 2 | Button, under it | Add to the list on maps.example.org · Everyone who can open this server's list sees it. |
| 2 | From server | 3 areas on maps.example.org · No areas on maps.example.org. · maps.example.org shows its list only to phones with its token. |
| 2 | Row, changed | Changed on maps.example.org · Review change · Keep mine |
| 2 | Row, withdrawn; action | No longer on the list of maps.example.org. Your copy stays. · Take off the list |
| 3 | Sheet | Copy link · Anyone with the link can open it until you stop sharing. |
| 3 | Row | Shared by link since 3 Jan · Stop sharing · The link still has the earlier outline. · Update link |
| 3 | After Stop | The link no longer works. Phones that already have the area keep it. |
| 3 | Not reached | The link still works: maps.example.org could not be reached. This phone will try again. |
| 3 | Remove's question, added | Its link stops working too. |
| 3 | Sync screen | Shared links · 1 link still to be taken back |
| 3 | Page | Shared map area · Open in the app · Download file · This link does not work any more. |

### 8. Migration

| Who | What happens |
|---|---|
| Areas already on the phone | Countries and states go as they are. The rest count as placed, and the sheet says why (section 2). Nothing else changes. |
| A phone with maps from the catalogue | Nothing: they are areas already (T585, T589). No tie is made. |
| A catalogue download under way when its downloader goes | Becomes an area of that map's box; its half file is deleted only after the area is on the list. |
| A new app, an older server (404), or a new one whose list was never written (`kept` false) | The app shows the `/catalog` entries as areas (name, box, full detail), so an upgrade takes nothing away. One small reader stays, no downloader. |
| An older app, a new server | `/catalog` and `/out/` stay served, as the idea's Plan says. |
| A server with ready-made maps | `server --list-from-catalog` shows the names and lists them on a second word. Not by itself. |
| An older app given a file | "Not a GPX file or offline map: ...". |

### 9. Build tasks, for later waves (sizes in passes)

**Only part 1 is proposed for building.** Parts 2 and 3 are sketches with sizes, each decided later.

Everything but S0 and S1 waits for wave 63 to close (`AreaPicker.kt`, `AreaEdit.kt`, `OfflineMapList.kt`, `Areas.kt`); S4 and S7 also for T608 (`Gate.kt`, `ShareLinks.kt`, `SyncRoutes.kt`,
`LiveTiles.kt`, `docs/SERVER.md`).

| Part | Task | Size |
|---|---|---|
| 1, the file | **S0, the spike**: a file through two or three messengers, a mail and a file manager, two endings and types; a 3 kB and a 69 kB `dystopo:` link from a browser and from a messenger's own browser. A phone with those apps is needed (the owner's). Settles the ending and the type | 0.5 |
| | **S1, the record** in `shared/.../areas/`: write, the strict read, the ladder; `devtool area-share`. Tests: the exact keys; each reader rule; the script's checks as tests (every middle in a square, with one to four sides pulled 5 m to 1.5 km **from that middle's own placed sides**, gives one box, over all sizes, also with the mark off the outline's middle; every box covers its outline; the writer's file is always read by the reader, every usable bundled country and state unchanged and still recognised; the only differences allowed are distances within 2 cm of a rounding step; a second rounding changes nothing; the first start's box) | 1.0 |
| | **S2, opening**: `OpenWith`, one entry into the editor, several rings without handles, the twins. Debug: `POST /areas/shared` | 0.8 |
| | **S3, sharing as a file**: the mark through every row of ADR 0090's table, the kept middles, the sheet. Device: two emulators, the same name and detail and the previewed outline on the second; no request before Download | 0.9 |
| 2, the list | **S4, the server's list**: routes, store, gate by method, keepers, `own`, the two commands, `docs/SERVER.md`. Tests as stranger, user, keeper, and on a server with no token | 1.1 |
| | **S5, the list on the phone**: "From server" and "Choose from server" over it, "Add to the list" (only where source and sync server are one), the tie, changed, withdrawn, the catalogue fallback | 1.3 |
| | **S6, the old flow goes**, a release after S5: `PackCatalogClient`'s downloads, `PackDownloader`, `CatalogOverlay`; the download under way moved | 0.7 |
| 3, links | **S7, on the server**: store, routes, page | 0.9 |
| | **S8, on the phone**: the link's life, the kept take-back, the Sync screen's list | 1.1 |

Part 1 is 3.2, part 2 is 3.1, part 3 is 2.0: 8.3 in all, 6.3 without links (the first draft said 5 for everything). Question 2's answer (b) would add 0.5.
Deferred: drawing an area on the web page (trigger: the web map's waves); the record as a QR code (trigger: two people side by side without a network ask); reading GeoJSON
outlines (trigger: a user has one).

### 10. Against T608

- Its (1) and (4): the list holds only what a keeper put there, and no count or time of a taker is stored. Its (3): the new folders go where T608 puts the replicas.
  Its (5): the link's page loads nothing from outside hosts. Its (7): `/s/...` and `/sync/share/...` are already hidden in the log.
- What the existing `GET /catalog` tells strangers is T608's matter; this proposal neither changes nor relies on it beyond the fallback in section 8.

## Questions for the owner

In the order in which they block building. Only the first is needed for the first part, the file, and it is answered. **Questions 2 to 6 are open.**

1. **An area placed around a point (the first map, "Download around here") has that point as its middle. How is it shared?** Needed for the file: yes.
   (a) As a larger box, which tells only a square of 1 to 2 km around the point. Every circle arrives as a box. A 5 km circle covers about 1.7 times the ground, 2.2 at most; the
   first map 1.2, 1.5 at most; a small one grows most: a 400 m circle becomes a box of 2 to 3.5 km a side (recommended).
   (b) Chosen on the sheet each time: the larger box unless you pick "Exactly as drawn".
   (c) Not at all; only outlines drawn by hand can be shared.
   **Answered (the owner, 2027-01-01): "1a".** Decided in ADR 0090.
2. **"Share with a nearby phone" already sends areas exactly, with names, trip corridors too, to a phone that has the code. What should it do?** Needed for the file: no.
   (a) Stay as it is, and say so on that screen; the two people are together and the maps sent show the ground anyway (recommended).
   (b) Follow the file's rules: placed areas as the larger box, no trip corridors. The other phone then has some ground left to download.
3. **Who sees the list of named areas on a server?** Needed for the file: no; for the list: yes.
   (a) The server's keeper sets it. Where the server has a token, only phones with a token see it until the keeper opens it; where it has none, everyone who reaches it (recommended).
   (b) Always everyone who can reach the server, as with its maps.
   (c) Always only phones with a token of that server.
4. **How does an area get onto the server's list at first?** Needed for the file: no; for the list: yes.
   (a) From the phone, on the Share sheet, and by a command on the server. The phone needs the server's single token, or its user must be named as a keeper in the server's config (recommended).
   (b) Only by the command until the web page can draw one.
5. **A listed area that your phone has is changed by the keeper. What happens?** Needed for the file: no; for the list: yes.
   (a) The row says so; you look at the change, take it or keep yours, and nothing is fetched or removed before that (recommended).
   (b) New ground is fetched by itself on Wi-Fi within your storage budget; ground that would go still waits for your word.
   (c) Nothing is said; your copy is yours from the start.
6. **How long does a link to an area last?** Needed for the file: no; for links only, which come last.
   (a) Until you take it back, as the links of saved routes do, with all your links listed on the Sync screen (recommended).
   (b) 30 days, unless you choose to keep it.
   (c) Chosen on the sheet each time: a week, 30 days, or until taken back.

## What would change this recommendation

- The spike shows that messengers drop or refuse the file under every ending tried: then links move up, before the list.
- The owner wants several people to keep one area together: then D, over the sync log, as its own proposal.
- Per-area sources come for another reason (ADR 0089 item 2 superseded): then section 6 is written again.

## Claims to verify

- **Not known, S0 decides:** that any messenger keeps the file's ending and hands it to the app; that a browser, or a messenger's own browser, passes a long `dystopo:` link.
- The ladder's figures come from `out/scratch/ladder.js` in the task's worktree, not committed; S1 writes its checks as tests in `shared`.
- `Want` writes unknown keys back (`Want.kt`, `extra`). That `placed` and `from` survive `rekey` (`AreaEdit.kt`, `Areas.kt`), and that `from` goes where it must, is not followed yet: S3, S5.
- Every way an area is made sets one of the two marks: the first start, a circle, a drawn polygon, a trip, a file, a nearby phone (a country needs none). S3 lists them.
- Prior art: the absence of a documented app that shares an offline outline is from one search pass, not proof.

## Critic's objections and responses

The critic (2027-01-01, `0090-critic-review.md`), round 1: accept after edits; 2 blocking, 9 serious, 12 minor. The coordinator ruled on 1 to 10. None is rejected.

1. *Rounding falls to a second radius, and is no fixed point* (blocking). Accepted: nested ladder, smallest square 1 km, scales never taken at the middle; checked by script (section 2).
2. *An edited box goes out exactly* (blocking). Accepted, stricter than asked: the mark never goes by editing, since a corner moved a little still tells. The rounded box
   stands on the original middle's square (the sides: R1).
3. *Corridors, traced polygons, the nearby path.* Accepted: section 1 says all three; the reader refuses every line; question 2.
4. *Everyone is keeper without a token.* Accepted: loopback or the command only (section 4).
5. *No phone can list with `users`.* Accepted: `areas.keepers`, and question 4 says it.
6. *Whole records to anyone.* Accepted: summaries, one record a request, 96 KiB, `Vary`.
7. *The link's life and home.* Accepted: question 6, the Sync screen's list, the word before a change of server.
8. *File, list, links.* Accepted: parts 1 to 3, links with a trigger.
9. *Untested carriers.* Accepted: S0 is the first task, the ending is provisional, the fallback is the file and never a fetch.
10. *The reader's rules.* Accepted as written (section 1). Where no detail is shallow enough, "Main roads only" is taken, since "never refused" and "never deeper" cannot both hold below zoom 7.
11. *Sizes and the empty list on upgrade.* Accepted: 8.3 passes, `kept`, the files named.
12. *Figures and options of the questions.* Accepted: new figures, 1(b), 3(a), and 5(b) without removals.
13. *Caps without a lift.* Accepted: config keys named in the answer.
14. *`POST` not safe to repeat.* Accepted: `PUT` with the writer's id.
15. *A removed user's links.* Accepted: go with the user, a test.
16. *One file rewritten whole.* Accepted: a file per area and per link.
17. *Preflight, metrics.* Accepted (section 4).
18. *The tie's ends.* Accepted: "Keep mine", 180 days, the restored server named.
19. *Where the phone keeps tokens.* Accepted: a file of its own, out of the diagnostics.
20. *An equal area, another detail.* Accepted (section 3).
21. *The keeper can read shared outlines.* Accepted (section 5).
22. *`format` as the first key.* Accepted: parsed when the text starts with `{`.
23. *Two `/areas`.* Accepted (section 4).

Round 2: accept after one more edit; 1 serious, 4 minor. All accepted.

- R1. *A side moved by hand tells where the middle lies in its square* (serious). Accepted: every side counts by its distance from the original middle. The script pulls
  sides from each middle's own, and S1's test does the same (sections 2 and 9).
- R2. *Several fixes near one spot.* Accepted: the 500 m rule outlives a removal, two phones are named, and the script compares squares at 10, 100 and 300 m.
- R3. *Older drawn areas and countries.* Accepted: countries go as they are; the rest get a true sentence and how to send a new outline as drawn. Not "the editor", since an edit keeps the mark.
- R4. *Question 1 lacks its dearest case.* Accepted: the 400 m circle, and every circle arriving as a box.
- R5. *"The exact point is not in it".* Accepted: "it does not show the exact point".
- The recommendation commits to part 1 alone; the list and the links are decided later.

After ADR 0090 was written (the judge's FIX on 91d5df51d, 2027-01-01). All taken, in the ADR and here:

- *An outline made from the view has the position in its middle and went as drawn.* It is placed when the map follows the position or the known one lies within 500 m of the view's middle
  (the coordinator, under the owner's "1a"). Tried by script with a mark off the middle; that also showed what a reader who knows where the sides lie can learn (section 2).
- *"Download around here" centres on the pressed point.* Corrected; still placed.
- *"Others will not get it" had no source.* Moved to part 2.
- *The rounding had no formula.* Given.
- *The writer could write what its reader refuses.* The writer keeps the limits and reads its file back. Checking the bundled countries against the limits showed three more refusals, now lifted:
  a `bufferM`, rings that cross, and more points than the cap.

The judge's second look (53abac448): the six points hold, four edits. Taken: the cap is 4,000 points, checked against every bundled country and state (Nunavut has 3,250; Antarctica fits no
area); what a reader who knows the sides learns, on a finer grid; the 99th percentile; the neighbourhood an outline moved away still tells. The mark stays when every corner was moved.
