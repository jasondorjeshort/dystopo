# Critic's review of proposal 0090 (shared areas)

Date: 2027-01-01
Read at: 5b1e80b6e (round 1) and bc29fa2fb (round 2), both on `task/T634`. The review as written, with one section left out: a separate question about an
existing server route, which is T608's matter and no part of this proposal.

Read: the proposal at 5b1e80b6e on `task/T634`, the idea, T634 and T608 on the board, ADR 0089, `docs/SERVER.md`, and the code on `main` at e645c228c. Nothing was run; device claims stay unverified. Paths are from the repo root;
`app/` is `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/`, `serverlib/` and `server/` their `src/main/kotlin/.../server/`.

Counts: 2 blocking, 9 serious, 12 minor. Verdict: **accept after edits**. Option C is the right shape; its order of building and its rounding are not.

## Blocking

**1. The rounding does not survive a second share at another radius, and it is not a fixed point.** Section 1: the grid is "a quarter of its radius apart"
and "fixed to the earth, so sharing twice tells no more". The grid's spacing is a function of the radius. A user who changes a 5.0 km circle to 5.2 km and
taps "Update link" (section 3), or shares again, gives two cells on two grids that are not nested; their overlap is smaller than either, and a few radii pin
the middle. Also: a received rounded circle is again a one-point corridor (`shared/.../areas/AreaOfInterest.kt:281`), so sharing it on rounds it again: 18%
more radius a hop. And the cell is a quarter of the radius, so a 400 m circle is told to 100 m. The claim the ADR would record is false as written.
*Edit:* one ladder of nested grids (spacings a base times powers of two, in a stated projection, the longitude step taken from the snapped latitude), the
radius and a box's sides rounded up onto the same ladder, and a smallest cell that does not shrink with the shape. Then rounding a rounded shape changes
nothing and any number of shares of one middle tell no more than the finest one. Tests: idempotence; N radii between r and 2r leave the cell no smaller;
the first-start box (its side is the constant 16 km, `app/firstrun/FirstRun.kt:72`, so an attacker knows the grid).

**2. "Hand-drawn polygons go as drawn" sends a position exactly.** A box opens in the editor as a ring of its four corners and is saved as a polygon
(`app/areas/AreaEdit.kt:107`, `:117`). Move one corner of the first start's box and it is no longer "an upright rectangle": it goes as drawn, and any corner
left alone gives the phone's position by the known half side (`FirstRun.kt:185`, `:287`). The same for a 48-point circle with one point moved. T634's first
constraint is "never a position".
*Edit:* the stored area carries "placed from a position" (first start, around here), cleared only when no original edge is left; while set, the share is the
rounded box around the outline, shown on the sheet as now. Test: the middle is not recoverable after any single-vertex edit.

## Serious

