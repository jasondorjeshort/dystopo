# 0018, sibling: the privacy scan contract and harness group

[length: its length is the exact contract, messages and harness cases a pass needs]

Companion to [ADR 0018](0018-personal-data-never-leaves-the-machine.md). Sections 1 to 5 are the
contract a coder builds from; section 6 the harness group; section 7 points to the build's briefs
and migration. No value that would itself be a hit appears here: every example is a
placeholder with `<seg>`, `<login>` or `<name>`.

## 1. What the scan reads

Inputs: a repository directory, a list of local refs or shas, a remote name or none, for
`--pre-push` git's remote shas and URL, the policy. The refs and remote come from the caller:
rule 20 and `--pre-push` compute them, the CLI takes them.

Refs a push sends (ported from the downstream guard's `pushSources`, unchanged in meaning): each
refspec's source (`HEAD` as itself; a glob such as `refs/tags/*` as every ref it matches, a bare
glob under `refs/heads/`; a deletion sends nothing); with no refspec, every ref when
`remote.<r>.mirror` is true, else `remote.<r>.push`, else `push.default` (`matching`: each local
branch the remote has, by `ls-remote` at its push URLs; `nothing`: none; `current`, `simple`, `upstream` or unset: `HEAD`); every
local branch for `--all` or `--branches`; every tag for `--tags` or `--follow-tags`. The remote as
git picks it: the command line's, `--repo`, `branch.<b>.pushRemote`, `remote.pushDefault`,
`branch.<b>.remote`, `origin`, each key by its last value (`git config --get`: a key set in the
global config and again in the repository's has the repository's value); a URL or path is "no
remote"; a name that is not a configured remote is an error. The repository and config an invocation acts on (`-C`, `--git-dir`, `--work-tree`,
`-c`, `--config-env`, `GIT_DIR`, `GIT_WORK_TREE`, `GIT_CONFIG_COUNT`/`_KEY_n`/`_VALUE_n`, prefixed
or exported earlier in the line) are honoured; a value the shell reader cannot see is an error.

