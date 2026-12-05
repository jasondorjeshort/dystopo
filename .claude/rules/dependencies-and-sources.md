---
paths:
  - "**/build.gradle.kts"
  - "gradle/**"
  - "shared/src/commonMain/resources/sources.json"
  - "shared/src/**/sources/**"
  - "shared/src/**/aircraft/**"
  - "tilebuild/**"
  - "server/**"
  - "serverlib/**"
  - "devtool/**"
  - "androidApp/**"
  - "tools/*.py"
  - "settings.gradle.kts"
---

# Dependencies, data sources and fair use

Moved from `CLAUDE.md` (Rules, 2026-12-04), text unchanged.

- **Dependencies must be permissively licensed** (MIT, BSD, Apache-2.0, EPL/EDL). No GPL or AGPL dependencies anywhere; they'd block relicensing. LGPL is tolerated only in build-side tooling modules (`tilebuild`), never in `shared`, `devtool`, or app modules. `./gradlew check` enforces this (`licenseCheck`; config in `gradle/licenses/`, reports in `<module>/build/reports/licenses/`). An artifact whose POM has no license needs a line in `gradle/licenses/artifact-overrides.txt` with its real license. Don't copy code from other projects.
- **Data sources need license and attribution recorded** in `shared/src/commonMain/resources/sources.json` (the registry; see `docs/PLANNING.md` › Licensing). A new source gets a registry entry first; devtool sources declare `registryIds` and set `provenance` on results so reports and tile metadata credit exactly what contributed.
- **Free shared sources: the literal terms and fair use** (owner, 2026-12-02: "we want to both abide by the literal tos, and use best practice for fair use of free common resources"). A feature that fetches from a free public source (map tiles, elevation, flight data) keeps to its published terms and to the courteous practice beside them: the app's own User-Agent, few parallel requests, caching what was fetched, no bulk fetching the terms do not allow. Splitting a large download into parts within a limit is fine; working around the limit's intent is not. The limits and their sources: `docs/reference/android-online.md` and the registry.
