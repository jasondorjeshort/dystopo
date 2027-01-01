# 0090. A shared area is a small file: one record, read strictly, and a larger box for an area placed around a point

Date: 2027-01-01
Status: accepted (the technical decision after the critic's two rounds; the owner answered question 1 on 2027-01-01: "1a", the larger
box; what users see is built as written in alpha and adjusted afterwards, ADR 0031)

Record: proposal `../proposals/0090-shared-areas.md` (options, prior art, all strings, the later parts) and
`../proposals/0090-critic-review.md` (28 objections in two rounds: 2 blocking, 10 serious, 16 minor; all accepted, some with a change).

**This decides part 1 only, the file.** A server's list of named areas and links to an area are not decided (Open, below).

## Context

The owner, 2026-12-29: "A means of sharing areas would be real helpful." An area is the only stored intent (ADR 0089 item 1) and is small:
a name, an outline, a detail. Two people must be able to share one with no server (ADR 0059 gives none). Other phones, and later
versions, will read what is written, so the form is settled before it is built.

An outline can tell where somebody lives. Worse, the app itself centres some areas on a position: the first start's map has the phone's position as its
exact middle, and the editor opens on the view, whose middle is the phone's position while the map follows it. A circle of "Download around here"
has the long-pressed point as its middle, which tells the spot somebody chose. T634's rule is that no position travels.