Range: `git rev-list <refs> --not <held>`, where `<held>` is only what a remote itself confirms
it holds, never a local remote-tracking ref (amended 2026-10-19: a remote replaced by an empty
repository leaves its old `origin/main` behind, and trusting it let a whole old history out
unscanned). The target: for `--pre-push`, each remote sha git sends that is not all zeros plus
every sha `git ls-remote <remote-url>` lists (git's URL; without it a new branch would rescan the
whole history); otherwise every sha `git ls-remote` lists at each of the target's push URLs
(`git remote get-url --push --all`), only those all of them hold when there are several. The
base: every sha `git ls-remote hatchery` lists, when a remote named `hatchery` is configured and
is not the target (the base's history). A target that cannot be asked is an error for the guard
and the CLI; for `--pre-push` its `ls-remote` term is dropped with a notice and git's remote shas
alone bound it (an owner whose push asked for a typed credential is not blocked); a `hatchery`
that cannot be asked bounds nothing, with a notice. Each fallback only widens the scan. `ls-remote`
runs with `GIT_TERMINAL_PROMPT=0` and `GCM_INTERACTIVE=never`, once per URL per run. Only shas the
repository has bound the range; when a remote's branch or tag tips are missing here, a notice
says `<n> tips of <remote> are not here; fetch it to bound the range`. An annotated tag whose
object a remote holds is not scanned. No other remote is trusted: a commit on a private backup
remote is not published. With "no remote" outside `--pre-push` the target term is dropped and a
notice says the range is bounded only by the base. A commit is scanned once per run however many
refs reach it. A URL in a notice or reason shows no userinfo (up to the last `@` before the host).

Per commit, one `git log -p -U0 --cc --no-renames --format=<sentinel>%n%H%n%an%n%ae%n%cn%n%ce%n%B`
over the range (the coder picks a sentinel no message can contain, such as a NUL-prefixed line),
never one `git show` per commit. From it, in this order: author name and email, committer name and
email, the message, added lines (the `+` lines of each hunk; for a merge, `--cc` gives the lines
added against every parent), added file names (the path after `--- /dev/null`). Per annotated tag
among the refs whose tag object no remote confirmed holding (`<held>` above): `git for-each-ref`
for its message, tagger name and email. Each git call has a timeout of 20 s and a 512 MiB buffer; a failure is an error,
never a pass.

## 2. Classes, patterns, exemptions

Matching is per line of text. A hit is `{ class, where, match }`; `where` is `<sha7> message`,
`<sha7> author`, `<sha7> committer`, `<sha7> <path>:<n>` (line number in the new file),
`<sha7> file <path>`, `tag <name> message` or `tag <name> tagger`; with `--text`, `<file>:<n>`.

Lifts, applied after the class's own pass rules. `privacy.allow` (policy, tracked): a hit of any
class whose `match` (the whole matched text, lower-cased, trailing dots dropped; for `home` the
user segment; for `host` the whole token, never the token with its marker cut out, ADR 0036 item 3) equals an entry; the tracked list is for non-personal literals, section 5. The user
allow list `~/.claude/privacy-allow.txt`: the same equality, for `word`, `host` and `home` only;
an entry that would lift another class is ignored with a notice. Both are literal strings,
case-insensitive, never patterns (`*` or `/` in an entry is malformed). The identities file
`~/.claude/privacy-identities.txt` (ADR 0039's contract, section 3) passes only a field, in the
push modes at balanced and broad: one a line pairs with every place the push lands is given to
neither `identity` nor `email`. The fingerprints file `~/.claude/privacy-fingerprints.txt` (ADR
0039's contract, section 5.6), read in every mode and at every level, lifts a `host`, `home` or
`word` hit, after both allow lists, whose key equals one of its lines: `<repoId> <class> <path>
<matchHash>`, the key being the repository's id, the class, the hit's place (section 3, the
judge's form) and the hash of its whole match. A `word` line lifts at broad only, the level the
privacy section comes with; a word a never file holds is lifted by no line, as by neither allow
list; nothing lifts where the repository has no id (a shallow clone, no commit, outside a
repository), and a tracked file whose path is exactly `<message>` or `<text>` has no key.
Malformed lines are skipped and named by number in a notice, as the identities file's are. `~` is
`HOME`, else `USERPROFILE`; a file absent is an empty list; a file that cannot be read is an
error.

| Class | Matches | Passes when |
|---|---|---|
| `email` | `[\w.+-]+@[\w-]+(\.[\w-]+)+`, not preceded by `[\w.+-]`, read as an address only when (ADR 0036 item 1, after the escape rule) with its leading run of `+`, `-` and `.` taken off it does not start with `@`, its domain (after the last `@`) does not begin with two numeric labels, and its top-level label (the last, or the one before it when the last is all digits; cut at its first `_` or `-`, unless it starts `xn--`, where only trailing hyphens go) is two or more letters or `xn--` and letters, digits or hyphens; the match shown carries no leading run | the domain, lower-cased, is `example.com`, `example.org`, `example.net` or a subdomain of one, or ends `.invalid`, `.example`, `.test` or `.localhost`; the user part is `noreply` or `no-reply`, any case (ADR 0036); the address is `noreply@anthropic.com` or ends `@noreply.anthropic.com`, or is GitHub's `noreply@github.com` (amended 2026-10-21, ADR 0020); the address is in `privacy.identities` and its domain is `users.noreply.github.com` (anywhere) or the field is author, committer or tagger (an identity's other address is a hit in an added line, and in a message other than its own commit's); in an added line of `.claude/hooks/policy.json`, the file that declares it, a listed identity's address at any domain passes, and in no other file; its user part is `git`, `x-access-token` or `oauth2`; or it directly follows `http://`, `https://`, `ssh://` or `git://` (URL userinfo); in an author, committer or tagger field, at balanced and broad, a line of `~/.claude/privacy-identities.txt` pairs that field's name and address with every URL of the push (test 2(g), section 3 of ADR 0039's contract); in a line of a commit's message, the address of that commit's own author or committer field, in any case, when such a line passed the field or, at every level, the field is a listed identity's (its name and address one entry's pair) (ADR 0039's contract, section 3) |
| `home` | a user segment `[A-Za-z0-9._-]+` in one of: the drive spelling `<d>:[\\/]+Users[\\/]+<seg>` anywhere, any case; the root spellings `/home/<seg>`, `/Users/<seg>`, `/cygdrive/<d>/Users/<seg>`, `/mnt/<d>/Users/<seg>` (and the Git Bash `/<d>/Users/<seg>`) with the path start preceded by line start, whitespace, a quote (`'`, `"`, backtick), `(`, `=`, `:`, `[`, `+`, `/`, `\`, `,` or `>`; the WSL share `\\wsl$\<distro>\home\<seg>` (or `wsl.localhost`, either slash) anywhere; the project-folder slug `<d>--Users-<seg>-` and `-home-<seg>-` (also `-Users-<seg>-`, the macOS slug), preceded by line start, whitespace, a quote (`'`, `"`, backtick), `(`, `=`, `:`, `/`, `\`, `,` or `>`, where the segment ends at the first `-` because `-` is the slug's separator (so `[A-Za-z0-9._]+` there); the slug's trailing `-` is required | the segment starts with `<`, `$`, `%` or `~` (a placeholder); is a Windows system profile (`Public`, `Default`, `Default User`, `All Users`, any case) or exactly `...`; the segment is a name on the scan's generic list (`GENERIC`, ADR 0036 item 4 and its sibling section 3), any case; in a slug spelling, the text from the segment's start is a listed name and a `-`; inside an address that passes in its own commit's message (the paragraph under the table) |
| `host` | a token (a maximal run of letters, digits, `_` and `-` holding a hyphen; its parts the pieces between hyphens) that is (ADR 0036 item 2): a generated Windows name anywhere in the token (a marker part, read after its last `_`, and the part after it, read up to its first `_`: `DESKTOP-` and seven letters or digits, `LAPTOP-` and eight, `WIN-` and eleven, the marker any case, the rest holding a digit or no lower-case letter and not one character repeated); two parts, one `desktop` in any case and the other holding an upper-case letter; or two or more parts, one `desktop` in any case, directly after an `@` that has a letter, digit, `.`, `_` or `-` before it. The match is the token | a two-part token whose part other than the marker (`desktop`, `laptop` or `win`) is one character, repeated or not; inside an address that passes in its own commit's message (the paragraph under the table) |
| `word` | each literal in the never set as a whole word (`\b`, any case): `os.userInfo().username`, `os.hostname()`, and every non-empty, non-`#` line of `~/.claude/privacy-never.txt`, trimmed, then of this clone's `<git-common-dir>/privacy-never.txt` (ADR 0031 section 4) | the user or host name, when on the generic list, is not scanned for, with a notice naming the remedy (a never-file line is always scanned for, and its hits are lifted by neither allow list, ADR 0036 item 4); a literal shorter than 3 characters is skipped with a notice, unless it is a never-file line on the generic list; a literal only this clone's file holds, on the name token of a commit message line matching in full the `Carry-back:`, `Carry-back declined:` or `Base-idea:` grammar (ADR 0031 section 4); inside an address that passes in its own commit's message (the paragraph under the table), never for a never-file line |
| `identity` | an author, committer or tagger whose `name` or `email` (email lower-cased, name exact after trim) is not one entry's pair in `privacy.identities` | the list is empty: class off, one notice on stderr; a committer (never an author or tagger) that is exactly `GitHub` with `noreply@github.com` (amended 2026-10-21, ADR 0020); at balanced and broad, in the push modes, a line of `~/.claude/privacy-identities.txt` pairs the field's name (exact after a trim) and address (any case) with every URL of the push, read as one place each (test 2(g); the file never switches the class on) |
| `session` | a trailer line `^Claude-Session:`; a URL whose host is `claude.ai` or ends `.claude.ai` and whose path has at least one segment | a line of a commit message's trailer block (its last paragraph, not the subject's, every line `Token: value` or a white-space continuation) that is exactly `Claude-Session:` and one `https://claude.ai/` link (amended 2026-10-21, ADR 0020); never elsewhere |
| `transcript` | a line that parses as a JSON object with both `sessionId` and `parentUuid` keys (the Claude Code transcript shape; the coder verifies the key names against one real transcript line and records the check in the commit message) | never |
| `secret` | full key shapes only: `-----BEGIN [A-Z ]*PRIVATE KEY-----`; `AKIA[A-Z0-9]{16}`; `ghp_[A-Za-z0-9]{36}`; `github_pat_[A-Za-z0-9_]{82}`; `sk-ant-[A-Za-z0-9_-]{80,}`; each bounded by non-key characters on both sides; and an added file named `.env` or ending `.pem` or `.key` | never: a bare prefix in prose, a `password=` phrase and the harness's pieced samples do not match, so no file is exempt |

The scan never reads `git config user.email` or `user.name` as an exemption. The `email` class
runs on names and emails of author, committer and tagger too, so a third-party address there is
reported under both `email` and `identity`, unless a line of the identities file pairs that field
with this push, which passes both. A field that passes this way, and at every level a field that
is a listed identity's, also passes its own address in that commit's message, anywhere in it and
whole: inside the address no `word`, `host` or `home` hit is added, a never-file word excepted. The
same address in an added line, a file's name, another commit's message or a tag's message is
judged as before, and so is every address under `--text` and `--message`. Harness fixtures use addresses at
`example.invalid`, and the `PJ` group at an internal domain the `email` class reads.

## 3. The CLI (promised)

```
node .claude/hooks/privacy-scan.js [--remote <name> | --no-remote] [--json | --list] [<ref> ...]
node .claude/hooks/privacy-scan.js --pre-push <remote-name> <remote-url>     # stdin: git's lines
node .claude/hooks/privacy-scan.js --text <file> [--json]
node .claude/hooks/privacy-scan.js --message <file> [--json]     # a commit message file
node .claude/hooks/privacy-scan.js --json --context <n> [--remote <name> | --no-remote] [<ref> ...]
node .claude/hooks/privacy-scan.js --text <file> --json --context <n>
node .claude/hooks/privacy-scan.js --message <file> --json --context <n>
```

`--message` (ADR 0036 item 5) reads the file as one commit message: lines as `--text` reads them,
trailing empty lines not counted when the trailer block is looked for; a trailer-block line passes
the attribution trailer and a sibling line's name token passes a clone literal, as in a pushed
commit; output, `where` and exit codes are `--text`'s. With `--text`, `--list`, `--pre-push`, a
ref, `--remote` or `--no-remote` it is a usage error. A tracked file, or text for `gh`, takes `--text`.

Defaults: refs `HEAD`; remote as git picks it (section 1). `--pre-push` reads git's
`<local ref> <local sha> <remote ref> <remote sha>` lines; for each line whose local sha is not all
zeros it scans the local sha (not the ref name, which may move) and adds the remote sha to the
`--not` list when that is not all zeros, with what `git ls-remote <remote-url>` lists (section 1);
the remote name is `<remote-name>`, "no remote" when it is a URL; `--pre-push` with `--json` is a
usage error (exit 2). `--list` scans nothing: it prints the commits of section 1's range, one
40-character sha per line, oldest first (built by the same range code, so it is exactly what the
scan reads; pusher check 6 takes its commits from it), notices on stderr, no last line; exit 0, or
2 with the `cannot` line; no policy is read; with `--json`, `--pre-push` or `--text` it is a usage
error. `--text` scans a file's lines as added lines under `<file>:<n>` (classes `email`, `home`,
`host`, `word`, `session`, `transcript`, `secret`). Policy through `HOOK_POLICY_FILE` as the hooks
do; a policy that does not load is an error. Its `git.refusals` (no key reads balanced) is the
level the push modes read the identities file at: the default form and `--pre-push` open
`~/.claude/privacy-identities.txt` at balanced and broad, once, with the never and allow files;
at strict, and for `--text`, `--message` and `--list`, it is never opened.

The identities file's notices (stderr, only where it is read, never a line's text, a name or an
address): the numbers of its malformed lines, the first ten and a count of the rest; and, when a
field is still a hit and the file holds a line that is not malformed, the push's URLs as the scan
reads them (`remoteKey`), or that the push has no URL the scan reads. The URLs: `--pre-push`'s
second argument alone, as given; the default form, every line of `git remote get-url --push --all
<remote>`, split at LF or CRLF and never trimmed (a URL git keeps a blank in is unread); none with
`--no-remote`. A URL's text keeps its `.git` (only trailing `/` are dropped), and a URL holding
`::` (a remote helper's address), a segment `.git` alone, or on Windows a directory with no drive
is unread. A line's prefix that ends in `.git` matches that text alone; any other prefix matches
its text and the texts below it.

Output, stdout: one line per hit, `HIT <class> <where>: <match>`; last line
`privacy-scan: <n> hits in <c> commits` or `privacy-scan: clean, <c> commits` (`<c> lines` with
`--text`). Notices on stderr, prefixed `privacy-scan:`. Exit 0 clean, 1 hits, 2 cannot compute,
with `privacy-scan: cannot <reason>` on stderr and no last line. `--json` prints one object:
`{ "commits": <c>, "hits": [{ "class", "where", "match", "commit": "<sha40>|null" }], "error":
null | "<reason>" }`, same exit codes. From a terminal, exit 2 is read by hand: the `cannot` line
names the repository state to fix (a commit on the branch, a configured remote, a readable
never, allow, identities or fingerprints file: `cannot read ~/.claude/privacy-identities.txt
(<code>)`, `cannot read ~/.claude/privacy-fingerprints.txt (<code>)`).

The judge's form (ADR 0039's contract, sections 5 and 5.1), `--json --context <n>`, `<n>` a whole
number from 0 to 10; `--context` without `--json`, with `--list` or with `--pre-push`, or another
`<n>`, is a usage error. The object gains `repoId`: of the root commits of `HEAD` (`git rev-list
--max-parents=0`), the one with the earliest committer date, the smallest sha among equals; null in
a shallow clone, with no commit, outside a repository, or when git fails, and found only when
something needs it; 40 hex digits, or 64 in a SHA-256 repository. Each hit gains `path`, `line` and `field` (its place: an added line's path and
number; an added file's path; `<message>` and the line's number in a commit's or tag's message and
under `--message`; a `--text` file's path from the top level, with `/`, when it lies inside the
repository the scan runs in, else `<text>`, and the line's number; a field `author`, `committer`
or `tagger`, its path and line null); `person` (a field's hit, `<Name> <<email>>`; else null);
`matchHash` (the first 16 hex digits of the SHA-256 of the whole match, before the 80-character
clip; null for a `secret`); `judged` (the name of the first file by name in
`~/.claude/git-guard-verdicts/` holding a hit with the same key: the repository's id, the class,
the field or else the path, the `matchHash`; else null); `withheld` (below); and `context` (for an `email`, `host`,
`home` or `word` hit in a line, `{ line, before, after }`: up to `<n>` added lines of the same file
and commit on each side, or of the `--text` file, none for a message line; each text clipped to
240 characters, the hit's own line to the 240 that hold the match, every secret shape cut to its
first eight characters; else null). A hit that would have a context and stands in a secret source
has `context` null and `withheld` `"secret"`, and no line of that source is printed; every other
hit has `withheld` null. A source is the added lines of one path over the whole range, one
commit's or tag's message, a `--text` file or the `--message` file; it is secret by name (a path,
or a `--text` file's own name, the `secret` class names: `.env`, `*.pem`, `*.key`; a message has
none) or when any line of it the scan read holds a secret shape, lifted or not (ADR 0039's
contract, 5.1). A verdict file that cannot be read, parsed or shape-checked
marks nothing and gets one notice by its name; a verdicts directory that itself cannot be read gets
one notice and marks nothing. Without `--context` the object is as above, byte for
byte, and no verdict file is read. `HIT` lines, the last line and exit codes do not change.

Deny log (ADR 0036 item 7): run as a CLI, a run in the default form, `--pre-push`, `--text` or
`--message` that exits 1 or 2 appends one JSON line to the guard's deny log (the file
`HOOK_DENY_LOG` names, else `<home>/.claude/git-guard-denials.jsonl`): `t`, `hook`
(`privacy-scan`), `mode` (`push`, `pre-push`, `text`, `message`), `test` (`hits` or `error`) and,
with `hits`, `classes` (a count of hits per class); never a match, a `where`, a path, a remote or
a reason. Not for a clean run, `--list`, unreadable arguments or a crash; rule 20's use of the
module appends none. The write sits in a try: a failure changes no output and no exit code.

