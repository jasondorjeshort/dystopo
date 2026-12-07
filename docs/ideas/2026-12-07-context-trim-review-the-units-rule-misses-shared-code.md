---
date: 2026-12-07
kind: chore
---

# The context trim's review points: the units rule misses shared code; hub and spoke held

The session-start context trim (commits ca3e5a37 and 6338df01, 2026-12-04) left two review points for the
triage scan. (1) The no-Wi-Fi-gates and units rules now load only on Android paths (`.claude/rules/android.md`).
The Wi-Fi half is fine there: only `androidApp/` code reads the network type (`DownloadWorker.kt`,
`DirectSources.kt`). The units half is not: units are formatted in shared and desktop code that never loads the
Android rule (`shared/.../render/UnitFormat.kt`, `UnitRegions.kt`, `shared/.../maplibre/MapOptions.kt`,
`devtool/.../ExposureCommand.kt`). (2) Hub and spoke now lives only in the `wave` skill. It held: the agents that
need it get it through their briefs (`.claude/skills/brief/implementer.md` reports to the coordinator and keeps to
its Owns line; `verifier.md` sends only a small fix-up to its implementer) and `CLAUDE.md`, Working in parallel.

Plan: a chore (Haiku-class) on a task branch, one line. Add the units rule to `.claude/rules/kotlin.md` (it loads
for every `*.kt`, so shared, devtool and server code see it): "Units are a user preference, seeded once by region
(ADR 0022); format through `UnitFormat`, never a fixed unit in user-visible text." Leave the line in
`.claude/rules/android.md` as it is. Verify: `node .claude/hooks/policy.js --claude-check` has 0 FAIL and the
post-edit hook prints no warning for the file. Out of scope: the Wi-Fi line (stays Android-only), hub and spoke
(held), any other part of the trim.
