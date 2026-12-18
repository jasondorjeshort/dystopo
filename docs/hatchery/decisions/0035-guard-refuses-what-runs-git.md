# 0035. The git-guard refuses what runs git, not what resembles it

Date: 2026-12-07
Status: accepted, superseded in part by 0036 and 0039
Superseded in part by [0036](0036-scan-refuses-what-is-personal.md), 2026-12-07: the scan half is
decided there (the first Deferred entry; the last sentence of item 5, the scan CLI's line in the
deny log). Everything else stands, the other Deferred entries included.
Superseded in part by [0039](0039-refusals-have-three-outcomes.md), 2026-12-09: item 3's read-only list and item 5's log fields. Item 1 stands.

Record: a proposal numbered 0035 and its critic review with a re-read (one blocking, nine serious
and twelve minor objections, all answered, none rejected), kept in the base's workshop. This
record takes that proposal's guard half; its scan half is the first Deferred item. Evidence: two
findings kept in the base's workshop, on the guard's and the scan's false positives (2026-12-06)
and on the guard's global-option value bypass (2026-12-07). The tests, the refusal sentences, the
log and the cases: [the sibling](0035-guard-tests.md). Supersedes in part
[ADR 0018](0018-personal-data-never-leaves-the-machine.md): in item 5, the sentence that a push
sharing its line with any other git command is denied (item 3 here); the rest of item 5 stands.
Rewrites rows 19 and 20 of [the hook specs](0002-hook-specs.md) and the rule 20 row of
[the scan's spec](0018-privacy-scan.md), section 4.

## Context

The owner funded a redesign on 2026-12-06: the guard was refusing work that ran no git. The
evidence is one month of recorded denials, 342 of them, 270 to subagents.

- 193 were rule 19 on an expansion in command position (`opaqueCommand`, `git-guard.js:825` at
  `00ac373`). The rule refuses every such word on a line that names git, whatever it runs: a
  tool in a variable, a printed PowerShell variable, text re-read because a runner is on the line.
  Two of the 193 ran git through a variable.
- 55 were rule 20's shared line (`gitCount`, 941). The finding counts 26 of them false: the
  push stood beside git that could not change what it sent, or was a deletion, which sends no
  commit. Since `00ac373` a lone push behind an unknown global option counts as two commands and
  is refused the same way.
- A scan that could not run denies under the prefix of a scan that found something.
- Finding any of this needed a read of the session transcripts: the guard keeps no record.

Verified by putting the recorded lines and 267 written cases through the hook at `00ac373` and
through a patched copy (payload on stdin, nothing run): the tests below allow 187 of the 193 and
take 23 of the 55 off the shared-line refusal; every case of the harness's guard groups keeps its
verdict; each written case gets the verdict the sibling lists. The PowerShell call forms were
run with a harmless stand-in on Windows PowerShell 5.1. Not observed: PowerShell 7; the one rule
its chain operator touches (the third `&`, sibling 1.1) does not depend on the version. The
evidence holds only denied lines, so what a new refusal costs on lines allowed today is not
measured; each new refusal is bounded by the test that makes it.

Constraints: Node built-ins only (ADR 0013); the guard fails closed (ADR 0006); a deny that held
back guarded git stays a deny; no policy key is added, since an unknown key denies every git
command. Ruled out before: an exemption for inert text keyed on pipelines (withdrawn 2026-10-19).
Not taken: a structural parser that resolves variables and follows held text (at most 1 more
denial of the 342, for a hand-written parser in two dialects and the risk that withdrew the
earlier exemption), and leaving a shared line to the pre-push hook (a refusal traded for hook
state the guard reads before the line runs).

## Decision

Rule numbers and prefixes stay, one prefix added (item 4). Sibling sections 1 to 5 match the items.

1. **Rule 19, an expansion in command position.** The gate stays: the line names git. The command
   word is found past assignments, prefix words and wrappers with their options; a wrapper option
   that may take a value is read both ways; in PowerShell a call operator (`&`, `.`) marks the word,
   and a parenthesised group after one is that call's command word. A PowerShell expansion that
   starts a statement with no call operator is not judged: it is printed, or its method is called,
   and no command it names is run (a method that runs text is a script-block maker, item 2); one
   that opens an argument group takes test (b) only, and the command that opens a statement
   keyword's own parenthesis is not judged. The word is refused only when one of four tests says so,
   in order: (a) git itself hands the text to a shell; (b) the line sets the variable, by assignment
   or copy, from written-out text that names git, or the group or a substitution in the word looks
   git up or writes it (`$(echo git)`, whose output is git; git's own output is not text); (c) the
   expansion is the whole of one of the line's own commands; (d) read with `git` in the word's
   place, by the same `invocations` and every rule but 19 and 20, the command would be refused or
   its subcommand is in `DESTRUCTIVE`; or, read as a shell, its own arguments, read exactly as a
   literal `bash -c`'s text is (every rule but 20, rule 19 and the depth limit included), would be
   refused or hold a push. Otherwise the command is not git to the guard. Four forms pass by design
   and are named with their measured cost (sibling 1.6).
2. **Held text.** Unchanged: a runner on the line makes its quoted text commands, with no exemption.
   One widening: the script-block makers, and the methods that run text (`.NewScriptBlock`,
   `.ExpandString`), count as a runner wherever they stand in their command; and a runner that joins
   its arguments (`eval`, `cmd`) has them read joined, as the one line it runs (`eval "git reset"
   --hard`).
3. **Rule 20, the shared line.** Git words are counted, not readings. A push is refused for its
   company only when another git word on the line is not read-only, by a closed list of subcommands
   and a closed test of the options, config, variables, output redirections and pipes into a runner
   that make one of them run a program or write a file, or when the line holds a counted expansion
   (item 1). Two git words are two commands even when their text is the same. A push that sends no
   commit is not put to the test. A push on a line of its own always passes it, and the agreement's
   sentence and the `commit` skill's keep saying so.
4. **Rule 20's error path** has its own prefix, `cannot scan the outgoing commits`.
5. **A deny log.** Each deny of the guard appends one line to
   `<home>/.claude/git-guard-denials.jsonl` (or the file `HOOK_DENY_LOG` names): the rule, the test,
   the subcommand when it is a known one, the caller and dialect, and a hash of the line, so repeats
   can be counted (sibling 5 lists the fields); `node .claude/hooks/git-guard.js --denials` reads
   it. Never the command's text, never a match, never a path, never a changed decision when the
   write fails. A diagnostic, not promised. The scan's CLI gets its line with the scan half
   (Deferred).
6. **Closed with item 1**, both allowed before: git in a variable behind a wrapper option's
   value (`sudo -u x $G`); git named or looked up in a called group (`& ('git')`, `& (gcm git)`).
7. **The build.** The tester writes the sibling's case list into the harness first (now the
   group `GV`, to which sibling section 6 points); then one coder pass on `git-guard.js` and
   `shell-parse.js`, and the rewritten rows of the two specs in the same commit. The patched copy
   that measured this is evidence, not the implementation.

Out of scope: rules 1 to 18, except one fix the build's review found live in rules 1, 2, 5 and 16 (a
long option abbreviated to one letter, `--h`, `--f`, `--m`, now reads as every guarded option it
starts, as git reads it); rule 19's branch for an unseen argument on git written by name; the policy
schema. No promised surface changes incompatibly (deny wording and harness ids are not promised, ADR
0013); what a project does at its update is the sibling's section 7.

