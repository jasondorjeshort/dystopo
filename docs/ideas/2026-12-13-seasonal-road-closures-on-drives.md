---
date: 2026-12-13
kind: feature
---

# Seasonal road closures on drives

Source: coordinator (claude-opus-5-5), a release (v0.1.57-alpha); offered and accepted by the owner; not sanity-checked.

The drive caveat in `shared/src/commonMain/kotlin/io/github/jasondorjeshort/dystopo/routing/Router.kt` tells the user
that drive routes "do not know turn restrictions, traffic or seasonal closures". A mountain pass gated for the winter
is routed over as if open, and that is the costliest wrong route the app gives: the driver finds the gate hours from
the alternative.

The idea: read OpenStreetMap's conditional access and seasonal tags on roads (date ranges such as a winter closure)
into the graph, and on a drive whose route uses such a road in its closed season, the card says so ("Closes for
winter: <road>, Nov to May") and offers the route around it, as T480's "Avoids" line does for bike and foot routes.
Lever: a correct answer for winter drives in the mountains.

The owner, 2026-12-13: "#4 would fit into a winter wave soon, perhaps."

New: 2026-12-14, coordinator (claude-opus-5-5), a triage's offer: seasonal trail closures for hikes (nesting, snow) from the same conditional-tag field the drive Plan adds (`tilebuild/PROFILE.md`).

Plan: one pass (Opus-class), a winter-wave candidate (the board's winter list); a profile and graph format change,
built in alpha (ADR 0033). Today `tilebuild/PROFILE.md` says conditional tags are not carried. (1) `tilebuild`'s
`OutdoorsProfile.kt` reads `motor_vehicle:conditional`, `motorcar:conditional`, `vehicle:conditional` and
`access:conditional` on roads and tracks (z12+) and keeps only `no` conditions on month or month-day ranges, written
as `motor_closed` (e.g. `11-01..05-15`; several ranges joined); other conditions (hours, weight, weekdays) are ignored;
the profile version steps and `PROFILE.md` documents the field. (2) The routing graph (`WayClass.kt` `WayAttrs`, the
graph builder) carries the range; a drive planned on a date inside it treats the road as closed and the card's
T480-style line reads "Avoids <road> (closed for winter here)"; a drive whose best route uses it outside the range
says "<road> closes <months>" when the range starts within 30 days. (3) devtool `route` reports the closure. Verify:
profile and graph unit tests on synthetic ways; a public road in `rainier` with a seasonal tag (one is likely in the
park; the implementer names it from OSM) routed on a winter and a summer date in devtool; frames on the emulator with
the date set; strings in the report. Out of scope: hours-of-day conditions, the drive caveat's wording beyond the
seasonal clause.
