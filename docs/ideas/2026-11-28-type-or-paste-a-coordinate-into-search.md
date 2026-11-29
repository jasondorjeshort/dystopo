---
date: 2026-11-28
kind: feature
related: [2026-11-24-sort-the-list-view.md]
---

# Type or paste a coordinate into search

Source: coordinator (claude-fable-5-2), a wave close; offered and accepted by the owner; not sanity-checked.

Wave 49 gave the app a Coordinate format setting (decimal degrees, degrees and minutes, degrees minutes seconds,
UTM), and the glance view, the long-press card and the waypoint panel write positions in it. Nothing reads one:
`shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/geo/CoordinateFormat.kt` only formats, and
`androidApp/.../app/search/PlaceSearch.kt` looks a typed text up among place names alone.

The idea: the search box recognises a position in any of the four formats, whatever the setting says, and offers
it as the first result ("Position", with the text as the app would write it); a tap moves the map there and puts up
the long-press card, so Route to here and Waypoint here follow. A position from a guidebook, a message or a radio
call can then be found without panning.

Lever: the missing half of a feature just shipped; the parser is pure Kotlin in `shared` beside the formatter, so
a test can round-trip every format.

## Open

- How lenient the reader is: a comma as the decimal mark, missing hemisphere letters, a UTM text with spaces or
  labels (the privacy scanner's follow-ups of T388 list the same shapes).
- Whether pasting a position anywhere else (a share into the app, a `geo:` link) uses the same reader.

Plan: one implementer (Opus-class), built and shown (ADR 0031). (1) `shared/.../geo/`, pure and beside
`CoordinateFormat.kt`: a reader from text to a latitude and longitude, or null, for all four formats whatever the
setting: decimal degrees, degrees and minutes, degrees minutes seconds, and UTM (zone with a band letter or a
hemisphere, easting, northing; the inverse of `CoordinateText.utm`, which the pass adds). Lenient where the meaning
is plain: hemisphere letters before or after or a sign, degree and minute marks or spaces or `d m s`, a comma as the
decimal mark only where another separator divides the two numbers, either order when the letters say which, latitude
first without them, the labels and spacings the app's own formatter and T388's privacy scanner follow-ups list.
Strict where a place name could be meant: two bare whole numbers, a year, a gate or a road number are not a position;
out-of-range values are not one. Tests: every format written by `CoordinateText.format` reads back within its last
digit over public points (Rainier, Mont Blanc, a southern and an eastern one, the antimeridian, a zone edge), and a
list of texts that must stay names. (2) The app: when the search box's text reads as a position, the first result is
"Position" with the text as the Coordinate format setting writes it; a tap moves the map there and puts up the
long-press card (Route to here, Waypoint here). It works with no offline map and no index, and the box's "Search
needs an offline map" line does not show for it (`androidApp/.../app/search/PlaceSearch.kt`, `SearchUi`).
(3) Agent-testable: `GET /search?q=` gains `position` (`lat`, `lon`, `text`, `readAs`), `POST /search/select` takes
it as result 0; lines in `tools/search-tour.txt`; a `features` frame of the result and the card at Rainier. The
report carries the strings and the frames. Out of scope: a `geo:` link or text shared into the app (the same reader,
a later pass through `DeepLink.kt`), other reference systems, the web viewer's search box.
