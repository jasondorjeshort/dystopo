# Decision records

One file per decision: `NNNN-short-title.md`.

Template: the `adr` skill's `template.md`. Status values:
`proposed | accepted | superseded by NNNN | superseded in part by NNNN`.

Decisions so far:

- [0001 Licensing](0001-licensing.md): GPL-3.0-or-later by default, LGPL for linkable components.
- [0002 Repository layout](0002-repository-layout.md): where knowledge, state, procedures,
  rules, and hooks live; skills, permissions, and continuity by `@docs/HANDOFF.md` import, superseded
  in part by 0014 (handoff), 0016 (the Hatchery records subtree; `CLAUDE.md` as a 40-line
  importing file), 0017 (the three queue directories have no index), 0023 (the 300-line cap is a
  threshold), 0030 (the rules slot's explanation moves to the reference subtree) and 0031 (a
  decanted project empties nothing). Companion [hook specifications](0002-hook-specs.md) for the
  hooks, and [section 3, the usage gate and status line](0002-hook-specs-usage.md).
- [0004 Adopting the Hatchery practice](0004-adopt-hatchery.md): an existing project takes
  the practice as files from `hatchery/main`, records the base commit in its own ADR, and updates by
  three-way patch; merging stays the path for decanted projects. (0003 and 0005 are proposals
  not yet promoted, kept in the base's workshop; the numbers stay theirs.) Superseded in part by 0016 (the merging
  sentence, the practice-set table, the fold, the two modes).
- [0006 Hook policy file](0006-hook-policy-file.md): each project's choices for the hooks
  (who commits and pushes, deletable branches, usage lines, cap exemptions) live in
  `.claude/hooks/policy.json`, not in the scripts; the guard fails closed, the usage gate open.
  Superseded in part by 0016 (the `CLAUDE.md` cap constant; `update.exclude` in the living table)
  and 0017 (the queue index switch is a README line, not a key), and 0021 (the role keys' base
  values; who writes a HOLD grant), 0022 (a session-meter HOLD is waited out) and 0025 (a listed
  agent type passes HOLD up to a finish line a project sets; withdrawn by 0027). Amended by 0039 (the
  key `git.refusals`).
- [0007 Queues, triage and one review](0007-queues-triage-and-one-review.md): `docs/ideas/`
  and `docs/operator/` as delete-when-done queues with triage blocks; a `reviewer` agent and one
  independent review per change; amends ADR 0002 where it names `backlog.md`. Superseded in part
  by 0016 (the queue READMEs and `docs/design/README.md` are project-owned), 0017 (no index
  line per idea), 0021 (one review per change for the full lane only), 0025 (a led change's fix
  rounds are checked; withdrawn by 0027) and 0026 (what `Waits:` means and who writes it; when a pass
  builds and deletes).
- [0008 ADR numbers, and what a decant keeps](0008-adr-numbers-and-what-decant-keeps.md):
  Hatchery uses `0001` to `0019` and a decanted project starts at `0020`; a decant keeps every
  Hatchery ADR and the Windows reference, deletes proposals, findings, ideas and operator entries;
  resolves the deferral in ADR 0004 and amends ADR 0002 where it says only 0001 and 0002 are kept.
  Superseded by 0016.
- [0009 ADR numbers when both tests pass](0009-adr-numbers-when-both-tests-pass.md): a
  tree that is both joined to the base and holds a `Hatchery base: <sha>` line numbers as adopted; the
  line wins. Amends 0008, Numbers. Superseded in part by 0016 (the tie-break is moot).
- [0010 Update mode when both tests pass](0010-update-mode-when-both-tests-pass.md): the
  anchored `Hatchery base: <sha>` line means patch mode from that sha whatever `merge-base` says;
  a join merge is a project's recorded departure, not base procedure. Amends 0009 and 0004.
  Superseded in part by 0016 (one mode; the line decides `FROM` only).
