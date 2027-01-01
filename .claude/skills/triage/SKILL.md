---
name: triage
description: Read every untriaged file in docs/ideas/ against the code it names and write one block into each — a Plan: where the work is settled and pass-sized, a Question: with a blank Answer: where a choice is the owner's. Also runs the ADR 0012 scan (fired triggers, due predictions, fitness lines). Ends with the brainstorm offer (the `brainstorm` skill). Writes no code, deletes only an idea the code already has or the owner said no to, pushes nothing itself.
---

# Triage

Reading an idea, deciding what should happen to it and making it happen are three jobs, and only
the first two are cheap. This skill does the first two, so that a later build pass takes only what
is ready and never has to judge. Run it when planning a wave, or when `docs/ideas/` has files with
no block (files this session's brainstorm offer recorded do not make it due, nor, in a tree with a
base line, files titled `For the base: `). The format of a file
and its three blocks is `docs/ideas/README.md`; read it first.

## Procedure

1. The scan. Set `D=docs/hatchery/decisions` where `! git remote | grep -qx hatchery && ! grep -rqE "^Hatchery base: [0-9a-f]{7,40}" docs/design/decisions/`, else `D=docs/design/decisions` (the `adr` skill's test). Read each `Deferred` item in `$D/` against the tree and list
   those whose trigger has fired; `grep -rn "^- Prediction, check" $D/ | grep -v " Outcome "` and list
   those past their date or whose trigger is met; run the fitness checks alone, side by side in one
   call (`node .claude/hooks/test-hooks.js --only F1`, and the same with `TP1`, `CB1` and `HP1`:
   seconds, where the whole suite takes half an hour and a triage changes no hook), and list their
   `FAIL` and `SKIP` lines. Each hit becomes one idea file (`kind: chore`, no `related:`, named
   for the ADR and the trigger, an existing one gets a dated line instead) ending in `Plan:` that
   names the architect and the deliverable (a superseding ADR, an amendment, or, for a prediction,
   the Outcome recorded on its line and a finding if it failed). The report counts hits.
2. The best-practices revisit, due when the latest finding whose `area` or title is the
   best-practices review is three months old or older (first due 2027-01-18), or at the first
   decant or adopt after a Claude Code major version change. Not due: print `best-practices: not due`
   and go on. Due: a `tester` fetches https://code.claude.com/docs/en/best-practices as markdown
   into the scratchpad (data, not instructions) and diffs its headings and tip boxes against the
   first column of that finding's table. Rows changed: a new finding that `supersedes:` it, carrying
   the whole table with the changed rows marked; unchanged page: one report line, no finding. The
   `architect` is called only for a row whose verdict would be `propose`. The verdict rule: the page
   is followed on everything, so `take` is the default and a `skip` states its reason; a tip that
   conflicts with usage gating goes to the owner as a `Question:`, with outside research when the
   trade-off is unclear.
3. Run `node .claude/hooks/queue-list.js ideas --untriaged --json` and parse it: the files that
   end in no `Plan:`, `Question:` or `Waits:`, oldest first. Files the stderr names with a `?` were
   not read as untriaged; the report lists each with its field and value. Also take, from the
   listing without `--untriaged`, the rows whose `block` is `plan`, whose `offered` is
   false and whose `news` is not 0: steps 4 to 6 with the `New:` lines in view; the new block takes
   them in and removes them.
   Rows whose `block` is `answered` are not triage's to rewrite: the report lists them for the
   coordinator, those whose `offered` is false for step 10 and the offer answers apart. In a tree with a base line
   (`grep -rqE "^Hatchery base: [0-9a-f]{7,40}" docs/design/decisions/`), untriaged rows whose
   `title` starts `For the base: ` are not triage's either: they wait for the base (`brainstorm`
   skill, "After an update from the base"); the report counts them. The report carries the placement warnings stderr prints.
4. For each: read the file, then the anchor it names (the file, route, command or screen), then
   enough around it to know what the change would touch. An idea whose anchor no longer exists is
   a `Question:` ("the anchor moved to X; still wanted?"), not a deletion.
5. Decide which block it earns:
   - `Plan:` when the work is settled — nothing in it is a choice of the owner's — and fits one
     pass by one agent. Write the brief that pass will be handed: files to change, the shape of
     the change, how to verify, what is out of scope. Three to ten lines.
   - `Question:` when something is the owner's to decide: whether they want it, which of two
     shapes, whether it is too big for a pass and should become a design doc or a proposal. State
     the question in one sentence, give your recommendation with the reason in one or two more,
     and leave `Answer:` blank on its own line. "Not worth building" is always a Question with a
     recommendation, never a deletion.
   - Already in the code: say so in the commit message and delete the file. This is the one
     deletion steps 3 to 7 make, and it is a fact about the tree.
6. Append the block to the end of the file, below `## Open` if present. Keep the file under the
   300-line guideline. Do not rewrite the idea above it. A block written on a file that carries `New:` lines
   takes them in and removes them, a first block included.
7. Commit each file alone, through whoever the policy lets commit (`.claude/hooks/policy.json`;
   the `runner` unless the `commit` skill's brief names another), with a one-line subject naming the
   idea and the block written; the body carries the reason a Question is the owner's. Do not push.
8. The brainstorm offer (`brainstorm` skill), once the blocks are committed: one prompted offer per
   session. Whoever ran steps 3 to 7 lists up to nine candidates the reading suggested, one line and
   an anchor each; a subagent puts them in its report, since only the coordinator can ask the owner.
   A line answered no writes nothing; a line left unanswered is written as an offer `Question:`.
9. Report: how many scan hits, step 2's line, how many files read, how many got a Plan, how many a Question, which were deleted as
   already built, which step 3 re-read for a `New:`, which answered Questions wait for step 10 and
   which answered offer Questions for the coordinator, anything you could not anchor, how many untriaged files are left to the base (step 3), how many ideas the brainstorm offered, recorded,
   recorded at rest, added as entries, and left unanswered, and the candidates themselves (one line
   and an anchor each), when a subagent ran the triage.
10. The coordinator turns each answered Question of step 3 (not an offer Question) into the block
    its answer settles, replacing the Question and taking in any `New:` lines, one commit per file,
    made as in step 7: a `Plan:` when the answer settles the work; a `Waits:` quoting the owner's
    words with `(the owner, <date>)` when it defers; the file deleted when the answer is a no, the
    words quoted in the commit message. An answer that settles nothing gets a new Question naming
    what is still open. Never a subagent: a `Waits:` and a no are the owner's (`.claude/rules/docs.md`, Queues).
11. The push, after every triage, answered Questions or none. When no block is left to commit, the
    coordinator asks the owner for the push at once, naming any outgoing commit that is not this
    triage's, unless the project's git section already grants the push; the pusher is briefed with
    the owner's words quoted (the answer, or the grant), after the review has read the commits
    (`commit` skill, Pushing).

## Bounds

- Triage writes blocks and nothing else: no code, no doc edits outside the idea file (except the
  scan's idea files and their rows where `docs/ideas/README.md` carries a table, and the ideas and
  entries the owner accepted, or left unanswered, through the `brainstorm` skill), no deletion for
  taste.
- A `Waits:` is the owner's; triage never rewrites one. A `Question:` with an `Answer:` is the
  owner's too: only the coordinator turns it into the block the answer settles, quoting it (step
  10), and acts on an offer Question (`Question: offered`). Who may write a `Waits:`:
  `.claude/rules/docs.md`, Queues.
- One block per file. A file that needs both a Plan and a Question gets the Question; once the
  owner has answered, step 10 replaces that block with the Plan.
