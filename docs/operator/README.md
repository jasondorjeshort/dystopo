# Steps only the owner can take

One file per step that an agent cannot or must not do itself, because it needs the owner's own
hands, credentials, elevation or phone: a store or registry account, a signing key, a secret only
they hold, a permission or grant on a host, a program installed with elevation, a setting in a
service console, and a test on a real phone that no emulator can answer (below). Not what
qualifies: work an agent could do with the tools it has, a decision with no action attached (that
is a `Question:` in the idea or finding that raised it), or a defect.

This is a queue of waiting actions, and nothing builds from it: no agent, skill or loop takes an
entry here. The owner works it when they are at the keyboard or the phone, deletes each entry when
its step is done (or tells the coordinator, who deletes it), and the doc that owns the step is
updated in the same sitting, so that the owning doc and not this directory stays the record. An
entry is never ticked, only deleted; a directory holding only this README is the resting state.
Taken from the base in T549 (ADR 0038's departure table): the handoff's owner section was never
read, so the steps live here, where the release notes and the coordinator read them.

## Filing an entry

An agent files one whenever a change it is making leaves a step of the kind above waiting, in the
same commit that lands the change, so the tree never carries code whose operator step exists only
in a conversation. The coordinator files the test entries at a merge (`wave` skill, Merge sequence).

Files are named `YYYY-MM-DD-<slug>.md`, the date being when the entry was filed. No frontmatter.
Skim the listing first for an entry already covering the step; tightly coupled steps are one entry
in order, independent steps separate files. Every entry carries:

- An opening bold line saying what the step does, then why it waits on the owner, and the path of
  the doc that owns the step and its reasoning. Point at that reasoning; do not restate it.
- The exact command to paste, in a code block, with placeholders such as `<token>` where a secret
  goes. Never a real secret, never a value read out of a local file.
- Which account and which shell it runs as, what has to be true first, how to check it took, and a
  rough time estimate.
- What to update when it is done, when that is more than deleting the file.

Verify before filing: an entry says the step is still waiting, so check the host or the service
rather than trusting a status line, and drop a step already done.

## Test on the phone

A change that only a person on a real phone can judge (a crash fix the emulator cannot reproduce,
a flow whose feel is the question) is an entry of its own kind. Its opening bold line starts
`Test on the phone:` and names the change; in place of the command and the shell it carries three
lines, each one physical line:

- `Do:` what to do on the phone, in taps and places (public places only).
- `Expect:` what you should see when the change works, and what to send when it does not.
- `Release:` the first release that carries the change (`v0.1.59-alpha`), or `next alpha`.

`tools/release-notes.py` reads the open test entries whose release is the one being cut or earlier
(and every `next alpha`) into the notes' `to-test` block (`release` skill, step 4). The release
never deletes one: an entry stays until the owner reports what the phone showed, and the
coordinator then deletes it and carries the result into the task's follow-up or its finding.

## Listing

The files are the list; a file name carries the date and the claim.

Listed on demand: node .claude/hooks/queue-list.js operator
