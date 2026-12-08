# 0036, sibling: the scan's patterns, the name list, the message mode, the log line and the cases

Companion to [ADR 0036](0036-scan-refuses-what-is-personal.md). Sections 1 to 7 match its items
and are what a coder builds from; section 8 is the case list the tester writes first; section 9
is the build. Code is cited as `.claude/hooks/privacy-scan.js` stood at commit `6d39c58`; where a
number has moved, the function or constant name is the reference. No value that is itself a hit,
before or after the build, appears here: an example is a placeholder (`<login>`, `<ip>`,
`<word>`, `<name>`) or is described in words, and the harness builds its samples from pieces.

## 1. Email (`EMAIL` 158, `addresses` 301, `emailOk` 264)

The pattern stays as it is. Each match is then read in this order; "no address" means nothing is
reported for it.

1. The escape rule of `addresses` (a `\n`, `\r` or `\t` escape before the match) applies first.
2. A leading run of `+`, `-` and `.` is taken off the match. When `@` then comes first: no
   address. So the `+` of a patch line before an address leaves the address, and a diff marker
   before a decorator leaves nothing. The match shown no longer carries that run.
3. The domain is the text after the last `@`. When it begins with two numeric labels (digits, a
   dot, digits, then a dot or the end): no address. A single numeric label does not do this.
4. The top-level label is the text after the domain's last dot, or, when that is all digits and
   the domain has three or more labels, the label before it; cut at its first `_` or `-`, unless
   it starts `xn--`, where only the hyphens that end it go. No address unless that is two or more
   letters, or `xn--` followed by one or more letters, digits or hyphens, in any case. The cut
   keeps an address a hit when `_`, `-` or `--` and a word, or a dot and a number, follows it, as
   emphasis marks and a dash do; the match shown is still the pattern's.

`emailOk` gains three passes, in content and in the three fields alike: the user part is exactly
`noreply` or `no-reply`, in any case; the domain is a subdomain of `example.com`, `example.net` or
`example.org` (the three themselves pass already); the domain ends `.example`, `.test` or
`.localhost`, as it may end `.invalid` already. Every other pass is unchanged, and so is the lift
key: the match, lower-cased, trailing dots dropped. The user allow file still lifts no `email`.

Dropped: `<login>@<ip>`, a `<package>@<version>`, and a name under a domain that begins with two
numeric labels. What still reads such a line: the `word` class, for which the login is a hit when
it is the machine's user name or a never-file line; and a never-file line may hold the whole
`<login>@<ip>` text, since a literal is matched between two non-word characters whatever it holds.
A GitHub noreply address of somebody not listed is still a hit: its user part names a login.

## 2. Host (`HOST` 173; the loop at 334 to 342)

A token is a maximal run of letters, digits, `_` and `-` that holds a hyphen; each token is judged
once. Its parts are the pieces between its hyphens. A marker is a part equal, in any case, to
`desktop`, `laptop` or `win`. The tests, in order:

- Placeholder. A two-part token whose part other than the marker is one character, repeated or
  not, passes every test below: the marker and seven `X`, eight `N`, eleven zeros.
- (g) Generated, wherever it sits in the token. A part that is a marker (read after its last
  `_`) and the part right after it (read up to its first `_`), that part letters and digits only,
  seven of them after `desktop`, eight after `laptop`, eleven after `win`, holding a digit or no
  lower-case letter, and not one character repeated. A hit, whatever parts come before or after.
  So `win-probability` passes (eleven lower-case letters), and the marker before a seven-letter
  word such as `version` passes in lower case, alone or inside a longer token.
- (n) Named. Exactly two parts; one is `desktop` in any case; the other holds an upper-case
  letter. A hit: `<Word>-Desktop`, the same in capitals, `Desktop-<Word>`.
- (l) After a login. Two or more parts, one of them `desktop` in any case, and the character
  before the token is `@` with a letter, digit, `.`, `_` or `-` before that. A hit, in any case
  and whatever follows the token (a dot and a domain included): the name a system installer builds
  as `<login>-desktop`, a hand-named machine in three parts. An `@` with nothing of a login before
  it (a decorator, a placeholder that ends `>`) is not this.

