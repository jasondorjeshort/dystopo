---
date: 2027-01-01
kind: bug
---

# For the base: queue-list.js throws when its reader closes the pipe early

Seen during the update from the base to a2de03f. `node .claude/hooks/queue-list.js ideas --json | head -c 10` in Git
Bash on Windows, in a tree with about 300 ideas, prints an unhandled `Error: EPIPE: broken pipe, write` with its stack
to stderr and exits 1. The write is the last `process.stdout.write(out)` of `.claude/hooks/queue-list.js`, which has no
handler for the stream's error.

Wanted: a closed reader ends the script quietly (an `error` handler on `process.stdout` that exits on `EPIPE` and
rethrows anything else), and a case in `.claude/hooks/test-hooks.js` whose reader closes early on a long listing.
