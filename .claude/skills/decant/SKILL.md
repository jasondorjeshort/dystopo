---
name: decant
description: Turn a fresh clone of the Hatchery base repository into a new project. Use when starting a new project from Hatchery, when asked to decant, or when a repository still has the Hatchery README and no project of its own.
---

# Decant

Hatchery is the base; a project is decanted from it. The result keeps the working agreement, the
agents, the skills, the hooks and Hatchery's records in `docs/hatchery/` (the practice it
inherits, never edited; its own ADRs start at 0001, ADR 0016), and starts its own design, handoff,
ideas, findings and reference. Everything below runs in the new project's clone.

## Steps

1. Prerequisites. Run `node --version` and `gh --version`. Without Node the status line and the
   hooks fail to start (git-guard then blocks every Bash call, and the pre-push hook every push);
   without `gh` the pusher cannot authenticate. Stop and tell the user if either is missing; do
   not continue with hooks disabled.
2. Remotes, run by the main session, not delegated: git-guard rule 21 refuses a subagent a remote
   rename and a change to where a remote leads. `git remote -v`. If `origin` still points at Hatchery, rename it:
   `git remote rename origin hatchery`, then `git remote add origin <new project remote>`. If
   `origin` is already the project, add `git remote add hatchery https://github.com/jasondorjeshort/hatchery.git`.
   The second remote is always named `hatchery`; the `update-from-hatchery` skill relies on it.
   After the rename run `git branch --unset-upstream` (step 10 checks it): the rename carries the branch's upstream
   to `hatchery`, and a bare `git push` would then go to Hatchery. The first push sets `origin`
   (the pusher's `git push -u origin <checked-sha>:refs/heads/<branch>`, then `git branch --set-upstream-to=origin/<branch>`, since `-u` sets none from a sha). Then `git fetch --prune hatchery`, before any
   other step (ADR 0018).
3. `README.md`: replace with the project's README, keeping the License section. Keep nothing about
   decanting; that lives here.
4. `CLAUDE.md`: write it anew with the Write tool, exactly this shape (ADR 0016; at most 40 lines;
   the rule text lives in the base-owned `.claude/agreement/` files, which are never copied in).
   `<NNNN>` is the provenance ADR of step 7; `Phase` is one or two lines; the branch is this
   project's. Nothing else goes in: a rule the project adds goes under `## Project rules`, a rule
   that contradicts a section is a replacement file later (the departure table of step 7).
   Decant fills `Test command:`, or leaves it for the first coder brief when there is no command yet.

   ```
   # <Project> working agreement

   Decanted from Hatchery; provenance and departures: `docs/design/decisions/<NNNN>-decanted-from-hatchery.md`.
   Where work stands right now (coordinator state; subagents follow their brief, not this):

   @docs/HANDOFF.md

   ## Phase

   <one or two lines>

   Branch: <name>

   @.claude/agreement/this-agreement.md
   @.claude/agreement/where-things-live.md
   @.claude/agreement/delegation.md
   @.claude/agreement/debug-interface.md
   @.claude/agreement/major-decisions.md
   @.claude/agreement/usage-gating.md
   @.claude/agreement/model-routing.md
   @.claude/agreement/one-review.md
   @.claude/agreement/git.md
   @.claude/agreement/licensing.md

   ## Project rules

   Test command: <the project's test command>
   ```
5. `.claude/hooks/policy.json`: the project's choices for the hooks, never edits to the scripts
   (ADR 0006): usage thresholds (`usage.hold`, `usage.deny`, per meter under `usage.fiveHour` and
   `usage.sevenDay`), whether the main session pushes (`git.push.mainSession`; step 9 writes which
   subagents commit, integrate and push, over whatever this step copied), and cap exemptions
   (`edit.capExempt`). Thresholds and overage are the owner's money: ask, do not guess.
   `usage.pool` is `null` unless this machine has the account switcher (ADR 0011). `.claude/hooks/policy.examples/` has worked ones; copy the closest and
   edit. `node .claude/hooks/policy.js` must print the effective policy, not an error.
   Identity (ADR 0018, ADR 0020): ask, in these words, "Which name and email go on this project's
   commits?" The answer is the owner's real git identity unless the owner names another (a
   `users.noreply.github.com` address is an option; list both during a transition). An agent never
   invents one: no placeholder, `.invalid` address or role, and none recorded as the owner's choice. Write
   `privacy.identities` (`[{ "name", "email" }]`) and `git.hooksPath` `.claude/hooks/git`, then
   set repo-local `git config user.name` and `user.email` from the first entry (never the global
   identity) and run `git config core.hooksPath .claude/hooks/git`, in that order.