- [0011 Usage cache per session, pool advice at HOLD](0011-usage-cache-per-session-and-pool-advice.md):
  the status line caches the meters per `session_id` with the account as a label, the gate treats a
  changed login as stale, and at HOLD it reports the pool account with room through `usage.pool`;
  rotation happens at session boundaries. Amends 0006 and the hook specs, section 3
  ([usage companion](0002-hook-specs-usage.md)). Superseded in part by 0021 (who lifts the HOLD deny).
- [0012 Decision practices for long-lived software](0012-decision-practices-for-long-lived-software.md):
  each project names its promised surfaces (additions free, an incompatible change a major
  choice); dependencies by checklist, a copy under a page keeps its licence; fitness checks with a
  skip entry as the lift; ADR triggers, dated predictions and fitness lines scanned by `triage`,
  the architect called on a hit; four lines in `CLAUDE.md`, the rest in the file that applies.
  Amends the living table of ADR 0001.
- [0013 Hatchery's promised surfaces](0013-hatchery-promised-surfaces.md): the policy
  file, grant files, the idea grammar, the base line, the usage cache and the hook seams, with
  what is not promised; the reference fitness check (hooks require only Node built-ins) in the
  harness, group `F`. Proposed: the owner declined to confirm the list (2026-10-18); observed as if accepted. Superseded in part by 0016 (five
  rows added by its item 7; the idea-grammar row's record), 0017 (the listing CLI and the
  marker line rows) and 0018 (the privacy keys, the never and user allow lists, the scan CLI and
  the pre-push hook path), 0021 (role defaults, `privacy.identities` as extras, two keys), 0026
  (the idea-grammar row's record, five listing fields, the two Deferred items), 0030 (the handoff
  paths row; the default `holdAdvice` text) and 0036 (the `host` lift; `--message`). Amended by 0025 (three usage keys; the compatibility
  check's policy-schema half) and 0028 (a title convention on idea files).
- [0014 Handoff layout](0014-handoff-layout.md): one
  `docs/HANDOFF.md` by default, no hash, the edit rides in the work commit; a per-stream split
  (`@handoff/<file>.md` lines, 40 each, 120 together, no README, no fixed files) the tooling
  accepts and a project switches to at a stated trigger; every `@` line resolved by the hook
  and the pusher. Skill text in [the sibling](0014-handoff-skill.md). Supersedes in
  part 0002; adds a row to 0013. Superseded in part by 0015 (switch trigger) and 0030 (the map
  points at its streams instead of importing them; the 40 and the 120 are guidelines).
- [0015 Handoff shape at decant](0015-handoff-shape-at-decant.md): the shape is chosen
  by writer count, one question to the owner at decant or adoption (yes: the map plus one stream
  from the first commit; no: the single file); a single-file project switches the day a second
  parallel session opens, not at a conflict count; the map stays the index and the stream
  directory has no README; Hatchery stays single-file; the caps do not move. Supersedes in part 0014.
  Superseded in part by 0030 (item 4, the `@` index; item 7, the caps are guidelines).
- [0016 Base-owned and project-owned files](0016-base-owned-and-project-owned-files.md):
  ownership as data (`.claude/hooks/ownership.json`, one set for every tree); one patch-only update
  from the base-owned set for decanted and adopted projects alike, printed by a helper and run
  verbatim, conflicts base-wins unless a departure-table row, whole failures per path; the rule
  sections as base-owned `.claude/agreement/<section>.md` imported by a 40-line project `CLAUDE.md`
  (loads at most 190; `edit.capExempt` naming `CLAUDE.md` lifts both; `imports.js` and
  `--claude-check`); Hatchery's records in the base-owned subtree `docs/hatchery/`, Hatchery
  numbering from 0016 up, projects from 0001; `update.exclude`. Siblings: [the map](0016-ownership-map.md),
  [the procedure](0016-update-procedure.md), [the migration](0016-migration.md).
  Supersedes 0008; supersedes in part 0002, 0004, 0006, 0007, 0009, 0010, 0013. Amended by 0019
  (item 6 and the map sibling: the `Carry-back` column values) and 0028 (the update ends in an
  offer and checks the ideas left to the base). Superseded in part by 0030 (the 40, the 190 and the
  agreement's 150 warn; the structure checks still fail), 0031 (`decant` empties no decisions
  directory; the migration sibling's per-tree rows may be redacted) and 0040 (a conflict on a rowed
  path is folded, never settled by the project's whole file).
  [no-check: the map and the subtree exist once the ADR is implemented]
- [0017 Queue directories list on demand](0017-queue-directories-list-on-demand.md):
  `docs/ideas/`, `docs/operator/` and `docs/findings/` keep no per-file index; `node
  .claude/hooks/queue-list.js <mode>` lists them from the files (`--status`, `--untriaged`,
  `--json`, `--check`; `?` for a value outside the grammar), the CLI and the marker line
  `Listed on demand: ...` promised; the marker in a README switches the post-edit index check off
  and the parser warning on for that directory, no policy key, so no sibling changes until it
  edits its README; `docs/design/`, `proposals/` and `reference/` stay written indexes. Contract
  and briefs in [the sibling](0017-queue-list.md). Supersedes in part 0002, 0006, 0007,
  0013. Amended by 0026 (five `ideas` fields, two placement warnings, cases Q14 to Q18).
  Superseded in part by 0031 (the `decant` steps that delete queue files go).
  [no-check: the script exists once the ADR is implemented]
- [0018 Personal data never leaves the machine](0018-personal-data-never-leaves-the-machine.md):
  one scan, `.claude/hooks/privacy-scan.js`, read by guard rule 20 on every push from every
  caller, by pusher check 5 and by a `pre-push` git hook for terminal pushes; every outgoing
  commit (author, committer, message, added lines, added file names), never the net diff; classes
  email, home path in every spelling including the project-folder slug, host, the machine's own
  user and host name, an identity outside `privacy.identities`, session link, transcript, secret;
  `privacy.allow` for what is not a person; the repository identity set at decant and adopt from
  the policy; roles and `~` in committed text; the `Claude-Session:` trailer dropped; the history
  rewrite and the repository's visibility are the owner's separate steps. Contract and harness
  group in [the sibling](0018-privacy-scan.md). Amends 0006 (key table);
  adds rows to 0013. Amended by 0019 (the PR trigger fired); superseded in part by 0020
  (the trailer, the noreply recommendation), by 0021 (item 4's identity rules; item 6's pusher),
  by 0035 (item 5's shared line: a push may share its line with read-only git) and by 0036 (item
  3's `email`, `host`, `word` classes, when a `home` hit passes; the `host` lift key).
  Amended by 0031 (a never file per clone, read beside the machine's list). Superseded in part by
  0039 (who lifts a hit).
  [no-check: the script exists once the ADR is implemented]
- [0019 The carry-back channel](0019-carry-back-channel.md): a sibling sends a base
  change as a `carry-back/<slug>` branch cut from a named `hatchery/main` sha and pushed to its
  own repository under its own scan; Hatchery fetches it by URL, applies `-M --binary` with
  `--3way`, reviews the staged result, commits under its own identity and pushes through its own
  scan, so nothing foreign enters Hatchery's repository and no sibling pushes into it; requests
  without a diff and rule changes go by idea file; a `triage` step lists pending rows across the
  sibling checkouts by their base line; landed and declined states are commits on `main` found by
  `git log --grep`; a `carry-back` skill (send and land), fitness check `CB1`; the issue flow
  deferred to the owner's `Waits:`. Amends 0016 (item 6, the column values) and 0018 ("Not
  covered"). Amended by 0028 (how Hatchery finds a request without a diff; the `Base-idea:` line).
  Superseded in part by 0029 (item 4: a sibling list is kept, on the machine and never tracked)
  and 0031 (the queue, the landing and the filing are the `workshop` skill's, run from the base's
  workshop).
- [0020 Attribution trailers and the web committer](0020-attribution-trailers-and-the-web-committer.md):
  the owner allows attribution trailers; a `Claude-Session:` line passes the scan only in a
  message's trailer block with one `claude.ai` link as its value, and stays a hit everywhere else;
  GitHub's web-flow identity passes as committer only and its noreply address in text; decant and
  adopt take the owner's real identity unless the owner says otherwise and never invent a
  placeholder; rule 20 judging with the main checkout's scan is a stated limit. Supersedes 0018 in
  part (item 10, item 6's trailer sentence, item 4's recommendation).
- [0021 Guardrails bound damage, not who may act](0021-guardrails-bound-damage.md): rulesets
  on `main` and `v*` tags (an owner step); any session or agent commits and pushes work branches,
  the role split opt-in; stateless guard rules by damage (non-fast-forward pushes, rewriting pushed
  commits, deleting unmerged remote branches or tags, repointing remotes, `--no-verify`; a
  discarding command only over a dirty tree; a `gh` tripwire); the scan accepts the repository's
  own identity, `privacy.identities` lists extras; light (`.md` under `docs/` and `.claude/skills/`)
  and full lanes by `lane.js`, a post-hoc audit by a reviewer; `usage.mode: "warn"` lets the
  coordinator write its own HOLD grant with a reason; narrow allow lines and deny lines on the live
  hooks. Migration per sibling. Supersedes in part 0006, 0007, 0011, 0013, 0018. Superseded in part
  by 0039 (item 2's push half; 0039 builds item 2's commit half and item 3).
  [no-check: the script exists once the ADR is implemented]
- [0022 A session-meter HOLD is waited out](0022-session-meter-hold-is-waited-out.md): a HOLD on the
  session meter alone is waited out with one scheduled wake-up after the reset, after the handoff,
  commit and a report to the owner. Supersedes in part 0006 and 0011. Superseded in part by 0025
  (its HOLD row gains the lead's sentence; withdrawn by 0027) and 0030 (the rows live in the
  `handoff` skill's `hold.md`).
- [0023 The 300-line doc cap becomes a threshold](0023-length-threshold-not-cap.md): 300 lines on a
  `docs/**/*.md` is where the writer asks what the doc is made of (cut inventories and settled
  deliberations; move rationale to reference or the ADR; never split one procedure's steps); a file
  over 300 carries `[length: <reason>]` in its first 10 lines, the post-edit hook warns without it,
  pusher check 7 FAILs only without it, the reviewer judges the reason; `SKILL.md` over 500 warns,
  nothing fails; `edit.capExempt` and the proposals exemption stay; the handoff and `CLAUDE.md` caps
  stay hard. Supersedes in part 0002. Superseded in part by 0030 (the pusher warns and no longer
  fails; no size cap stays hard).
- [0025 A wave lead runs one change](0025-wave-lead.md): a `wave-lead` subagent (Sonnet; Bash, Agent
  and SendMessage only) runs one reviewed change from a lead directory the coordinator prepared and
  decides nothing: `.claude/hooks/lead.js` derives the one permitted step from the files of
  `.lead/<slug>/` and the repository, and its PreToolUse hook refuses any other launch, send or shell
  command, a `model` on a launch and a second attempt at a step; writer, the runner's commit, a review
  of the unpushed commit, at most two fix rounds each checked by a fresh reviewer that never sees the
  writer's response, a verdict whose `Next:` line names each stop's lift; the pusher refuses while a
  led change is open; the coordinator writes the two briefs as files and alone overrides a finding;
  additive policy keys, a per-meter `finish` (off by default; 75 on Hatchery's 5-hour meter, none on
  the weekly one) and `usage.finishAgents`, let a listed type pass HOLD up to that line, a grant
  lifting both; the policy-schema compatibility check (`policy.js --schema`, `policy.schema.json`,
  group `PS`); three preconditions observed in a shakedown before routine use; a six-change pilot with
  fixed thresholds that can withdraw it. Texts, the script's contract, harness cases and templates in
  [the sibling](0025-lead-contract.md). Supersedes in part 0006, 0007 and 0022; amends 0013. (0024 is a
  parked draft proposal; the number stays its.) Superseded in part by 0027 (the lead withdrawn; the keys and
  the schema check stand). [no-check: the script is removed by ADR 0027]
- [0026 The brainstorm offer](0026-brainstorm-offer-and-rest-pile.md): a base-owned `brainstorm`
  skill, named by `triage` and `handoff`, offers the owner at most nine ideas (after a triage, at a
  wave close or a release, on a spark, on request; at HOLD too, not at STOP); record, record at
  rest, fold or no, and a line left unanswered becomes an idea file ending in `Question: offered`;
  entries `Came up again:`, `New:` and `Use:` as one physical line above the block; a file with a
  `New:` line or an offer Question is not built, a landed file with a `Use:` line is kept; `Waits:`
  widened to `Waits: at rest`, written by the answered session from the owner's quoted words; the
  rest review on request, at a release and by one line after a triage, at most weekly;
  `queue-list.js` gains five `--json` fields and two placement warnings; one record line per offer;
  the carried `triage` text lands with seven edits. Formats, reader contract, build order and the
  migration per tree in [the sibling](0026-brainstorm-contract.md). Supersedes in part 0007 and
  0013; amends 0017. Amended by 0028 (the offer after an update, outside the one prompted offer;
  the title `For the base: `). Superseded in part by 0031 (a Migration table's rows: one per kind
  of tree). [no-check: the skill exists once the ADR is implemented]
- [0027 The wave lead is withdrawn](0027-wave-lead-withdrawn.md): the pilot failed K1 on every reading and
  the owner withdrew the lead; the `wave-lead` agent, its two hook entries, its sentences, its script with
  group `WL`, the gate's finish-line branch and the status line's ` finish <n>` go, in two steps (text by a
  `tester`, then code by a `coder`), each listed file by file; the keys `finish` and `finishAgents` stay
  promised, validated and read by nothing; `policy.js --schema`, the recorded schema and group `PS` stand;
  the relay by review-file path and the wrap-up commit by pathspec stay; a migration row per tree; the idea
  files it makes moot are named for the owner's word. Supersedes in part 0025; withdraws 0025's parts of
  0006, 0007 and 0022.
- [0028 An update ends in a brainstorm offer](0028-brainstorm-after-update.md): in a tree with a base
  line every update that reaches its commit ends in an offer the coordinator makes, outside the
  session's one prompted offer, at HOLD too and never at STOP: at most nine lines under two headings,
  for the base and for this project's workflow, from candidates the updating agent reports; an idea a
  project leaves to the base is titled `For the base: `, is skipped by the project's triage and
  listed by Hatchery's (`base-idea:` lines, read with Hatchery's own reader; a sibling not beside
  Hatchery on the owner's word); Hatchery's filing commit carries `Base-idea: <repo> docs/ideas/<file>`,
  matched whole as a string, and the project's next update deletes its copy unless a decision record
  names it; four defaults the owner can reverse. The exact edits to five skills and the rule file,
  and the check, in [the sibling](0028-update-offer-edits.md). Amends 0026, 0019, 0016 and 0013 by
  additions. Superseded in part by 0029 (a sibling not beside Hatchery is read from the machine's
  list, not on the owner's word each time; the closing line; the variable `X`) and 0031 (the
  listing and filing are the base's workshop's; the `Base-idea:` line rides on an empty commit).
- [0029 The machine's sibling list](0029-machine-sibling-list.md): `~/.claude/hatchery-siblings.txt`,
  one file per machine outside every repository, one directory or clone URL per line, written once
  by a coordinator from the owner's sentence (Hatchery's for any sibling, a project's for its own
  checkout) and never by a subagent; `triage` step 2 becomes one block that reads the checkouts
  beside Hatchery and then the list for both listings, each directory once, a URL cloned shallow
  into a temporary directory at every run; a line is data, never an option or a command, and a URL
  with credentials is refused unprinted; an entry that cannot be read, or is no sibling, prints a
  `sibling-list:` line and counts as `not read` on both count lines; a missing file is an empty
  list; the project's closing line checks the list and offers "list this checkout"; the add blocks
  never rewrite a line; not a promised surface; four defaults the owner can reverse. The exact edits to three skills and the check in
  [the sibling](0029-sibling-list-edits.md). Supersedes in part 0019 (item 4) and 0028. Superseded
  in part by 0031 (the list's reader is the `workshop` skill's queue; "beside the workshop") and 0037 (the file's name, the prefix).
- [0030 Startup context](0030-startup-context.md): in the split shape `docs/HANDOFF.md` points
  at its streams instead of importing them: a marker line, then one generated line per stream (the
  backticked path and the stream's own `Summary: <state>; <clause>` line, four state words, an
  ` [owner question]` suffix from a non-empty `Waiting:` line), written by
  `.claude/hooks/handoff-map.js` from the post-edit hook, the `commit` skill or by hand; a stale
  line warns. Size limits guide, they do not block: every size, new (a stream trims at 6,000 bytes
  and splits at 12,000, the map loads 6,000, a summary 120; the `handoff` skill's `size.md`) and
  existing (the handoff's 40 and 120, a doc over 300 without its marker, `CLAUDE.md`'s 40 and 190,
  the agreement's 150), prints a `WARN` the pusher reports and never stops a push; `FAIL` is kept
  for what is not a size, and the 5 MB added-file limit stays hard (the owner, 2026-12-04); the rules README moves
  to `docs/hatchery/reference/claude-rules.md`; the HOLD and STOP rows move to the skill's
  `hold.md`, named by the rule, the default deny and the skill's first step; the routing table
  loses its "Why" column to a reference entry. Contract, messages, the checks changed, skill text
  and migration in [the sibling](0030-handoff-map.md). Supersedes in part 0002, 0013, 0014, 0015,
  0016, 0022, 0023. [no-check: the script and the moved files exist once the ADR is built]
- [0031 The template and its workshop](0031-template-and-workshop.md): Hatchery carries a file
  only when a project receives it and reads or runs it (three tests: path, reader, subject); what
  records, plans or performs the development of the base lives in the base's workshop, a repository
  around the base's clone; the template's own queue, findings, reference, proposals and decisions
  directories rest at their README alone and its handoff is a fixed text, kept so by the fitness
  check `TP1 template` (a key in `fitness.json`, three lifts), so `decant` and `adopt-hatchery`
  delete and reset nothing; no record path changes, so no tree migrates; Redact as a third kind of
  edit to a record (a tree's name, an account or a machine fact leaves a shipped record under a
  marker line, a migration row only once its tree has executed it), with the redactions it
  authorises; the base's side (the change procedure, the sibling queue, landing, filing) ships as
  one gated skill, `workshop`, and leaves `triage` and `carry-back`; the `Base-idea:` line rides on
  an empty commit; a new Migration table has one row per kind of tree; a never file per clone,
  `privacy-never.txt` in the common git directory, read beside the machine's list and silent on
  the three commit-message lines a sibling reads, what is listed being the owner's action; the
  template is pushed from a session started in its own clone until two deferred changes are
  built. The edits and the three contracts in [the sibling](0031-template-edits.md). Supersedes
  in part 0002, 0016, 0017, 0019, 0026, 0028 and 0029; amends 0018. Superseded in part by 0034
  (where the base is pushed from) and 0037 (item 6: three gated skills, not one).
  [no-check: the skill, the check and the reference entry exist once the ADR is built]
- [0034 The base is pushed from its workshop's sessions](0034-push-from-the-workshop.md): the two
  changes ADR 0031 deferred are built (rule 20 scans a nested repository under its own privacy
  section alone; the pusher follows another repository by its own rules), so the base is pushed
  by a fresh pusher from a session rooted in its workshop, under the base's own check list, scan
  and policy, and no session is started in its clone; the guard and the pusher's section that
  judge the push are the workshop's installed copies, one update behind; a hook change is public
  before its first live run; a lift for such a push is an entry in the base's own policy file;
  the reviewer still reads every commit for names. Supersedes in part 0031. (0032 and 0033 are a
  workshop's numbers.)
- [0035 The git-guard refuses what runs git, not what resembles it](0035-guard-refuses-what-runs-git.md):
  rule 19 judges an expansion in command position by four tests that can only refuse (text git
  hands to a shell; a variable the line sets from text that names git; an expansion standing
  alone; the command read as if the word were git, put to every other rule), with the PowerShell
  call operator read and a printed variable not judged; rule 20 counts git words, not readings,
  and refuses a shared line only when its company can change what the push sends (a closed
  read-only list and option test; a deletion push is not put to it); the scan's error path gets
  its own prefix; each deny is appended to a log on the machine with a reader in the guard. Two
  spellings allowed before are closed (git behind a wrapper option's value, git in a called
  group); four forms pass by design, each named with its measured cost. Deferred: the scan half
  of the same proposal, which waits for the owner, and git the guard does not read (`bisect
  run`, `submodule foreach`, the dashed form, a line that never spells git). The tests, the
  refusals, the log and the cases in [the sibling](0035-guard-tests.md). Supersedes in part 0018
  (item 5's shared-line sentence). Superseded in part by 0036 (the deferred scan half) and 0039
  (item 3's read-only list; item 5's log fields).
- [0036 The push scan refuses what is personal, not what resembles it](0036-scan-refuses-what-is-personal.md):
  narrower `email`, `host`, `home` and `word` tests, `--message`, the scan's deny-log line; [sibling](0036-scan-tests.md).
  Supersedes in part 0018 (item 3's classes, when a `home` hit passes; the host lift key) and 0035.
  Superseded in part by 0039 (item 6: a paired identity line also passes).
- [0037 Skills named by direction, and "downstream"](0037-downstream-skills-by-direction.md):
  `pull-from-downstream` (the queue), `push-to-downstream` (a status pass; a wave on the owner's word, one `hatchery-update`
  branch per project), "a downstream project" for "sibling", the list renamed; [sibling](0037-downstream-contract.md).
  Supersedes in part 0029 and 0031. Superseded in part by 0038 (item 9 and its sections 6 and 7: one reader of the branch)
  and 0040 (its sibling's section 5, item 5: a rowed entry at a stop is folded, not kept whole).
- [0038 One reader for the `hatchery-update` branch](0038-one-reader-for-the-update-branch.md):
  `update-branch-state.js` judges the branch for the status pass, the update and the handoff, in
  one order with an `unread` state; the update looks for the branch in step 1, reads it right after
  the fetch, and reviews a prepared tip before the merge. Supersedes in part 0037.
- [0039 A git-guard refusal has three outcomes, weighed by a level](0039-refusals-have-three-outcomes.md):
  refuse (a floor no agent lifts: force push, remote deletion, history rewrite, `--no-verify`, hooks
  path, aliases, rule 19's tests, a secret, the never list; and route refusals naming who acts),
  accept by a fact the hook reads (commits by any agent, `fetch` read-only on a push line, `add`,
  `commit`, `commit-tree` and `tag` beside a push whose clone's hooks path runs the scan, a
  discarding command only over work at stake, config reads, test config files, identities paired
  with a remote) or by a fresh `reviewer` judging `email`, `host` and `home` hits, applied by
  `privacy-scan.js --allow` (a tracked literal, or a machine-local fingerprint) with a binding first
  verdict and a tripwire in the scan; or ask the owner. A key `git.refusals` (`broad`, `balanced`
  by default, `strict`) asked once at setup sets how far agents settle refusals; the floor is the
  same at every level. The tests, files, texts, the level table, migration, cases and build passes
  in [the sibling](0039-outcomes-contract.md).
  Supersedes in part 0018, 0021, 0035 and 0036; amends 0006.
- [0040 A conflict on a rowed path is folded](0040-rowed-conflict-is-folded.md): the update keeps
  every hunk the apply merged clean (`ownership.js --fold <path>`, from the index's three stages)
  and each conflict hunk is settled by hand by the rows that own its lines: merged, taken, or left
  and named; a landed row takes the base's whole file only when no other row names the path; a gate
  before the base line moves whenever the range changed a script and a script in the tree is not
  the base's (three probes, then the harness in full; `node --check` is no gate); a stop leaves the
  base line unset and no script that fails a probe. Supersedes in part 0016 and 0037.
