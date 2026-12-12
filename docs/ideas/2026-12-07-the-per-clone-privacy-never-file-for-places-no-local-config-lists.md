---
date: 2026-12-07
kind: chore
---

# The per-clone privacy never file holds the names refused only here

Source: coordinator (claude-opus-5-5), an update (Hatchery 173bf9cf to dc4c6389); offered and accepted by the owner; not sanity-checked.

The base's privacy scan now reads a never file per clone (`privacy-never.txt` in the common git directory; Hatchery
ADR 0031, item 10). On the second PC no `devtool.local.json` exists, so the hooks know no private place there, and a
place read off the owner's phone has leaked into a finding that way before (2026-10-28, the `wave` skill, Privacy at
the coordinator).

Lever: it closes the gap on the PC where the private-terms file is missing, without a tracked file naming a place.
What to decide: which names go in (the owner's), whether the sweep and the hooks both read it, and a line in
`docs/reference/machines.md` per PC. Anchor: `.claude/hooks/privacy-scan.js`.

Question: what should the per-clone never file hold, and who sets it up? (a) a chore documents the file and the owner
supplies the names (recommended: `.claude/hooks/privacy-scan.js` already reads `privacy-never.txt` from the git common
directory, so the gap is content and a note, not code; the names are the owner's and must never be in a tracked file, so
the chore writes only a `docs/reference/machines.md` line per PC saying where the file lives, its one-literal-per-line
format and that the second PC needs it filled, and the owner makes the file); (b) as (a) plus the sweep's `apk-strings`
part and `PrivacyCheck.java` reading the same file, so a private term is refused in the APK and the tracked text alike
(a design change to two tools); (c) not needed: leave the second PC to its `areas.json`-only rule in `docs/reference/machines.md`.

Answer: as recommended: a chore documents the file in machines.md; the owner supplies the names on each PC (the owner, 2026-12-11).
