---
date: 2026-12-13
kind: chore
related: [2026-11-08-one-strings-registry-and-localisation.md]
---

# The release notes' "What changed" drafted from the merge commits

Source: coordinator (claude-opus-5-5), a release (v0.1.57-alpha); offered and accepted by the owner; not sanity-checked.

`tools/release-notes.py` copies the CHANGELOG items (the board's task titles, such as "T479: The route-planning
screen leaves the map visible: the column folds, the card opens compact") into the what-changed block, and the
coordinator rewrites them for a phone user. Most of v0.1.57-alpha's notes work was that rewrite, from text the merge
commits already hold: their "Changed" or "What changed" sections and their "New strings" lines (ADR 0031, ADR 0043).

The idea: the script drafts one bullet per user-facing task from its merge commit (the changed behaviour in one
sentence, the new strings quoted verbatim), marks tooling-only tasks to drop, and leaves the coordinator to edit, not
to write. Lever: the release step gets cheaper, and the strings the owner reads in the notes are the strings the app
shows. If the strings registry (the related idea) lands first, it is the better source for the strings.

Plan: one Sonnet-class chore, no Gradle. `tools/release-notes.py` gains a draft mode for the what-changed block: for
each first-parent merge between the previous tag and this one whose subject is `Tnnn: <title>`, one bullet: the title,
the first sentence of the body's `Built:` line or of a `Changed` / `What changed` section when present, and the body's
`New strings:` line quoted verbatim; a task whose merge diff touches no file under `androidApp/src/main/` and no
`shared/src/commonMain/` file is listed under a `<!-- tooling only: drop -->` marker. The coordinator edits the draft;
the generated text stays inside the existing block markers, so `--check` is unchanged outside them. Verify:
`tools/test_release_notes.py` with a synthetic git history (a temporary repo); the draft printed for v0.1.57-alpha
against v0.1.56-alpha and set beside the published notes in the report. Out of scope: rewriting for a phone user (the
coordinator's), the strings registry.