Deferred, each with what revives it:

- The scan half of the proposal, with the scan CLI's line in the deny log (item 5): the email shape,
  whole-match lift keys, a list of generic account names, a `--message` mode for the scan's CLI, one
  host pattern, and the identity fields where no identity is listed. Four of these drop a refusal of
  something that may be personal, so they wait for the owner's answers: a login on an IP literal; a
  hand-named machine in lower case or in three parts; a third party as author where nobody is
  listed; the list of names. They follow as an amendment to this record or a later one when the
  owner has answered.
- Git that the guard does not read, allowed before and after: text git runs for `bisect run`
  and `submodule foreach` (two of a family whose one read member is `rebase -x`); the dashed
  form `git-<subcommand>`; and a line that never spells git (`G=gi; ${G}t`), which the gate
  passes. Each refusal would fall on lines allowed today. Revived by a finding that lists the
  family and counts, over recorded sessions, the allowed lines each would refuse; or sooner by
  the first report from use. Test (a) then covers an expansion in newly read text with no edit.
- The two measured switches of the third form that passes (sibling 1.6): the first report from
  use of guarded git run through that form turns on the cheaper one. A report is a line an
  agent wrote in a session; a line written to probe the guard is a harness case, not a report.
  At the third report, resolving variables replaces test (b)'s patterns.
- Judging an unseen argument by the values the line wrote (26 of the evidence's 37 such
  denials), the one change that would allow on a resolved value: it returns only as an
  amendment, its harness group of assignment forms written first and a critic reading it.
- Commit-then-push on one line, by leaving the scan to the pre-push hook: when the owner asks
  for it. A count of shared-line denials does not revive it.
- One recorded line that the flat reader misreads, so that quoted text stands as a command of
  its own and test (c) refuses it; cause not isolated. The tester reduces it to a case before
  the evidence is deleted. A fix local to `shell-parse.js` rides with the build; otherwise the
  case keeps today's deny, names this item, and the next change to the reader takes it.

## Consequences

- A rule 19 deny on a command word now names something the line shows: git text in the
  variable, a guarded subcommand after it, guarded git in its own quoted text, or nothing after it
  at all. Test (d) has no list of its own, so a rule added later, here or in a project's guard,
  is covered.
- Costs. Four forms that were denied on a line naming git now pass (sibling 1.6); the same
  commands on a line without that word always passed, so the rule was a net and stays one. Two
  known false refusals remain (sibling 1.6, last paragraph). `eval $X; git push origin main`,
  which reached the scan before, is a shared line. A new git version can outdate the read-only
  list and its option test.
- For the build's reviewer, read by no critic: the command that opens a PowerShell statement
  keyword's own parenthesis is not judged (a group nested in it is); test (c) is not asked of a
  called group nor of a wrapper option's second reading; the third form that passes is stated
  and left open.
- To maintain: the as-if reading as a second caller of `invocations` and of every rule's test;
  test (b)'s patterns in two dialects; the reader's marks; the read-only list; the log's reader.
- Supersede at the third report from use, or when the reader gains structure for another reason.

Predictions (the trigger scan reads these; superseding this ADR records each outcome first; ADR
0018's own stay on its lines).
- Prediction, check when the build's commit is reviewed: no case of the guard groups that was
  denied before the build is allowed after it, and every case of the harness group `GV` gets
  its verdict.
- Prediction, check by 2027-03-07: on a machine in daily use, `git-guard.js --denials --days 30`
  counts fewer than 10 rule 19 denials whose test is `hidden`, `value`, `group`, `alone` or
  `as-if` (193 in the month of evidence).
- Prediction, check by 2027-03-07: in the same 30 days, fewer than 5 `shared` denials name a
  subcommand that changes nothing a push sends; at 5 or more the read-only list is wrong and
  grows by the subcommands the log shows.
- Prediction, check by 2027-06-07: no report from use of guarded git run through a form of
  sibling 1.6, or through a variable set in a way test (b) does not read.
