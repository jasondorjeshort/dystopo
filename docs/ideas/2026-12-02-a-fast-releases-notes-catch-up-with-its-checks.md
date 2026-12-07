---
date: 2026-12-02
kind: chore
related: []
---

# A fast release's notes catch up with its checks

Source: coordinator (claude-opus-5-5), a brainstorm the owner asked for after a release; offered and accepted by the owner; not sanity-checked.

ADR 0076's fast and urgent tiers publish with the line "Fast release: checked on the parts these changes reach and from the draft; the full checks follow." When the full sweep on the tag comes back, `tools/release-notes.py` (a new mode) rewrites that line in the published notes: green, "The full checks passed on <date>"; red, the parts that failed and the follow-up release that fixes them. The published notes stay true without anyone remembering. Outranks "One release sheet from a sweep and its reruns".

Plan: one implementer (Opus-class). `tools/release-notes.py` gets a `--catch-up <tag> --sweep <folder>` mode (beside
`build`, `check`, its existing helpers): it reads the published notes with `gh release view`, finds ADR 0076's exact
"Fast release:" or "Urgent release:" line in the known-limits block, and writes the replacement: green summary, "The
full checks passed on <date>."; red, "The full checks found <parts> red; <follow-up tag> fixes them" (the tag given by
`--followup`, else "a follow-up release will"). It prints the new notes and applies them with `gh release edit
--notes-file` only under `--apply`; it runs the privacy scan and the notes template check first, and does nothing when
the line is absent. Add the call to step "after the sweep on the tag" of `.claude/skills/release/SKILL.md` and a line
to ADR 0076's Consequences only if the skill has no such step. Verify: unit tests with synthetic notes (green, red,
no line, urgent wording), and `--catch-up` without `--apply` against a real published release's notes.
