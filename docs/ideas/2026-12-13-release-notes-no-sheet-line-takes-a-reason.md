---
date: 2026-12-13
kind: chore
---

# The release notes' no-sheet line takes its reason

Source: coordinator (claude-opus-5-5), a release (v0.1.57-alpha); offered and accepted by the owner; not sanity-checked.

`tools/release-notes.py` writes "There is no before-and-after sheet for this release (the sweep ran without a previous
release's)" whenever the sweep folder has no sheet counts. For v0.1.57-alpha the sweep did have a previous release's
folder; `tools/sweep-diff.py` timed out loading a page of 279 changed and 57 added pairs, so the sentence was false and
was rewritten by hand inside the what-changed block.

The idea: the script reads why the sheet is missing (no `-Prev`, the diff part red or timed out, the sheet left out on
purpose) from the sweep's `summary.json` or a `--no-sheet <reason>` option, and writes the matching sentence, so the
generated text stays true and nothing in the block needs a hand edit for it. Lever: one less hand rewrite per release,
and `--check` keeps meaning "the notes equal the script's" for that line.

Plan: one Sonnet-class chore, no Gradle. `sheet_line` in `tools/release-notes.py` (about `:244`) takes a reason: read
from the sweep's `summary.json` (no previous release's folder; the `changes` part red or timed out, with its note; the
sheet left out), or from a new `--no-sheet <reason>` option that overrides it, and writes the matching sentence
("... the comparison with <prev> did not finish" for a red or timed-out diff, "... left out: <reason>" for the option);
"the sweep ran without a previous release's" only when that is the case. `--check` builds the same line from the same
inputs. Verify: `tools/test_release_notes.py` gains a case per reason; the script run on
`out/sweep-20261213-rel57/` (if present) prints the timeout sentence. The `release` skill's notes step mentions
`--no-sheet` in one clause. Out of scope: the diff's own timeout (T512).
