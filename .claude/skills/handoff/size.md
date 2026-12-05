# Handoff sizes: when to trim, when to split

A handoff file is state, not a log. Nothing here refuses a push: the post-edit hook and the
pusher print a warning that names the file, its size and the step below that applies. Sizes are
bytes as `wc -c` prints them; this kind of text runs about 2.4 bytes per token.

| What | Aim | Trim at | Split at |
|---|---|---|---|
| A stream file | under 3,000 bytes | 6,000 bytes | 12,000 bytes, or still over 6,000 after the trim |
| What `docs/HANDOFF.md` loads (itself and any file it imports) | under 3,000 bytes | 6,000 bytes; the hook says so from 4,800 | it does not split by size |
| A `Summary:` line | one clause | 120 characters | |

A handoff file also has a line guideline, 40 (the map counts its hand-written lines); the trim
below answers both.

Trim, in this order, until the file is under 6,000 bytes:

1. Done work leaves. A bullet saying what was built, pushed, shipped or decided is history:
   delete it. The commit has it, and `git log -p -- <file>` shows every earlier state of the
   file. Keep a line only when the next step depends on it, and then as a state ("pushed at
   `<sha>`, not shipped"), not as a story.
2. Evidence goes to a finding (`finding` skill): measurements, what a run printed, a root cause,
   an approach that failed. The stream keeps the finding's path.
3. A standing fact goes to `docs/reference/`: what is deployed where, how a host or a tool is
   set up, how to run something. It is fixed in place there when it changes; the stream keeps
   the path.
4. A decision and its reasons go to the ADR or the plan the stream is named for.
5. Later work goes to `docs/ideas/`, one file per item. Next holds at most seven items, each one
   brief; the eighth is an idea.
6. An owner question that has waited longer than a sitting goes to an idea's `Question:` block.
   `Waiting:` says in one line what is asked, not the history of the asking, on the line itself:
   the map does not read a question under a bare `Waiting:` or in a `## Waiting` section.
7. Now is at most three bullets: what is in flight, who has it, the exact state. Shorten a bullet
   by cutting how it got there.

Split a stream in two when one of these holds:

- it is over 12,000 bytes, or still over 6,000 after the trim;
- its Now holds two pieces of work that two sessions could carry without touching each other's
  lines;
- two sessions have conflicted on it;
- it carries a dated record that grows with every sitting (a deploy log, a list of rulings). That
  part is not a stream: its current state goes to `docs/reference/<topic>.md`, each dated result
  to a finding, and the stream keeps the work.

How: one file per piece of work, each named for its source and each with its own `Summary:`;
`git rm` the old file, or keep it for what remains; run `node .claude/hooks/handoff-map.js`; one
commit. There is no archive file: history is git's, evidence is a finding's, facts are
reference's.

When what the map loads is over 6,000 bytes: replace every `@handoff/` line by the generated
block (`split.md`, Migrate); `git rm` the streams whose work is finished; close a stream that has
been `idle` for more than a working week and file what remains as an idea; shorten `Summary:`
clauses to what the stream is for or waits on. About 30 streams fit at full-length lines and
about 50 at usual length. A longer list is more than a session can hold as a list, which is what
the warning is saying.

A single-file `docs/HANDOFF.md` over 6,000 bytes takes the trim above. It does not split by
size: becoming streams is the writer-count decision (ADR 0015), not a size fix.
