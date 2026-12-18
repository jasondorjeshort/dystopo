# 0036. The push scan refuses what is personal, not what resembles it

Date: 2026-12-07
Status: accepted, superseded in part by 0039
Superseded in part by [0039](0039-refusals-have-three-outcomes.md), 2026-12-09: item 6's sentence that a listed identity is the only pass. Everything else stands.

Record: a proposal numbered 0035 and its critic review, kept in the base's workshop. This record
takes that proposal's scan half, which [ADR 0035](0035-guard-refuses-what-runs-git.md) deferred
until the owner had answered four questions; 0035 names a record already, so this one has its own
number. The owner answered on 2026-12-07, each question put with a critic's report; a figure a
report corrected is written here as corrected. Evidence: the finding on the guard's and the
scan's false positives (2026-12-06), kept in the base's workshop. Patterns, the list, the CLI
mode, the log line, the cases and the build: [the sibling](0036-scan-tests.md).
Supersedes in part ADR 0035: its first Deferred entry and the last sentence of its item 5, both
decided here. Supersedes in part [ADR 0018](0018-personal-data-never-leaves-the-machine.md): in
item 3, what the `email`, `host` and `word` classes match and which domains never hit, and when a
`home` hit passes; and the lift key of a `host` hit, which [the scan's spec](0018-privacy-scan.md) states two ways. Changes
one promised surface incompatibly (ADR 0013: what an allow entry lifts for a `host` hit; Migration
below) and adds to another (the scan's CLI). Supersedes nothing in ADR 0021 (item 6).

## Context

The owner funded a redesign of the guard and the scan on 2026-12-06. The scan's share of the
evidence: in one month 37 email and host hits outside the guard, every one false, and about 40
entries in the allow lists of the projects read, each a false positive an owner had lifted.

- `email` reads anything shaped `<a>@<b>.<c>` as an address: an ssh target on an IP literal, a
  `<package>@<version>`, a diff marker before a decorator, another vendor's no-reply address.
- `host` reads every hyphenated compound with a `desktop` part as a machine, and lifts by the
  token with the marker cut out, so one entry lifts every compound that cuts to the same word.
- `word` scans for the machine's user and host name whatever they are: an account an image
  creates (`root`) makes every use of that word a hit, and a user `dev` would refuse `/dev/null`.
- `--text` on a commit message file reports the attribution trailer a pushed message may carry.

Each narrowing stops refusing something that may be personal, and a push cannot be recalled, so
four choices were the owner's: a login on an IP literal; a machine named in lower case or in three
parts; an author where no identity is listed; the list of account names. Verified on a patched
copy of the scan's line reader: all 7 recorded host hits pass; of 14 addresses in content 13 pass
(8 on an IP literal) and 1 stays, a GitHub noreply address of nobody listed. Verified by the
critics, over recorded sessions and tracked files on one machine: of about 1,200 lower-case
two-part tokens with the marker, none names a machine but that machine's own, a word literal; a
marker token right after `<login>@` named a real machine in 64 contexts of 64; the two other
generated Windows shapes occur outside fixtures once, a real name that passes today; 30 of 33
clones hold no identity of their own. The patched copy is evidence, not the implementation: four
faults the critics found in it and one found while writing this record are cases the build must hold
(sibling 8). Not measured on the harness: items 2 and 4 as they now read. Constraints: Node
built-ins only (ADR 0013); where a leak and a false refusal trade, the refusal stays; no policy
key is added, since an unknown key is a malformed policy.

## Decision

1. **Email.** An address has a user part that does not start with `+`, `-` or `.` (a leading run
   of them is not part of it) and a domain that does not begin with two numeric labels and whose
   top-level label (the last, or the one before it when the last is all digits; cut at its first
   `_` or `-` unless it starts `xn--`) is two or more letters, or `xn--` and letters, digits or
   hyphens. So an address followed by `_`, `-`, `--` and a word, or a dot and a number, stays an
   address. Passing as well: a
   user part `noreply` or `no-reply` at any domain; a subdomain of the three `example` domains; a
   domain ending `.example`, `.test` or `.localhost`. Dropped, the owner's choice: `<login>@<ip>`,
   and any domain that begins with two numeric labels, yields no address. The `word` class still
   reads the login, and a never-file line may hold the login or the whole pair.
2. **Host.** One test over a token (a run of letters, digits, `_` and `-`), read by its
   hyphen-separated parts. A hit is: a generated Windows name wherever it sits in the token
   (`DESKTOP-` and seven letters or digits, `LAPTOP-` and eight, `WIN-` and eleven, as a marker
   part and the part after it, cut at `_`; the marker in any case, the rest holding a digit or no
   lower-case letter); a two-part token with `desktop` as one part and an upper-case
   letter in the other; or a token with `desktop` as a part that directly follows `<login>@`, in
   any case and any number of parts. A two-part token whose other part is one character repeated
   is a placeholder and passes. Dropped, the owner's choice: a machine name in lower case, or in
   three or more parts, that follows no login, whether a person chose it or an installer built it
   from a login. This machine's own name stays a word literal; another's is a never-file line.
3. **Lift keys.** A `host` hit is lifted by its whole token, as every class but `home` is by its
   whole match. An entry in the cut form lifts nothing afterwards.
4. **Generic names.** One fixed list in the scan: 34 account names that an operating system, an
   image or a CI service creates and that name no person (sibling 3). A home segment on the list
   passes in every spelling, the slug included. The machine's user name or host name, when on the
   list, is not scanned for, with a notice naming the remedy. A never-file line is always scanned
   for, on the list or not and whatever the machine's own names are, its hits are lifted by
   neither `privacy.allow` nor the user allow file, and one that is on the list is not skipped
   for being two letters long. The list changes only by a record: a name is a Drop.
5. **`--message <file>`**, a mode of the scan's CLI: the file is read as one commit message, so its
   trailer block and a sibling line's name token pass as they do in a pushed commit. For a commit
   message file only; `--text` keeps reporting the trailer, right for a tracked file and for text
   that leaves through `gh`.
6. **Identity.** The author, committer and tagger fields are judged as before, an empty
   `privacy.identities` included: the `email` class reads them, and `identity` is off with its
   notice. An entry in the list is the only thing that passes an address there. Not taken: leaving
   the fields unjudged where nobody is listed, which would pass a second account of the owner's,
   the leak ADR 0018 began with. Item 4 of ADR 0021 (the repository's own `--local` identity
   accepted; an empty list no longer switching the class off) was accepted and never built, and
   stays unbuilt: most clones hold no identity of their own, and nothing guards `git config
   user.email`, so an agent refused for its identity could lift the refusal itself. That item and
   ADR 0013's wording for the key stand as written (Deferred). When every hit of a push is in
   those fields, rule 20 says so in a sentence of its own, naming the lift and who makes it.
   `privacy.identities` joins `privacy.allow`, the never list and the user allow list as the
   owner's: edited from the main session, after asking the user (the agreement's `git.md`). It is
   guarded as `privacy.allow` is, by that rule and the reviewer's blocking item, not by a hook.
7. **The scan's line in the deny log** (ADR 0035, item 5). Run as a CLI, the scan appends one
   line for a run that ends in hits or an error: the mode and a count per class; never a match, a
   path or a reason. Rule 20's use of the module appends none: the guard writes its own.
8. **The build.** The tester writes sibling 8's cases into the harness first; then one coder pass
   on `privacy-scan.js` and on rule 20's advice and the log's reader in `git-guard.js`, with the
   rows of the scan's spec and the hook specs in the same commit; then the skill lines (sibling 9).
   Sibling sections 1 to 7 match items 1 to 7.

Out of scope: the `home` patterns, `session`, `transcript` and `secret`; the policy schema; every
guard rule but rule 20's advice. Two recorded `home` hits stay hits: a file directly under
`/home`, and a slug in a fixture, which can write `<seg>`. Deferred, each with what revives it:

- ADR 0021 item 4's two unbuilt sentences: when a guard rule refuses an agent's write of
  `user.name` and `user.email`, or when the owner asks. Until then the list is the whole set.
- A class for an IP address itself, and for a login written beside one without `@`: the first
  report of such an address that its owner calls personal.
- `laptop` as a marker for a name a person chose: the first such name reported.

Migration (ADR 0013; the lists are the owner's, edited from the main session after the update):

| Tree | Arrives by update | The project edits | When | Check |
|---|---|---|---|---|
| Hatchery | n/a | nothing in its policy | with the build | the harness passes; the scan exits 0 at HEAD |
| A tree whose `privacy.allow`, or a machine whose user allow file, holds a host word in the cut form | the scan, the harness, the records | removes it; where the same hit still occurs, adds the whole token (in the tracked list only when it names no person) | its next update | `node .claude/hooks/privacy-scan.js --no-remote --json HEAD` prints the same hits before and after; `node .claude/hooks/test-hooks.js --only PV` passes |
| A tree with entries for hits that no longer occur (an ssh target, a version, a vendor no-reply address, `user`, a lower-case compound) | the same | may remove them; kept, none changes meaning | any time after | the same |
| A tree whose `privacy-scan.js` is a departure | a three-way patch | resolves it; a change of its own to how the fields are judged stays only as its departure row says | its next update | its `PV` group and its own cases pass |
| A machine whose user or host name is on the list | the scan | nothing; to keep scanning for the name, a line in `~/.claude/privacy-never.txt` | n/a | the scan prints its notice |
| A tree that never updates | nothing | nothing | n/a | n/a |

## Consequences

- An `email` or `host` hit names a shape a reader would call an address or a machine, and its lift
  is the text the refusal shows. Placeholder home paths no longer lean on `privacy.allow`'s default.
- Costs, each a refusal dropped and not recallable once pushed: a login on an IP literal; a
  machine name in lower case or three parts that follows no login; an account or machine named by
  a word on the list, `dev` being the one that is also a given name; in the slug spelling, a home
  whose name starts with a listed name and a hyphen; a `noreply` or `no-reply` user part at a
  personal domain, in content; a generated name lower-cased with no digit (about one in ten for
  the desktop shape). Four names of the list (`pi`, `azureuser`,
  `opc`, `alpine`) were added from memory of the images that create them, not checked at a source.
- Known false refusals that stay: a product name written with capitals around the marker; the
  marker before seven upper-case letters that are a word; an image file named `<name>@2x.<ext>`.
- Item 6's limit: with an empty list the fields are read by `email` alone, so an author whose
  address that class passes or does not read (a reserved domain, a `noreply` user part, an address
  git made up from a login and a machine name with no domain) is not refused. ADR 0021 item 4
  stays a decision the code does not carry; this record leaves that gap as it found it.
- To maintain: the list; three generated shapes that follow Windows; one more promised CLI mode.
  Supersede when a project shows a name or address these tests let out that its owner calls
  personal (that shape returns as a pattern, never as a list entry), or at item 6's trigger.

Predictions (the trigger scan reads these; superseding this ADR records each outcome first).
- Prediction, check when the build's commit is reviewed: every case of the harness group `PV` that
  was denied before the build and is not named in sibling 8 as moved is denied after it, and
  every case of sibling 8 gets its verdict.
- Prediction, check by 2027-03-07: on a machine in daily use, `git-guard.js --denials --days 30`
  shows fewer than 10 lines, the guard's and the scan's together, that count an `email` or a
  `host` hit (37 such hits in the month of evidence).
- Prediction, check by 2027-06-07: by `git log -p` on its policy file, no project the base's
  workshop can read has added an allow entry for an `email` or `host` hit since taking this change.
- Prediction, check by 2027-06-07: no report from use of a login, a machine name or an account
  that an owner calls personal and that passed by a Drop of items 1, 2 or 4.