6. The handoff. Ask the owner one question, in these words: "Will more than one session work this
   branch at the same time?" (ADR 0015: the shape follows the writer count; the answer goes in the
   commit body of step 11). Before the architect's brief for `docs/design/00-vision.md`, either
   branch, interview the owner with AskUserQuestion on implementation, UX, edge cases and
   tradeoffs; the brief carries the answers, and since a later session writes that brief, they go on
   the handoff's Next line for `00-vision.md`. Then one of:
   - No: `docs/HANDOFF.md`, rewritten with the `handoff` skill; Now is "decanting from Hatchery",
     Next is the design sequence starting at `docs/design/00-vision.md`.
   - Yes: the split shape (`handoff` skill, `split.md`). Write `docs/HANDOFF.md` as the map,
     exactly:

     ```
     # Handoff

     Coordinator state. Subagents follow their brief, not this file.
     Split shape (handoff skill, split.md): one line per stream below. Read a stream's file before working on it, and again after a compaction.
     Waiting on user: the Question: blocks in docs/ideas/, and each stream below marked "waiting on owner" or "[owner question]".
     Open findings: node .claude/hooks/queue-list.js findings --status open

     Streams (generated by node .claude/hooks/handoff-map.js from each stream's Summary: line; edit the stream, not the lines below):
     ```

     and one stream file `docs/handoff/<stream>.md`, named for the first workstream (`design.md`
     in a decant; rename the file if the project starts elsewhere), with today's date:

     ```
     # Design

     Updated: YYYY-MM-DD by main session
     Summary: active; the design sequence, from the vision onward

     ## Now
     - Decanting from Hatchery.

     ## Next
     1. `docs/design/00-vision.md` with the architect, then the sequence in `docs/design/README.md`. [no-check: written next]
     ```

     Then run `node .claude/hooks/handoff-map.js`, which writes the stream's line below the marker
     (the post-edit hook does the same after a Write). No `README.md` in the stream directory: the
     map's generated block is its index. Add a `handoff/` row to `docs/README.md`: "one file per
     open workstream; listed by the map's generated block, read on demand".
7. The provenance ADR: write `docs/design/decisions/0001-decanted-from-hatchery.md` (`adr` skill,
   step 1) from `.claude/skills/adopt-hatchery/template-adr.md`, title `Decanted from`: the base line
   `Hatchery base: ` plus `git rev-parse hatchery/main`, the licence decision, the departure table
   with its header row and no rows. Add it to 'Decisions so far' in `docs/design/README.md`. A
   different licence: the next ADR supersedes `docs/hatchery/decisions/0001-licensing.md` by
   citation and replaces `LICENSE`.
8. `.claude/settings.json`: keep as is. `.claude/rules/`: keep `docs.md`; add language rules
   later per `docs/hatchery/reference/claude-rules.md`.
9. The guard's level (ADR 0039, its contract section 10), after the policy of step 5 is written.
   First the guard in place must read the level: `node .claude/hooks/git-guard.js --explain 'git
   status'` passes when all three hold: exit 0, `"decision": "allow"`, and `"level"` one of
   `"strict"`, `"balanced"`, `"broad"`; a `"level"` field alone is no pass (a malformed policy
   prints `"level": null`). The probe asks the guard, not the loader, since `policy.js` can print
   the key while a guard that does not read it ignores it. If it fails, write nothing and report
   one line: where it printed `"level": null` (a deny, rule `policy`), `git.refusals: not written:
   the policy does not load (<the reason's parenthesis>)`, and step 5's policy is fixed first;
   otherwise `git.refusals: not written: the guard in place does not read the level`. The main
   session asks the owner once with AskUserQuestion, header
   `Safety`, in exactly these words:

   ```
   Question: How should git-guard weigh convenience against safety in this project?
     You can change it later: git.refusals in .claude/hooks/policy.json.
   - Balanced (Recommended): Agents settle most refusals themselves; an independent agent
     judges privacy hits and records what is safe. You are asked when it is unsure, and about
     your own machine and account names.
   - Broad: Agents settle every refusal themselves and you are never asked; when the judge
     is unsure, the text is fixed instead. Force pushes, history rewrites, skipped hooks and
     secrets stay refused.
   - Strict: Agents may fix a refusal but never allow one: every privacy allowance is yours,
     and only the runner commits.
   ```

   Write the answer as `git.refusals` in `.claude/hooks/policy.json`: `"balanced"`, `"broad"` or
   `"strict"`. No answer, or one that is none of the three, leaves the key unset, which reads as
   balanced, and writes no role keys (the policy keeps those it started from: the base's copy
   holds the balanced row). An answer also writes the level's row outright, the rest of each block
   kept, since this policy's role keys came with the copy and are not yet the project's own:

   | Level | `git.commit.subagents` | `git.integrate.subagents` | `git.push.subagents` |
   |---|---|---|---|
   | strict | `["runner"]` | `null` (takes commit's) | `["pusher"]` |
   | balanced | `"any"` | `["runner"]` | `["pusher"]` |
   | broad | `"any"` | `"any"` | `["pusher"]` |

   `node .claude/hooks/policy.js` then prints the level and the role keys.
10. Verify: `git status --short` shows only the intended edits; `node .claude/hooks/policy.js
    --claude-check` prints no `FAIL` (every section imported once, every import resolving; a
    `CLAUDE.md` in step 4's shape is under the 40 and 190 guidelines, so a `WARN` there is
    advice: something added belongs in another file);
    stage the handoff first, since the commit step takes it anyway (`git add docs/HANDOFF.md` and,
    where it exists, `git add docs/handoff/`), so an untracked stream file is checked too; then the
    two command lines of pusher check 7 (`.claude/agents/pusher.md`) print no `FAIL` (they
    hold in both handoff shapes), and in the split shape `node .claude/hooks/handoff-map.js --check`
    ends `0 stale`; `node .claude/hooks/policy.js` exits 0; `git config --get
    branch.<branch>.remote` prints nothing or `origin`, never `hatchery`; `git config
    core.hooksPath` prints `.claude/hooks/git`.
11. Commit via the runner (`commit` skill): subject `Decant <project> from Hatchery`, body naming
    the files written and the handoff answer of step 6 with the shape it gave. Do not push; the user
    decides when.
12. Report: remotes, files changed, policy choices, the level of step 9, handoff shape, first
    design step.

## Rules

- Do not edit agent files, skills, or hooks during decanting. If something in them is wrong for
  the project, that is a change to make in Hatchery and pull back with `update-from-hatchery`.
  `policy.json` is the project's file and is the one thing under `.claude/hooks/` this skill edits.
- Use the Write tool for files with apostrophes or backticks.