Verified: the code at d8864a69c (item 5's table; the judge's check of 91d5df51d found the view's case); sizes of the record by measurement; the
bundled country and state outlines against the reader's limits; the rounding by throwaway scripts, not committed. Not verified: that messengers and mail programs
carry the file and hand it to the app.

## Decision

**1. The record.** UTF-8 JSON, the same bytes whatever carries it later:

```
{"format": "dystopo-area", "version": 1, "name": "Mount Rainier",
 "area": {"kind": "polygon", "rings": [[[-121.86, 46.78], [-121.66, 46.78], [-121.7, 46.93], [-121.86, 46.78]]], "bufferM": 0,
          "minZoom": 8, "maxZoom": 14, "demMaxZoom": 13}}
```

`area` is `AreaOfInterest.json()` without its name; the zooms are the detail. Nothing else is written: no sender, phone, server, date,
size, source or reason, no tiles, tracks or position. A test pins the key set. 2,000 points are 52 kB. **The writer keeps every limit of item 3:** it
drops its smallest rings until the rings fit and simplifies until the points and the bytes fit (either may bind first), snaps the zooms and cleans the name as the reader does, and reads its own
bytes with the reader before it offers the file. Every bundled country and state that an area can hold (all but Antarctica)
fits as it is and is never simplified: countries have at most 2,000 points, 141 rings and 46 kB, states 3,250 points, 154 rings and 58 kB (Nunavut). It is not GeoJSON (no meaning for the zooms), nor KML or GPX (no detail; a GPX opens as a route or track).

**2. The file.** Ending `.dystopo-area`, type `application/octet-stream`. **Both are provisional until the spike** (item 7) has sent files through real
apps. The app tells the file by its content, never by its name: text that starts with `{` is parsed and `format` decides, wherever the key stands.

**3. The reader** is its own, strict where `AreaOfInterest.parse` is lenient:
- `format`, `version` and `kind` are required and exact; a number is a number, not a string. The version is checked before the kind (ADR 0041).
- Kinds `box` (no `bufferM`) and `polygon` (`bufferM` absent or 0 to 20,000: six of the usable countries carry one, up to 12,346, and every state 7,195: their outline's tolerance, and
  `EditRules.namedOf` needs it). Every line or circle is refused, a one-point line too.
- At most 96 KiB, 4,000 points (the closing point not counted) and 200 rings. Box sides are rounded to 7 decimals. Each ring is closed, has at least three points and stays
  within 180° and the latitudes web tiles reach. Rings that cross are taken, inside by even-odd as the app reads its own: the editor lets a user
  draw one, and three bundled countries and 105 states have them.
- Zooms that are none of the four details become the deepest detail that is no deeper in either layer; where none is, "Main roads only".
  Never refused for that, never deeper.
- An unknown key at the top is ignored. An unknown key inside `area` is refused as newer, with the sentence that says to update the app.
  `version` rises when an older reader would misread a record.
- The name loses control, format and bidirectional characters and is cut to 120.

**4. What can be shared.** The user's own areas that are a polygon, a country, a circle or a box. Not a trip's corridor or any other line,
the app's own rows, the area of an imported file, or a record this app cannot read.

**5. An area placed around a point goes out as a larger box** (the owner's "1a").
- *The mark.* A placed area is stored with `"placed": {"at": [lon, lat], "by": "position" | "point" | "unknown"}`: the point it was made around, and which of the sheet's
  three sentences is true of it. It is set once, when the area is made or its editor opens. No edit
  of shape, size or name clears it, **also not when the user has moved every corner by hand** (the coordinator's reading of the owner's "1a"): the app cannot
  tell a nudged corner from a chosen one. An area made unplaced is
  stored with `"placed": false`. The mark is never sent and is left out of the diagnostics.
- *Every way the app makes an area* (`areas/` unless named):

| Made by | Placed | The mark holds, and why |
|---|---|---|
| The first start's "around me" (`firstrun/FirstRun.kt`) | yes | the position (`position`); the area is a rectangle around it |
| "Download this area" and "Draw an area" (`AreaDraw.fromView`), **while the map follows the position, or with the last known position (`LastFix`) within 500 m of the view's middle** | yes | the position (`position`), not the view's middle; the controls above and below the map set the two apart |
| The same on any other view | no | goes as drawn: the view was chosen by hand |
| Long press, "Download around here" (`tracking/LongPressMenu.kt`) | yes | the pressed point (`point`), often a home or a camp |
| "Download around" a search result (`search/SearchOverlay.kt`) | yes | the result's point (`point`); its name goes too unless it is changed on the sheet |
| A country (`CountryList.kt`) | no | public; recognised by its outline |
| A received shared file | no | rounded by its sender, or drawn |
| "Update from ..." on an imported file's area (`packs/MapFiles.kt`) | yes | the middle of its box (`unknown`): an old app's files were cut to a view, and nobody noted which |
| From a nearby phone, or from an older version | yes | the middle of its box (`unknown`), written down once; the app cannot know how it was made |
| A trip's corridor; the roads rows; a sky view's peak names (`horizon/OnlinePeaks.kt`, around the view location); an imported file's own area | not shared | item 4; no code turns a corridor or a track into a polygon |

- *The view's middle* is the point the map is centred on, or the middle of the outline: either within 500 m counts.
- *The box.* The ladder is the Web Mercator tile grid, whose squares nest. In metres on the ground, with M = 111,319.49 m a degree and W = 360 M:
  - d: how far each side of the outline lies from the mark (longitude times the cosine of the mark's latitude), a polygon's `bufferM` added; never its place on the map.
    dx is the larger of west and east, dy of south and north. Each becomes **m = floor((d + 6.3) / 10) × 10 + 10**, so 6.3 to 16.3 m are added and the step falls at 3.7 m, off round sizes.
  - P: the poleward latitude of the mark's zoom 8 square. The square is the mark's own at the deepest zoom z from 8 to 20 where W cos(P) / 2^z is at least
    1,000 m and at least a sixteenth of the larger m. g = 1 / 2^z is its side on a map of width 1.
  - Half width = ceil((mx / (W cos(P + larger m / M)) + g/2) / (g/4)) × g/4, half height the same with my, both around the square's middle. What passes 180° or the last latitude is cut there.
- *It covers the whole outline* wherever in it, or beside it, the mark lies.
- *One anchor.* An area placed within 500 m of an earlier mark takes that mark. The marks lie in `no_backup/placed-middles.json`, coordinates only, no name or
  date, never sent, synced, backed up or put in the diagnostics. They outlive the area's removal and go when the app's data is cleared.
- *What it holds.* All shares of one mark tell one square of 1.0 to 2.0 km a side: at any size, with the mark off the outline's middle (by the layout, or up to 500 m), and after
  corners were pulled by amounts a reader can guess. Three scripted runs of 252,000 comparisons each with such marks gave no second box; over centred marks 101 of 11.16 million
  differed, each by the 7 decimals a shape is stored in. Tried between 70° south and north. Sharing a received box on changes nothing.
- *What it does not hide.*
  - **A reader who knows to the metre where the sides were put** (corners set by hand on a road or a ridge) learns how far the mark is from them: about 440 m on a side in the median
    after one such share, 120 m after five different ones, under 40 m after twenty. A guessed pull and a guessed place cannot both tell nothing; the pull is the likelier guess.
  - The box is centred on the mark's square. So an outline drawn while the map followed the phone, and then moved far away, still tells the neighbourhood the phone was in.
  - The neighbourhood in every other case; what a name says; that a spot is near a square's edge, when two phones (or one after its data was cleared) share areas placed there.
  - **What is not caught:** a view drawn around the phone when the app knows no position (no permission, no fix yet), or only one more than 500 m off or out of date; a view of somebody's home
    looked at from elsewhere. Those go as drawn, as does a traced route.

**6. What people see.** The strings are the proposal's section 7, part 1.
- *The sender.* "Share" among the row's actions opens a sheet: the name, the outline **that will be sent** on the map behind it, and that name, outline and detail
  go, no maps or tracks. It says that an outline can show where you live or the way you are going; for a placed area, that a larger box is sent, which
  does not show the exact point while the neighborhood still shows, with one sentence each for a point, for the phone's location and for an area made in a way the app did not note. A user who
  redrew every corner still reads it. The way to send an outline as drawn is to move the map until the phone is not in its middle, and draw there; the sheet says so.
  The name field is empty where the name is an automatic one (they carry the day); left so, "Map area" goes. "Send as a file" opens the
  system's share sheet, and "A file cannot be taken back." stands beside it.
- *The receiver.* Opening the file opens the area editor on the outline, with the detail chosen, the phone's own source named and the live size line. Nothing is stored
  and nothing is asked of the network for it before Download. Several rings are shown without handles. The very area here already: its row opens. The
  same outline at another detail: that area's editor opens with the shared detail. Afterwards it is an ordinary area of the receiver's: no tie to the
  sender, nobody is told, no change ever arrives, and it is not marked placed.
- *Unreadable:* "This is not a map area this app can read."; newer: the sentence to update. An older app says what it says of any file it does not know.

**7. Build order**, in a later wave: the spike (files through two or three messengers, a mail program and a file manager, two endings and types, on a phone
or an emulator that can run them); the record, reader and ladder in `shared` with `devtool area-share`; opening, with the debug route
`POST /areas/shared`; sharing, with the mark and the kept middles. About 3.2 passes.

**Open, decided by nobody yet** (the numbers are the proposal's questions to the owner):
- Question 2: whether "Share with a nearby phone" follows these rules. Until it is answered that path stays as it is: the exact stored shape and name, trip corridors too.
- Questions 3 to 5: who sees a server's list, how an area gets on it, what a changed one does. Revived when the owner takes up the server's list; "From server" and its downloader stay until then.
- Question 6: how long a link lasts. Revived when the owner asks for links after using the file, or the spike shows that messengers do not carry it.

**Deferred, with triggers.** The record as a QR code: two people side by side with no network ask. Reading GeoJSON outlines: a user has one.

## Consequences

- Easier: sharing works with no server and no account; a later list or link carries the same bytes to the same reader and editor.
- Harder: a public format to read for ever; each new way of making or editing an area must set or carry the mark, and one that forgets it sends a position.
- Costs: the receiver of a placed area downloads more ground: a 5 km circle 1.7 times in the median, 2.2 at most; the first start's map 1.2 and 1.5; a 400 m circle
  becomes a box of 2 to 3.5 km a side; a view's outline 1.3 to 1.5 times its own box in the median, up to 4.7 at the 99th percentile (half heights from 1 to 80 km). An area moved far from where it was placed goes as a large box. A removed area leaves its middle on the phone. A file cannot be taken back.
- Rejected: a file with no larger box, or the choice on each sheet (the owner's 1a); only hand-drawn outlines (the same); refusing crossing rings (the editor draws them, and Canada and many states have them); a grid sized by the radius (21 sizes of one circle
  told the middle to 125 m in the median, 31 m at worst); measuring moved sides on the map (told it to 250 to 500 m); a live shared area, whose edits would spend or
  delete other people's maps without their act (ADR 0089 item 7); the sender's server in the record (a home server's address is private).
- Would supersede this: the spike showing that no ending survives common messengers (links then come first), or a way found to tell the middle closer than the square.

Predictions (the trigger scan reads these).
- Prediction, check when the spike is done: at least two of the messengers and mail programs tried hand the file to the app with one ending and type.
- Prediction, check when the record and its tests are merged: in `shared`'s ladder test every mark in a square gives one box for equal distances, apart from distances within 2 cm of a rounding step.
- Prediction, check two releases after sharing ships: no report of a shared file that the same or a newer version refuses.