**3. A trip's corridor is not "impossible to share"; say what is true.** (a) The nearby-phone path sends any record's exact area and name today
(`app/share/PeerBlocks.kt:107`, `:255`), corridors and exact circles included, and S1 keeps "its wire form unchanged". (b) A polygon drawn around a route
is a polygon; nothing can tell. (c) Only writers and the server refuse a line; the **reader** is not said to, so a stranger's file with a line makes a corridor
on the phone. *Edit:* the reader refuses a line of more than one point; the text says "the app offers no way"; the nearby path is named as the exception or
brought under the same rules (the owner's, see 9).

**4. On a server without a token everyone is the keeper.** Section 2: "anyone on a server with no token". Then any stranger who reaches an open server adds,
replaces and deletes entries of a list every visitor reads: up to 500 records of free text. `/build` being open there is not the same harm.
*Edit:* without a token the list is written from the loopback address or by the command only; the 403 says so.

**5. On a server with `users`, no phone can ever list.** A phone holds a user token; the admin token reaches `/sync` only as `?user=` and is not a phone's
(`server/Gate.kt:97-103`). So question 3(a), "from the phone, for the keeper's phone alone", works only with the single `token`. *Edit:* say it in the question,
or a config key naming the users who may list. The 403 must say who can.

**6. `GET /areas` carries whole records to anyone.** 500 entries of up to 256 KiB is 128 MB, open, and with `own` worked out per entry. `mayList` depends on
the token, so one `ETag` for all is wrong. *Edit:* the list holds summaries (id, rev, name, bounds, detail, bytes, `own`); `GET /areas/<id>` the record; a
listed record capped far lower (2,000 points is 52 kB by the proposal's own measure); `Vary: Authorization`.

**7. The link's life is the owner's choice, and the links have no home.** The last line of the questions names "lasts until taken back" only "so that it can
be objected to". It is what users see, a privacy default and a new data flow (`CLAUDE.md`, Decisions). With it go two gaps: a phone lost or reinstalled
leaves links nobody can see in the app (`GET /sync/share` is a route, not a screen), and a changed sync server drops the token a kept take-back needs.
*Edit:* question 5 (until taken back; ends after 30 days unless kept; chosen on the sheet). A list of the account's links on the Sync screen. Changing the
sync server with take-backs pending says so first.

**8. Build the file first, the list second, the links last.** C is right as a format. But the link is the dearest and least used part: it needs a sync server
the internet reaches (the proposal's own case against B; ADR 0059 gives no server), and it brings the second store, the page, "Update link", the kept
take-back and the Sync status line. The owner's words ask for the server's named maps and "a means of sharing"; the idea's Plan says "a link or a small
file". *Edit:* the ADR fixes the order: S1, S3 and the file half of S4 (no server work); then the list (server half and S5); then links as their own task,
with a trigger if the first two answer the need. Nothing in the record depends on links.

**9. Two untested claims decide the carrier, and the fallback breaks a rule of the proposal.** `.dystopo-area` through messengers, and a 69 kB custom-scheme
link from a browser (in-app browsers of messengers often pass no custom scheme at all). `OpenWith.sniff` knows two kinds today (`app/OpenWith.kt:247-252`);
the generic type is in the manifest (`AndroidManifest.xml:91`). The stated fallback, "the button fetches the record from the page's own address", is the
contact with a stranger's address that section 2 forbids. *Edit:* a half-day spike before the ADR names the ending and the type (or the ADR marks both
provisional); the fallback is the page's "Download file", never a fetch by the app. The nearby path's treatment (3) joins the owner's questions.

**10. The reader's rules are missing, and the zooms are the part that ages.** "`AreaOfInterest`'s own checks" are a lenient parser for our own writers: the
kind is guessed when absent (`AreaOfInterest.kt:233`), zooms default (`:238`), strings count as numbers (`:229`), zooms 0 to 16 pass (`:83`), overlapping
rings are "the writer's guarantee" (`:32`), a box is not rounded (`:161`), and nothing caps points or rings but the bytes (256 KiB is about 9,000 points
against the writers' 2,000). `demMaxZoom` already needed a version step because an older reader fetched nearly all the bytes it meant to save (`:78-79`): the
same will happen to the next field inside `area`, which "a reader ignores keys it does not know" would let through.
*Edit:* a reader section: `format`, `version` and `kind` required and exact; the shapes allowed; at most 2,000 points and a stated ring count; rings
normalised as the editor does; zooms that are not one of the four details snapped to the nearest one no deeper (never refused for that, never deeper);
unknown keys ignored at the top only, an unknown key inside `area` refused as newer; bidi and format characters dropped from the name with the control ones.

**11. The sizes are low and the migration has a hole.** S2 holds two stores, eight routes, the gate by method, a page with a map, `own`, a command and the
manual at 1.0; S4 the sheet, the link's life, the kept take-back and a two-emulator step at 1.0; S5 the list, the tie, three states and the older server at
1.0. Nearer 6.5 to 7 than 5. *Edit:* S2 split into list and links (which 8 needs anyway). And: a new server answers `/areas` with an empty list, so a new
app shows "No areas" on a server whose catalogue is full, until the keeper runs a command; the owner's first wish goes backwards on upgrade. *Edit:* the
answer says whether the list was ever written; until then the app reads the catalogue as it does for a 404.
Files: the later wave touches `AreaPicker.kt`, `AreaEdit.kt`, `OfflineMapList.kt`, `Areas.kt` (wave 63's, board lines 57, 71, 78, 148) and `Gate.kt`,
`ShareLinks.kt`, `SyncRoutes.kt`, `LiveTiles.kt`, `docs/SERVER.md` (T608's, line 183): all after wave 63 closes and T608 merges. S1 alone is free now.

## Minor

12. Question 1 says 56% for a box; with both sides on one grid it is always 9/8 each way, 27%. Question 4(b) is what the proposal refuses in D by ADR 0089
    item 7: say so or drop it. Question 2 lacks "the keeper's setting, closed by default when a token is set"; question 1 lacks "chosen on the sheet".
13. Limits (500, 200, 256 KiB) are constants with no lift: make them config keys and name the key in the 409 and 413.
14. `POST /areas` with a random id is not safe to repeat: a lost answer lists the area twice. Let the phone choose the id.
15. A removed user's area links must go as the trip links do (`ShareLinks.revokeAll`, `serverlib/ShareLinks.kt:107`); a test.
16. One JSON file rewritten whole at every change (the pattern of `ShareLinks.kt:64-72`) with 200 records of 256 KiB a user: a file per link, or a lower cap.
17. The gate's preflight allows no `PUT` (`Gate.kt:133`), so the later web page cannot replace; `Metrics.group` files `/areas` under `other` (`Metrics.kt:128`).
18. The tie: no way to say "keep mine" to a change, so the row nags for ever; a server id never seen again leaves a tie for ever; a server restored without
    its list turns every tie to "withdrawn" (harmless; say it).
19. Where the phone keeps a link's token is not said. Not in the stored area (`Want.extra` is written back everywhere, `Want.kt:269`, `:413`); its own file,
    out of the diagnostics. `DiagnosticDump.maskToken` matches `token` followed by space, `=` or `:` (`app/reports/DiagnosticDump.kt:122`), not a JSON string.
20. A record equal to an area already held (same content id), or the same outline at another detail: say what opens. The editor refuses a twin today
    (`AreaEdit.kt:261`).
21. The keeper of a sync server can read every user's shared outlines with the user's id; one line in `docs/SERVER.md` and in the sheet's help.
22. `OpenWithRule` "tells it by its content first" needs `format` as the first key; a foreign writer may not put it there. Decide by parsing when the text
    starts with `{`.
23. The phone's debug server already has `/areas` (`app/areas/AreaRoutes.kt:307`, `:331`) for another thing; the docs must keep the two apart.

## Claims checked

- `PeerRecord`: `app/share/PeerBlocks.kt:106-116`, as described (in `androidApp`, not `shared`). Holds.
- `ShareLinks`: token, headers, take-back as described (`serverlib/ShareLinks.kt:15-30`, `:143-148`); `load` throws on an entry without `route` (`:59`);
  `SyncRoutes.kt:296` answers 400 "route=<id> required". Hold. The trip page still loads from an outside host (`ShareLinks.kt:223-224`) until T608.
- `Gate.refuse` and `isProtected`: paths only, admin apart (`Gate.kt:85-107`, `:373-375`). Holds. Share paths are hidden in the log (`:331-335`).
- Links and files: `dystopo://map`, `dystopo://share`, no https filter, the generic type (`AndroidManifest.xml:69`, `:76`, `:91`); `OpenWith.decide`
  (`app/OpenWith.kt:231-241`). Hold.
- Shapes that hold a position: the first start (`FirstRun.kt:185`), a circle as centre and radius (`AreaOfInterest.kt:281`). Hold.
- `Want.extra` is kept and written back (`Want.kt:225`, `:269`, `:413`, `:494`). Through `rekey` (`AreaEdit.kt:346`): not followed.
- Several rings refused by the editor (`AreaEdit.kt:138`, `:156`; `AreaPicker.kt:270-274`). Holds.
- The circle's arithmetic holds (0.177 r, area × 1.39). The box's does not (12). Chrome, messengers: not testable here (9).

## Pre-mortem

Ten years on, the regret is a privacy promise the format could not keep. "A little larger, so its middle is not the exact place" was printed on a sheet,
and a researcher showed the middle of a home from three shares of one edited circle, or from one corner of an edited first map. The line that should have
caught it is "The grid is fixed to the earth, so sharing twice tells no more", which was argued and never tested against a change of size. The second regret
is smaller: zoom numbers frozen in files that outlive the tile pyramid they describe (10).

## Recommendation

Accept C after the edits to 1 and 2, with 3 to 11 answered in the text: one record, a strict reader, the file first, the server's list second, links last
and with an end date put to the owner. Confidence: high on the format and the order, medium on the carrier until the spike of 9 has run on a phone.

## Round 2 (the revision bc29fa2fb against 5b1e80b6e)

Read: the diff of the one file, `out/scratch/response-1.md` and `out/scratch/ladder.js` in the task's worktree. Run: `node ladder.js` as it is (40 s:
1,860,000 shares, `differ` 0, `uncovered` 0, `hop` 0, smallest square 1,010 to 2,037 m), and two short variants of its `share` function, in memory,
nothing written. Nothing else was run or changed.

**Verdict: accept after one more edit (R1) and three small ones.** New: 1 serious, 4 minor, none blocking.

### The two blocking objections

**1. Closed for sizes and re-shares; not closed for sides moved by hand (R1).** Other sizes of one place, re-shares (twice) and cover all hold in the
script, and by reading: every scale comes from the zoom 8 square, the coarser squares hold the finer one, a never-moved side is counted from any place in
the square. The claim "at worst a square with sides of 1.0 to 2.0 km" and the script's "no share differed" do not hold for an edited box, see R1.

**2. Closed**, and stricter than asked: the mark survives every edit and a placed area always goes as a box. Its price is in R3.

### New

**R1 (serious). A side moved by hand tells where the middle lies in its square.** The rule: "a side moved by hand is measured from the square's middle".
The script tests this with moved sides at the *same map places for every candidate middle*, which assumes the answer: a real edit moves a side *from where
it was placed*, so the side's place is the middle plus the size plus the pull. Tried with `share` as written, 64 candidate middles spread over one smallest
square, each with its own sides pulled out by the same amount, 1,500 squares a case:
- east and west out by 5 m, 100 m, 400 m or 1,500 m, at half sides 400 m, 2 km and 8 km: 2 or 3 different boxes in every square;
- all four sides out: 4 to 9 different boxes in every square;
- one side out: none at 5 m, 1 to 2% of squares at 100 m, about 80% at 400 m, all at 1,500 m.
So whoever guesses the pull (enlarging the first map a little is the likely edit, and its size is the constant 16 km) learns the middle to a quarter of the
square on each axis, mirrored: 250 to 500 m, not 1 to 2 km. Not the exact spot, but question 1(a) promises the owner "only a square of 1 to 2 km".
*Edit:* no side is measured on the map. The phone knows each side's distance from the original middle (the mark has it); the half width is the largest such
distance, taken "from any place in the square" as for a never-moved side (plus half a square, rounded up to the quarter). The answer then depends on the
square, the size and the pulls alone. The script's edit case is rewritten to pull sides from each candidate's own placed sides, and S1's test likewise.

**R2 (minor). Several fixes near one spot.** The text is honest about it. What is left after the 500 m rule: the first area removed and a new one placed
(or a second phone), each from its own fix. For two shares that the receiver takes to be one spot this tells, in about 1 to 2% of spots at 10 m scatter,
that the spot lies within the scatter of a square's edge on one axis; a coarse first fix (100 m and more) makes it likelier and the gain smaller. Minor,
since it needs two separate areas, both shared to one party, and a guess. *Edits:* keep the middles of removed placed areas on the phone (never sent, out of
the diagnostics) so the 500 m rule outlives a removal; say "two phones" in the text. The script's last line ("with a kept anchor 2.9%") compares whole
boxes, so it counts size steps of the kept middle and shows nothing about the rule: compare the squares instead, and at 100 m and 300 m scatter too.

**R3 (minor). "Areas already on the phone count as placed until drawn anew."** A hand-drawn polygon and a country made before the update then go out as
their bounding box, under the sentence "This area was placed around a point", which is untrue for them. *Edit:* a country or region row is recognised by
its record and is never placed (its outline is public); for the rest the sheet says "made by an earlier version" and offers the editor.

**R4 (minor). Question 1 leaves out its dearest case and a visible change.** A 400 m circle goes as a box of 2 to 3.5 km a side (9 to 17 times its
box's ground by the script), and every circle arrives as a box. Both belong in 1(a) beside the 1.7 and 1.2.

**R5 (minor). The user's sentence.** "A larger box is sent, so the exact point is not in it": the point is in the box. "so it does not show the exact
point". Wording is the owner's afterwards (ADR 0031); the draft should not say the opposite of what is meant.

### The nine serious ones

All answered in the text: 3 (lines refused by the reader, the nearby path named, question 2), 4 (loopback or the command), 5 (`areas.keepers`), 6
(summaries, 96 KiB, `Vary`), 7 (question 6, the Sync screen's list), 8 (file, list, links with a trigger), 9 (S0, provisional ending, the file as the
fallback), 10, 11 (`kept`, nine tasks, the order against wave 63 and T608). The changed two:
- **2, stricter:** right; a cleared mark would have left the nudged-corner case. Costs in R3.
- **10, the "Main roads only" exception:** right; below every detail nothing else is both no deeper and not a refusal.
The format got simpler on the way: box and polygon only, no circle, no buffer. Good for ten years.

**8.3 passes.** Not too much, because only part 1 (3.2: S0, S1, S2, S3) is the first version and it is useful alone; the ADR should commit to part 1 and
let part 2 launch on the owner's answers to questions 3 to 5, part 3 on its trigger. Inside part 1 nothing can go: the ladder and the mark are what
question 1(a) costs (about 0.8 of S1 and S3); answer 1(c) would save the ladder and keep the mark.

### The six questions

Fair and complete, with R4's two lines added to 1(a) and the figure there corrected or R1 built. 5(b) is now a real option. Question 1 is the only one
part 1 needs: 2 changes nothing until answered (the screen's sentence can wait for it), 3 to 5 are the list's, 6 the links'. Two things that the owner
sees in part 1 and that are not questions, rightly, but should be in the task report: automatic names go out as "Map area" unless typed (section 1, "The
name"), and older areas go as boxes (R3).
