---
date: 2026-11-22
kind: feature
---

# A questions page the owner answers from the phone

Source: coordinator (claude-opus-5-5), after the triage of 2026-11-22 (the second offer, after proposal 0065 and ADR 0065); offered and accepted by the owner; not sanity-checked.

The owner answered about forty multiple-choice questions in chat on 2026-11-22. All open Questions on one page (an artifact page with a small database), each with its options, the recommendation and an answer field; a chore writes the answers back into the idea files as `Answer:` lines in the owner's words. Answers sit a median 3.8 days and come in sittings; the owner follows sessions from other devices.

Lever: the measured answer lag. Outranks the why-is-this-blank route for owner time.

**What exists already (to be checked):** Questions live in `docs/ideas/` and are answered in chat or by editing the file.

Use: 2026-11-25, coordinator (claude-fable-5-2): the page also lists the offer Questions (`Question: offered`, a line of a brainstorm offer the owner did not answer) with their four answers (record, record at rest, fold into a file, no); the listing's `offered` field finds them.

Plan: the owner's A (2026-11-22), tried once at the next triage that leaves open Questions: one private claude.ai artifact page with a small database, each blank Question with its options and recommendation, a choice and a free-text field; afterwards a chore writes the owner's answers back as `Answer:` lines quoting them and commits, one file per commit. The coordinator reports whether to keep it.