`laptop` and `win` take test (g) only. The hit's match is the token, never the login. Compared
with before: for `desktop` every hit of (g), (n) and (l) was a hit already, so these tests only
narrow; for `laptop` and `win` test (g) is new and can raise a hit in a tree that never had one.

## 3. Generic names (`scanSetup` 236; the home loops at 320 to 332)

The list, lower case, compared without regard to case: `root`, `admin`, `administrator`, `user`,
`username`, `guest`, `test`, `dev`, `developer`, `build`, `ci`, `runner`, `runneradmin`, `agent`,
`deploy`, `ubuntu`, `debian`, `vagrant`, `docker`, `node`, `ec2-user`, `codespace`, `vscode`,
`localhost`, `shared`, `you`, `me`, `pi`, `azureuser`, `opc`, `centos`, `fedora`, `alpine`,
`cloud-user`.

Where it applies, and nowhere else (not to `email`, not to a login of section 2):

- A home segment in the drive, root and WSL spellings that equals a listed name passes, as a
  system profile does (`PROFILE` 171). A longer segment that only starts with one is a hit.
- In the slug spellings (`HOME_SLUG` 170) the segment ends at the first hyphen, so the test reads
  the text from the segment's start: a listed name followed by `-` passes, as `PROFILE_SLUG` 172
  reads its profiles. The two listed names that hold a hyphen pass this way. Its cost is stated in
  the record: a home whose name starts with a listed name and a hyphen passes in the slug spelling
  and is a hit in every other.
- A literal read from the machine (the user name, 243; the host name, 246) that is on the list is
  not scanned for. Notice: `<source> is a generic name and is not scanned for; to scan for it, add
  it to ~/.claude/privacy-never.txt`, `<source>` being `the OS user name` or `the host name`;
  the notice never prints the name.

The order in `scanSetup`, for each literal (user name, host name, the owner's never lines, the
clone's never lines):

1. Empty: skipped.
2. Read from the machine and on the list: the notice, skipped, and not recorded as seen.
3. Already seen: skipped. Otherwise recorded as seen.
4. Shorter than 3 characters: skipped with today's notice, unless it is a never-file line that is
   on the list.
5. Otherwise it becomes a pattern of the `word` class.

A word a never file holds (including one equal to a machine literal already seen) is lifted by
neither `privacy.allow` nor the user allow file, whatever their entries; a machine literal's word
is lifted as before. Step 2 before step 3 is what makes a never-file line win over the list: with a user named `dev` and `dev` in a
never file, the word is scanned for. Step 4's exception is the valve for `ci`, `me` and `pi`: the
notice tells the owner to add the name to the never file, so that has to work. A never-file line
of two letters that is not on the list is skipped as before.

## 4. Lift keys (`push` 285; the call at 342)

The `host` call passes no key, so the key is the match: the whole token, lower-cased by `liftKey`
(198). `privacy.allow` and the user allow file both read it. A cut-form entry (the word without
its marker) lifts nothing; no notice says so, since most such hits no longer occur.

## 5. `--message <file>` (`trailerBlock` 405, `siblingToken` 398, `scanText` 683, `parseArgs` 702)

```
node .claude/hooks/privacy-scan.js --message <file> [--json]
```

The file is read as one commit message: its lines (a byte-order mark and a final empty line
dropped, `\r` stripped, as `--text` does), trailing empty lines not counted when the trailer block
is looked for, as the log reader drops them. Each line is scanned as `--text` scans it, with two
differences: a line of the trailer block is given `trailer`, so the one `Claude-Session:` line
that a pushed message may carry passes; and a line is given `exempt` from `siblingToken`, so a
clone literal passes on the name token of a sibling line. `where` is `<file>:<n>`, the last line
counts `lines`, exit codes and `--json` are `--text`'s, and the never file of the clone is the
current directory's. With `--text`, `--list`, `--pre-push`, a ref, `--remote` or `--no-remote` it
is a usage error (exit 2). The usage line and the header comment say: for a commit message file;
a tracked file, or text for `gh`, takes `--text`. Git's comment lines are not stripped: the file
is scanned as written.

## 6. Identity (`personHits` 363; rule 20's advice in `git-guard.js`)

`personHits` does not change, and the cases that pin it (`PV05`, `PV06`, `PV06a` to `PV06c`) keep
their verdicts. No hook reads `user.name` or `user.email` as a pass.

Rule 20's advice gains one sentence, used when every hit is an author, committer or tagger field
(a hit `personHits` made; its `where` ends in ` author`, ` committer` or ` tagger`): the hits
sentence's list (`<n> hits...: <where> (<class>: <match>); ...`) stays, and in place of its fix:
`Every hit is an author, committer or
tagger of what this push sends (<name> <email>; ...), not listed in the pushed repository's
privacy.identities; nothing in the files or messages is flagged. Ask the user whether this
identity may publish here. On yes, the main session adds it to privacy.identities in
.claude/hooks/policy.json, commits that edit, and the push is run again; no agent, brief or hook
grant edits the list. On no, the commits are re-authored first. ADR 0018.` Up to three distinct
identities are named, each as its commit holds it. With one hit anywhere else, the hits sentence
and its fix are used as before. The prefix is unchanged.

## 7. The scan's line in the deny log

The file is the guard's (`denyLogFile` in `git-guard.js`: the file `HOOK_DENY_LOG` names, else
`<home>/.claude/git-guard-denials.jsonl` with the home read as `ownerList` reads it; with neither,
nothing is written). The scan resolves it by the same rule; whether the two scripts share the
function is the coder's choice, provided the guard's own log does not depend on the scan loading.

