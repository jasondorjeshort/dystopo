# 0038. Adopted from Hatchery after T121: the base line, `docs/hatchery/`, the owner's identity, the departures

Date: 2026-10-21
Status: accepted

Hatchery base: cafcf1fc48072336272f77a8cffd609c5bdacda8 (living line, bumped by update-from-hatchery; last 2026-12-19)
Mechanism: Hatchery ADR 0016 (update by patch over the base-owned set, read from `.claude/hooks/ownership.json` at the base commit), its ADR 0019 (the carry-back channel), and for the adoption itself ADR 0020 here and Hatchery ADR 0004.

Record: T120 (PR #7) and T121 (PR #9) in `docs/TASKS.md` and their 2026-10-21 entries in the
`docs/PLANNING.md` log; Hatchery PR #2, merged 2026-10-21 as Hatchery's ADR 0020; the owner's
identity rule of 2026-10-21; `.claude/hooks/policy.json`. Supersedes ADR 0037 whole.

## Context

ADR 0037 recorded the adoption under Hatchery's ADR 0016 and said to supersede it when Hatchery
shipped `docs/hatchery/` (its record subtree and the numbering rule) or took the integrate entry and
the harness group. Both fired on 2026-10-21 with T121, the third `update-from-hatchery` run here
(`749377e` to `f7f41af`): the guard reads `git rebase --exec` and fails closed past depth 3, the
push scan bounds its range by what the remote confirms, `git.integrate` sits in the base's own
`git-guard.js` and `policy.js` (byte-identical to the base now, so T117's rows went), the
`carry-back` skill arrived with Hatchery's ADR 0019, and Hatchery's records arrived under
`docs/hatchery/`. ADR 0037's Decision text was stale after that (T121's Status).

One more thing in ADR 0037 was wrong from the start. Its push-scan paragraph says that
`privacy.identities` lists a placeholder identity "the owner chose on 2026-10-17". The owner did not
choose it: the 2026-10-17 update invented it. The owner's rule, stated on 2026-10-21 when the triage
commits could not be pushed, is the opposite, and Hatchery had decided the same on 2026-10-18. T120
then changed the scan for the two cases that rule exposed (attribution trailers, GitHub's web
committer after a history rewrite) and carried both back to Hatchery the same day.

ADR 0037's text stands as the record of what was believed on 2026-10-17; this record replaces all of
it. ADR 0020's adopted and kept-as-is tables and ADR 0035's sections other than Updating still stand
(ADR 0037 had superseded only ADR 0020's living line and ADR 0035's Updating section; both now point
here).

## Decision

- **Base-owned files are the base's, verbatim**, patched by the helper's command from the line
  above: the hooks, `policy.js` and its examples, `statusline.js`, the agreement files, the skills
  this project did not rewrite (`update-from-hatchery`, `triage`, `carry-back`, the `adr`, `finding`
  and `proposal` templates, `handoff/split.md`, `proposal/dependency.md`). `policy.json` and
  `settings.local.json` stay the project's (the map's excludes); `settings.json` and `fitness.json`
  are mixed, hand-merged.
- **Never taken**, `update.exclude` in `policy.json`: `.claude/agents/*`, `.claude/skills/adopt-hatchery/*`,
  `commit/*`, `decant/*`, `debug-interface/*` and `LICENSES/*`, for the reasons in ADR 0020 (roles and
  models are set per launch; implementers commit and push; the licence rules are this project's).
  Rules of theirs this project wants are taken by hand into the briefs: the `brief` row below.
- **`docs/hatchery/` is base-owned, taken whole, never edited here.** This project's own records
  stay in `docs/design/decisions/`, `docs/design/proposals/` and `docs/findings/` and keep their
  numbering from 0020; that is a departure row, not a move. A Hatchery record is superseded for this
  project by citation from one of this project's ADRs, never by an edit under `docs/hatchery/` (the
  `adr` skill). `edit.anchorExempt` in `policy.json` names `docs/hatchery/*` beside this project's
  closed records, so the anchor check skips the base's records.
