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

An outline can tell where somebody lives. Worse, the app itself centres some areas on a position: the first start's box and "Download
around here" have the phone's position as their exact middle. T634's rule is that no position travels.

Verified: the code at 2bc3d5c51 (proposal, Constraints); sizes of the record by measurement; the rounding by a throwaway script, not
committed, over 1.86 million simulated shares. Not verified: that messengers and mail programs carry the file and hand it to the app.

## Decision

**1. The record.** UTF-8 JSON, the same bytes whatever carries it later:

```
{"format": "dystopo-area", "version": 1, "name": "Mount Rainier",
 "area": {"kind": "polygon", "rings": [[[-121.86, 46.78], [-121.66, 46.78], [-121.7, 46.93], [-121.86, 46.78]]], "bufferM": 0,
          "minZoom": 8, "maxZoom": 14, "demMaxZoom": 13}}
```

`area` is `AreaOfInterest.json()` without its name; the zooms are the detail. Nothing else is written: no sender, phone, server, date,
size, source or reason, no tiles, tracks or position. A test pins the key set. 2,000 points are 52 kB. A writer with more points simplifies,
then drops its smallest rings. It is not GeoJSON (no meaning for the zooms), nor KML or GPX (no detail; a GPX opens as a route or track).

**2. The file.** Ending `.dystopo-area`, type `application/octet-stream`. **Both are provisional until the spike** (item 7) has sent files through real
apps. The app tells the file by its content, never by its name: text that starts with `{` is parsed and `format` decides, wherever the key stands.

**3. The reader** is its own, strict where `AreaOfInterest.parse` is lenient:
- `format`, `version` and `kind` are required and exact; a number is a number, not a string. The version is checked before the kind (ADR 0041).
- Kinds `box` and `polygon`, `bufferM` absent or 0. Every line or circle is refused, a one-point line too.
- At most 96 KiB, 2,000 points, 200 rings. Box sides are rounded to 7 decimals. Rings are checked as the editor checks a drawn one; a ring
  that crosses itself or another, or the 180th meridian, is refused.
- Zooms that are none of the four details become the deepest detail that is no deeper in either layer; where none is, "Main roads only".
  Never refused for that, never deeper.
- An unknown key at the top is ignored. An unknown key inside `area` is refused as newer, with the sentence that says to update the app.
  `version` rises when an older reader would misread a record.
- The name loses control, format and bidirectional characters and is cut to 120.

**4. What can be shared.** The user's own areas that are a polygon, a country, a circle or a box. Not a trip's corridor or any other line,
the app's own rows, the area of an imported file, or a record this app cannot read.

**5. An area placed around a point goes out as a larger box** (the owner's "1a").
- *The mark.* An area the app places (the first start's, "Download around here", a circle around a search result) is stored with
  `"placed": [lon, lat]`, its original middle. No edit of shape, size or name clears it, since any corner left alone still tells the middle. An
  outline drawn from nothing is stored as not placed; so is one received by file. The mark is never sent and is left out of the diagnostics.
- *Older areas*, and those a nearby phone sent, have neither. A country or state is recognised by its outline (`EditRules.namedOf`) and goes as it is.
  Any other counts as placed, with the middle of its box, written down once; the sheet says why and offers "Draw it again".
- *The box.* The ladder is the Web Mercator tile grid, whose squares nest. Each side of the area counts by its **distance from the original middle** in
  metres on the ground, rounded up by up to 10 m, and never by its place on the map. The square is the one holding the middle, at the
  deepest zoom where its side is at least 1 km on the ground and at least a sixteenth of the largest distance. The box has the square's middle as its
  own; its half width is the larger of the west and east distances plus half a square, rounded up to a quarter square; its half height
  likewise. Scales are taken at the poleward edge of the zoom 8 square around, widened by the largest distance where distances become map units, and
  never at the middle itself. The 10 m step falls off round numbers (at 3.7 m), so that stored rounding does not tip common sizes.
- *One anchor.* An area placed within 500 m of an earlier placed middle takes that middle. The middles lie in `no_backup/placed-middles.json`,
  coordinates only, no name or date, never sent, synced, backed up or put in the diagnostics. They outlive the area's removal and go when the app's data is cleared.
- *What it holds.* Every box covers its whole area; sharing a received box on changes nothing; all shares of one middle, at any size and after sides
  were moved by hand, tell one square of 1.0 to 2.0 km a side (tried between 72° south and north). Of 11.16 million comparisons 101 differed, each by the 7 decimals a shape is stored in.
- *What it does not hide.* The neighbourhood; what a typed name says; that a spot is near a square's edge, when two phones (or one after its data
  was cleared) share areas placed there. An outline drawn by hand goes as drawn: traced around a route it tells the route.

**6. What people see.** The strings are the proposal's section 7, part 1.
- *The sender.* "Share" among the row's actions opens a sheet: the name, the outline **that will be sent** on the map behind it, and that name, outline and detail
  go, no maps, tracks or location. It says that an outline can show where you live or the way you are going; for a placed area, that a larger box is sent, which
  does not show the exact point while the neighborhood still shows; where the source has data of its own there, that others will not get it.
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
  becomes a box of 2 to 3.5 km a side. An area moved far from where it was placed goes as a large box. A removed area leaves its middle on the phone. A file cannot be taken back.
- Rejected: a file with no larger box, or the choice on each sheet (the owner's 1a); only hand-drawn outlines (the same); a grid sized by the radius (21 sizes of one circle
  told the middle to 125 m in the median, 31 m at worst); measuring moved sides on the map (told it to 250 to 500 m); a live shared area, whose edits would spend or
  delete other people's maps without their act (ADR 0089 item 7); the sender's server in the record (a home server's address is private).
- Would supersede this: the spike showing that no ending survives common messengers (links then come first), or a way found to tell the middle closer than the square.

Predictions (the trigger scan reads these).
- Prediction, check when the spike is done: at least two of the messengers and mail programs tried hand the file to the app with one ending and type.
- Prediction, check when the record and its tests are merged: in `shared`'s ladder test every middle of a square gives one box, apart from distances within 2 cm of a rounding step.
- Prediction, check two releases after sharing ships: no report of a shared file that the same or a newer version refuses.