- Written only when the script runs as a CLI (`require.main === module`), after the output, in a
  `try` of its own: a failed write changes no output and no exit code.
- On a run that exits 1 or 2 in the default form, `--pre-push`, `--text` or `--message`. Not on a
  clean run, not for `--list`, not for arguments that could not be read, not for a crash.
- Exactly these fields: `t` (ISO 8601, UTC), `hook` (`privacy-scan`), `mode` (`push`, `pre-push`,
  `text` or `message`), `test` (`hits` or `error`), and with `hits`, `classes` (a count per
  class). Never a match, a `where`, a file name, a remote or the error's reason: each can carry
  what the scan exists to keep in. The proposal's `repository` field is not written, for the
  same reason the guard's lines hold no path.
- `git-guard.js --denials` counts such a line under `privacy-scan <mode> <test>` and prints its
  classes; `--json` and `--prune` treat it as any line.

## 8. Cases (written into the harness before the hook changes)

Scan cases join group `PV` from the next free number, most through `--text`; the sentence joins
`GW`, the log lines `GL`. Each case's comment names its item. Samples are built from pieces.

Email, pass: `<login>@<ip>`; a domain of two numeric labels and then names; a
`<package>@<version>`; a diff marker before a decorator; a one-letter last label; a last label
that holds a digit; `noreply` and `no-reply` at an ordinary domain; a subdomain of an `example`
domain; `.example`, `.test`, `.localhost`. Email, hit: a patch line's `+` before an address (the
match without the `+`); an address under an `xn--` top-level name; a domain with one numeric
label; an address followed by `_`, by `-`, and by `_` and a letter (must hold: the patched copy
passed all three); an address followed by `--` and a word, by `-` and a word, and by a dot and a
number (must hold: the first build passed all three); an unlisted GitHub noreply address. Word, hit: `<login>@<ip>` with the login in
a never file; the whole pair as a never-file line.