- **The owner's identity** (owner, 2026-10-21). Every pushed commit carries the owner's real
  identity, listed in `privacy.identities` exactly as Hatchery's policy lists it; there is no
  placeholder, and a clone that commits here commits as that identity, since the scan exempts only
  a listed identity in author, committer and tagger fields. Attribution trailers are allowed in
  commit messages (T120). The commits made under the 2026-10-17 placeholder and the tag on them are
  rewritten only by the owner, by the owner's hands.
- **The push scan carries two project rules from T120**, both in `privacy-scan.js` and group PV of
  `test-hooks.js` (cases PV46 and PV47 since T121): a `Claude-Session:` line whose value is one
  `claude.ai` link passes only in a commit message's trailer block, and the link anywhere else stays
  a `session` hit; GitHub's web-flow identity passes as committer, never as author or tagger, and its
  service address passes in text. Their carry-back landed as Hatchery PR #2 (its ADR 0020, merged
  2026-10-21); the update of 2026-11-25 moved the base line past that merge, so the base's text
  holds both rules now and the two rows are gone.
- **The scan runs from the guard and from the terminal.** The guard's rule 20 scans every push from
  a session commit by commit, with the main checkout's copy of the scan (so a change to the scan's
  own contract is pushed from a terminal until it is on `main`, T120). `privacy.allow` is the
  default. `core.hooksPath` stays `tools/git-hooks`; its `pre-push` chains the base's
  `.claude/hooks/git/pre-push` with the arguments and stdin untouched, so a terminal push is scanned
  too; `--no-verify` from a terminal still bypasses it, the owner's act.
- **The agreement is replaced, not imported** (unchanged from ADR 0037). Each of the ten sections
  has a one-paragraph file `.claude/project/<section>.md` naming the replaced file and pointing at
  the section of `CLAUDE.md` that holds this project's rule; `CLAUDE.md` imports the ten and keeps
  its own text, so `node .claude/hooks/policy.js --claude-check` passes. `edit.capExempt` names
  `CLAUDE.md` exactly, which silences the base's 40-line and 190-loaded guidelines (warnings since
  Hatchery ADR 0030; the rule here stays under 130 lines, ADR 0020).
