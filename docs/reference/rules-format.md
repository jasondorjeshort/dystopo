---
verified: 2026-12-04
source: moved from .claude/rules/README.md (it had no paths: and loaded every session)
---

# .claude/rules/ — path-scoped conventions

A rule file here is loaded only when Claude reads, writes or edits a file matching its `paths:`
frontmatter (a YAML list of globs; see https://code.claude.com/docs/en/memory). That makes rules the
right place for conventions that matter in one part of the tree and would be noise everywhere else.
A rule file without `paths:` loads on every session like `CLAUDE.md`; do not do that here. From the
Hatchery base (ADR 0020); the base's own copy, with its example rule and what is unverified, is
`docs/hatchery/reference/claude-rules.md` (Hatchery ADR 0030 item 10). This file keeps the rules table.

| File | Paths | What |
|---|---|---|
| `docs.md` | `docs/**`, `CLAUDE.md` | Where a piece of text goes, size guidelines and exemptions, indexes, frontmatter |
| `kotlin.md` | `**/*.kt`, `**/*.kts` | Platform boundaries, geodata conventions, tests and goldens, devtool and route conventions |
| `trackdb.md` | the SQLDelight schema | Track database migrations, step by step |
| `android.md` | `androidApp/**`, `tools/android[-_]*`, `tools/test_android_*`, `tools/sign-release.ps1`, `.github/workflows/release.yml` | Loopback token and debug routes, driving the app, no Wi-Fi gates, units, publishing |
| `dependencies-and-sources.md` | build files, `gradle/**`, `sources.json`, `serverlib/**`, `devtool/**`, `server/**`, `tilebuild/**`, `androidApp/**`, `shared/src/**/sources/**` and `aircraft/**`, `tools/*.py` | Permissive licences, the source registry, fair use of free shared sources |

Keep each rule short and concrete. Procedures belong in skills (`.claude/skills/`); decisions belong
in ADRs (`docs/design/decisions/`); a rule is what to do and not do while editing matching files.