Host, hit: each generated shape with a digit, in upper and in lower case; each with no digit in
capitals; a capitalised name before and after the marker; after a login, a lower-case two-part
token, a three-part token, and one followed by a dot and a label; a generated shape inside a
longer token, with a part before it, a part after it, or `_` and a word after it (must hold: the
first build passed all five). Host, pass: the marker before
a seven-letter lower-case word, alone and inside a longer token; a lower-case two-part name that follows no login; a three-part
compound; a date-led slug; `win-probability`; `laptop` before eight lower-case letters; each
marker before one character repeated (must hold: the patched copy flagged seven `X`), and the
same after a login; a token after an `@` that follows no login. `PV13` keeps its verdict. Lifts:
the whole token in `privacy.allow` and in the user allow file lifts; the cut form lifts nothing.

Generic names. Home, pass: a listed name in each spelling, any case; the slug of each listed name
that holds a hyphen (must hold: the patched copy still flagged the slug spelling); a `user` home
with `privacy.allow` set to `[]`. Home, hit: a segment that only starts with a listed name, in a
path spelling. Machine literals, run in a child process that replaces `os.userInfo` and
`os.hostname` before requiring the module (the scan gains no environment seam for this: a seam
that renames the machine would switch the class off): a listed user name is skipped with the
notice; the same with that name in the owner's never file is a hit on the whole word, and in the
clone's never file too (must hold: the patched copy exited clean); a two-letter listed name in a
never file is a hit (must hold); a never-file line holding `user` under the base default
`privacy.allow`, beside the same line in the user allow file, and a never-file line equal to the
machine's unlisted user name beside the same in the user allow file are hits (must hold: the first
build lifted them); a two-letter line not on the list is skipped with today's
notice; a listed host name is skipped. `PV12` prints its `SKIP` line when the machine's user name
is on the list, as it does for a short one.

Message mode: a message whose last paragraph is the trailer block with one session link exits 0,
and the same file with `--text` exits 1; a link in the body, and a trailer line after prose in one
paragraph, are hits; empty lines after the trailer block change nothing; a sibling line with a
clone literal passes; `--json` prints the object; each excluded combination exits 2.

Identity: `PV05` and `PV06` to `PV06c` unchanged. `GW`: a push whose only hits are the author and
committer gets the fields sentence with the identity named; one more hit in a file gets the hits
sentence.

Log, `GL`: a CLI run with hits appends one line with section 7's fields and no other; a clean run
and `--list` append none; an error run appends `error` with no reason; an unwritable path changes
no exit code; a guard deny on a scan hit appends the guard's line alone; `--denials` counts the
scan's line under its own key; with `HOOK_DENY_LOG` unset and the home redirected, the line is
under that home, and the harness's own runs leave the real file untouched.

Moved: none expected. An existing case that the new tests read differently is reported to the
coordinator with its reason, never adjusted to pass.

## 9. The build

1. Tester: section 8's cases in `.claude/hooks/test-hooks.js`. They fail on the hook as it stands;
   the report lists which.
2. Coder: `.claude/hooks/privacy-scan.js` (sections 1 to 5 and 7, the usage line and header
   comment) and `.claude/hooks/git-guard.js` (section 6's sentence; the reader of section 7). In
   the same commit: [the scan's spec](0018-privacy-scan.md), section 2 (the lift paragraph; the
   `email`, `home`, `host` and `word` rows), section 3 (the mode; the log line), section 4 (the
   sentence), section 5 (the CLI row) and section 6 (the cases, by id); and
   [the hook specs](0002-hook-specs.md), row 20 and the deny log paragraph.
3. Tester: one line of the `commit` skill, at the step that writes a message to a file (the file
   is checked with `--message`, never `--text`); `privacy.identities` added where the `brief` and
   `carry-back` skills and the `reviewer` and `pusher` agents name the owner's lists (the
   reviewer's blocking item included). The agreement's `git.md` is edited with this record.
4. The whole harness, then the base's other checks; one commit, one review, the push.

Verify: `node .claude/hooks/test-hooks.js` passes with the new ids in its groups line; `node
.claude/hooks/privacy-scan.js` exits 0 at HEAD; each must-hold case of section 8 fails when its
fix is reverted (the tester's report shows it for each).
