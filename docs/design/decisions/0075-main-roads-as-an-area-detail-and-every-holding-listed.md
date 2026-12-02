# 0075. "Main roads only" as an area's detail, and everything the phone holds listed in Offline maps

Date: 2026-12-02
Status: accepted

Record: the owner's choices in chat, 2026-12-02, by multiple choice; no proposal (a change to what users see,
ADR 0031, over ADR 0073's data section). Supersedes ADR 0073's sentence "`AreaDetail`, an area's `minZoom` and
`AreaDetail.of` do not change"; the rest of ADR 0073 stands.

## Context

The owner: "If we have an auto download at ultra low resolution, shouldn't this be an allowed resolution choice on
polygons, and show in our downloaded sections?", meaning ADR 0073's major-roads rows (the z7 tiles of each country an
area touches, about 28 MB for a country), and then "frankly any of these that are hidden automatic downloads". Read
in the code that day: `AreaDetail` has Full (z8 to z15), Medium (z8 to z14, elevation to z13) and Less (z8 to z13),
all from `MIN_ZOOM` 8; the sky views' online reads are kept as rows titled "Peak names, 30 km around ..." whose detail
reads "elevation to z0" (`OnlinePeaks.kt`); `AheadPrefetch` pins the stretch ahead while navigating with no row; the
world overview is copied from the APK to storage (`WorldOverview`) with no row. Two answers: "Yes, as a 4th level"
and "List all, plainly named".

## Decision

**A fourth detail, "Main roads only".** `AreaDetail.ROADS` (key `roads`): the major-roads tiles of ADR 0073's layer B
inside the polygon, z7 only, no elevation tiles, picked in the area picker below Less with its size estimate like the
others. `AreaDetail.of` matches it by `minZoom == 7 && maxZoom == 7`; `MIN_ZOOM` stays 8 for the other three. Such an
area feeds layer B exactly as a country row does (B is built from whatever z7 tiles are held, ADR 0071's rules) and is
never a source for layer A or search beyond the place names its tiles carry. Raising its detail later is the usual
change of detail. The automatic country rows of ADR 0073 stay: the level is for a region that crosses borders or is
smaller than a country, or for someone who wants long-route roads without a detailed area.

**Every holding listed.** Offline maps lists all the phone holds, each row with its size, counted against the offline
budget as an area is:
- the sky views' kept reads, retitled "Seen from the Horizon view, 30 km around <place>" (the Panorama and look-down
  reads likewise), their detail line naming what they hold (elevation and peak and town names to the zoom kept), not
  "elevation to z0"; Remove as today;
- while navigating, "Held for this trip" with the stretch's size; released when navigation ends, so no Remove;
- "World overview (built in)" with the size of its copy on storage; no Remove (the app restores it);
- ADR 0073's "Roads for long routes" rows, as decided there.
A holding added later gets its row in the same change (the rule; no list of kinds in the code's docs).

**Its own section** (the owner, 2026-12-02: "We might want a separate section for automatic downloads", then
"Section below, open"). The areas the user drew come first under "Your areas" ("Main roads only" areas among them);
below them the heading "Downloaded by the app" with its total size, its rows always shown, never folded.

## Consequences

- A user can see and remove what the app fetched by itself, and the budget figure matches the rows.
- One more detail level to test in the picker, the size estimate, the change of detail and the parts of ADR 0074 (a
  country-sized "Main roads only" polygon over the cap is cut into parts like any other).
- The built-in overview's row cannot be removed; its size is shown so the budget adds up.

Rejected: "Main roads only" with the automatic rows dropped (long routes would then work only where the user drew
one); leaving the hidden holdings unlisted; listing downloads but not the built-in overview.

## Tasks

ADR 0073's task (2), the roads rows and the B file, also builds `AreaDetail.ROADS` in the picker. A separate task
lists every holding as above (`OfflineMapList.kt`, `OnlinePeaks.kt`'s titles, `AheadPrefetch`'s row), runnable before
the routing wave. Prediction, check by 2027-03-01: no row in Offline maps reads "elevation to z0", and the budget's
figure equals the sum of the rows within 1 MB on the sweep's emulator.