## 4. Rule 20 and the pre-push hook

Rule 20, row for the hook specs table: tried right after rule 3: `push` or `send-pack` from any
caller, the main session and `--dry-run` included, when something else on its line can change what
it sends ([ADR 0035](0035-guard-refuses-what-runs-git.md) items 3, 4), or when `privacy-scan`
reports a hit or an error for what it sends, with the repository and config of the invocation; an
opaque push is left to rule 19. The require of `./privacy-scan.js` and the scan sit in one try
inside the test: any throw is this rule's deny, nothing else affected. Prefix `personal data in the
outgoing commits`; an error or throw, `cannot scan the outgoing commits`. Advice sentences:

- Shared line: `The push shares its line with <the other command>, which can change what the push
  sends (<why>); the scan reads only commits that exist when it runs. Run the push on a line of its own.`
- Hits: `<n> hits, the first three: <where> (<class>: <match>); ... Fix: write ~, <repo>, a role
  or a placeholder and fold the edit into the unpushed commit (amend, or reset --soft and one new
  commit). A false positive is the owner's: ask the user, then an entry in privacy.allow (a
  non-personal literal) or ~/.claude/privacy-allow.txt (the owner's own value), from the main
  session. Nothing in a brief lifts this. ADR 0018.`
- Fields only (ADR 0036 item 6), when every hit is an author, committer or tagger field (as the
  scan marks it, never told by its `where`): the hits sentence's list (`<n> hits, the first three: ...`) stays, and in place of its
  fix: `Every hit is an author, committer or tagger of what this
  push sends (<name> <email>; ...), not listed in the pushed repository's privacy.identities;
  nothing in the files or messages is flagged. Ask the user whether this identity may publish
  here. On yes, the main session adds it to privacy.identities in .claude/hooks/policy.json,
  commits that edit, and the push is run again; no agent, brief or hook grant edits the list. On
  no, the commits are re-authored first. ADR 0018.` Up to three distinct identities are named.
  That is the sentence at strict, where the pushed repository's level (`git.refusals`) reads no
  identities file. At balanced and broad (broad reads as balanced until the judge's route, ADR
  0039 passes P8 and P9) it says neither the pushed repository's `privacy.identities` nor a line of
  `~/.claude/privacy-identities.txt` lists them for this push; gives the push's URLs as the scan
  reads them, or says the push has no place the scan reads and offers no line (when the cause is
  a push line that is not plain, it says so, that an identity the file pairs is pushed from a
  plain line, and gives that form, naming no value from the line); asks the user, and on yes
  gives both answers: for this remote alone the main session writes the line
  `<prefix> <Name> <email>` in the file, the prefix being that text or a parent of it, or for
  every remote it adds the identity to `privacy.identities`; names malformed lines by number; and
  ends as above, for either list.
- Error or throw: `The scan could not read what this push sends (<reason>); no push leaves
  without it. Run node .claude/hooks/privacy-scan.js by hand and read its cannot line; fix the
  repository state (a commit on the branch, a configured remote, a readable never, allow or
  identities file) or ask the user. ADR 0018.`

The scan result is cached per (repository, refs, remote, level, pairs-nothing) within one guard
run. Rule 20 hands the scan the pushed repository's level and one mark, that the push pairs
nothing: set for a `send-pack` and for a push whose line is not plain (ADR 0039's contract,
section 3, "A plain line": a line is plain only in the closed form `[cd <dir> &&] [git <globals>
fetch <words> &&] git <globals> push <words>`. Its text holds only ASCII letters, digits, blanks,
`_ - . / : =`, `&&` (one for each command but the last) and in PowerShell `\`, and there no word
starting with one `-` holds a `.`; its commands, as the guard's parser lists them, are at most one
directory change, at most one fetch test 2(b) accepted, and the push, in that order, each at the
top level, unredirected and joined by `&&`; the git commands' word is exactly `git` or `git.exe`
with one reading, no global option but `-C`, `--git-dir`, `--work-tree` (each a path passing
2(d)'s path test) and `--no-pager`, and the push has no option that is or abbreviates
`--receive-pack` or `--exec`. Every other line is not plain). A `send-pack`, a push
with no named remote and a push whose line is not plain pair nothing. The CLI has no line and
never sets the mark: it reads the environment it is started in as the session's.

Amended 2026-11-18, 2026-12-06: a push in another repository with its own policy file is scanned
under that file's privacy section alone (defaults plus its keys); rule 20's row in [the hook specs](0002-hook-specs.md).

`.claude/hooks/git/pre-push`: POSIX sh, executable bit set in git (`git update-index
--chmod=+x`); LF endings come from the existing `.gitattributes` (`* text=auto eol=lf`), no new
line there:

```
#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
top=$(git rev-parse --show-toplevel) || exit 2
exec node "$top/.claude/hooks/privacy-scan.js" --pre-push "$1" "$2"
```

Node absent: the hook fails and the push is refused, as decant step 1 already requires Node.
Policy: `git.hooksPath` in Hatchery's own `policy.json` becomes `.claude/hooks/git`; the base
default stays `null`. Per clone, once and in this order: the policy key, then `git config
core.hooksPath .claude/hooks/git` (decant and adopt after their policy step; existing clones by
the coordinator). Adopt first looks: `git config --get core.hooksPath` printing anything, or a file
under `.git/hooks/` not ending `.sample`, means the project already has hooks; adopt stops and
asks the owner to chain (the owner's hook runs ours, or ours is listed in theirs) or to decline
the pre-push hook (`git.hooksPath` stays `null`, the config line is skipped, the ADR 0018 pre-push
layer is the pusher's check 5 alone, written into the adoption ADR). Adopt never overwrites a hook.

## 5. Surfaces added (rows for ADR 0013's table, by this record)

| Surface | Carried by | Readers | Record |
|---|---|---|---|
| `privacy.allow`: literal strings, case-insensitive, default `["user"]`, lifts any class; non-personal literals only, owner-edited from the main session; never patterns (a `*` or `/` in an entry is malformed) | `policy.json` | `privacy-scan.js`, rule 20, pusher check 5, the reviewer's item | section 2 |
| `privacy.identities`: `[{ "name": <non-empty string>, "email": <string with one @> }]`, default `[]`; the first entry is the repository identity decant and adopt set; a `users.noreply.github.com` address is recommended | `policy.json` | the scan; decant and adopt | ADR 0018 item 4 |
| The never list: `~/.claude/privacy-never.txt`, one literal per line, `#` comments, absent is empty | the owner's file | the scan | section 2, class `word` |
| The never file of a clone: `<git-common-dir>/privacy-never.txt` of the repository scanned, same format, unreadable is exit 2; its literals alone pass on the name token of a full-grammar `Carry-back:`, `Carry-back declined:` or `Base-idea:` line, any line of the commit message, subject included | the owner's file | the scan | ADR 0031 section 4 (amended 2026-12-05, additive) |
| The user allow list: `~/.claude/privacy-allow.txt`, same format; lifts `word`, `host`, `home` | the owner's file | the scan | section 2, lifts |
| The identities file: `~/.claude/privacy-identities.txt`, UTF-8, one `<prefix> <Name> <email>` line each (`#` comments, blank lines skipped, line numbers kept), the prefix written as the scan writes a place; absent is no lines, unreadable is exit 2; written by hand by the owner from the main session (and, from ADR 0039 P8, appended by `--allow` at broad) | the owner's file | the scan's push modes at balanced and broad; rule 20 | ADR 0039's contract, section 3 |
| The fingerprints file: `~/.claude/privacy-fingerprints.txt`, UTF-8, one `<repoId> <class> <path> <matchHash>` line each (one blank between; the class `host`, `home` or `word`; the id 40 or 64 hex digits, the hash 16; `#` comments, blank lines skipped, line numbers kept), this machine's; absent is no lines, unreadable is exit 2; written by `--allow` from ADR 0039 P8b | the owner's file | the scan, every mode and level; rule 20 | ADR 0039's contract, section 5.6 |
| The verdicts directory: `~/.claude/git-guard-verdicts/`, one JSON file per judged run in ADR 0039's contract 4.4 shape, never tracked; a file that cannot be read, parsed or shape-checked marks nothing | the judge's files | the judge's form (`judged`); from P8b `--allow` and the tripwire | ADR 0039's contract, sections 4.4 and 5.3 |
| The scan CLI: flags (`--message <file>` added by ADR 0036 item 5; `--context <n>` by ADR 0039 P8a), `HIT` lines, the last line, exit codes, the `--json` object and the judge's form (`--json --context <n>`) | `.claude/hooks/privacy-scan.js` | pusher check 5, `pre-push`, the `commit` skill's message check, the judge, a project reproducing a refusal | section 3 |
| The pre-push hook path `.claude/hooks/git/pre-push` and the `core.hooksPath` value `.claude/hooks/git` | the hook file; each clone's config | git; rule 14 through `git.hooksPath` | section 4 |

Not promised: the wording of notices and advice; hit ordering; harness case ids.

## 6. Harness group `PV` (in `test-hooks.js`, scratch repositories only)

Sample data is built from pieces so no line of the harness matches the scan that runs on the push
carrying it; fixture addresses are at `example.invalid`. Each case: a scratch repository with a
bare `origin`, one pushed base commit, then outgoing commits; `HOOK_POLICY_FILE` a scratch policy
with `privacy.identities` holding the scratch identity and `privacy.allow` as the case needs;
`HOME` pointed at a scratch dir (the never and user allow files).
Cases: PV01 a home path in an added line, three slash spellings, each denied; PV02 the slug
spelling `<d>--Users-<seg>-` preceded by a double quote, denied; PV03 a placeholder segment
(`<name>`, `$USER`, `~`, `Public`), allowed; PV04 an email at a placeholder domain, allowed, and
one at another domain, denied; PV05 the repository `user.email` set to an address not in
`privacy.identities`: the commit is denied under `identity` and `email` (the ruled-out exemption);
PV06 `privacy.identities` empty: PV05's repository passes with the notice; PV07 a hit in the
second of three outgoing commits, removed by the third: denied (the net-diff defect); PV08 a hit
in a commit already on a second remote named `hatchery`: allowed; PV09 a `Claude-Session:` trailer
whose value is not a `claude.ai` link: denied; PV10 a `claude.ai` URL with a path in an added line: denied, the bare host
allowed; PV11 the never file holding a word that an added line carries as a whole word: denied,
as part of a longer word: allowed; PV12 the OS user name of the running process as a bare word in
a message: denied, and in the user allow file: allowed; PV13 a `DESKTOP-<word>` marker: denied;
PV14 an annotated tag whose message carries an email: denied on `git push origin v1`; PV15 a
`.env` file added: denied under `secret`; PV16 a transcript-shaped JSON line: denied; PV17 `git
push --dry-run`: denied like a push; PV18 a push from the main session (no `agent_type`): denied;
PV19 a remote that is not configured: denied with the error sentence; PV20 the CLI with `--json`
on PV07's repository: exit 1, `commits` 3, one hit with its `commit` sha; PV21 `--text` on a
scratch file with two classes: exit 1, two `HIT` lines with `<file>:<n>`; PV22 the `pre-push`
script on PV01's repository with git's stdin lines: exit 1; on a clean one: exit 0; PV23
`privacy.allow` holding a glob, and `privacy.identities` missing `email`: both malformed policies
(the guard denies every git command, as for any malformed policy).
Added after the review: PV24 the slug `-home-<seg>-` preceded by whitespace, and `-Users-<seg>-`
at line start: each denied; PV25 negatives: `--home-dir=<seg>-x`, a letter before `<d>--Users-`,
and a sentence quoting the form with a literal `<seg>`: allowed; PV26 a hit in a commit on a
third remote (`backup`, neither the target nor `hatchery`): denied; PV27 `git add -A && git
commit -m <m> && git push` on a clean repository: denied with the shared-line sentence, and `git
push` alone on the next line: allowed; PV28 a listed identity's address at a non-noreply domain
in an added line: denied under `email`; the same address as committer: allowed; a listed
`users.noreply.github.com` address in an added line: allowed; PV29 the user allow file holding an
`email` literal: no lift (denied) and a notice; the tracked `privacy.allow` holding the same
literal: allowed; PV30 the never file replaced by a directory: `git push` denied with the error
sentence naming the file, `git status` on the same repository allowed (the lazy require and the
try); PV31 a full `AKIA` shape: denied; a bare `AKIA` prefix in prose and a `token = "<text>"`
phrase: allowed; PV32 `--pre-push` with a remote sha that is not all zeros: a hit at that commit
passes, a hit in the commit after it is denied. Added 2026-10-19 (the range asks the remote):
PV38 origin pointed at a fresh empty bare repository with the old `origin/main` kept: the guard,
the CLI and `--pre-push` each scan every commit; PV39 an up-to-date remote holding a hit: only the
new commit is scanned, by the guard, the CLI, and `--pre-push` for an update and for a new branch;
PV40 an unreachable remote: the guard denies with the error sentence, the CLI exits 2,
`--pre-push` scans every commit (exit 0 on a clean repository) with the notice; PV41a `hatchery`
replaced by an empty repository: its stale `hatchery/main` bounds nothing, the guard denies;
PV41b the CLI with `hatchery` unreachable: exit 1 on the hit, the notice on stderr; PV42 `--list`
prints PV38's every commit and PV39's new commit only, matching the scan's count; PV43
`push.default=matching` and a branch the remote has but no local tracking ref names: that
branch is sent and its hit denied; PV44 a remote tip not fetched here: the notice; PV45 a URL
whose password holds an `@` loses its userinfo. Added 2026-10-21 (ADR 0020): PV46 the trailer,
allowed in the trailer block, denied in an added line, a middle paragraph, after prose, as the
subject, with text after the link; PV47 GitHub's web committer allowed, as author or tagger
denied, its address in text allowed. Added 2026-12-07 (ADR 0036, its sibling section 8): PV50
email shapes that pass; PV51 email shapes still hit, and the login of `<login>@<ip>` as a word;
PV52 host hits; PV53 host passes; PV54 the whole-token lift; PV55 generic home segments; PV56 the
machine literals and never-file lines against the list; PV57 `--message`; PV58 identity with an
empty list; GW18 and GW19 rule 20's fields sentence; GL20 to GL29 the scan's deny-log line. One case in the guard's parse group:
a line whose only `git` is an argument path ending `/git` (`cat <dir>/git`) is not a git
invocation.
Group `F` runs unchanged: F1 covers the new script's own requires; the guard's lazy require is
exercised by every PV case.

Group `PJ` (ADR 0039 P7; its contract's section 9, "Section 3"), under a scratch home with bare
remotes at local directories: `remoteKey` and `identityLines` in-process, the file's lines and
notices, prefixes that pass and that do not, two push URLs, `insteadOf`, an unread URL, a `.git`
kept (a sibling directory's line pairs nothing), a URL untrimmed, a remote helper's address, the
CLI's own environment, `--pre-push`, the file unreadable, the modes that never open it, `--json`
unchanged. Rule 20's side is in `GO` (plain lines and lines that are not, the remote git picks),
its pass line in `GL`, the fields sentence by level in GW18a and GW18b. ADR 0039 P8a (its
contract's section 9, "Section 3, the message" and the P8a items of "Sections 4 and 5"): PJ26 to
PJ28 a paired field's address in that commit's message (passing, still hitting, `--json`
unchanged; PJ17k changed in place), PJ30 to PJ39 the judge's form (places, hashes, context,
`repoId`, usage errors), PJ40 to PJ45 the fingerprints file, PJ46 to PJ48 `judged`; rule 20's side
of both in `GO`, the trailer push's pass line in GL49. ADR 0039 P8b, its amendments to P8a (the
contract's section 9, "Section 3, the message, whole and listed" and the P8b items "what a context
never holds" and "the id's two lengths"): PJ27l (now passing) and PJ35a (now withheld) changed in
place, PJ49 the id's 40 and 64 hex digits, PJ80 and PJ81 the address whole in its commit's message,
PJ82 to PJ84 a listed identity's address there at every level (`paired` 0, `--json` unchanged),
PJ85 to PJ89 what a context never holds (by name, by shape, lifted, across the range, messages, the
text modes, the key on every hit); rule 20's listed push by level in `GO`, and GL55 no
`paired-identity` line for it. A case that needs this machine's user name skips where it is
generic, shorter than three characters or no address's user part; one that needs a SHA-256
repository skips where git cannot make one.

## 7. The build's briefs and migration

The briefs and migration of the October 2026 build are cut from here; git has them.
