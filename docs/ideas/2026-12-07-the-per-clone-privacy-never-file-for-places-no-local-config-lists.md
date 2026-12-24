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

New: 2026-12-24, the owner: the machine's shared list (`~/.claude/privacy-never.txt`) holds the private places, and `docs/reference/machines.md` says so; the per-clone file is left for a name refused in one clone only, so the Plan below is to be re-read or closed.

Plan: one Haiku-class chore (the owner, 2026-12-11, as recommended): a `docs/reference/machines.md` line per PC saying where `privacy-never.txt` lives (the git common directory, read by `.claude/hooks/privacy-scan.js`), its one-literal-per-line format, and that the second PC needs it filled. The owner makes and fills the file; no names in any tracked file.
