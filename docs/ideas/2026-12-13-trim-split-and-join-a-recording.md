---
date: 2026-12-13
kind: feature
related: [2026-11-10-a-track-timeline-on-the-tracks-page.md, 2026-10-23-osm-trace-upload.md, 2026-11-02-estimated-points-in-exports-and-totals.md]
---

# Trim, split and join a recording

Source: coordinator (claude-fable-5-2), the owner asked; offered and accepted by the owner; not sanity-checked.

A recording that was left running on the drive home, or one file that holds two days, cannot be corrected today:
`androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/tracking/Tracking.kt` and the tracks screens
(`app/tracks/`) have no trim, split or join. The totals, the trip report and every export then carry the drive.

The idea: on a recording's page, drag the two ends in to trim, tap a point to split there, and pick two recordings to
join; the original is kept until the user confirms. Lever: every figure that reads a recording (totals, pace fits,
the trip report, an upload) is only as good as the recording's ends.

## Open
- Whether a trim rewrites the stored recording or marks a kept range over it (the track database, `.claude/rules/`).
- What a split or a join does to a trip and its report, and to a recording already synced or uploaded.
- An offered trim ("the last 40 minutes look like a drive") from the activity tell, or by hand only.

Plan: a design pass first (Fable-class, read-only), since a trim touches the track database's records and what is
synced and uploaded (`.claude/rules/trackdb.md`). Read the track store, sync and upload paths and the recording's page
(`app/tracks/`), and write a one-page design in the report: trim as a kept range over the stored points versus a
rewrite (and what a migration would need), what split and join do to a trip, its report, a recording already synced
to another phone or uploaded, and the undo ("the original is kept until the user confirms"); then the brief of a first
build pass (trim by hand only), which replaces this block. Out of scope: any code, the offered trim from the activity
tell.