- **Updating.** The `update-from-hatchery` skill as the base writes it, from the line above, run
  with `--exclude '.claude/skills/brief/template.md'` (a deleted file the base still edits; a skill
  file is a row, never an exclude). A conflict on a rowed path keeps the project text with the base's
  new lines folded in by hand, both sides kept (T121: keeping HEAD whole on the scan would have
  dropped the base's range fix); any other conflict is base wins; the line is bumped last, only when
  every failed path has a disposition. A row whose change the base has taken is deleted in the same
  update. The update runs at every wave close (`wave` skill, Close step 7; owner, 2026-11-25), and a
  base change wanted sooner is taken by the whole update, never by copying one base commit: three
  commits taken by hand made five of the eleven conflicts of the update of 2026-11-25.

## Departures

A living table: one row per base-owned path this project edits and per agreement section it
replaces. The project wins on a rowed path until Hatchery has the change; then base wins and the row
goes. Carry-back is an idea file in Hatchery, the Hatchery commit or ADR that took the change, or
`none`. Carried forward from ADR 0037 as it stood after T121 (T117's rows had gone in T121). Sent
2026-10-23 through the `carry-back` skill, awaiting Hatchery's landing: the handoff skill's
no-process-ids rule; the ownership map's project-side list became a request for Hatchery's
queue instead (its row). Closed by the update of 2026-11-25: the two PV rows (Hatchery ADR 0020) and
the `triage` row (landed there as b43ff36, in the shape of Hatchery ADR 0026). Closed by the update
of 2026-12-05 (run once with `--exclude '.claude/rules/README.md'`): the `rules-format.md` row, as
Hatchery ADR 0030 item 10 moved that README to `docs/hatchery/reference/claude-rules.md`. Closed by
the update of 2026-12-18: the `test-hooks.js` (CB1) row, as Hatchery 92c4e0f has CB1 skip by the
`adr` skill's two-part test (its case CB1b).

| Path | Reason | Carry-back |
|---|---|---|
| `.claude/hooks/test-hooks.js` (GE22) | the long `--exec` spelling refused under this project's own `policy.json`, from a subagent and from the main session (T121) | none (the base's GE cases cover the same parse) |
| `.claude/hooks/test-hooks.js` (GE23) | a push and a lease-push of `carry-back/x` allowed and of `feature/x` refused under the `git` section of this project's own `policy.json` (T129) | none (the base's GP cases cover the branch patterns) |
| `.claude/hooks/policy.json` (`git.push`) | excluded from updates, so a project file, but rowed for the carry-back channel: `git.push.branches` and `forceWithLease` name `carry-back/*` beside `task/*`, which the `carry-back` skill's Send needs (step 6) (T129) | none: the base default allows every branch, so there is nothing to carry back |
| `.claude/hooks/ownership.json` | `projectOwned` names this project's modules, tooling, build files and the `docs/` files outside the listed folders, so fitness check O1 passes; the base's `$comment` target is kept (T121) | none as a branch: a project-side list would change the map's schema, a promised surface of Hatchery's ADR 0016, so the request (O1 and A1 skipping by the two-part test, or the list through a proposal there) waits in `docs/ideas/2026-10-23-hatchery-ownership-check-in-project-trees.md` for a Hatchery-rooted session to file |
| `docs/hatchery/` | taken whole and never edited; this project's own ADRs, proposals and findings stay in `docs/design/decisions/`, `docs/design/proposals/` and `docs/findings/`, as the base's `adr` skill has every tree but Hatchery do: a row, not a move (T121) | none |
| `.claude/rules/docs.md` | this project's exemptions, indexes, places rule and ideas line; the base's new lines folded in by hand (2026-11-25: the Queues section of Hatchery ADR 0026 and the path check's placeholders; 2026-11-26: the `For the base: ` ideas bullet of Hatchery ADR 0028; 2026-12-05: the size section's principle of Hatchery ADR 0030, sizes warn and nothing refuses, except the board's check in the move recipe, which the owner kept refusing: ADR 0050, Amendment 2026-12-05; 2026-12-07: a record under `docs/hatchery/` names no sibling, account or machine, Hatchery ADR 0031 item 8, beside this project's provenance sentence; 2026-12-08: the sweep of "sibling" to "downstream project" in the Living docs bullet, Hatchery da09e2a), its gate sentences (pusher check 7, the reviewer) rewritten for a tree without a pusher: the post-edit hook and `--cap-check` warn, the verifier checks the marker's reason; 2026-12-08 (ADR 0082): the base's split-shape lines, the size bullet with `docs/handoff/*.md`, the `docs/handoff/` index exception, the content and `@` rules | none |
| `.claude/settings.json` | mixed by the map: exec-form hooks, this project's permissions (ADR 0035); T190 adds `emulator-lock.js` beside `git-guard.js` under `PreToolUse` `Bash|PowerShell` and `emulator-stop.js` under `SubagentStop` (timeout 120 s), the emulator cap | none (the settings stay mixed; the two hooks are the project's) |
| `.claude/hooks/policy.js` (`emulators`), `.claude/hooks/policy.schema.json`, `.claude/hooks/test-hooks.js` (PS2's fixture) | T190: the schema throws on an unknown key, so the project's `emulators` block (`max` an integer from 1, `lockDir` text; defaults 2 and `~/.dystopo/emulators`) needs a line in `DEFAULTS`, `TYPES` (`count`) and `SCHEMA`; since the update of 2026-11-25 the base's schema check (group PS) also needs the block's keys recorded in `policy.schema.json` and given in the pre-0025 fixture | Hatchery: a project-extension section the loader passes through without a schema edit (for example a `project` key whose members a project's own scripts check), so a project key no longer forks `policy.js` |
| `.claude/hooks/emulator-lock.js`, `.claude/hooks/emulator-stop.js`, `.claude/hooks/test-hooks.js` (EL01 to EL15, ES01 to ES08) | T190: the emulator cap's two hooks (a raw-boot tripwire and claims at `PreToolUse`, the stop by the lock's PID at `SubagentStop`) live under the base-owned `.claude/hooks/` beside the scripts they reuse (`policy.js`, `shell-parse.js`), with their cases in the base's harness | Hatchery: the `SubagentStop` input fields seen on Claude Code 2.1.316 (`agent_id`, `agent_type`, `agent_transcript_path`, `background_tasks`) for its hook spec; the hooks themselves stay the project's |
| `.claude/hooks/usage-gate.js` (the launch line) | T298: after its verdict, an allowed `Agent` call appends a launch line (time, `tool_use_id`, `subagent_type`, `model`, `description`, the two readings) to `~/.claude/usage-state/<session>.agents.tsv` through `agent-meter.js`, inside a `try`, so a fault loses the line and never the launch or a deny | Hatchery: the per-agent cost lines as a base feature (the gate's append, the stop hook, the hook spec's input fields: `tool_use_id` at `PreToolUse`, `agent-<id>.meta.json` beside the transcript, usage repeated per content block); a carry-back once the coordinator's live check after the merge has passed |
| `.claude/hooks/agent-meter.js`, `.claude/settings.json` (`SubagentStop`), `.claude/hooks/test-hooks.js` (AM01 to AM12, `--input ... agent-meter`) | T298: a second `SubagentStop` hook beside `emulator-stop.js` (timeout 10 s) appends the stop line with the transcript's token sums; the cases run under a scratch HOME | the same carry-back as the row above |
| `.claude/skills/adr/SKILL.md` | numbering from 0020, the index in `decisions/README.md`, the PLANNING pointer; the base's new lines folded in by hand (2026-12-07: step 3's Migration rows per kind of tree and the Redact section, Hatchery ADR 0031 items 4 and 8) | none |
| `.claude/skills/README.md` | the table lists this project's skills, its own `wave`, `release` and `sweep` among them, and names the base's workshop-only skills apart; 2026-12-24: rows for `brainstorm` and `carry-back`, `pull-from-downstream` and `push-to-downstream` named beside `workshop`, `triage` no longer called verbatim | none |
| `.claude/skills/brief/SKILL.md`, `brief/verifier.md`, `brief/implementer.md`, `brief/template.md` (deleted) | rewritten around the implementer, verifier and chore templates; the base's template is not taken; T296 (2026-11-16): a Haiku-class verifier when a task's Done when is wholly in its Checks block (`SKILL.md` step 1, `verifier.md`, `implementer.md`); T375 (2026-11-26): `implementer.md` and `verifier.md` each name `android-emu.ps1 -WaitForSlot 60` and say that a wait longer than ten minutes runs as a background command; 2026-12-08 (Hatchery ADR 0036), rules of two excluded files taken by hand: `reviewer.md`'s, a change to `privacy.identities` blocks until shown to be the owner's edit from the main session (`verifier.md`, step 7), and `commit/SKILL.md`'s, the message written to a file, scanned with `privacy-scan.js --message`, then `git commit -F`, and a skill's name is not a request to push (`implementer.md`, `chore.md`); `pusher.md`'s owner's lists were already in `SKILL.md`; T474 (2026-12-11, ADR 0084): `verifier.md` splits into a runner (Haiku-class, starts `verify-task.ps1` first and waits once) and a judge (Sonnet-class, reads `judge-input.md`), the single verifier kept as the fallback, `SKILL.md` step 1's models, `implementer.md`'s scenario sentence | the Checks block and the Haiku-class verifier, once a wave has used them; the wait for a shared resource as a template line, reported to the base as an idea titled `For the base: ` (no carry-back branch, the owner, 2026-11-26); the two-step verification is not carried back (it rests on this project's verify script, which the base lacks), its one-wait rule goes as a `For the base: ` idea once T475 and T476 have measured it |
| `.claude/skills/triage/SKILL.md` | 2026-12-11 (the owner, on choosing the best ideas for each wave): step 10, the coordinator turns each answered Question that is not an offer into the block its answer settles (a `Plan:`, a `Waits:` quoting the owner, or a deletion on a no, quoted in the commit message), replacing the Question in one commit per file; step 3, step 9 and the Bounds hand answered rows to it instead of re-triaging them; 2026-12-14 (the owner, after a triage's commits sat unpushed): step 7 and the description, the coordinator requests the push at once once the blocks are committed, unless a push hold stands, and a pusher agent runs it; 2026-12-24 (the owner: "Do we really want to run 30 minutes of hook tests"): step 1 runs the four fitness checks alone (`F1`, `TP1`, `CB1`, `HP1`), not the whole suite | `carry-back/triage-step-10-and-push` at f8117d1; step 1: `carry-back/triage-fitness-only` at 6b8d0b4 |
| `.claude/skills/wave/SKILL.md` | this project's skill under the base-owned `.claude/` (the base has none); 2026-12-11 (the owner, on choosing the best ideas for each wave): Plan and launch step 1, the selection (theme and seeds, the candidate list, filling to size, the left-out candidates recorded), and the critic's step judging the selection and the direction; the later steps renumbered; 2026-12-13 (the owner): step 1's size, 15 points or more with no upper size to keep under; 2026-12-19 (T549): Merge sequence step 6, the coordinator files a test-on-the-phone entry in `docs/operator/` (the handoff step renumbered 7) | pending (the selection step and its size line, for the base's wave workflow; not yet sent) |
| `.claude/skills/finding/SKILL.md` | the board as a destination, evidence in `out/` | none |
| `.claude/skills/handoff/SKILL.md` | the split shape with this project's stream template (ADR 0082, 2026-12-08): the description, the intro (the map not imported, since 2026-12-04) and its When list, step 2's stream rewrite and `handoff-map.js`, the stream's `Updated: ... at commit`, `Summary:`, `Resume:` and `Waiting:` lines and the optional For the owner and Open findings sections, step 4's `--check`, the `hatchery-update` line going to the `base-updates` stream, and no four-sections, missing-file or `/context` rule; resume pointers (the Rules line on resuming from the map and a stream); no process ids (owner, 2026-10-17: step 1 and the Now section); step 1's `git -C` for the main checkout and another repository (no pusher, so no `branch -r --contains` fallback), its task branches and tasks in flight, and the `wave` skill winning over `hold.md`; step 3 and 6 send follow-ups to `docs/TASKS.md`, not dated idea files; step 5 commits and pushes from the main session with `push-verified.sh` at any meter (no runner, no HOLD or STOP split); the public-places Rules line. Since 2026-12-09 the rest is the base's text verbatim | `carry-back/handoff-no-process-ids` at 22cb15f (sent 2026-10-23: the no-process-ids step and the Now line of the template) |
| `.claude/skills/proposal/SKILL.md`, `brief-critic.md` | this project's constraints and the task-driven flow | none |
| `LICENSE` | this project's licence; the base's GPL text is never taken | none |
| `.claude/project/this-agreement.md` | replaces `this-agreement`: the Process base paragraph of `CLAUDE.md` | none |
| `.claude/project/where-things-live.md` | replaces `where-things-live`: `docs/ARCHITECTURE.md` is the map, the board and the planning log exist; amended 2026-12-19 (T549): `docs/operator/` is taken as the base has it (it had been left out; the owner's steps sat in the handoff's For the owner section, which the owner never saw), with this project's test-on-the-phone entry kind that the release notes' `to-test` block reads | none for the folder (the base's); the test-on-the-phone kind goes to the base as a `For the base: ` idea once a release has used it |
| `.claude/project/delegation.md` | replaces `delegation`: ADR 0026, no agent files | none |
| `.claude/project/debug-interface.md` | replaces `debug-interface`: "every feature agent-testable", no design doc 05 | none |
| `.claude/project/major-decisions.md` | replaces `major-decisions`: the Decisions section, ADR 0031 and 0033 | none |
| `.claude/project/usage-gating.md` | replaces `usage-gating`: 75% with in-flight work past the line | none |
| `.claude/project/model-routing.md` | replaces `model-routing`: model per kind of work, set per launch | none |
| `.claude/project/one-review.md` | replaces `one-review`: the verifier per PR | none |
| `.claude/project/git.md` | replaces `git`: implementers commit and push `task/*`, ADR 0036 integration, the owner's four privacy lists (Hatchery ADR 0036) | none |
| `.claude/project/licensing.md` | replaces `licensing`: permissive dependencies only, no SPDX headers | none |
| `.claude/hooks/usage-gate.js` (a resume at HOLD), `.claude/hooks/agent-meter.js` (`launchedBelow`, `appendResume`), `.claude/hooks/test-hooks.js` (RS01 to RS13) | T376 (the owner, 2026-11-26: "Resumes pass, new agents wait"; ADR 0035's amendment): at HOLD only, a `SendMessage` to an agent id whose `agent-<id>.meta.json` in the session's `subagents/` folder (from the payload's `transcript_path`) names a `tool_use_id` with exactly one `launch` line in the session's `agents.tsv`, both readings under their holds, passes with a note and a `resume` line; every gap is the base's refusal; the deny line, `Agent` and `Workflow` unchanged; the cases expect the base's deny text with the `SendMessage` sentence after its `hold.md` pointer (2026-12-05, Hatchery ADR 0030) | none as a branch (the owner, 2026-11-26: a report, and Hatchery's agent researches and integrates): `docs/ideas/2026-11-26-for-the-base-a-resume-of-launched-work-passes-the-hold.md`, which suggests a policy key in the base's schema for the rule; filed by the base in Hatchery ef12e62 on 2026-12-08 and removed here |
| `.claude/hooks/test-hooks.js` (`--part <k>/<n>`, the table `CASE_PARTS`, `partsOf`, `inPart`, `wants` in the blocks' gates) | T561: the harness run whole takes over half an hour in every `check`; `tools/run-tool-tests.py` runs its four parts side by side. A part selector only, no case changed: `CASE_PARTS` gives each group, or a range of its numbers, one part, and a case in none or in two is a FAIL. An update that adds a group adds it to `CASE_PARTS`. The run whole and `--only` are as before | to send: the selector and the table, for any project whose checks wait for the harness |
| `.claude/hooks/test-hooks.js` (AM08's measure, AM13, AM14) | T562: AM08's one second counted the node start, 1034 ms on a loaded PC; `meterTimed` takes off a start of the same hook measured in the same run (the slower of one before and one after). AM13 (a slow start passes) and AM14 (a slow parse fails) test the measure with a delay preloaded into the hook's node | to send, with the `agent-meter.js` row above, whose cases these are |

## Consequences

- An update is one command from the helper plus the hand merges on the rowed paths; nothing the
  project wrote is touched. Cost: ten pointer files and ten import lines that say nothing new, and a
  departure table to keep.
- One base line only: `ownership.js` stops on two different `Hatchery base:` lines under
  `docs/design/decisions/`, and the skill reads the first one it finds, so ADR 0037's line no longer
  carries that prefix once this record is in. The pointers that named ADR 0037 as the provenance
  record (`CLAUDE.md`, the `adr` skill, the skills README, `.claude/rules/docs.md`, the `$comment` of
  `policy.json`, ADR 0020's status note) point here in the same change.
- The identity rule puts the owner's real name and address in a tracked file (`policy.json`) and in
  every commit's metadata; that is the open-source norm and the owner's choice, and the scan still
  refuses any unlisted identity in commit metadata and any address in text but the exempt ones. The threat specific to this project, location,
  stays guarded by the privacy hooks and `CLAUDE.md` › Rules.
- Supersede this record when Hatchery's ADR 0021 (its guardrails decision, proposal 0021 in review
  on 2026-10-21) lands, which changes the hooks' contract and comes in a second base update; or when
  the pending carry-backs land so their rows can go.
