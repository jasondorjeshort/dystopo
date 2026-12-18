# 0039 contract: the tests, the files, the judge, the texts, the build

Companion to [ADR 0039](0039-refusals-have-three-outcomes.md). The section numbers match the ADR's
pointers. File and function names are those of `git-guard.js`, `shell-parse.js` and `privacy-scan.js`
as of the base at 389844a. Line numbers are not given; the coder reads the functions.
[length: the exact tests, formats, texts and cases ten build passes implement from; split by topic it would scatter one contract]

Amended 2026-12-11, after the review of P4's build: test 2(b) is rewritten fail-closed, with its
required cases in section 9 and its lines in section 8 (P4 and P9). The first wording rested on "a
push sends local refs", which is false: a push sends any ref it names. Every line the new wording
accepts, the first one accepted too. Section 12's count for (b) was taken under the first wording
and is an upper bound, since the log does not hold the lines' text. The coordinator decided; a
tightening takes no critic and no owner's word.

Amended 2026-12-11, before P5's build, from what its tester found while writing the cases: tests
2(d) and 2(e) are rewritten fail-closed, with their required cases in section 9, their log lines in
section 7 and their passes in section 8 (P5 and P9). The first wording of 2(d) rested on four
things that are false:
- a `clean` dry run with `-n` in place of each `-f` lists what the command removes. With two `-f`
  it removes a nested repository that dry run does not list, and with `-q` no dry run lists
  anything;
- a tree with no tracked change holds nothing a reset or a checkout discards. An untracked file in
  the target's way is overwritten, and so is an edited file marked assume-unchanged or
  skip-worktree, which the status does not print;
- the check reads the state the command acts on. A directory change the guard does not follow, a
  repository or config set on the line, or another command on the line, comes between the two;
- any ref that contains a branch's tip keeps it. A branch deleted on the same line, a symbolic ref
  to the branch, and the stash do not.

The first wording also passed a reset that moves the branch on a clean tree (`reset --hard
<other>`), which rule 18 refuses of `checkout -B` and `branch -f`; the commits it leaves must now
be held by another ref. The first wording of 2(e) took any visible read form for git's action:
`git config --comment --get k v` writes. Every line the new wording accepts, the first one accepted
too. Section 12's count for (d) is an upper bound, as (b)'s is. The coordinator decided; a
tightening takes no critic and no owner's word. The review of P5's build, the same day, tightened
both again where the shell hands git other words than the line shows (Git Bash rewriting a word
that looks like a path, `$'...'`, an empty PowerShell word, held text an expansion or `eval` makes
into code), where git stops reading options before the read form (`config k --get $K` writes),
where a bare redirection runs between the check and the command, and where a forced worktree
removal drops a detached `HEAD`'s commit.

Amended 2026-12-11, before P6's build, from a check of its premises: test 2(f) is rewritten
fail-closed, with its required cases in section 9, its log lines in section 7 and its pass in
section 8. The first wording rested on four things that are false:
- a file with no hooks path sets none. It stands in for a whole scope, so an empty file removes a
  hooks path the real scope set;
- a relative value is read from the invocation's directory. Git reads it from the top of the work
  tree, and again wherever a command it starts runs;
- the file the guard read is the file git reads. Anything else on the line can write it first;
- a push under the file sends what the scan read. The scan is not given the variable.

Rule 14's `config` clause is corrected in the same pass, at every level: a key followed by any word
is a write (`git config core.hooksPath --get` sets it to `--get`). Every line the new wording of
2(f) accepts, the first one accepted too. Rules 14 and 15 also gain refusals they did not have, at
every level: `GIT_CONFIG_NOSYSTEM` joins rule 14's variables; a variable is seen however the line
names it (a PowerShell `Set-Item env:`, a value with a newline, a word that only mentions the
name); a `GIT_CONFIG_KEY_n` with an unseen key refuses; and so does a section rename or removal
that makes or drops a hooks path, an include, a hook or an alias. Section 12's count for (f) is an
upper bound, as (b)'s is. The coordinator decided; a tightening takes no critic and no owner's
word. The review of P6's build, the same day, tightened it again: a line whose value names a file
holds one git word (`git status`, a read-only word, runs `post-index-change` from a file an
earlier word rewrote); a PowerShell value is single-quoted and holds none of PowerShell's other
quote characters or a backtick; a value under `/proc/`, under `/dev/` other than `/dev/null`, or
in Windows' device namespace refuses; the line form's statements set only the four variables; the
section subcommands' options are read before the names; and a `GIT_CONFIG_COUNT` or
`GIT_CONFIG_KEY_n` named in any spelling but a Bash `NAME=value` word that opens its command, or an
`export`'s, refuses rule 14 at every level.

Amended 2026-12-12, before P7's build, from a check of its premises: section 3 is rewritten
fail-closed, with its required cases in section 9, its log line in section 7 and its pass in
section 8. The first wording rested on three things that are false:
- `git remote get-url --push` names where a push goes. It prints the first of several URLs, and a
  push goes to each;
- every push has a remote to read. A push to a URL or a path has none, and `send-pack <name>`
  writes a directory of that name;
- six edits make of a URL the place it lands. `evil.example:x@host.example/acct/repo` is a short
  ssh form for `evil.example`; `https://a.example?@host.example/acct/repo` goes to `a.example`; and
  `host.example/acct/../other/repo` lands in `other`.

It also states what the first wording left open: a field that passes is read by neither the
`identity` nor the `email` class; the file is read at balanced and broad only, in the scan's push
modes; an unreadable file is a scan error; a prefix has one spelling; an email in angle brackets
is a malformed line. Every ordinary URL reads as the first wording read it, so every pairing the
new wording makes, the first made too. One addition accepts nothing: a push that test 2(g) let
through writes a `paired-identity` pass line (section 7), so that the ADR's count for (g) can be
read back from the log. The coordinator decided; a tightening takes no critic and no owner's word.
Two widenings were put to the owner and are not built. The owner declined the first, that strict
read the file (2026-12-12); the second stays open (section 3, "Decided, the owner's" and "Open, the
owner's").

The review of P7's build, the same day, tightened it again where the text still named a place git
does not push to. Each of these pairs less than the wording P7 was built from, and none pairs more:
- a URL's text keeps its `.git`. Dropping it read the host `host.example.git` as `host.example`,
  and let a line for the directory `team/` pair the repository `team.git` beside it. A prefix that
  ends in `.git` matches that text alone, and a segment that is `.git` alone is unread;
- a push pairs only from a plain line (section 3, "A plain line"). A line that sets config, a
  program or a variable of its own (`-c core.sshCommand=`, `GIT_SSH_COMMAND=`, a proxy) has no
  URL. What is trusted is the session's environment and the config files git reads, never the
  push line;
- `<name>::<address>` is a remote helper's address and is unread, as is any URL holding `::`;
- a push URL is read as git prints it, untrimmed, so one that git keeps a blank in is unread;
- on Windows a directory with no drive is unread: Git for Windows reads `/x/...` as drive X and
  any other `/...` from the directory it is installed in;
- a written port is kept as written, and the scheme is not part of the text. The reason given for
  the port said otherwise; the scheme is now listed as trusted;
- with no remote on the line, the remote is the one git picks, by each key's last value.

So the sentence above, that every ordinary URL reads as the first wording read it, no longer holds
of a URL written with `.git`: its text keeps the `.git`, and a line written without it no longer
pairs it. The coordinator decided; a tightening takes no critic and no owner's word.

The fix-check of that build, the same day, replaced the plain line's five conditions by one closed
form (section 3, "A plain line"). The conditions listed what a line may not bring, and the check
found the same settings in spellings the list did not hold: a variable set behind a shell keyword,
or by `declare`, `read`, `eval`, a sourced file or a .NET call; `HOME` and `PATH`, which choose the
config files git reads and the programs it runs; an alias defined on an earlier line of the
command; a script block run on another machine. A push now pairs only when the whole line is the
push alone, or the push after one directory change and one fetch joined by `&&`, written with no
quote, expansion, redirection or second statement. The form follows no variable and lists no name.
Against the wording P7 was built from it pairs less and never more. Against the five conditions it
reads as plain one kind of line they did not: a push one of whose own words is spelled like a
transport variable (a branch named `no_proxy`), which sets nothing. The coordinator decided; a
tightening takes no critic and no owner's word.

Amended 2026-12-12, by the owner's answer to section 3's open question: the address of a field
that test 2(g) passed also passes the `email` class anywhere in that same commit's message ("Yes,
anywhere in message", the owner, 2026-12-12, choosing among trailers only, anywhere in the
message, and no). Section 3, "The same address in the commit's message", says what passes and
what still hits; its cases are in section 9 and its pass in section 8 (P8a). This is a widening
and the owner's. For this one case it supersedes the scan spec's rule that an identity's address
in a message is a hit. Two questions it raised are put to the owner and are not built (section 3,
"Open, the owner's").

Amended 2026-12-12, before P8's build, from a check of its premises: sections 4 and 5 are
rewritten where they rested on something false or left a choice open, with their cases in section
9, their log line in section 7 and their passes in section 8, where P8 becomes P8a (what the scan
reads) and P8b (what the CLI writes). The first wording rested on eight things that are false:
- a hit can be named from the scan's `--json`. It gives a `where` and a clipped `match`: no path,
  no line, no mark of a field, no hash and no repository id, so a judge would rebuild each by
  hand;
- an `email` hit is an address in text. Where `privacy.identities` is empty an unlisted author is
  an `email` hit at the field. Section 4.1 handed it to the judge at balanced, where section 1
  says Owner, and 5.2 wrote it into the tracked `privacy.allow`, which lifts it in every class,
  file and remote;
- a `privacy.allow` entry lifts an `email` hit. It lifts a hit of any class, a `secret` included,
  so an entry is as narrow as its text only: a verdict that calls a key shape `email` would lift
  the key;
- the policy file has a `privacy.allow` list to append to. A file that sets none has the default
  list, and a list written into the file replaces the default;
- a repository has one root commit. A joined history has several, a shallow clone's roots are not
  the repository's, and a repository with no commit has none;
- `@` is what a prefix cannot hold. `*` and `://` are two more, and a name can be one no line
  holds;
- the tripwire's judge at broad has a writer. Section 5.2 refused the class `allow` at every
  level;
- `--denials` reads the `judge` line. It counted it as a refusal.

It also states what the first wording left open: the place of a hit in each mode, the judge's
form, the fingerprints file's format and reader, which files `--allow` reads and what it prints,
and what a commit's `privacy.allow` entries are. Against the first wording each change refuses
more or names a thing that had no name, with two exceptions that fill a cell section 1 already
had: at broad `--allow` records a judged `allow` hit, and a `--text` or `--message` hit has a
place a fingerprint can name. Decided as a technical amendment in the premise check, for the
coordinator to confirm with the pass; a tightening takes no critic and no owner's word.

Amended 2026-12-13, after the review of P8a's build and by two answers of the owner; P8b builds
all of it (sections 8 and 9):
- Section 5.1, a tightening. The judge's form printed whole lines near a hit and cut only the key
  shapes, so a hit in a `.env` or beside a private key showed the file's other lines. It now
  prints no line of a source the scan calls secret, by name or by shape (5.1, "What a context
  never holds"), and the judge is not launched while a `secret` hit remains (4.1).
- Section 5, the repository's id: 40 hex digits, or 64 in a SHA-256 repository, in the
  fingerprints file as everywhere else. The reader took 40 only, so a line `--allow` wrote there
  would have been malformed.
- Section 3, two widenings, the owner's ("Decided, the owner's"): the address that passes in a
  commit's message passes whole, this machine's user or host name inside it included; and a
  listed identity's address passes in the message of its own commit as a paired one's does, at
  every level. Section 3's "Open, the owner's" is empty.

Amended 2026-12-14, before P9's build, from a check of its premises; P9's first part builds it:
- Section 6, a tightening (A8). The floor and rule 20 did not close the broad promise ("you are never
  asked"): rules 3 (the main session), 10, 11 and 18 and the scan error still said to ask the user
  at broad. At broad no advice of the guard says to ask now; each keeps its other way on. Rules 5 to
  9, 16 and 17 need no change for it: at broad test 2(d) is always asked, and its advice by `why`
  (section 8 item 9) asks no one.
- Section 8 item 9, what P9 rewrites (A9, the items of its first part): the advice of rules 14 and
  15 when 2(f) was asked and a part failed, by `why`, which 2(f) itself gives to P9; rule 4's label
  for an integration; the main record's items 4(b) and 4(f), one clause each pointing at section 2.
  The items of A9 that name the judge's route are P9's second part's and are added with it.
- Section 7, a reading (A10, the P5 review's 2-1; no code). "One pass line for each git word a test
  accepted" counts the words the guard judged, held text included.

The coordinator decided; a tightening takes no critic and no owner's word.

Amended 2026-12-14, before P9's second part, from the same premise check and the owner's answers to
its questions ("Take them all."); P9's second part builds it:
- Section 4.1, a tightening (A1, A2). The refusal's advice gives a count by class when it lists
  fewer hits than it found, and says a `secret` hit is fixed first whenever one was found; the
  template takes a fourth value, the push's remote (its name, the one git picks when the line named
  none, or `--no-remote` for a URL or a path), and `Checked` names every ref the push sends, tags
  included.
- Section 4.4, a reading: `range` is the checked refs as the template gave them, not `<a>..<b>`;
  the judge does not know `<a>`, the CLI derives it, and nothing reads `range`.
- Sections 1, 4.1 to 4.3, 5.2 and 6, the owner's (A5, answered twice). A field is never the judge's,
  at any level: at broad an author, committer or tagger that neither list holds is fixed, and
  `--allow` refuses a field's entry at every level. A commit made in this clone is re-signed with
  the listed identity only when `privacy.identities` holds exactly one entry, and the closing report
  names each re-signed commit by short sha; otherwise the field waits for the owner's entry or line.
  The first answer (the judge passes an identity the remote's history holds) was replaced before it
  shipped: the P9 review's 1-1 showed the tracking refs it read can hold another remote's history,
  and the critic's check showed a moved remote passing every old identity there. The proposal before it (this clone's
  `user.name` and `user.email`) passed by construction the wrong identity the check exists to catch.
- Sections 4.4 and 5.1, additive (A3, A4, the owner's Q1 (b) and Q2). A verdict's hit also holds
  `where`, `never` and `ownName`, copied from the judge's form, which prints the last two on every
  hit; `--allow` requires none of them, so P8b's files stay readable.
- Section 5.2, a tightening (the URL-password review's open item 3). `--allow` refuses an entry
  whose match holds a secret shape.
- Section 6 (A7, the owner's Q1 (b) and Q2). Rule 20's advice on hits is built by group and level;
  an item holding the owner's own user or computer name offers `fix` or `stop` only; an item that
  is not a line of a file is named by the place table. The owner's message takes the critic's wording
  (the owner, "Take the critic's."): the reply line, each reply's meaning, the agent's note as
  `Checked by an agent:` (at strict `Suggested: ok.` or `Suggested: fix.`), `1 item` or `<k> items`,
  the `Not committed yet:` and `Not posted yet:` headers, and a last line saying the text is not
  repeated.
- Section 8 item 9 gains the rest of A9.

The coordinator decided the technical items; the owner answered Q1, Q2 and A5, and re-answered A5 and
the message's wording after the review (2026-12-14).

Amended 2026-12-15, before P10's build: test 2(c) is rewritten fail-closed, with its required cases
in section 9, its log fields in section 7, its pass and the fitness line `HP1` in section 8, and a
row in section 11. The first wording rested on four things that are false:
- the push's own words need no test. A push redirected or piped into the hook file empties it
  before git starts; a variable, a wrapper or `-c` on it changes the config git reads, so the hooks
  path, and the policy the hook's scan reads; a `--receive-pack` program runs before the hook. The
  push now passes only as a bare `git push` word;
- a regular file `pre-push` is a hook git runs. Off Windows git ignores one without the execute
  bit, and the push goes;
- the main record's trigger, "(c) is withheld from 5 or more refusals in 30 days", can be counted.
  A refused shared line read the same at every level, so a count could not tell a clone without
  the hook from strict, or from a word that failed;
- `HP1` is a key in `fitness.json`. There is nothing to configure: the expected value is the
  policy's `git.hooksPath`, whose `null` is the off switch.

Every line the new wording accepts, the first one accepted too.

## 1. Which class gets which outcome, by level

The outcomes:
- **Refuse:** no agent lifts it. The fix path, or a route, is the agent's way on. Only the owner's
  own action lifts it.
- **Route:** refused, and the advice names the agent or the safe path, in one step.
- **Fact:** accepted when the hook's test in section 2 holds. Otherwise the route the test names.
- **Judge:** section 4.
- **Owner:** the coordinator asks; agents apply the answer.

| Class | strict | balanced (default) | broad |
|---|---|---|---|
| Floor: rules 1, 2, 12 and 13, and 14 and 15 outside 2(f) | Refuse | Refuse | Refuse |
| Rule 19, ADR 0035's tests | Refuse | Refuse | Refuse |
| A malformed policy (no level can be read) | Refuse | Refuse | Refuse |
| `secret` hit | Refuse (fix) | Refuse (fix) | Refuse (fix) |
| Never-list hit | Refuse (fix) | Refuse (fix) | Refuse (fix) |
| `session`, `transcript` outside the trailer | Refuse (fix) | Refuse (fix) | Refuse (fix) |
| `word` hit (this machine's user or host name) | Refuse (fix) | Owner | Judge (fingerprint) |
| `email` hit | Owner (the judge drafts) | Judge (tracked literal) | Judge (tracked literal) |
| `host`, `home` hits | Owner (the judge drafts) | Judge (fingerprint) | Judge (fingerprint) |
| Author, committer or tagger not listed | Owner | Fact 2(g), else Owner | Fact 2(g), else fix |
| `allow` tripwire | Owner | Owner (`--allow-owner`) | Judge |
| The judge unsure, or a second refusal on a judged hit | Owner | Owner | Fix (the owner is never asked) |
| Commit verbs (rule 4) | Route (runner) | Fact 2(a): any agent | Fact 2(a): any agent |
| Integration verbs (rule 4) | Route (runner) | Route (runner) | Fact 2(a): any agent |
| Push by a non-pusher (3); remote URL by a subagent (21); stash drop (11); scan error | Route | Route | Route |
| Shared line (20) | Route (ADR 0035's list) | Fact 2(b), 2(c), else Route | Fact 2(b), 2(c), else Route |
| Discarding commands (5 to 9, 16, 17) | Refuse per verb (today's rules) | Fact 2(d), else Route (commit or stash first) | as balanced |
| `config` read with an opaque argument (19) | Refuse | Fact 2(e) | Fact 2(e) |
| Test config file (14, 15) | Refuse | Fact 2(f) | Fact 2(f) |
| Interactive rebase (10) | Refuse | Refuse | Refuse |

Strict is today's guard plus the judge as a drafter: no fact test runs, and every allowance is the
owner's. Broad differs from balanced in four cells: `word`, the unlisted identity (fixed, never judged), the tripwire,
and an unsure judge. It also differs in integration roles. The floor's rows are the same at every
level (the owner, 2026-12-11).

The row "Author, committer or tagger not listed" is by field, not by class. A field's hit is
`identity`, and where `privacy.identities` is empty it is `email` on the field's own address;
test 2(g) passes both (section 3). The `email` row is an address in a message, an added line or a
file name. The judge's rows are by field too: an `email` hit in a field is never the `email` row's
(4.1, 5.2). A field's address that test 2(g) passed, or that a listed identity's field holds,
also passes in that same commit's message, whole: there it is read by neither the `email` row
nor, inside the address, the `word`, `host` and `home` rows, at every level (section 3; the
owner, 2026-12-12 and 2026-12-13). A never-list hit stays.

## 2. Accepted by a fact

Each test runs only when the rule would otherwise refuse. A test that cannot run refuses: no
directory, git failing, or a file unreadable. A pass writes a log line (section 7).

- **(a) Commits by any agent.** Setup writes the role keys for the level (section 10). At balanced
  that is `"git": { "commit": { "subagents": "any", ... }, "integrate": { "subagents": ["runner"],
  "protectedBranches": null } }`. Rule 4's code already reads `"any"`. Its advice for an integration
  names `git.integrate`. Nothing else changes in rule 4.
- **(b) `fetch` as read-only company.** In rule 20's read-only test (`notReadOnly`), a `fetch`
  beside a push is read-only when the three parts below all hold.

  The invariant: every ref the push sends is one that no fetch on the line can write, so the push
  sends the commits the scan read. A fetch writes the destinations of its refspecs, tags and
  `FETCH_HEAD`, and a push sends any ref it names. Parts 1 and 2 keep the fetch out of
  `refs/heads/*`; part 3 keeps the push inside it and away from tags.

  When it is asked: at balanced and broad only, and only when the company would otherwise refuse
  and reading `fetch` this way changes the answer. The level is the pushed repository's
  (`pushedPolicy`, found as the scan's section is; section 10). A level that cannot be read keeps
  the refusal. So does any part that fails or cannot run: no directory, git failing, a file or a
  directory unreadable. The line is then refused exactly as without the test.

  1. **The fetch's own words** (`fetchWrites`, `FETCH_WRITES`).
     - Every argument is visible on the line. An opaque fetch refuses, as for the rest of the list.
     - No argument after the subcommand holds `:`. So `a:b`, `+a:b`, a URL and `--filter=tree:0`
       keep the refusal.
     - No option is, abbreviates or extends one of `--update-head-ok`, `--refmap`, `--upload-pack`,
       `--recurse-submodules`, `--set-upstream` and `--stdin`.
       - `--set-upstream` writes `branch.<current>.remote` and `.merge`, which change where a push
         with no refspec sends.
       - `--stdin` reads refspecs the line does not show.
       - An option that extends a listed one (`--recurse-submodules-default`) refuses: git has no
         such option that is known to be harmless.
     - No single-dash word holds `u`: `-u` alone, bundled or glued (`-pu`, `-up`). This also
       refuses `-ouser` and `-o=u`, server options that write nothing, while `-o user` passes. The
       over-refusal is accepted: telling the two apart means reading every short option git has.
     - It meets the list's existing option, variable, redirection and pipe tests.
  2. **The fetch's repository.** What a fetch with no refspec writes is set by its repository. So
     that is read for each fetch part 1 accepts, in the fetch's resolved directory with its own
     `-C` and `--git-dir` (as `gitContext` builds a context for a push). Every remote is read,
     whichever one the fetch names, so `--all`, `--multiple`, a remote group and the default remote
     need no reading of their own.
     - `git rev-parse --git-common-dir` succeeds. Outside a repository the config read below exits
       as it does for "no key", so this comes first.
     - That directory's `remotes/` and `branches/` each hold no entry. Absent or empty passes;
       unreadable refuses. These are git's older remote files, which `git config` does not show:
       `git fetch <name>` with a file `branches/<name>` writes `refs/heads/<name>`.
     - `git config --null --get-regexp '^remote\..*\.fetch$'` is read. Exit 1 with no output means
       no key and passes; any other failure refuses. Each entry ends in NUL and holds the key, a
       newline and the value. A value passes when:
       - it starts with `^` (a negative refspec writes nothing); or
       - less one leading `+`, the text after its first `:` starts with `refs/remotes/` or
         `refs/tags/`.

       Every other value refuses: a destination under `refs/heads/`, `refs/*`, an unqualified one
       (git reads `main:side` as `refs/heads/side`), an empty one, or no `:` at all.
  3. **The push.** Read in the push's directory, with the context the scan uses (`pushedPolicy`).
     Each config read is `git config --get`, which gives the value git uses (the last one set);
     exit 1 with no output is unset, and any other failure refuses.
     - It has none of `--tags`, `--follow-tags`, `--all`, `--branches` and `--mirror`, in any
       abbreviation (the code's `SENDS_MORE`).
     - `git config --type=bool --get push.followTags` is unset or prints `false`.
     - Its refspecs are the words after the repository. With none, it passes only when all of these
       hold, and its one source is then `HEAD`:
       - the remote `pushRemote` picks has no `remote.<remote>.push` value (a URL or a path has
         none);
       - `git config --type=bool --get remote.<remote>.mirror` is unset or prints `false`;
       - `push.default` is unset, or is `simple`, `current` or `upstream` in any case. `matching`,
         `nothing` and every other value refuse.
     - For each refspec, the source is the text before its first `:`, or the whole word, less one
       leading `+`.
       - These refuse: the form `tag <name>`; the refspec `:` (git reads it as matching); a source
         that holds `*`; a source that starts with `-`.
       - An empty source with a destination (`:old`, a deletion) sends nothing and is skipped.
       - For any other source, `git rev-parse --verify --symbolic-full-name <source>` must exit 0
         and print exactly one line, and that line must be `HEAD` or start with `refs/heads/`.

     Why each of these:
     - A mirror remote and a glob outside `refs/heads/` are expanded when the scan runs, and a
       fetch can create refs they match afterwards (`refs/*:refs/*` in a clone that has no
       remote-tracking ref yet).
     - `--all`, `--branches`, a `refs/heads/*` glob and `matching` would hold under parts 1 and 2.
       They refuse so that the test has one rule: every source is named on the line, or is the
       current branch.
     - `--verify`: without it `rev-parse` prints a work-tree path as written, so a directory
       `refs/heads/x` would read as a branch.

     Observed with git 2.56:
     - `main`, `heads/main`, `@` and `HEAD` on a branch print `refs/heads/main`; a detached `HEAD`
       prints `HEAD`.
     - `origin/main`, `main@{upstream}`, and a local branch that is a symbolic ref to a
       remote-tracking ref, print `refs/remotes/...`. A tag prints `refs/tags/...`, and
       `FETCH_HEAD` prints itself.
     - A commit id, `main~1`, `main@{0}`, and a name that is both a tag and a branch, print
       nothing. An unknown name or a path exits 128.
     - The same git still reads a `branches/<name>` and a `remotes/<name>` file (part 2), with a
       notice that they are deprecated.

  What follows the test:
  - When the fetch is accepted and another command on the line still refuses, the advice names
    that command (`git add .`), not the fetch.
  - When a part fails, the log line is the one the line gets without the test. The advice says
    which part failed and what to drop or change (built by P9, 2026-12-14; section 8 item 9); at
    strict, and where the level cannot be read, it is the one the line gets without the test.
  - A push the test let through, and the scan then passed, writes one pass line (section 7),
    however many readings the push has.

  Trusted, not read: a program the repository's config already names for a remote (an `ext::` URL,
  `remote.<name>.uploadpack`). The rest of the read-only list trusts the repository's config the
  same way (`ls-remote` by a remote's name), and config set on the line refuses. A fetch may still
  write tags, or move them with `--force`; part 3 is why no push here sends one.

  Deferred: the over-refusals above (a short word holding `u`; a repository with an older remote
  file; a push of a set, or to a mirror). Revived when the deny log of a repository at balanced or
  broad holds 5 or more shared-line refusals with `sub` `fetch` in 30 days.
- **(c) Hook-active company.** Rule 20 passes company of `add`, `commit`, `commit-tree` and `tag`
  beside a push whose repository's hooks path holds the scan's `pre-push`, when the parts below
  all hold (rewritten 2026-12-15, before P10; `hookCompany`, `hookShapeWhy`, `hookPushWhy`, `hookState`).

  The invariant: every command the line runs, a command in a substitution included, is one the
  shape below reads, every expansion in its words is a plain reference or such a substitution, and
  none of them changes a variable, the directory (other than as the guard reads it) or a file
  before the push; so the push runs in the clone, and with the environment,
  the guard read, and when it runs, git runs the scan from the hooks path the guard read, on what
  the push sends, unless a program git itself runs (listed under "Trusted, not read" below: a hook,
  an editor or other program the repository's config names) changed the hook file, the config or
  the policy first. So the company may make commits that rule 20's own scan cannot read: the hook
  reads them.

  When it is asked: as 2(b), at balanced and broad only, and only when the company would otherwise
  refuse and holds a word of the four, with no other word that refuses but a fetch that 2(b)'s
  part 1 accepts. The level is the pushed repository's (`pushedPolicy`, found as the scan's section
  is). At strict, and where the level cannot be read, the refusal and its log line are the ones the
  line gets without the test. A repository with no top level is one whose level cannot be read
  (`privacyFor` cannot establish its policy): a bare repository pushed by `--git-dir` refuses so.

  1. **The words** (`factWhy` `words`).
     - The line's shape (`hookShapeWhy`), asked first. The test reads a line only in one known
       shape, and anything else refuses; there is no list of what can change the push's
       environment or directory to keep complete. The shape:
       - a plain sequence of the line's own simple commands, each ended by `&&`, `;` or a
         newline, or by the end of the text: no `||`, no `&` (background), no subshell `( )`, no
         `{ }` group, no `(( ))` or `$(( ))` at statement level, no `for`, `while`, `if`, `case`
         or `select`, no function definition, no `!`, no PowerShell call or dot operator, no
         redirection with no command word, and no command from held text;
       - in Bash, no backslash-newline anywhere on the line (any CRs between the backslash and
         the newline included, as Git Bash continues a line so), and only these `$` forms anywhere in
         the line's text, quoted or not (`shapeDollars`), each told by the character after the
         `$`: a name start or a digit (`$NAME`, `$1`), one of `@*#?$!-` (a special parameter; the
         second `$` of `$$` is skipped), `'` (`$'...'`), `(` not followed by a second `(` (`$( )`,
         whose commands the next bullet reads; backticks hold no `$`), or `{` opening `${NAME}`,
         `${1}` or a special parameter in braces. A `$` followed by anything else refuses: `[`
         (`$[ ]`), `((`, any other `{` (an operator, subscript, substring, transform or
         indirection: `${x:=...}`, `${x:HOME=3}`, `${x[HOME=4]}`, `${#x[...]}`, `${x@P}`,
         `${!x}`, `${ ...; }`), `"`, a blank, the end of the text, `\`, `,` or `}`. Bash runs such
         an expansion in the shell itself, where arithmetic can assign a variable (`"m$[HOME=1]"`
         leaves `HOME` at `1` for the push) and a prompt expansion runs a substitution, and the
         parser lists none of it as a command. Bash also builds such a form from other text before
         it expands: it removes a backslash-newline (`$\` and a newline, then `[HOME=1]`), and
         brace expansion leaves a `$` as the end of an alternative (`{$,}[HOME=1]`,
         `{,$}[HOME=1]`), where `,` or `}` follows it. Over-refusals, each sending the push to a
         line of its own: single-quoted and quoted-heredoc text is read too, so a message holding
         one of these forms there refuses; so does a `$` at the end of a double-quoted string or
         before a blank (`"costs 5$"`, `"costs $ 5"`), which Bash leaves as a literal `$`.
         PowerShell has no assignment in an expansion and no brace expansion; its `$( )` is read
         by the next bullet;
       - a command inside a substitution (`$( )`, backticks, one inside another) only in a git
         word's own words, where the company's word tests below read the word (a `VALUE_OPTS`
         value, `git commit -m "$(cat <<'EOF' ... EOF)"`), and only `cat` (reading a heredoc or a
         named file), `echo`, `printf` without `-v` (in PowerShell `cat`, `echo` or `Write-Output`
         with no option) or a git word the read-only list accepts, with no redirection out and no
         call or dot operator; a substitution inside one is read by the same rule. Any other
         command there refuses (`cd`, `rm`, `printf ... >> .git/config`, PowerShell `Add-Content`),
         since it runs before the push. In Bash a substitution is a subshell, so the guard does not
         read a `cd` in it as moving the line (PowerShell's `$( )` shares the line's scope, and
         there it does; the `cd` refuses either way);
       - one pipe at most, from the push: in Bash into `tail`, `head` or `cat` with no file
         argument (`git push 2>&1 | tail -3`); in PowerShell into `Select-Object` with `-First` or
         `-Last` and a number (`git push 2>&1 | Select-Object -Last 3`), since `cat` there is
         `Get-Content` and `head` and `tail` are not its own;
       - each command is `git` opening its command (the push may carry more, which the push's
         bullets below read); a directory change in 2(d) part 3's form (`cdForm`: `cd`, `pushd`,
         in PowerShell also `chdir`, `Set-Location`, `sl`, with one directory that passes the
         path test) standing before the push and joined by `&&` to every command up to the push,
         so the push runs only if the change was made; or `true`, `:`, `echo` or `printf` with
         every word seen, no redirection and no `-v` (in PowerShell `echo`, `Write-Output` or
         `Write-Host` with no option). Any other command refuses: `read`, `mapfile`, `let`,
         `getopts`, `printf -v`, `export`, `set`, `unset`, a PowerShell `$env:` assignment, and
         every other builtin or program.

       A directory change that fails the form refuses (a `cd` followed by `;`, piped, in the
       background, in a subshell, after the push). A `cd` or `pushd` with no directory, with `-`
       or a word starting `~`, and any `popd`, refuse with their own sentence (`unsureDirChange`):
       the guard's reading of those keeps the directory it had. (`cd ~` and `cd -` mostly reach a
       directory whose level cannot be read first, and then refuse as without the test.)
     - The company. Each word of the four is read as `notReadOnly` reads the list, the four
       accepted beside it as 2(b) accepts a fetch: every word is seen, and the list's option,
       variable, redirection and pipe tests hold (`runsOrWrites`). A word may be unseen only where
       the guard already drops it as an option's value (`valueOpaque`): after a `VALUE_OPTS`
       option, or as the value in `--name=value`. The rows are `commit`'s (`-m`, `-F`, `-C`, `-c`,
       `-t` and its long ones), `tag`'s (`-m`, `-F`, `-u`, `--message`, `--file`, `--local-user`)
       and `commit-tree`'s (`-m`, `-F`, `-p`); no rule reads the arguments of the last two. So
       `git commit -m "$(cat <<'EOF' ... EOF)"` passes, and `git add "$f"`, `git commit $X` and
       `git commit -m x -- $X` refuse.
     - Another subcommand that refuses, a command word that is an expansion rule 20 counts, or a
       fetch that 2(b)'s part 1 refuses: 2(c) is not asked, and the refusal is today's, with no
       fact.
     - The push: `push`, never `send-pack`, which runs no hook; the list's option, variable,
       redirection and pipe tests (a push redirected into the hook file empties it before git
       starts); piped into no command that writes a file (`tee`, `Tee-Object`, `Out-File` and the
       like, `PIPE_WRITERS`); and no option that is or abbreviates `--receive-pack` or `--exec`,
       whose program runs before the hook.
     - The push stands as a bare `git push` word (kept beside the shape, which reads the other
       commands): no variable of any name prefixed to it
       (`HOME=`, `XDG_CONFIG_HOME=`, `HOOK_POLICY_FILE=`, not only `GIT_*` and `PAGER`); no word before its git word (`env`, `env -i`, `sudo`, `nohup`,
       `command`, `exec`, `time` and the like); not in held text (`bash -c '...'`); and no command
       anywhere on the line that sets the environment for what follows: `export`, `set`,
       `declare`, `typeset`, `unset`, `readonly`, `local`, `source`, `.`, a statement of
       assignments alone (`HOME=/x;`), a PowerShell `$env:` assignment, an `env:` item or
       `[Environment]::SetEnvironmentVariable` (`setsEnv`). Each can change the config git reads,
       and with it the hooks path (with `core.hooksPath` set in the global scope alone, a `HOME`
       that moves it leaves no hook to run), or the policy and owner files the hook's scan reads.
       With no variable on the line, git reads the config the guard read, so a hooks path set in
       the global scope alone still passes (as `HP1` reads it).
     - After part 3 has read the hooks path: any word on the line, or a redirection's target,
       resolved against its command's directory, that is the hooks directory or a path under it
       (`rm`, `: >`, `cat`, `tee`, `Remove-Item` or `Tee-Object` aimed at the hook;
       `namesHookPath`). A word that holds an expansion is not read.
  2. **A fetch beside them** is 2(b)'s: each test answers for its own words, both must hold, and
     2(b)'s parts 2 and 3 run after the words of both. A 2(b) part that fails decides as without
     2(c): its sentence, and no fact.
  3. **The state** (`factWhy` `state`), read in the push's scan context:
     - `git config --type=path --get core.hooksPath` is set: the value git uses, the last one set,
       from every scope. Unset fails, so a hook under `.git/hooks` never passes;
     - that value, resolved against `git rev-parse --show-toplevel` (git runs a hook from the top
       level, while `rev-parse --git-path hooks` prints a path relative to where it runs), holds a
       regular file `pre-push`;
     - off Windows, the file is executable by the user: git ignores a hook without the execute
       bit, with a hint, and the push goes;
     - its text holds both `privacy-scan.js` and `--pre-push`. A text test: it passes a commented
       line, and it fails the chain the `adopt-hatchery` skill sets up, whose hook names
       `.claude/hooks/git/pre-push` only.
  4. **The probe** (`factWhy` `probe`): git fails or times out, there is no top level, or the file
     is unreadable, over 64 KB or holds a NUL byte (as `cfgFileState` reads a file).

  Parts 1 and 2 are asked in that order, then 3 and 4 in one reading of the state, then part 1's
  hook-path word test, which needs the hooks path part 3 read; the first that fails decides.

  What follows the test:
  - The company is the relaxed reading's, and rule 20's own scan still runs, on the commits that
    exist: a first commit and its push on one line is a scan error; the line is not plain (section
    3), so the push pairs nothing; an `--amend` line is scanned on the tip it replaces.
  - A push the test let through, and the scan then passed, writes one `hook-active` pass line
    (section 7), beside `fetch-readonly` when 2(b) also held.
  - Rule 13 still decides `--no-verify` on the push and `commit -n`: rule 20 is tried first, and a
    pass line is written only when the whole line is allowed.
  - When a part fails, the log line carries `fact` `hook-active` and `factWhy` (section 7), and
    the advice says, in place of "`<sub>` is not a read-only command", which part failed and what
    to do: for `words`, the option, variable, redirection, pipe or unseen word on the company word,
    or on the push (`--receive-pack`, `--exec`, a `send-pack`, a variable, wrapper or environment
    change, the push passing only bare), a command or form the shape does not read (so the test
    cannot tell what runs before the push), a directory change the guard does not follow, or a word
    naming the hooks path, and to drop it or run the push on a line of its own; for `state`, that
    this clone's hooks path does not hold the scan's `pre-push`, so nothing would scan what this
    line commits, and to run the push on a line of its own; for `probe`, that git or the hook file
    could not be read here, and the same. No sentence names a command that sets the hooks path:
    rule 14 lets any caller set the policy's value, and the main record leaves that choice to the
    owner. At strict, and where the level cannot be read, the advice is the one the line gets
    without the test.

  Trusted, not read (every command the line itself runs is read, by the shape, a substitution's
  included):
  - an editor the company runs (`git commit` with no message runs the one the config or the
    environment names), which can remove or rewrite the hook file between the guard's read and the
    push;
  - a hook or a config-named program the company or a read-only word runs (a `pre-commit` hook
    could delete the hook file; `status` runs `post-index-change`), which the repository held
    before the line;
  - what the hook file does beyond naming the scan;
  - the pushed repository's own copy of the scan and its policy, which the hook runs where rule
    20 runs the session's.

  Deferred: a hook under `.git/hooks`, and a chained hook, both refused as `state` (the main
  record's first Deferred item). The main record's trigger, "(c) is withheld from 5 or more
  refusals in 30 days", counts the shared-line refusals with `fact` `hook-active` and `factWhy`
  `state`, which `--denials` lists under their own key.
- **(d) Discarding commands over work at stake.** Rules 5 to 9, 16 and 17 pass a command when the
  four parts below all hold.

  The invariant: the command, run now, discards nothing, and the check read the state the command
  acts on. Nothing means:
  - no content of a tracked file that differs from `HEAD`;
  - no untracked file, unless git ignores it;
  - no commit, unless a branch, a remote-tracking ref or a tag still holds it afterwards.

  An ignored file counts only where the command names it (`clean -x`, `clean -X`): git's unforced
  `checkout`, `merge` and `worktree remove` overwrite or delete an ignored file too, and no rule
  refuses those. The same state means the same directory, repository and config, with nothing run
  between the check and the command.

  When it is asked: at balanced and broad only, and only when the rule would otherwise refuse. The
  level is the guard's own (`git.refusals` of the session's policy), as for every rule but 20;
  rule 20 reads the pushed repository's because the scan's section is that repository's. The test
  never runs in the as-if or held readings of a command word that is an expansion (`asIfRefusal`,
  `heldCommandRefusal`): there the rules refuse as at strict. A part that fails or cannot run keeps
  the rule's refusal: no directory, git failing or timing out, or output the test cannot read.

  1. **The invocation's own words.**
     - It is written on the line itself and its git word opens its command. Held text refuses
       (`bash -c`, `eval`, `Start-Process`, a `rebase --exec` command, an `env -S` string). So does
       any word before the git word: a `NAME=value`, a prefix word (`sudo`, `env`, `time`, `then`,
       `do`) or a wrapper.
     - It has one reading, and its only global options are `-C <dir>`, any number of them.
       `--git-dir`, `--work-tree`, `--namespace`, `--bare`, `-c` and `--config-env` refuse,
       whatever they set.
     - Every word is visible, the values of its options included (`clean -e $P`,
       `restore --source=$S`). `normalize` drops such a value without marking the invocation
       opaque, so the test reads the words itself. An opaque word is refused by the command's own
       rule, which is tried before rule 19, as today.
     - Its output is redirected to no file (the parser's `writes`); `2>&1` and the null device
       pass.
     - The shell hands git the words the parser read. Each of these refuses:
       - in Bash, a word written with `$'...'` or `$"..."`, which the parser does not decode as
         Bash does (`$'\x2e'` is `.` to Bash and `x2e` to the parser);
       - on Windows in Bash, a word Git Bash rewrites before git sees it (MSYS path conversion:
         `-e /keep` reaches git as `-e C:/Program Files/Git/keep`, so the dry run and the command
         read different patterns). A word is taken as rewritten when it starts with `/`, or with
         punctuation and then `/` (`!/x`, `@{/x}`); when it opens with one `-` and holds a `/`
         (`-e/keep`); when a `/` follows `=`, `"`, `,` or `;` (`--exclude=/keep`); or when, after
         its last `=`, a `:` or `;` is followed by `/` anywhere but at its start, after a drive
         letter or as `://` (`./a:/b` and `a/b:/c` are rewritten as path lists; `:/` and `C:/x` are
         not). A `-C` value and the worktree's path are exempt: they pass the path test, which reads
         `/c/...` as Git Bash rewrites it and refuses every other rooted form;
       - in PowerShell, an empty word (`''`, `""`), a word holding `"`, and a word holding a blank
         and ending in `\`: Windows PowerShell 5.1 drops the first and splices the others into
         their neighbours when it runs a native program.
  2. **The line.** Every command the line runs, as `commandsOf` lists them, is one of:
     - the invocation;
     - a git word that opens its command and that rule 20's read-only test passes as it stands,
       without test 2(b);
     - a directory change in the form of part 3.

     Everything else refuses, wherever it stands: another git command (`add`, `stash pop`, `apply`,
     `fetch`, a `config` read, a second discarding command), any other program (`touch`, `sed -i`,
     `echo`, `tail`), an assignment, a command inside a substitution, held text of any kind, and a
     redirection with no command word (`> new.txt; git clean -fd`), which the shell performs
     between the check and the command and the parser lists as no command (its `bareRedirect`). So
     a line never holds two commands this test passes. Order is not read, as for rule 20: the
     parser lists commands in source order, which a function, a loop or a background job does not
     keep.
  3. **The directory.** The probes run in the invocation's directory: the hook's `cwd`, moved by
     the line's directory changes and then by the invocation's `-C` values. A directory change is
     followed only in this form:
     - its command word is `cd`, `chdir`, `pushd`, `Set-Location` or `sl` and opens its command,
       with exactly one more word and no redirection;
     - it stands at the top level of the line, in no parenthesis, brace group, script block or
       substitution, and before every git word on the line;
     - what follows it is `&&`, `;` or a newline, never `||`, `|` or `&`;
     - its word passes the path test, and in Bash is not written with `$'...'` or `$"..."`.

     Any other directory change is a command part 2 refuses: `cd -`, `cd` alone, `cd $D`, `popd`,
     `Push-Location`, `(cd x)`, `cd x &`, `git status || cd x`. This changes nothing in how the
     other rules find a directory.

     The path test, for a directory change's word, a `-C` value and a worktree's path (part 4):
     - it holds no `*`, `?` or `[` and does not start with `~` or `-`: the shell may expand it, and
       the parser does not say whether it was quoted;
     - an absolute path is, on Windows, a drive letter, `:` and a slash of either kind, and in Bash
       also `/<letter>` or `/<letter>/...`; elsewhere it starts with `/`. Every other rooted form
       on Windows refuses: Git Bash mounts `/tmp` and `/usr` where no drive path says, PowerShell
       reads `/c/x` as `\c\x` on the current drive, and `C:x` is relative to that drive's own
       directory;
     - a directory change's word that is not absolute is `.`, `..`, or starts with `./` or `../`
       (in PowerShell also `.\` or `..\`). A bare name refuses: Bash looks it up in `CDPATH`;
     - a path that git resolves (a `-C` value, a worktree's path) may be any relative path, bare
       names included, and holds no `..` segment, absolute or relative: git walks the file system,
       where `..` after a link is not the directory the name says. A directory change may hold
       one, since the shell reads it by name.
  4. **The state.** Each probe is `git -C <dir> ...` run with the hook's own environment, no shell
     and a timeout. It must exit 0 unless stated otherwise.

     A tree is *clean* when both hold:
     - `git --no-optional-locks -C <dir> status --porcelain --untracked-files=normal
       --ignore-submodules=none` prints nothing;
     - every line of `git -C <dir> ls-files -v --stage` starts with `H ` and none has the mode
       `160000`.

     A commit is *held* when `git -C <dir> for-each-ref --format='%(refname)%00%(symref)'
     --contains <commit>` prints a line whose ref starts with `refs/heads/`, `refs/remotes/` or
     `refs/tags/`, is not a symbolic ref (its second field is empty) and is not set aside. When a
     ref that is set aside is itself symbolic, the test refuses.

     | Command | Passes only when |
     |---|---|
     | `reset --hard`, `reset --merge` (rule 5) | The tree is clean. And unless its words after `reset` are only the mode, `-q`, `--quiet` and the word `HEAD`: the commit of `HEAD` (`git rev-parse --verify --quiet HEAD^{commit}`) is held, with the current branch set aside (`git symbolic-ref -q HEAD`; exit 1 is a detached `HEAD`, and nothing is set aside) |
     | Whole-tree `checkout` (7) and `restore` (8); forced `checkout` and `switch` (16) | The tree is clean |
     | `clean` (6) | Its words are `-f` or `--force` (at least one), `-d`, `-x`, `-X`, `-e` or `--exclude` with a pattern, `--` and pathspecs, and nothing else; no pattern or pathspec holds `*`, `?` or `[` or starts with `~` (and, by part 1, none is one Git Bash rewrites, as `/keep` is); and `git -C <dir> clean -n <its words as written>` prints nothing on standard output |
     | `worktree remove --force` (17) | Its words after `remove` are `-f` or `--force`, any number, and one path that passes the path test; the path names one linked worktree; that worktree is not locked; its tree is clean; and when its block has a `detached` line, the commit of its `HEAD` line is held, with nothing set aside |
     | `branch -D` (9) | `git.branchDelete.branches` is empty; its words are `-D`, `-d`, `--delete`, `-f`, `--force`, `-q`, `--quiet` and one name or more; and for every name the commit `refs/heads/<name>^{commit}` (`git rev-parse --verify --quiet`) is held, with `refs/heads/<name>` set aside for every name on the command |

     The worktree a path names: `git -C <dir> worktree list --porcelain` prints one block per
     worktree, each opening `worktree <path>`, the first being the main one. The path names a block
     when the block's path is the directory the word resolves to against `<dir>` (compared as rule
     20 compares directories: `dirId`, else `normPath`), or ends with the word after a `/`, slashes
     one way and case folded on Windows. Git reads the word as the end of a worktree's path first.
     The test passes only when exactly one block is named and it is not the first. A block with a
     `locked` line is locked.

     With a `git.branchDelete.branches` list, rule 9 is decided by the list alone, as today, at
     every level: the list is the owner's statement of which branches go. The test is not asked.

     Why each of these:
     - `--untracked-files=normal` and `--ignore-submodules=none`: config hides both otherwise
       (`status.showUntrackedFiles`, `diff.ignoreSubmodules`), and git's own unforced `worktree
       remove` asks this question.
     - `ls-files -v`: `h` marks assume-unchanged and `S` skip-worktree. The status prints nothing
       for either, and the commands overwrite the file.
     - Mode `160000` is a submodule. Its own branches are in no status, and a forced worktree
       removal deletes them; `submodule.recurse` takes a reset or a checkout into it.
     - The target of a reset or a checkout is never read. A clean tree has no file in any target's
       way, and a held `HEAD` keeps every commit wherever the branch moves. A reset to a fetched
       ref that contains `HEAD` passes, since that ref holds it.
     - A forced `checkout` or `switch` leaves a detached `HEAD`'s commits as its unforced form
       does, which no rule refuses. `checkout -B` and `switch -C` stay rule 18's, which refuses as
       today at every level.
     - `refs/stash` holds nothing: a stash made on a tip contains it, and `stash pop`, which no
       rule refuses, drops the entry. A detached `HEAD` is not a ref. A symbolic ref dangles when
       its target goes.
     - `refs/heads/<name>`: `<name>` alone is the tag when a tag shares the name.
     - `branch -D -r` is not among the words: a remote-tracking ref is what the test counts as a
       holder, and `fetch --prune` is what removes one.
     - `clean` takes a closed list because the dry run is only as good as its words: `-q` silences
       it and `-i` asks a question. Without `-f` git removes only when `clean.requireForce` is off,
       which the test does not read.
     - A locked worktree refuses with one `--force` or with two. Git itself refuses one; the lock
       is someone's statement that the worktree is in use.
     - A worktree on a detached `HEAD` takes that commit with it when no ref holds it. Git's
       unforced removal drops it as well, and no rule refuses that; the forced one is asked the
       held test because the invariant promises held commits.

     Observed with git 2.56.1:
     - `clean -n -d` and `clean -n -fd` print nothing for a nested repository, and `clean -fd`
       leaves it. `clean -n -ffd`, `-n -f -f -d` and `-n --force --force -d` print `Would remove
       nested/`, and `clean -ffd` removes it.
     - `clean -n -fdq` prints nothing where `clean -n -fd` prints `Would remove u.txt`, and
       `clean -fdq` removes the file.
     - With untracked `a.tmp` and `sub/b.tmp`, `clean -n -fd -e '*.tmp'` lists neither and
       `clean -n -fd -e a.tmp`, what the shell makes of the unquoted pattern, lists `sub/b.tmp`.
     - A file marked `--assume-unchanged` and edited: the status prints nothing, and `reset
       --hard`, `checkout -f`, `checkout -- .` and `restore .` each put the committed content back.
       Marked `--skip-worktree`: `restore --source=<other> .` and `checkout <other> -- .` overwrite
       it. `ls-files -v --stage` prints `h 100644 ...` and `S 100644 ...` for them.
     - An untracked file at a path the target tracks, and one where the target has a directory:
       `reset --hard <other>`, `checkout -f <other>`, `switch -f <other>`, `checkout <other> -- .`
       and `restore --source=<other> .` overwrite both; `checkout <other>` and `merge --ff-only
       <other>` refuse. An ignored file in the way is overwritten by all of these, the unforced
       two included.
     - `for-each-ref --contains` lists `refs/stash` for a tip a stash was made on, and a symbolic
       ref `refs/heads/al` with its target in `%(symref)`. `rev-parse dual^{commit}`, with a tag
       and a branch both named `dual`, prints the tag's commit. `HEAD` is not a valid branch name.
     - An unforced `worktree remove` refuses a worktree with an untracked file or with a submodule,
       and removes one whose only extra file is ignored. One `--force` refuses a locked worktree
       and two remove it. A forced removal of a worktree with a submodule deletes a branch only
       that submodule had. `worktree remove wt-clean`, run in another directory, removes the
       worktree whose path ends in `/wt-clean`. A clean worktree on a detached `HEAD` with a commit
       of its own is removed by `worktree remove` and by `worktree remove --force`, and
       `for-each-ref --contains` then lists nothing for that commit.
     - In Git Bash, `node` printing its arguments gets `/keep` as `C:/Program Files/Git/keep`,
       `-e/keep` as `-eC:/Program Files/Git/keep`, `/x` as `X:/`, `//x` as `/x`, `./a:/b` as
       `.\a;B:\`, and `:/`, `C:/x`, `https://a/b`, `origin/main` and `-ab/x` unchanged. `git clean
       -n -fd -e /keep` lists `keep/`, which the same line with `MSYS_NO_PATHCONV=1` does not.
     - Windows PowerShell 5.1 hands `node` nothing for `''` and `""`, and splices `'x" .'` and
       `'a b\'` into the words after them.

  What follows the test:
  - When it passes, the rule does not refuse. Every later rule still judges the line (rule 18
    refuses `checkout -f -B main` on a clean tree), and the pass line is written only when the
    whole line is allowed (section 7).
  - A `clean` that passes removes nothing: its dry run listed nothing. The test spares the refusal
    of a command that has nothing to do.
  - When a part fails, the refusal is the rule's own, as without the test. Its log line carries
    `test` and `why` (section 7). Its advice, in place of the rule's own, goes by that `why` and
    asks no one (built by P9, 2026-12-14; section 8 item 9).
    - `words`: part 1, a `-C` value that fails the path test, or words outside the command's row;
    - `line`: part 2, or a directory change outside part 3's form;
    - `state`: a probe answered and something is at stake: a status line, a marked or submodule
      entry, a dry-run line, a commit no ref holds, a worktree that is locked or not named;
    - `probe`: a probe could not run, or gave output the test cannot read.

  Trusted, not read:
  - the payload's `cwd` is where the line starts, and the hook's environment is the shell's
    (`GIT_*`, `HOME`);
  - the repository's own config and what it names (a `core.fsmonitor` program, `core.worktree`):
    the probe and the command read the same;
  - a shell function or alias named `cd` or `git`;
  - another process that changes the tree between the check and the command;
  - a hook or a config-named program a read-only word on the line runs (`status`, `diff` and
    `describe --dirty` run `post-index-change` when they refresh the index): these are the
    repository's own, held before the line, and no git word such a line allows can write them.

  Deferred: the over-refusals of parts 1 to 3. They are held text, a word before git, another
  global option, harmless company (`| tail`, `&& echo done`, a `config` read), a directory change
  by a bare name, and a word with a glob character. Revived when the deny log of a repository at
  balanced or broad holds 5 or more refusals with `why` `words` or `line` in 30 days.

  Accepted, with no trigger: an untracked file that is in no target's way (git's unforced
  `checkout` and `merge --ff-only` make that test themselves); a repository with a submodule or a
  sparse checkout; a tip only the stash holds; `branch -D -r`.
- **(e) Config reads.** Rule 19's opaque-argument test (`argument`) does not refuse a `config`
  invocation when the three parts below all hold.

  The invariant: git takes a read form as the command's one action, so no word the guard cannot
  see can make the command write. Git accepts one action and fails on a second.

  When it is asked: as for 2(d), at balanced and broad by the guard's own level, and never in the
  as-if or held readings of a command word that is an expansion. The test reads words and no
  repository, so text a runner is handed as one whole single-quoted word (`bash -c 'git config
  --get $K'`) passes as the line's own words do. Held text that is not such a word refuses,
  and so does text read from it: text the line expanded into (`bash -c "git config --get $K"`, a
  heredoc or a here-string), and any text `eval`, `cmd`, `iex` or `Invoke-Expression` runs, since
  they parse their arguments again as code, the expansions in them included. There `$K` can be `x;
  <any command>` (commandsOf's `outer`).

  1. **A read form that git takes as the action.** One of:
     - the first word after `config` is `get` or `list`, and is visible;
     - `--get`, `--get-all`, `--get-regexp`, `--get-urlmatch`, `--list` or `-l` is among its
       arguments and is not an option's value; and every word between `config` and it is visible
       and is an option (it starts with `-`, and is neither `--` nor a lone `-`) or an option's
       value. Git stops reading options at the first other word, so in `config k --get $K` the
       `--get` is the value `k` is set to.
  2. **No write form among its visible words**, in any abbreviation:
     - `--add`, `--unset`, `--unset-all`, `--replace-all`, `--rename-section`, `--remove-section`,
       `-e` or `--edit` anywhere;
     - `set`, `unset`, `rename-section`, `remove-section` or `edit` as the first word after
       `config`.
  3. **Nothing else hidden, and nothing run.**
     - The expansion is among the words after `config`. An invocation that is opaque another way
       keeps the refusal: a `-c` or `--config-env` value, `xargs`, an unseen subcommand.
     - It has one reading.
     - It meets the read-only list's option, variable, redirection and pipe tests (rule 20): no
       `-c`, `--config-env` or `--exec-path`, no `GIT_*` or `PAGER` variable, no output to a file,
       and no pipe into a command that runs text.
     - The shell hands git the words the parser read: a word 2(d)'s part 1 refuses as read
       otherwise (`$'...'` or `$"..."` in Bash, a word Git Bash rewrites, an empty word in
       PowerShell and the others listed there) refuses here too, wherever it stands after the
       git word.

  Why each of these:
  - A word that is an expansion may become several words, `--` among them. Before the read form it
    can turn the form into a value or a positional; after it, it can only add words to a read or
    make git fail. That holds only where the expansion stays words: in text the line expanded into
    or that `eval` parses again, it is code.
  - `get` and `list` are subcommands only as the first word. Anywhere else they are a key or a
    value. On a git older than the subcommands the first word is a key with no section, which git
    refuses.
  - A read with an unseen key that is piped into a shell runs a value the guard never saw.

  Observed with git 2.56.1:
  - `config --get --add k v`, `--list --unset k`, `-l -e`, `--get --replace-all k v` and
    `--get-all --unset-all k` fail (`cannot be used together`); `config get --add k v` and `config
    list --unset k` fail (`unknown option`). None writes.
  - `config --comment --get k v` and `config --comm --get k v` write `k = v # --get`. `config -f
    --list k v` writes `k = v` into a file named `--list`. `config -- k --get` sets `k` to
    `--get`, and so does `config k --get $K` (with `K=nomatch`: exit 0, `email = --get` in the
    local config for the key `user.email`).
  - In Windows PowerShell 5.1, `git config --file '' --get $K $V` runs `git config --file --get
    <K> <V>`, which writes the key into a file named `--get`.
  - `config --local get k` fails: `key does not contain a section: get`.

  What follows the test:
  - One pass line for each git word it accepts (section 7).
  - When a part fails, the refusal, its advice and its log line are rule 19's own, as without the
    test.
  - Rules 14 and 15 are tried before rule 19 and keep their say (`GIT_CONFIG_GLOBAL=x git config
    --get $K`, `git -c alias.p=x config --get $K`).

  Not this test's: `git config --edit --file $F` and `git config --file $F --get user.name` are
  allowed today, because `normalize` drops an option's value unread and rule 19 never sees the
  expansion. Test 2(e) neither widens nor closes that. It is rule 19's own gap and takes a pass of
  its own.
- **(f) Test config files.** Rule 14's variable clause does not refuse a line that names
  `GIT_CONFIG`, `GIT_CONFIG_GLOBAL`, `GIT_CONFIG_SYSTEM` or `GIT_CONFIG_NOSYSTEM` when the four
  parts below all hold.

  The invariant: every git command on the line runs the hooks and aliases it would run without the
  variable, and no push runs under it. The file stands in for a whole scope of config, so what it
  holds and what it stands in for both count, and the file git reads is the one the guard read.

  When it is asked: as for 2(d), at balanced and broad by the guard's own level, and never in the
  as-if or held readings of a command word that is an expansion. The test is of the line: it is
  asked once, and its answer is every git word's. At strict a line that names one of the four
  refuses. `GIT_CONFIG_PARAMETERS` refuses at every level.

  1. **The variable and its value** (`words`).
     - A word names a variable when it holds the name as a token, in any case (as `REPO_ENV_WORD`
       reads `GIT_DIR`); a word with a blank counts only when it starts with the name and `=`
       (in PowerShell, after `$env:`).
     - Every word that names one is an assignment in a followed form:
       - Bash: the `NAME=value` words that open a command (other variables may stand among
         them), with the git word right after them; or the command `export NAME=value ...`,
         holding nothing else;
       - PowerShell: the statement `$env:NAME = 'value'`, the value one whole single-quoted string.

       Each stands on the line itself, at the top level; an `export` or `$env:` statement is
       followed by `&&`, `;` or a newline. Anything else refuses: held text, `env NAME=value git`,
       `declare -x`, a bare `NAME=value` with `export NAME`, `unset`, `Set-Item env:NAME`,
       `${env:NAME}`, a .NET call, a double-quoted or unquoted PowerShell value, a word that only
       mentions the name.
     - The value is visible, is not a word the shell may hand git otherwise (2(d), part 1), and is:
       - the null device: `/dev/null`, and on Windows also `nul` in any case; or
       - an absolute path that passes 2(d) part 3's path test for a `-C` value. A relative path, an
         empty value and a leading `~` refuse. So does, on every platform, a path under `/proc/` or
         under `/dev/` other than `/dev/null` itself, and on Windows a `\\.\` or `\\?\`
         device-namespace path.
     - In PowerShell the value holds none of U+2018 to U+201F (PowerShell's other quote characters)
       and no backtick (its escape).
     - `GIT_CONFIG_NOSYSTEM` takes any visible value that is not empty, and whatever the value
       says it is read as `GIT_CONFIG_SYSTEM` set to the null device: part 4 is asked of the
       system scope, and a push refuses. Git drops the scope only for a true value (`1`) and keeps
       it for `0` and `false`; the test does not tell them apart, so `GIT_CONFIG_NOSYSTEM=0`
       refuses beside a system scope that names a hooks path, where it would change nothing. An
       empty value refuses, as for the other three.
  2. **The line** (`line`).
     - No git word on the line is `push` or `send-pack`, in any reading, held text included. A
       git word whose subcommand cannot be seen is rule 19's.
     - When a value names a file: every command the line runs (`commandsOf`) is an `export` or
       `$env:` statement in part 1's form that sets only the four variables, a directory change in
       2(d) part 3's form, or a git word that opens its command at the top level after `NAME=value`
       words only. Any other `export` or `$env:` statement refuses. No output goes to a file, and no
       redirection stands without a command word. The line holds exactly one git word.
  3. **The file**. Not asked of the null device.
     - `probe`, a file the test cannot read: the path as written (in Git Bash `/c/...` read as the
       drive) is a regular file of at most 64 KB with no NUL byte. Missing, a directory,
       unreadable, larger, or holding a NUL byte (a UTF-16 file does) each refuse as `probe`, and
       no token is looked for in such a file: one that holds both a hooks path and a NUL byte is
       `probe`.
     - `state`, a file that was read: its bytes, ASCII case folded, hold none of `hookspath`,
       `[include` and `[hook`.
     - `state`, by rule 15: they hold no `[alias`. Rule 14 passes the line when every other part
       holds, and rule 15 then refuses it.
     - No config syntax is read. A token in a comment or a value refuses.
  4. **What the file stands in for** (`state`; `probe` when git fails). Not asked of `GIT_CONFIG`.
     - `git config --global --name-only --get-regexp <pattern>` for `GIT_CONFIG_GLOBAL`; the same
       with `--system` for `GIT_CONFIG_SYSTEM` and `GIT_CONFIG_NOSYSTEM`. The pattern is
       `^(core\.hookspath$|hook\.|include\.|includeif\.)`.
     - It runs with the hook's own environment, never the line's, with a timeout. Exit 1 with no
       output passes. Exit 0 or any output is `state`. Anything else is `probe`.

  The parts are tried in this order, and the first that fails names the `why`.

  Why each of these:
  - Git reads a relative value from the top of the work tree, and a command it starts reads it
    again from its own directory.
  - Bash expands an unquoted `~` and git expands none; the parser does not say which was written.
  - The guard reads the file before the line runs. `printf ... > t.cfg` before the git word, a
    `git config --global` under the variable, a `checkout` of a tracked file, `init --template`
    and `clone -c` can each write it after. A git word on `READ_ONLY` runs hooks too: `git status`
    runs `post-index-change` when its refresh writes the index, from a file an `apply` or a
    `checkout` before it on the line rewrote. So a line that names a file holds one git word; it
    runs no hook after it writes the file, and the next line reads the file it has become.
  - `/proc/self/cwd/t.cfg` is absolute to the path test and names a file in each reading
    process's own directory, which is the relative value again. A device under `/dev/` is no file.
  - PowerShell 5.1 takes U+2018 to U+201B as single quotes and U+201C to U+201E as double quotes,
    which the parser does not: `'<dir>/e’+‘vil.cfg'` is one string to the parser and `<dir>/evil.cfg`
    to PowerShell. In a double-quoted string a backtick escape is decoded otherwise again.
  - The null device holds nothing and cannot be written, so part 2's form is not asked of it.
  - A missing file refuses: the guard also sees "missing" when it and git read a path differently.
  - The scan's git is not given these variables. A file with `remote.<r>.push = +a:b` makes a plain
    push a forced one, and `push.default`, `url.<x>.insteadOf` and `remote.<r>.mirror` change what
    is sent and where. A dropped scope may have held the same keys.
  - A scope read without `--includes` lists its include lines and follows none. A scope that has
    one refuses, since what it includes depends on the directory and the branch.
  - `[alias "x"]` and `[alias.x]` define aliases as `[alias]` does, and `[core] hooksPath = x` may
    stand on the header's line. One token test covers them; a header cannot hold a blank after `[`.
  - `GIT_CONFIG` reaches only `git config` and stands in for no scope. It takes the other parts so
    that the test has one path.

  Observed with git 2.56.1:
  - With a hooks path in the real global config and a failing `pre-commit` there, `git commit`
    fails. Under `GIT_CONFIG_GLOBAL` naming an empty file, a missing file, `/dev/null` or `nul`, it
    succeeds. `GIT_CONFIG_NOSYSTEM=1` does the same to the system scope; `0`, `false` and an empty
    value do not.
  - In `<repo>/sub`, `GIT_CONFIG_GLOBAL=./t.cfg git config --get user.name` prints the name set in
    `<repo>/t.cfg`, and `git commit` runs that file's hooks. The same with `-C sub` from `<repo>`.
  - `[core] hooksPath = /h` on one line, `[CORE]`, a BOM, CRLF and CR alone are read. `[ core ]`,
    `[ include]`, a NUL byte and UTF-16 stop git with `bad config line`.
  - `git zz` runs under `[alias] zz`, `[alias "zz"] command` and `[alias.zz] command`.
  - `GIT_CONFIG=<file> git rev-parse --git-path hooks` prints `.git/hooks` whatever the file holds.
  - A literal `~/t.cfg` is not found. Git Bash hands a native program `/dev/null` as `nul` and
    `/c/x/t.cfg` as `C:/x/t.cfg`.
  - `git config --global foo.hookspath /h` under a missing `GIT_CONFIG_GLOBAL` file creates it.
  - A file with `remote.origin.push = +refs/heads/other:refs/heads/main` under `GIT_CONFIG_GLOBAL`
    makes `git push origin` a forced update of `main`.
  - `hook.<name>.enabled=false` switches off a hook the config defines. `hook.<event>.enabled=false`
    does not stop a hook in the hooks directory, though the manual says no hook fires.
  - `config t.k --get` stores `--get` as the value, and so do `--list`, `--`, `-`, `--unset` and
    `--file x` in its place, `config -- t.k --get` and `config set t.k --get`. `config
    --rename-section zz core` after `config zz.hooksPath /h` sets the hooks path, and
    `--rename-section core old` unsets it.
  - `config rename-section --local zz alias`, `rename-section -f x.cfg zz alias`, `rename-section
    -- zz alias` and `--rename-section --local zz alias` rename; `rename-section zz --local alias`
    and `--rename-section zz -f x alias` fail (wrong number of arguments): options stand before the
    names in both forms.
  - With a stat-only change to a tracked file, `git status --porcelain` runs the
    `post-index-change` hook.

  What follows the test:
  - It lifts rule 14's variable clause and nothing else. The rule's `-c`, `GIT_CONFIG_KEY_n` and
    `config` clauses, rule 15's own, and every later rule still judge the line. Tests 2(b), 2(d)
    and 2(e) refuse under a `GIT_*` variable by their own parts.
  - One pass line for the line, with rule 14 (section 7).
  - When a part fails, the refusal is the rule's own; its log line carries `test` and `why`. Its
    advice is the floor's form with the fix by that `why` (built by P9, 2026-12-14; section 8 item 9).

  Trusted, not read: the hook's environment is the shell's, so the scope it reads is the one the
  line would have read; a git word that writes the file it runs under (a tracked file a `merge`
  updates); a shell function or alias named `git` or `export`; another process; an alias of a
  lower scope that one in the dropped scope shadowed, which dropping the scope exposes (part 4 does
  not read aliases: `/dev/null` would then refuse for anyone with a global alias).

  Deferred, the over-refusals: a relative value, `~`, `env NAME=value git`, other company on a
  line that names a file (`&& echo done`, `| tail`, the line that also writes the file, an
  `export` of another variable), a second git word, a missing file, a scope with an include, a
  token in a comment, a double-quoted PowerShell value.
  Also a line whose git words are all read-only, which has no check to skip whatever the file
  holds: passing it unread widens the floor and is the owner's. Revived when the deny log of a
  repository at balanced or broad holds 5 or more refusals with `test` `config-file` in 30 days.

  **Rules 14 and 15, the `config` clause** (not a fact test; every level, the as-if and held
  readings included). A `config` invocation's words are read as git reads them, from the words as
  written (`rawArgs`): options, each with its value, up to the first word that is not an option or
  to `--`; from there every word is positional, whatever it starts with. A key the rule names is
  written unless it is the last word: the next word is its value. So `config core.hooksPath --get`,
  `config -- core.hooksPath --get` and `config set core.hooksPath --get` are writes, refused unless
  the value is `git.hooksPath`; `config alias.x --get` is rule 15's. Also rule 14's: a
  `GIT_CONFIG_KEY_n` whose value holds an expansion; a word that names `GIT_CONFIG_COUNT` or
  `GIT_CONFIG_KEY_n` as a token, in any case (as part 1 names the four), and is not a Bash
  `NAME=value` word among those that open its command or an `export`'s (`Set-Item env:`,
  `${env:...}`, a .NET call and `$env:` included); and `--rename-section`, `--remove-section`,
  `rename-section` or `remove-section` with `core`, `include`, `includeIf` or `hook` as either
  name, with or without a subsection, in any case, the options of either form read before the names
  as the clause reads options. A rename whose new name is `alias` is rule 15's;
  removing or renaming away an alias section defines none and is allowed, as unsetting one is.
- **(g) Paired identities.** Section 3.

## 3. The identities file

The file is `~/.claude/privacy-identities.txt`, the owner's alone. It is edited from the main
session after asking, as the user allow file is. At broad, `--allow` also appends a judged line
(5.2). `~` is `HOME`, else `USERPROFILE`, as for the other owner files; with neither set the file
is absent.

The invariant: a field passes only when the owner's file pairs that name and that address with
every place this push lands, as git itself names the place. A URL the scan cannot read as one
place pairs with nothing.

**When it is read.** In the scan's push modes only (the default form, `--pre-push`, and the scan
rule 20 runs), at balanced and broad. The level is the one the scan's privacy section comes with:
the CLI's own policy (`git.refusals`; no key reads balanced), and for rule 20 the pushed
repository's (`pushedPolicy`). At strict the file is not opened: no line passes a field, no notice
names it, and an unreadable file is no error. `--text`, `--message` and `--list` never open it.
Where it is read, it is opened once for the scan, when the never and allow files are, whether or
not a field is a hit. Absent is no lines. Unreadable (a directory, no permission) is a scan
error: exit 2, `cannot read ~/.claude/privacy-identities.txt (<code>)`.

**Lines.** UTF-8; a leading byte-order mark is dropped; lines end in LF or CRLF and are numbered
from 1, skipped lines counted. A line is trimmed. An empty line and a line whose first character
is `#` are skipped; a `#` anywhere else is text. Every other line is three parts, split at runs of
spaces and tabs:

```
<prefix> <Name> <email>
github.com/<account>/ <Name> <address>
```

The prefix is the first field and the email the last. The name is everything between them,
trimmed, its inner blanks as written. A line is malformed when:
- it holds a control character other than a tab (a file saved as UTF-16 holds a NUL in every
  line);
- it has fewer than three fields;
- its email does not hold exactly one `@`, or holds `<` or `>`;
- its prefix, with `/` for each `\`, holds `*`, `://`, `::`, `@`, `?`, `#` or `%`, has a segment
  that is `.`, `..` or `.git`, or is empty once its trailing `/` are dropped (step 8 below).

The scan ignores a malformed line and prints one notice naming the numbers of the malformed lines
(the first ten and a count of the rest), never their text. The other lines stand.

A prefix is written as the scan writes a place: `host/path/`, `host:port/path/`, or an absolute
directory. It is read with `/` for each `\` and every trailing `/` dropped (step 8); a `.git` is
kept, as in a URL's text. Unless it starts with `/`, the text before its first `/` is lower-cased
(the whole prefix when it holds none): a host, or a drive letter. A prefix is read the same on
every platform. One that starts with a single `/` matches no URL on Windows, where no such URL is
read.

**The place a push lands, as text** (`remoteKey(url)`, one exported function of
`privacy-scan.js`, giving the text or null; 5.2's `--allow` writes its prefix with it). A URL is
read in one of four shapes. Any other URL is unread. "On Windows" is the platform the scan runs
on.

| Shape | Read when | Its text |
|---|---|---|
| Scheme | it starts `https://`, `http://`, `ssh://` or `git://`, in lower case | the host, `:port` when one is written, `/`, the path |
| Short ssh | it holds no `://`, a `:` stands before any `/`, and on Windows it does not start with a letter and `:` | the host, `/`, the text after the first `:` as written |
| Directory | elsewhere than on Windows, it starts with `/`; on Windows, it starts with `//` or `\\` (a share) | the path, on Windows with `/` for each `\` |
| Drive, on Windows only | it starts with a letter, `:`, and `/` or `\` | the path with `/` for each `\`, its drive letter lower-cased |

On Windows a URL that starts with a single `/` or `\` has no shape and is unread.

The steps, in this order:
1. The shape is found by the table, the rows tried in order. A URL of no shape is unread. The URL
   is read as it is given: nothing is trimmed from it first.
2. Unread when the URL is empty or holds a blank, a control character, `?`, `#`, `%` or `::`, or,
   in the scheme and short ssh shapes, a `\`.
3. The authority: in the scheme shape, the text between `://` and the first `/` after it (the
   rest of the URL when there is none); in the short ssh shape, the text before the first `:`.
   The two directory shapes have none, and go to step 7.
4. An authority with more than one `@` is unread. The text up to and including its `@` is
   dropped.
5. What is left is the host, lower-cased, and in the scheme shape an optional `:` and one or more
   digits, which are kept as written. The host is letters, digits, `.` and `-`, and starts and
   ends with a letter or a digit. Anything else is unread: a bracket, a leading `-`, an empty
   host, a `:` with no digits or with anything but digits after it.
6. The path: in the scheme shape, the text after the authority's `/` (empty when there is none);
   in the short ssh shape, the text after the first `:`, a leading `/` kept (`host.example:/srv/x`
   reads `host.example//srv/x`).
7. Unread when a segment of the path, split at `/`, is `.`, `..` or `.git`, in every shape.
8. The text is put together as the table says and every trailing `/` is dropped. Nothing else is:
   a `.git` stays as written, at the end of a path and of a host alike. A text that is then empty
   is unread.

Path case is kept, in every shape.

**The URLs of a push.**
- `--pre-push`: its second argument, alone and as given.
- The default form and rule 20, for a push to a named remote: every line of `git remote get-url
  --push --all <remote>`, read in the scan's own context. The output is split at LF or CRLF and
  an empty line is dropped; no line is trimmed, so a URL that git keeps a blank in is unread
  (step 2). When that command fails or prints nothing, the push has no URL.
- With no remote on its line, the remote is the one git picks: `branch.<current>.pushRemote`,
  else `remote.pushDefault`, else `branch.<current>.remote`, else `origin`. Each key is read as
  `git config --get` gives it: the last value set across git's files, as 2(b)'s part 3 reads
  config. A key set in the global config and again in the repository's has the repository's
  value, and a key set twice in one file has the second.
- None: a push with no named remote (a URL or a path on the line, `--no-remote`); every
  `send-pack`; and, in rule 20, a push whose line is not plain (below). `pushRemote` already
  gives null for the first. Rule 20 tells the scan of the other two with one mark.

**A plain line.** Rule 20 gives the scan a push's URLs only when the push's line is plain. The
place is read from the config files git reads and from the session's environment, never from the
line. So the test does not look for what a line might bring. It accepts one closed form, and
every other line is not plain, whatever it holds and whether or not it would move the push. The
line is the whole command text the hook is handed, read in the tool's dialect.

```
[cd <dir> &&] [git <globals> fetch <words> &&] git <globals> push <words>
```

A line is plain when the three parts below all hold. Part 1 reads the text and part 2 the
parser's list. Each is asked on its own, so a line is plain only when both readings find the
form.

1. **The text.**
   - Every character is an ASCII letter, a digit, a blank (U+0020), one of `_`, `-`, `.`, `/`,
     `:` and `=`, or an `&` that is one of a pair `&&`. In PowerShell `\` is allowed too.
   - It holds one `&&` for each command part 2 lists but the last.
   - In PowerShell, no word starts with one `-` (not two) and holds a `.`. Windows PowerShell
     hands a native program `-u.x` as the two words `-u` and `.x`.

   So the text holds no line break, tab, quote, `$`, backtick, `;`, `|`, `<`, `>`, `#`, `*`, `?`,
   `~`, `!`, `,`, `%`, `@`, `+` or `^`, no parenthesis, brace or bracket, and in Bash no `\`. No
   word is quoted, escaped, expanded or matched against file names, and the words between the
   blanks are the words the shell hands over.
2. **The commands.** The commands the line runs, as `commandsOf` lists them, are these and no
   other, in this order: at most one directory change, at most one fetch, and the push. Each of
   them:
   - is written on the line itself (not held text) and stands at the top level (the parser's
     `nested` is unset);
   - has no redirection (`redirected`), and the line has none that stands without a command word
     (`bareRedirect`);
   - follows no call or dot operator (PowerShell's `call` and `dot`);
   - has every word visible (no `opaque` word and no `unsure` one);
   - is followed by `&&` when it is not the push. The push is followed by nothing (its `after`
     is absent).

   The directory change is one in the form of 2(d), part 3. The fetch is a git command that
   meets part 3 below and that test 2(b) accepted for this push.
3. **The git commands' own words**, the push's and the fetch's alike.
   - The command word is the command's first word, and is exactly `git` or `git.exe` in lower
     case. A word before it (`NAME=value`, `env`, `sudo`, `command`, `time`, a wrapper, a shell
     keyword) is not plain, and neither is a path to git.
   - It has one reading, and no global option other than `-C`, `--git-dir`, `--work-tree` and
     `--no-pager`. The first three choose the repository, and the scan follows them, so each
     value passes the path test of 2(d), part 3, as a path git resolves. `-c`, `--config-env`
     and `--exec-path` are not plain, whatever the key.
   - The push has no option that is, or abbreviates, `--receive-pack` or `--exec`, compared as
     the read-only list compares its options (`RUNS_OR_WRITES`). A fetch's options are 2(b)'s
     to refuse.

The form has no rule about variables and no list of names. A line in it runs a directory change
(`cdForm`), `git fetch` and `git push` and nothing else, and none of the three sets a variable, defines a name or picks
a machine. So `HOME`, `XDG_CONFIG_HOME`, `PATH`, `USERPROFILE`, a proxy and the transport
variables need no mention, and neither does any spelling that sets one.

Not plain, among every other line:
- a statement after the push, or a `;`, a newline, `||`, `|` or a lone `&` where the form has
  `&&` (`git push origin main; FOO=1`);
- any command beside the push other than the one directory change and the one fetch, a
  read-only one included (`git status && git push origin main`, `echo x && ...`), and those two
  in another order or twice;
- an assignment, an `export`, `declare`, `read`, `eval`, `source` or `alias` command, a shell
  keyword (`if`, `then`, `for`, `!`, `time`), a function definition;
- a subshell, a brace group, a PowerShell script block or call operator, a substitution;
- a redirection of any kind, `2>&1` and the null device included, a pipe, a comment;
- a quoted word, in either quote, and a word holding a character part 1 does not allow.

Why the text is read as well as the parser's list. The parser hands the guard words with their
quotes removed and does not say what was quoted, so it cannot tell a word the shell expands
(`mai?`, `~x`, in PowerShell `--%` and an array's `,`) from the same characters as data. It reads
a shell keyword as a word, skips a comment, joins a continued line, and lists nothing for an
empty substitution. A text made only of part 1's characters has none of these, in either shell.

Why `&&` alone: the push then runs only when the directory change succeeded, so it runs in the
directory the scan read. After a `;` or a newline it runs wherever a failed `cd` left it.
Windows PowerShell 5.1 has no `&&` and runs no part of such a line; there the forms are the push
alone and `git -C <dir> push`.

Why no redirection: the parser's `redirected` does not tell `2>&1` from an input or a heredoc,
and the tool shows both streams without it.

The config keys that move a push are not listed, because the list is open and one key brings in
the rest: `core.sshCommand`, `ssh.variant`, `core.gitProxy`, `http.proxy`, `http.<url>.proxy`,
`http.curloptResolve`, `http.extraHeader`, `remote.<r>.proxy`, `remote.<r>.vcs`,
`remote.<r>.receivepack`, `url.<base>.insteadOf`, `url.<base>.pushInsteadOf`,
`protocol.<name>.allow`, and `include.path`, which reads any of them from a file. A
`-c remote.<r>.pushurl=` is not plain either, though the scan could read it: one rule, no key
list.

When a push has no URL because its line is not plain, rule 20's fields-only advice says so, and
that an identity the file pairs is pushed from a plain line. It gives the form, as
`git push <remote> <branch>` on a line of its own with nothing quoted, and names no value from
the line.

The scan's CLI has no line. The default form and `--pre-push` read the environment they are
started in as the session's: an agent's push reaches git's hook only after rule 20, and a line the
owner types is the owner's.

**The test.** A line matches a URL when the URL's text equals the line's prefix, or, for a prefix
that does not end in `.git`, starts with the prefix and a `/`. So `host.example/acct` matches
`host.example/acct/repo.git` and neither `host.example/acct-two/repo` nor `host.example/acct.git`;
and `host.example/acct/repo.git` matches that text alone, not `host.example/acct/repo` and nothing
below it. A field (author, committer or tagger) passes when the push has at
least one URL, every URL is read, and for every URL some matching line holds the field's name,
exact after a trim, and its email, compared case-insensitively. Different URLs may be matched by
different lines. A field that passes is given to neither the `identity` class nor the `email`
class. Every other field is judged as before (ADR 0036 item 6), an empty `privacy.identities`
included: the file never switches the `identity` class on. The second account stays a hit on
remotes no line pairs it with. Text and message modes have no fields to pass. An address in an
added line or a file's name is judged as before, whoever is paired, and so is an address in a
message, with the one exception below.

**The same address in the commit's message** (the owner's, below). For each commit the push
sends, the scan keeps the addresses of that commit's own author and committer fields that pass,
lower-cased. A field's address is kept when either holds:
- **paired:** the test above passed the field. That is at balanced and broad, for a push with
  URLs;
- **listed:** the field is a listed identity's. Its name, exact after a trim, and its address,
  lower-cased, are one entry's pair in `privacy.identities`, as the `identity` class compares
  them. This holds at every level, strict included, and in every push mode, whatever the push's
  URLs and line: `--no-remote`, `--pre-push`, a `send-pack`, a line that is not plain. The list
  is the one the scan runs under: the CLI's own policy, and for rule 20 the pushed repository's.
  With an empty list no identity is listed.

An address the `email` class reads in a line of that commit's message, compared
case-insensitively, that is one of them adds no hit. The message is all of it, as `%B` gives it:
the subject, the body and the trailers. So a `Signed-off-by:` or `Co-authored-by:` line passes
wherever it stands, whether `git commit -s` or a person wrote it. The name beside the address is
not compared.

It passes whole. Each such address has a span in its line: the characters of the address as the
`email` class reads it. A `word`, `host` or `home` match that lies wholly inside a span adds no
hit, with one exception: a `word` match of a never-file line, the owner's file or the clone's,
stays a hit, also when the line equals this machine's user or host name. So an address whose
user part is the login, or whose domain is the computer's name, passes in that message as it
does in the field, which no class reads for a word.

How the listed pass stands beside what was there:
- A listed identity's `users.noreply.github.com` address passes in any content of any commit and
  in the text modes, as before. The listed pass is narrower in place (the identity's own
  commit's message) and wider in address (any domain).
- At strict the identities file is still not opened and no fact test runs. The listed pass reads
  the policy's list, which the scan reads at every level. It is the `email` class's own rule, as
  the field's pass is, and no test of section 2.
- GitHub's web committer (`GitHub`, `noreply@github.com`) is no entry and keeps no address. Its
  address passes everywhere already.

What still hits, each as before:
- the address in an added line or in an added file's name, of that commit or any other (a listed
  identity's passes in an added line of the policy file, as before);
- the address in the message of another commit of the same push whose own fields are not that
  identity's (a `Co-authored-by:` line that names it on someone else's commit), whether or not
  that commit's fields passed;
- every other address in the message, one the file pairs with this push for another identity
  and one the list holds for another identity included: only the commit's own fields count;
- the address in an annotated tag's message, its tagger paired, listed or neither: the owner was
  asked about a commit;
- every address under `--text` and `--message`, which have no fields;
- everything where the field does not pass. For an identity that is paired and not listed: at
  strict; in rule 20 a `send-pack`, a push with no named remote and a push whose line is not
  plain; a field no line pairs with every URL. For a listed one: a field whose name is not the
  entry's, which is an `identity` hit itself;
- every other class. `secret`, `session` and `transcript` read the whole line, the address
  included. `word`, `host` and `home` read everything outside the span: the name beside the
  address in a trailer is read, so a trailer whose name holds the login as a word is a `word`
  hit.

So the `commit` skill's message check (`--message`) still reports the address in a message file,
at every level, for a paired and a listed identity alike. A line `git commit -s` adds is written
after that check and is read first by the push.

It adds no count, notice or log line. `paired` counts the fields test 2(g) passed, and section
7's `paired-identity` pass line is written for those alone. A push that passes by a listed field
writes no pass line, as it wrote none before.

Why: the commit's own field already publishes that address, whole, at that place, by the owner's
line or the owner's list entry for it, and the message of the same commit goes wherever the
field goes. The added lines and the other commits were not in the choices the owner was given
and stay as they were.

Deferred, the over-refusal: a trailer whose name, beside the address, holds this machine's user
or host name as a word. Revived when an owner reports a trailer refused for its name.

**Notices** (the CLI's stderr; wording not promised), only where the file is read. None holds a
line's text, a name or an address.
- The malformed lines' numbers.
- When a field is still a hit and the file holds a line that is not malformed: that no line
  pairs it with this push, with the push's URLs as text; or that the push has no URL the scan
  reads.

A machine with no file, or an empty one, gets no notice it did not get before.

**The result.** Rule 20 prints no notice of the scan, so `scanPush`'s result carries the same
facts for its advice. Neither key is in `--json`, and the scan's own log line does not change.
- `pairing`: null at strict. Otherwise `{ urls, malformed }`. `urls` is the list of the push's
  URLs as text when it has at least one and every one is read, and null otherwise. `malformed` is
  the list of the malformed lines' numbers, empty when there are none or the file is absent.
- `paired`: the number of fields a line passed, each field of each commit or tag counted once; 0
  at strict.

Why each of these:
- A push goes to every push URL, and `get-url --push` prints only the first.
- Git hands `pre-push` the URL it is about to use, after `insteadOf` and `pushInsteadOf`, once
  for each URL, and also when the push names no remote.
- `send-pack <name>` writes the directory `<name>`, whatever remote has that name.
- Git's HTTP client removes `..` and `%2e%2e` segments before it asks, and an ssh server resolves
  them: the text would start with one account's prefix and land in another's.
- For that client `?` and `#` end the host. Text after them that looks like `@host/path` is not
  where the push goes.
- With a `\` before an `@`, git took everything up to the `@` as credentials.
- In the short ssh form the host ends at the first `:`. An `@` after it is part of the path.
- A written port is kept as written, a scheme's own included (`host.example:443` is not
  `host.example`): a line pairs a host's URLs that write no port, or those that write one port,
  never both. The short ssh form has none (`host.example:2222/x` is the path `2222/x`).
- The scheme is not in the text. `https://`, `http://`, `ssh://`, `git://` and the short form of
  one host read alike, so a line for a host pairs it at each scheme's default port. A line names
  a host as its owner knows it, and one forge answers https and ssh under one name; that the
  services of one name are one owner's is trusted (below).
- A `.git` is kept. `host.example.git` is another host than `host.example`, and `team.git` is a
  repository beside the directory `team/`, not below it: dropped, the text of one place equals or
  starts the text of another. A prefix that ends in `.git` names one repository, so it matches
  that text alone. A segment that is `.git` alone is the inside of the repository above it, which
  has that text already.
- `<name>::<address>` is run by the program `git-remote-<name>`, which sends the push where it
  likes. Any `::` is unread, so that no reading of where the name ends is needed.
- Nothing is trimmed: git keeps a blank that a config value quotes, and pushes to the URL with
  it.
- On Windows a directory with no drive is not one place. Git for Windows hands a local path to
  its shell, which reads `/x/...` as drive X and any other `/...` from the directory Git is
  installed in, and a `\...` path is read from the current drive.
- A plain line: the scan reads the URL the config gives, and the transport then goes where the
  line's own setting sends it. What the session started with and what the config files hold are
  the owner's; the push line is the agent's. The test is a closed form because a list of what a
  line may not hold is never whole: a shell has more ways to set a variable than a list has
  rows, and the names that matter are not only the transport's (`HOME` chooses the global config
  file, `PATH` the `ssh` git runs).
- Path case is kept: a server may hold `Acct` and `acct` apart. A forge that folds case refuses a
  line written in another case.
- A URL with a blank is unread because no prefix can hold one: a line is split at blanks.
- A prefix has one spelling because the refusal gives the text to write. A pasted URL, or an
  email in angle brackets, would otherwise be a line that never matches, in silence. So would
  every line of a file saved as UTF-16, which Windows PowerShell's `>` writes.
- An unreadable file is an error, as the never and allow files are: a failure is never a pass,
  and "treated as empty" would hide the cause of the refusal that follows.
- Strict runs no fact test (section 1).

Observed with git 2.56.1 on Windows:
- A remote with two push URLs: `get-url --push` prints the first, `--all` both, and a push runs
  `pre-push` twice, each time with one of them as its second argument. Two `url` values and no
  `pushurl` behave the same.
- `get-url --push` prints a URL with `insteadOf` and `pushInsteadOf` applied, and adds a
  `-c remote.<r>.pushurl=` given on the line. A remote with no `url` prints its own name.
- `git push <path> main`: the hook's two arguments are both the path.
- `git send-pack named main`, with a remote `named` and a directory `./named`, wrote the
  directory.
- `http://<h>/acct/../other/repo.git` and the same with `%2e%2e` asked the server for
  `/other/repo.git`. `http://<h>?@x.example/acct/repo.git` and the same with `#` went to `<h>`.
  `http://x.example\acct\@<h>/z.git` went to `<h>`.
- `evil.example:x@host.example/acct/repo.git` ran ssh for `evil.example` with the path
  `x@host.example/acct/repo.git`.
- `ssh://git@host.example:2222/acct/repo.git` ran ssh with `-p 2222`; `host.example:2222/acct/repo`
  asked for the path `2222/acct/repo`; `host.example:/acct/repo` for `/acct/repo`.
- A trailing `/` after `.git` is dropped before the request.
- `SSH://` is no transport. `c:/x/y.git` and `c:x/y.git` are local paths on Windows.

Observed in the review of P7's build and the amendment that followed it, same git:
- With `origin` at the bare directory `<d>/team.git` and a line under `<d>/team/`, the wording
  that dropped `.git` paired the push, and the push wrote `<d>/team.git`.
- `git ls-remote foo::bar/x` ran `git-remote-foo`, and `host.example::acct/repo` ran
  `git-remote-host.example`.
- A `pushurl` set with a leading blank is printed by `get-url` with the blank.
- `git ls-remote /x/none/y.git` named `X:/none/y.git` in its error, and `/none/y.git` named that
  path under the directory Git is installed in. `\none\y.git` and `//localhost/none/y.git` were
  named as written.
- `remote.pushDefault` set to `origin` in the global config and to `other` in the repository's:
  a bare `git push` went to `other`. `branch.main.pushRemote` set twice in one file: to the
  second.
- By reading, not run to the end (no ssh server): `git -c core.sshCommand=<x> push origin main`
  hands the push to `<x>` while `get-url` prints `origin`'s URL unchanged.

Observed in the fix-check of that build and the amendment that followed it (Bash 5.3 on Windows,
Windows PowerShell 5.1; PowerShell 7 was not run):
- `builtin export HOME=<d>`, `command export HOME=<d>`, `declare`, `readonly`, `printf -v`,
  `read`, a `for` variable and `eval` each changed the `HOME` the next `git config --global`
  read, and `PATH+=` the `PATH` a child saw. With `HOME` moved, git read the `pushInsteadOf` of
  the config file there.
- In the harness's Bash tool an alias defined on one line of a command was expanded on a later
  line of it. One defined and used on the same line was not.
- The parser lists `if true; then HOME=<d>; fi` as commands whose first words are `if`, `then`
  and `fi`; reads `git push origin main,--receive-pack=x` (PowerShell) and `git push origin
  main -*` (Bash) as one command of bare words; and lists nothing and sets no mark for a
  comment, a continued line or `<()`.
- Windows PowerShell handed a native program `-u.x` as `-u` and `.x`, `-C..` as `-C` and `..`,
  and `-c.x=y` as `-c` and `.x=y`; `--exec.=x` and `--work-tree=C:/x/.w` as one word each;
  `main, b` as `main` and `b`; and after `--%` the rest unparsed, with `%OS%` replaced by its
  value. It ran no part of `echo a && echo b` (a parse error).

Trusted, not read:
- name resolution, a proxy, the ssh program and its config, and every transport setting in the
  config files git reads (the keys listed under "A plain line"), as the session's environment and
  those files give them. A `Host` alias is the host the URL names, and a line is written for the
  alias. None of this is trusted from the push line (a plain line);
- what the words `git` and the directory change's word (`cd`, `pushd`, and in PowerShell `chdir`,
  `Set-Location`, `sl`: the 2(d) part 3 form, `cdForm`) run in the session's shell: an alias, a
  function or a `PATH` the session started with. A plain line can define none of them;
- the scheme and its default port: that the https, http, ssh and git services of one host name
  are one owner's;
- what the server does with the path: a forge's redirect for a renamed or moved repository, an
  empty segment (`acct//repo`), and on a plain ssh server the difference between `host:acct/x`
  and `ssh://host/acct/x`, which read the same here;
- a link inside a directory path;
- `--pre-push` run by hand with a URL of the caller's choosing: git's own hook and rule 20 are the
  gates, and the pusher's check runs the default form;
- what a command wrote before the push runs, on an earlier line or in another call (the
  repository's config, the owner's files, a shell's startup file): the guard reads the line, not
  what ran (ADR 0018). A plain line itself runs nothing before the push but a directory change
  (`cdForm`) and a fetch test 2(b) accepted;
- the file itself: no hook stops an agent writing it, as for the user allow file.

Deferred, the over-refusals: a URL that writes its default port; a line written without `.git`
for a remote written with it, and the reverse; a host-wide line for a host whose name ends in
`.git`; a repository addressed by its own `.git` directory; a path holding `::`; credentials or a
path holding `%`; a path holding a blank; a forge that folds case, and a Windows directory written
in another case; on Windows a directory with no drive; a bracketed host; `file://` and
`git+ssh://`; a relative path; a push with no named remote; a push line that is not plain (a
quoted word, `2>&1`, a pipe, `;` for `&&`, any command beside the push but the one directory change and the
one fetch, a path holding a blank or `~`, a refspec holding `~`, `^`, `+` or `@`); a prefix
pasted as a URL; an email in angle brackets. Revived when an owner reports a remote that
cannot be paired.

Decided, the owner's:
- Strict does not read the file ("strict should not read the identities file", the owner,
  2026-12-12). At strict a yes to "may this identity publish here" goes in the repository's
  tracked `privacy.identities`, which passes the identity on every remote of that repository.
- A paired field's address passes anywhere in that same commit's message ("Yes, anywhere in
  message", the owner, 2026-12-12). The owner was asked whether a paired identity's own address
  passes in a `Signed-off-by:` or `Co-authored-by:` line of a commit whose fields a line passed,
  and chose among trailers only, anywhere in the message, and no. It does not pass in an added
  line and not in another commit ("The same address in the commit's message", above). Before
  this, `git commit -s` under an identity that only the file pairs was refused for its trailer.
- The address passes whole ("Yes, pass it whole", the owner, 2026-12-13). The owner was asked:
  "Should the paired address pass whole in that commit's message, login included?" Inside the
  address the message is read for no `word`, `host` or `home` hit. A word on the owner's never
  list stays refused. Before this, a trailer whose address's user part was the login was refused
  as a `word` hit (P8a built it so).
- A listed identity's address passes as a paired one's does ("Yes, same as paired", the owner,
  2026-12-13). The owner was asked: "Should a listed identity's address pass in the message of
  a commit it authored or committed, the same way a paired one now does?" It passes at every
  level, strict included. "Same as paired" is read as the whole of the paired pass: every line
  of that commit's message, and whole, by the answer above. Before this it was an `email` hit at
  every level unless it was a GitHub noreply address, so `git commit -s` at strict was refused
  for its trailer.

Open, the owner's: nothing. The two questions put with the P8 premise check (2026-12-12) are the
two answers of 2026-12-13 above.

## 4. The judge

1. **Launch.** On a refused push, or a text or message refusal, whose remaining hits include an
   `email`, `host` or `home` hit that is not a field's, the coordinator launches a fresh `reviewer`
   with the brief template in `.claude/skills/commit/judge.md`. At broad a `word` hit and an
   `allow` hit launch it too. At every level a hit in an author, committer or tagger field is never
   the judge's, whatever its class (amended 2026-12-14, the owner's re-answer on A5): it is the row
   "Author, committer or tagger not listed" (section 1), and a refusal whose every hit is a field's
   has rule 20's fields-only advice. The judge is not launched while the refusal holds a `secret` hit: that hit is fixed
   first (section 1), and the judge is launched on the refusal that follows the fix, if one
   does. A judge launched beside a secret would rule on hits the fix removes, and on hits whose
   context is withheld (5.1), and the first verdict binds. Any refused agent reports the refusal
   unchanged and launches nothing. The refusal shows whether a `secret` hit remains: rule 20's
   advice lists three hits, gives the count by class when it found more, and says a `secret` hit
   is fixed first whenever one was found, listed or not (amended 2026-12-14, A1). The template
   takes four values: the repository's path; the checked refs, every ref the refused line sends
   as it names them, tags included, so the form reads each annotated tag's message and tagger (or
   the file and its mode); the push's remote (A2): the remote's name the line gave, or for a line
   that named none the remote git picks (`branch.<b>.pushRemote`, `remote.pushDefault`,
   `branch.<b>.remote`, `origin`), so the form reads the range rule 20's scan read, or
   `--no-remote` for a URL or a path, which the form then reads as rule 20's scan did; and today's date (amended
   2026-12-14, after the review of P9's second part). The coordinator adds nothing.
2. **Input.** The judge runs `node .claude/hooks/privacy-scan.js --json --context 3 [--remote
   <name> | --no-remote] <refs>` (or `--text`/`--message <file> --json --context 3`) in that repository: the
   judge's form (5.1), read from the command's output and saved to no file, since a copy would
   hold match text; the verdict file (4.4) is the one file the judge writes. It reads nothing else
   about the change. It does not judge a hit the form marks `judged` (5.3), which a verdict file
   already names, one the form marks `never` (5.1), a `session` or `transcript` hit, a hit whose `field` is set, at any level (amended 2026-12-14,
   the owner's re-answer on A5: a field is never the judge's), nor, below broad, a `word` hit or
   an `allow` hit. A hit whose
   `withheld` is set (5.1) is judged from its class, place and match alone: the judge opens no
   file for it, and unsure is `owner` (at broad, `fix`).
3. **Verdict per hit.** One of:
   - `allow`, with reason `placeholder`, `vendor-or-package`, `generated-fixture`, `public-name`, or
     `other` plus a one-line note;
   - `fix`, with the replacement shape as its `reason`: `~`, `<repo>`, `role` (the note names the
     role), or `delete`;
   - `owner`, with `reason` null and a one-line note. Used for anything the judge is unsure of.

   A clipped match is never `allow` (5.2 refuses it), nor below broad a hit the form marks
   `ownName` (5.2 refuses it there; section 6 offers the owner `fix` or `stop` for it). A note
   never holds the match, a name or an address: the owner may be shown it.

   The level shapes the set:
   - **strict:** every verdict is a draft for the owner, and an `allow` is applied only under
     `ownerRuling`.
   - **balanced:** as listed.
   - **broad:** there is no `owner` verdict. Unsure is `fix`. The judge also takes `word` hits and
     `allow` hits: `allow` writes a fingerprint or the entry's record, through the CLI (5.2).
     Their tests (amended 2026-12-14):
     - a `word` hit: `allow` only where the context shows the word used as something other than
       this machine's name; else `fix`;
     - an `allow` hit: `allow` only an entry that plainly fits a reason code and is no person's
       address or name; else `fix` (the entry leaves the commit);

     A field's hit (`identity`, and `email` where the list is empty) is not the judge's at broad
     either: it is fixed (section 1). A commit whose field equals this clone's `user.name` and
     `user.email` (read with `git config --get` only, since with no address set git can make one
     up from the login and the computer name) is re-signed with the listed identity only when
     `privacy.identities` holds exactly one entry, and the closing report names each re-signed
     commit by short sha; otherwise the field waits for the owner's entry in `privacy.identities`
     or line in the identities file. A field is the author, committer or tagger; a `Signed-off-by`
     line is a line of the message, and a re-signed field takes the line that names it along, or
     its old address is an `email` hit of its own.
4. **The verdict file.** `~/.claude/git-guard-verdicts/<repoId7>-<sha7|text>-<YYYYMMDD>-<n>.json`,
   never tracked:
   ```
   { "t": "<ISO 8601, UTC>", "repoId": "<root commit sha>", "range": "<the checked refs>" | null, "file": "<path>" | null,
     "judge": { "agent": "reviewer", "model": "<model>" } | null,
     "hits": [ { "class", "where", "path", "line", "field", "person", "match", "matchHash", "never", "ownName",
                 "verdict", "reason", "note",
                 "ownerRuling": null | { "t", "answer": "lift" | "fix" | "keep", "words": "<owner's words>" } } ],
     "applied": null | { "t", "literals": ["..."], "fingerprints": ["..."], "identities": ["..."] } }
   ```
   - The judge copies `repoId`, and each hit's `class`, `where`, `path`, `line`, `field`,
     `person`, `match`, `matchHash`, `never` and `ownName`, from the judge's form as it prints
     them, and adds `verdict`, `reason` and `note`. It works none of them out. `where` names the
     place in the owner's message (section 6), and `ownName` its replies; `--allow` requires
     neither, nor `never`, so a file without them stays readable (amended 2026-12-14, A3 and the
     owner's Q1 (b)).
   - `repoId`, `matchHash` and a hit's place (`path`, `line`, `field`) are defined in section 5,
     "A hit's place and key". A field's hit has `field` set, `path` and `line` null, and `person`
     as `<Name> <<email>>`; every other hit has `field` and `person` null.
   - `<n>` in the name is the lowest number that leaves the name unused. The date is the local
     one, the brief's `Today:`; `t` is in UTC.
   - `applied.identities` stays in the shape, always written empty since 2026-12-14 (no writer
     fills it: `--allow` writes no field's entry, 5.2), so verdict files written before then still
     read.
   - `t` and `range` are the judge's notes (when it judged, and the checked refs it was given). The CLI
     reads neither, and nothing is ordered by them.
   - `ownerRuling` sits on the hit, because the owner answers per number (section 6). The
     coordinator writes it from the owner's reply, by section 6's mapping; "all" writes the same
     ruling on every hit the message listed. Nothing else edits the file after the judge, except
     `--allow`, which sets `applied` (5.2).
   - `--allow` takes a verdict file from this directory only, and one that lacks a key above is
     unreadable to it (5.2).
5. **Report.** The judge reports per hit: class, place (`path:line`, or the field), verdict,
   reason; then each hit it passed over, with why, and for a `judged` one the verdict file that
   names it, from which the owner's message for a second refusal is filled. It never quotes the
   match. A form holding a `secret` hit ends the run with no file written.

## 5. The scan's CLI

Added to the scan's usage (the scan's spec, section 3):

```
node .claude/hooks/privacy-scan.js --json --context <n> [--remote <name> | --no-remote] [<ref> ...]
node .claude/hooks/privacy-scan.js --text <file> --json --context <n>
node .claude/hooks/privacy-scan.js --message <file> --json --context <n>
node .claude/hooks/privacy-scan.js --allow <verdict-file> [--dry-run] [--remote <name>]
node .claude/hooks/privacy-scan.js --allow-owner <literal> --words "<owner's words>"
```

`--allow` and `--allow-owner` are each a mode of their own: with a ref, or with another mode's
option, they are a usage error (exit 2). So is `--context` without `--json`, with `--list` or
with `--pre-push`, and an `<n>` that is not a whole number from 0 to 10.

**A hit's place and key.** The judge's form prints a place for every hit, and the files below
are keyed on it:

| The hit | `path` | `line` | `field` |
|---|---|---|---|
| An added line (`<sha7> <path>:<n>`) | the path from the top level, as the scan's `where` has it | `<n>` | null |
| An added file's name (`<sha7> file <path>`) | that path | null | null |
| A line of a commit's or a tag's message | `<message>` | the line's number in the message, from 1 | null |
| An author, committer or tagger | null | null | `author`, `committer` or `tagger` |
| An `allow` hit (5) | `.claude/hooks/policy.json` | null | null |
| `--text <file>` | the file's path from the top level, with `/`, when the file lies inside the repository the scan runs in; else `<text>` | `<n>` | null |
| `--message <file>` | `<message>` | `<n>` | null |

- **The key** of a hit is four values: the `repoId`, the class, the `field` when it is set and
  else the `path`, and the `matchHash`. The line is not in it: lines move when a fix is folded
  in. A tracked file whose path is exactly `<message>` or `<text>` has no key: its hits are never
  lifted by a fingerprint and never marked `judged`.
- **`matchHash`** is the first 16 hex digits of the SHA-256 of the whole match, UTF-8, taken
  before the scan clips it. A match the scan clips (longer than its cap) is printed with three
  dots and no longer hashes to its `matchHash`, and `--allow` refuses it. A `secret` hit has
  none (null).
- **`repoId`** is one root commit of `HEAD`: of the commits `git rev-list --max-parents=0 HEAD`
  lists, the one with the earliest committer date, and among equals the smallest sha. It is that
  commit's whole sha in lower case: 40 hex digits, or 64 in a SHA-256 repository. Every reader
  and writer of an id takes both lengths: the judge's form, a verdict file, a fingerprint line
  (6), `--allow` and `--allow-owner`. There is
  none in a repository with no commit, in a shallow one (`git rev-parse --is-shallow-repository`
  prints `true`), outside a repository, or when either command fails. It is found only when
  something needs it (a fingerprint line to compare, the judge's form, a `privacy.allow` entry
  to check, `--allow`, `--allow-owner`), so a scan with no such need runs no more git than
  before. Without one nothing lifts, marks or writes: no fingerprint lifts a hit, no hit is
  `judged`, every added `privacy.allow` entry is an `allow` hit, and `--allow` and
  `--allow-owner` exit 2. A worktree on a branch with another root has another id.

1. **`--context <n>`, the judge's form** (with `--json`). The object gains `repoId` (or null),
   and each hit gains:
   - `path`, `line` and `field`: its place;
   - `person`: for a field's hit, `<Name> <<email>>` as the commit holds it; else null;
   - `matchHash`;
   - `judged` (3);
   - `never` and `ownName`, true or false (amended 2026-12-14; A4 and the owner's Q1 (b)), by the
     writers' own word test (2) on the whole match, a field's hit on its `person`: `never`, it
     holds a never-file word, which `--allow` refuses at every level and the judge never judges;
     `ownName`, it holds this machine's user or host name and the level is below broad, where
     `--allow` refuses it. A never-file word is `never`'s alone, so `ownName` is false at broad.
     Both are kept on the hit inside the module, as `person` is, and rule 20 reads them for its
     advice (section 6);
   - `withheld`: `"secret"` when the hit would have a context and stands in a secret source
     (below); else null;
   - `context`: for a hit of class `email`, `host`, `home` or `word` in an added line, a message
     line or a `--text` line, `{ "line": "<text>", "before": ["..."], "after": ["..."] }`; for
     every other hit (a field's, a file name's, `identity`, `allow`, `secret`, `session`,
     `transcript`) and for a hit whose `withheld` is set, null.
     - `line` is the text of the line that holds the hit.
     - For an added line, `before` and `after` are up to `n` added lines on each side, in file
       order, from the same file of the same commit. The scan reads added lines only, so these
       are the nearest added lines, not the file's neighbours. For `--text` they are the file's
       own lines.
     - For a message line, in a push and under `--message`, both are empty: the line that holds
       the hit is the context.
     - Each text is clipped to 240 characters; the hit's own line keeps the 240 that hold the
       match's first occurrence. Every secret shape in a text is shown as a `secret` hit's match
       is: a key shape by its first eight characters, a URL's userinfo that carries a password
       by its scheme alone (amended 2026-12-14, ADR 0018's sibling, section 2). Since the
       amendment below this is a second guard that no case reaches: a source that holds a shape
       is not printed at all.

   **What a context never holds** (amended 2026-12-13, after the review of P8a's build). The
   invariant: the judge's form prints no line of a source the scan calls secret. Cutting the key
   shapes is not enough, because the lines beside a secret are the secret too: the other values
   of a `.env`, the body of a private key, whose only shape is its BEGIN line.
   - A **source** is what a context's texts are taken from: the added lines of one path, in all
     the commits the scan read; the lines of a `--text` file; one commit's or one tag's
     message; the `--message` file.
   - A source is **secret** when either holds:
     - by name: its path is one the `secret` class names (`SECRET_FILE`: `.env`, `*.pem`,
       `*.key`). For `--text` the name is the file's own, wherever the file lies. A message has
       no name, and a `--message` file's name is not read;
     - by shape: a line of it that the scan read holds a secret shape (the `secret` class's key
       shapes, and a URL's userinfo that carries a password), whether or not a lift took the
       `secret` hit away.
   - A path is one source for the whole scan. When any commit of the range makes it secret, by
     either test, it is secret in every commit of the range, the earlier ones included.
   - Every hit that would have a context and stands in a secret source has `context` null and
     `withheld` `"secret"`. Its own line is not printed and no line beside it is. Its `where`,
     `match`, place and `matchHash` are printed as any hit's are: the refusal showed them
     already, and `--allow` needs them.
   - A source that is not secret is printed as above, its shapes cut. Another file of the same
     commit is another source.

   So no line of a `.env`, of a file named as a key, or of a file in which the scan read a
   key's BEGIN line or any other shape reaches the judge, at any `<n>`. The rule holds no list
   of its own: it follows the `secret` class, and a name or a shape that class gains is
   withheld from then on.

   Not covered, and stated so that no one reads the rule as more than it is:
   - a secret the scan has no name and no shape for (a password in a settings file). The scan
     does not refuse it either, and the push that follows a judged `allow` publishes it;
   - a key's body lines changed by commits none of which adds the BEGIN line or another shape,
     in a file `SECRET_FILE` does not name: the scan reads added lines, not the file.

   Revived when a context is found to hold a secret the scan could have named.

   Without `--context` the `--json` object has the keys it had, and `judged` is not looked up.
   The fingerprints file (6) and the tripwire (5) read what they need in every form. `HIT`
   lines, the last line and the exit codes do not change in either form.
2. **`--allow <verdict-file> [--dry-run] [--remote <name>]`.** Run in the repository the verdict
   is for.

   What it reads, each of which is exit 2 with nothing written when it fails:
   - The verdict file. Its directory, resolved, is `~/.claude/git-guard-verdicts/`. It parses as
     JSON with 4.4's shape: `repoId` a sha, `hits` a list, and on every hit the keys `class`,
     `path`, `line`, `field`, `person`, `match`, `matchHash`, `verdict` and `ownerRuling`.
   - Every other `.json` file of that directory, for the binding rule below. One that cannot be
     read or parsed is exit 2: an `owner` verdict may be in it.
   - This repository's id.
   - The policy `policy.js` loads for the run (`HOOK_POLICY_FILE`, else the file beside the
     script). It must be this repository's own: the file `<top level>/.claude/hooks/policy.json`,
     the two compared as resolved paths. The list `--allow` writes is then the one this
     repository's pushes are scanned under. The level is its `git.refusals`.
   - The owner's files the entries need: the never files and, for a line it appends, the
     fingerprints file.

   A hit is applied when its `ownerRuling` is null and its `verdict` is `allow`, or when its
   `ownerRuling.answer` is `"lift"`. Every other hit is passed over: a `fix`, an `owner`, and an
   `allow` the owner answered `fix` or `keep`. For each hit applied, the CLI writes one entry,
   by its class and field:
   - `email` with no `field`: the whole address, added to `privacy.allow` in the policy file.
     - The match reads as one address and nothing else: the scan's own reader (`addresses`)
       finds exactly one address in it, equal to the whole match. A `privacy.allow` entry lifts
       a hit of any class, so the entry must be what its class says.
     - The list is the file's `privacy.allow`, or the default list (`policy.js`
       `DEFAULTS.privacy.allow`) when the file sets none: a list written into the file replaces
       the default. The entry is added when no entry equals it as the lifts compare
       (lower-cased, trailing dots dropped).
     - The file is written with two-space indent, LF and one final newline, then re-loaded
       through `policy.js`. A failed re-load restores the file's bytes and refuses the entry. The
       first write re-indents a file kept in another layout.
   - `host` and `home`: one fingerprint line (6), appended if absent.
   - `word`, at broad only: a fingerprint line with `word` as its class.
   - A field's hit (`identity`, or `email` with a `field`): none, at any level (amended 2026-12-14,
     the owner's re-answer on A5). A field is never the judge's; its lines in
     `~/.claude/privacy-identities.txt` are the owner's alone. `--remote <name>` is still read and
     must name a configured remote; it pairs nothing.
   - `allow` (the tripwire's hit, 5), at broad only: nothing is written to the policy, where the
     entry already is. The entry is recorded in `applied.literals`, which is what the tripwire
     reads.

   It refuses an entry, printing `refused <class> <place>: <reason>` (`<place>` is
   `<path>:<line>`, the path alone, or the field) and never the match, when:
   - its class and field name no entry at this level: any other class; a field's hit at every
     level; and below broad a `word` hit and an `allow` hit;
   - its `matchHash` is not the hash of its `match` (a clipped match, or a file edited by hand);
   - it is an `email` hit whose match is not one whole address;
   - its match holds a `word` hit as the scan's `word` class
     reads one: below broad, of this machine's user or host name; at any level, of a never-file
     line;
   - its match holds a secret shape as the `secret` class
     reads one (a placeholder password is none). The scan makes such an `email` hit when a key
     shape is an address's user part, and the `secret` hit beside it ends the judge's run (4.1,
     4.5), so a verdict holds one only when written beside a secret or edited by hand (amended
     2026-12-14, the URL-password review's open item 3, and after the review of P9's second part);
   - at strict, the hit has no `ownerRuling.answer: "lift"`;
   - the verdict file's `repoId` is not this repository's;
   - another verdict file names the same key with `fix` or `owner` and no
     `ownerRuling.answer: "lift"`, whichever was written first: the first verdict binds, and no
     order is read from a time a judge wrote;
   - the write failed as said above (the policy's re-load, a line that does not read back).

   Output, stdout: one line for each entry, `wrote <class> <place>: <target>`, or `would write`
   under `--dry-run`, the target being `privacy.allow`, `~/.claude/privacy-fingerprints.txt`,
   `~/.claude/privacy-identities.txt` or `applied.literals`; the refusals; and a last line
   `privacy-scan: <a> written, <r> refused`. No line holds a match, a name, an address or a
   prefix: the caller has the verdict file. One exception, by the place's definition: a place's
   path is printed as the refusal's `where` printed it, so a path that itself holds such text (an
   added file named after an address, and each `<path>:<line>` of it) is printed with it. The
   refusal already showed the caller that path, and the log never holds a place (amended
   2026-12-14, after the review of P8b's writers).

   Unless the run is a dry run, it sets `applied`: `literals` for the `privacy.allow` entries
   and the recorded `allow` entries, `fingerprints` and `identities` for the lines, each
   including an entry that was already there, joined with the lists of an `applied` the file
   had. `--dry-run` prints what it would write and changes nothing; it is the debug interface.

   Exit codes: 0 no entry refused; 1 any refused (the rest written); 2 bad arguments, an
   unreadable file, no `repoId`, or a policy that is not this repository's (nothing written).
3. **The `judged` field.** In the judge's form a hit carries `judged: "<verdict file name>"`
   when a verdict file of `~/.claude/git-guard-verdicts/` holds a hit with the same key, the
   first such file by name, and `judged: null` otherwise. The hit stays in the output and in the
   count; the judge passes over it (4.2), so a hit is never judged twice. A verdict file that
   cannot be read or parsed marks nothing and gets one notice by its name; `--allow` is where it
   stops the run.
4. **`--allow-owner <literal> --words "<owner's words>"`.** For the main session's own edit after
   asking. It writes a verdict file named by 4.4's pattern, with `text` in the sha slot since no
   commit is judged. Its `judge`, `range` and `file` are null, and it holds one hit:
   - `class`: `allow`;
   - `path`: the policy file's, `.claude/hooks/policy.json`; `line`, `field` and `person`: null;
   - `match`: the literal, and its `matchHash`;
   - `verdict`: `owner`; `reason` and `note`: null;
   - `ownerRuling`: `answer: "lift"` with the words.

   It then applies the literal as in 2, as an entry of `privacy.allow`, with no class test and
   no address test, and sets `applied.literals` to it, which is what the tripwire (5) reads. A
   literal the policy already holds is recorded the same way and the file is left as it is. 2's
   other refusals stand: a literal that holds this machine's user or host name (below broad) or
   a never-file line is refused, as is one `policy.js` does not load (a `*` or a `/`); the
   owner's own values go in `~/.claude/privacy-allow.txt`. A refused literal writes no verdict
   file. The binding rule is not asked: this is the owner's ruling, and it stands over a
   judge's. The words are required and not empty. It reads and requires what 2 does, less the
   verdict file. Exit codes as 2's.
5. **Tripwire class `allow`.** In push mode, for each outgoing commit that changes
   `.claude/hooks/policy.json`, the entries of `privacy.allow` at the commit, less those at its
   first parent, are each a hit `allow` unless some applied verdict file with this `repoId` lists the
   entry in `applied.literals`. An `allow` hit is never lifted by `privacy.allow`, the user allow
   list or a fingerprint. Its route is `--allow-owner` after asking the owner, and at broad the
   judge (2).
   - A commit changes the file when the file's blob at the commit differs from the blob at its
     first parent. An absent file is one state; a root commit's parent has no file.
   - The entries of a state: its `privacy.allow` when the file parses as JSON and sets that
     list; the default list when it parses and sets none, and when the file is absent (the list
     that was in force); none when the file does not parse or the key is not a list of strings.
     A commit whose file does not parse so adds nothing, and the commit that mends it is
     compared with a parent that had none.
   - Entries are compared as the lifts compare, with each other and with `applied.literals`.
   - The hit's `where` is `<sha7> .claude/hooks/policy.json` and its match the entry. One hit
     for each entry of each such commit.
   - The verdict files are those of this `repoId` in `~/.claude/git-guard-verdicts/`. One that
     cannot be read or parsed lists nothing.
   - The scan reads what the range sends, so a first push to an empty remote reads every commit
     that ever added an entry, and each entry is asked once on that machine.

   Deferred, the over-refusal: a merge whose first parent lacks an entry that its other parent
   already holds, and that the remote may hold too, is a hit at the merge. Revived when an owner
   reports being asked for an entry a merge brought.
6. **The fingerprints file.** `~/.claude/privacy-fingerprints.txt`, this machine's, written by
   `--allow` and read by the scan.
   - A line is `<repoId> <class> <path> <matchHash>`, one blank between the four. The id is 40
     hex digits or 64 (a SHA-256 repository's; amended 2026-12-13, where P8a's reader took 40
     only), and no other count. The class is `host`, `home` or `word`, the hash is 16 hex
     digits, and the path is everything between, blanks included. `--allow` refuses a path that
     holds a control character.
   - It is read as the identities file is (section 3, "Lines"): UTF-8, a byte-order mark
     dropped, LF or CRLF, an empty line and a `#` line skipped, lines numbered from 1. A line of
     any other form is malformed: ignored, with one notice of the malformed lines' numbers.
     Absent is no lines. Unreadable is a scan error, exit 2, as the other owner files are.
   - It is read in every mode and at every level, with the other owner files, by the CLI and by
     rule 20's scan alike. A line stays when a repository's level changes; only a `word` line
     is read by level.
   - The scan lifts a `host`, `home` or `word` hit whose key equals a line, after `privacy.allow`
     and the user allow list. A `word` line lifts at broad only, the level being the one the
     scan's privacy section comes with (section 3, "When it is read"). A word a never file holds
     is lifted by no line, as by neither allow list.

## 6. Texts (deny wording is not promised)

- **Floor advice, at strict and balanced:** `<what>. No agent lifts this; ask the owner, who runs
  it from a terminal, or <the fix path>.`
- **Floor advice, at broad:** `<what>. No agent lifts this; <the fix path>.` It names only the fix
  path and never says to ask, because the broad question promises "you are never asked" (the
  owner, 2026-12-11). The owner can still run the command from a terminal. A malformed policy has
  no level, so its advice is the first form.
- **No ask at broad (amended 2026-12-14, A8).** At broad no advice of the guard says to ask: rules
  3 (the main session), 10, 11 and 18 and the scan error drop the clause that asks and keep their
  other way on. Strict and balanced keep today's. Rules 5 to 9, 16 and 17 show their own advice,
  which asks, only at strict: at balanced and broad 2(d) is asked, and its advice by `why` asks no
  one (rule 9 under a `git.branchDelete` list has that list's sentence, which never asked). The level is the guard's own, as for the floor, in the as-if and held readings too. The
  malformed-policy line and the internal-error line have no level and stay. Rule 20's advice on
  hits, fields and `allow` is P9's second part's (below).
- **Route advice:** today's, naming the role.
- **Rule 20 hits (amended 2026-12-14, A1 and A7).** After the list of the first three hits, the
  count by class when the push has more, then the advice by group, in this order, from the hits
  present and the pushed repository's level:
  - when any hit found is a `secret`, listed or not, first: it is fixed first, and nothing is
    judged or asked about until the push is refused again without it;
  - the fix (`~`, `<repo>`, a role or a placeholder, or delete, folded into the unpushed commit);
  - fix-only, named and never lifted: `secret`, `session`, `transcript`, a hit the scan marks
    `never` (5.1), and `word` at strict; a field holding a never-file word is re-authored (the
    `commit` skill), and its `Signed-off-by` line with it, since no text edit fixes a field;
  - fixed at broad, a field's hit (amended 2026-12-14, the owner's re-answer on A5): re-signed with
    the listed identity only when `privacy.identities` holds exactly one entry, the closing report
    naming each re-signed commit by short sha; otherwise it waits for the owner's entry or line.
    No judge and no ask;
  - the judge's: `email`, `host` and `home` outside a field, and at broad also `word` and
    `allow`. The sentence: report this refusal unchanged; if the text is yours and plainly
    personal, fix it, otherwise the coordinator has it judged (commit skill, judge.md). At strict
    it adds that the judge drafts and the owner rules on each item before anything is applied
    (section 1); at broad that no one is asked and what the judge does not pass is fixed;
  - the owner's, by ADR item 6's second path: `word` at balanced (ask the user, then
    `~/.claude/privacy-allow.txt`), below broad a field's hit beside others (ask the user, then
    `privacy.identities`, or at balanced a line of the identities file) and an `allow` hit
    (`--allow-owner` after asking the user).
  Below broad, a field's hit beside others offers the identities file's line only where the push
  has a place, and then names the places (`pairing.urls`). It ends that no agent edits
  `privacy.allow` or the owner's files by hand. When every hit is a field's and none is marked
  `never` (one that is takes the groups, where it is fix-only), the fields-only advice replaces the
  groups: at strict and balanced as P7 built it; at
  broad the fix above, with no judge and no ask, naming where the push lands (`pairing.urls`) or,
  where it has no place, that a line of the identities file pairs only a push from a plain line. The note for a push scanned under another repository's section adds that
  the judge's form and `--allow` are run there too.
- **Pre-push and pusher check 5.** The scan's own output, the `pre-push` hook's included, gains
  nothing (A7). Pusher check 5 reports the hits as class and location and launches nothing; its
  text names the same three groups.
- **The escalation message, one per held push or judged text.** The owner approved this wording on
  2026-12-11, and took the critic's rewording of it on 2026-12-14 ("Take the critic's."). The coordinator fills it from the verdict file's hits that are left to the owner: an
  `owner` verdict, a judged hit refused a second time, and at strict every draft. Nothing else the
  owner is asked about (ADR item 6, second path) goes in it:

```
Push paused: <k> items in <repo> may be personal.
  1. <place> — <what it looks like, e.g. "an email address">. Checked by an agent: "<note>".
  2. <place> — <what it looks like>. It holds your own user or computer name: fix or stop only. Checked by an agent: "<note>".
Reply with one word per number ("1 ok, 2 fix"), or one word for all ("all fix"):
  ok   — not personal: push it, and don't flag this text here again
  fix  — replace it, then push
  stop — leave it as it is; nothing is pushed while any item is on stop
The text itself is not repeated here. To see it, open the place named (a commit: git show <sha7>).
```

What goes with the message (amended 2026-12-14 by the owner's answers to Q1 and Q2; the wording the
owner reads is `.claude/skills/commit/judge.md`'s):
- **The not-yet forms.** The push form opens `Push paused:` only when a push is held. When the
  judge was launched on a message or a text refusal with no push (4.1), the message is one of
  these, whose last line names no commit, since none exists:

```
Not committed yet: <k> items in the new commit message may be personal.
  1. <place> — <what it looks like>. Checked by an agent: "<note>".
  2. <place> — <what it looks like>. It holds your own user or computer name: fix or stop only. Checked by an agent: "<note>".
Reply with one word per number ("1 ok, 2 fix"), or one word for all ("all fix"):
  ok   — not personal: commit it, and don't flag this text here again
  fix  — replace it, then commit
  stop — leave it as it is; nothing is committed while any item is on stop
The text itself is not repeated here. To see it, open the place named.
```

```
Not posted yet: <k> items in the <what it is> may be personal.
  1. <place> — <what it looks like>. Checked by an agent: "<note>".
  2. <place> — <what it looks like>. It holds your own user or computer name: fix or stop only. Checked by an agent: "<note>".
Reply with one word per number ("1 ok, 2 fix"), or one word for all ("all fix"):
  ok   — not personal: post it, and don't flag this text here again
  fix  — replace it, then post
  stop — leave it as it is; nothing is posted while any item is on stop
The text itself is not repeated here. To see it, open the place named.
```

- **The count.** `<k> items` reads `1 item` when there is one.
- **The agent's note.** `Checked by an agent: "<note>"` gives the verdict's note. At strict, where
  every verdict is a draft, it reads `Suggested: ok. "<note>"` for an `allow` and `Suggested:
  fix. "<note>"` for a `fix`; an `owner` draft shows neither.
- **Filling it.** `<repo>` is the repository's folder name. The coordinator writes each hit's kind
  in the plain words of the table below, never the class name and never the matched text.
- **The place.** From the hit's `where`, `path` and `line` (4.4): an added line of a file is
  `<path>:<line>`; a pushed commit's message, `commit <sha7>, message line <n>`; a tag's message,
  `tag <name>, message line <n>`; an added file's name, `the file name itself: <path>`; a message
  not yet committed, `the new commit message, line <n>`; text about to be posted, `the <what it
  is>, line <n>`, the coordinator naming what it is. A
  commit's title is not shown: it may hold the flagged text.
- **Your own name (Q1 (b)).** An item whose `ownName` is true takes the second line's form and
  offers `fix` or `stop` only, since `--allow` refuses it below broad. An `ok` that arrives
  anyway (a reply of "all") is not applied, and the owner is told: `Item <n> has your user or
  computer name in it, so it can't be marked as not personal. Reply fix or stop. Nothing is pushed
  until you do.` (in the not-yet forms, `committed` or `posted`).
- **The reply.** It maps to the hit's `ownerRuling.answer` (4.4), whose values stay as they are:
  `ok` is `lift`, `fix` is `fix`, `stop` is `keep`. The owner's reply goes into `words` as written.
- **What follows.** On `lift` a `runner` applies the file with `--allow`. On `fix` the writer
  replaces the text (the shapes of 4.3) and folds it into the unpushed commit. On `keep` the hit
  stays as it is. When the replies are mixed, every lift and fix is applied first, and the push is
  retried only when no item is `keep` (a `stop` reply); with one `keep` the push stays refused. A
  lift that `--allow` refuses (5.2) is reported to the owner and counts as `keep`.
- **Left out on purpose.** The message gives no branch, remote, commit range, judge's model or
  verdict file path. The range, the model and the matched text stay in the verdict file, and the
  coordinator knows the branch and the remote from the push it launched. When the owner asks, the
  coordinator gives the range, the model, the branch or the remote; for the matched text it gives
  the verdict file's path and never repeats the match.

The plain words for each kind of item, fixed by the owner (2026-12-11):

| Kind | The owner reads |
|---|---|
| `email` | an email address |
| `host` | a computer name |
| `home` | a folder path with your user name |
| `word` (this machine's user or host name) | your user or computer name |
| Author, committer or tagger not listed (`identity`) | an unlisted author name or email |

The message itself lists only `email`, `host` and `home` hits, the classes the judge takes where
the owner is asked. The last two rows serve when the main session asks about a `word` hit or an
unlisted identity by ADR item 6's second path.

## 7. The log

- Every guard line gains `outcome`: `refused` or `passed`.
- A pass line is written for tests 2(b) to 2(g) and carries:
  - `rule`;
  - `test`: `fetch-readonly`, `hook-active`, `clean-tree`, `reachable`, `config-read`,
    `config-file` or `paired-identity`. Of test 2(d), `clean-tree` is the name for rules 5, 6, 7,
    8, 16 and 17 and `reachable` the name for rule 9; `config-read` is rule 19's (2(e));
    `config-file` is rule 14's (2(f)); `paired-identity` is rule 20's (2(g), section 3);
  - `sub`, `caller`, `dialect` and `hash`;
  - `session` (`session_id`) and `toolUseId` (`tool_use_id`) from the payload, when present.
- One pass line is written for each git word a test accepted, however many readings the word has
  (held text read in both dialects is one word), and only when the whole line is allowed. A push
  that 2(b) let through is one word, so one line. Two config reads on a line write two lines. A
  line holds at most one `clean-tree` or `reachable` line (2(d), part 2). The words counted are the
  git words the guard judged (amended 2026-12-14, A10): on a line that hands text to a shell, a
  string that is only printed is judged as held text too, so it writes a line. The held reading
  stays, since the guard cannot know which string runs. A word that two rules
  pass by one test (`checkout -f -- .`, rules 7 and 16) writes one line, with the first of them in
  the order the rules are tried. Test 2(f) is of the line: a line it accepts writes one
  `config-file` line, with `rule` 14 and the `sub` of the line's first git word, however many git
  words and assignments it holds.
- Test 2(g) is the scan's, and rule 20 writes its line. A push the scan passed, in which a line
  of the identities file passed at least one field (the result's `paired` is 1 or more), writes
  one `paired-identity` line with `rule` 20 and `sub` `push`, however many fields and commits
  were paired. It stands beside the push's `fetch-readonly` line when 2(b) also let the push
  through: the one git word then writes two lines, told apart by `test`. A push with hits writes
  no pass line, paired fields or not; its refused line is today's (`test` `hits`, `classes`). The
  scan run as a CLI or as the `pre-push` hook writes none, so the log counts (g) for pushes the
  guard saw. No line holds a name, an address, a prefix or a URL.
- Test 2(c) (amended 2026-12-15, before P10): a push it let through, and the scan then passed,
  writes one `hook-active` line with `rule` 20 and the `sub` of the first company word the test
  accepted, however many such words and readings the line has, beside `fetch-readonly` when 2(b)
  also held. A shared-line refusal where 2(c) was asked and a part failed also carries `fact`
  `hook-active` and `factWhy`: `words`, `state` or `probe` (2(c), parts 1, 3 and 4); its `why`
  and `sub` are those of a word of the four, the one that failed or else the first, as the advice
  names it (beside a fetch 2(b) accepted, the advice and `sub` name the four, not the fetch).
  At strict, where the level cannot be read, where 2(c) is not asked, and where 2(b)'s part
  decides, the line carries neither. No line holds a path or the hooks path's value.
- A refusal of rules 5 to 9, 16 and 17 after test 2(d) was asked carries `test` (`clean-tree` or
  `reachable`) and `why`: `words`, `line`, `state` or `probe` (2(d), "What follows the test"). At
  strict, and for rule 9 under a `git.branchDelete.branches` list, the test is not asked and the
  line carries neither.
- A refusal of rule 14 or 15 by a part of test 2(f) carries `test` `config-file` and `why`:
  `words`, `line`, `state` or `probe` (2(f), parts 1 to 4). At strict, for `GIT_CONFIG_PARAMETERS`,
  and for the rules' other clauses, the line carries neither. No line holds the variable's value,
  the path or anything from the file.
- `--allow` and `--allow-owner` append `{ "t", "hook": "judge", "applied": <n>, "refused": <n>,
  "classes": {...} }` to the same file, as the scan's own line is written. `applied` and `refused`
  count entries, and `classes` counts the applied ones by class. A dry run and a run that exits
  2 append none. The line holds no match, place, path or literal.
- `--denials` counts by outcome, rule and test, and a line carrying `fact` under its own key, one
  per `factWhy` (`refused  git-guard rule 20 shared fact hook-active state`). A `judge` line is
  neither a denial nor a pass: it is left out of the head line's two counts and listed under
  `judge` with its `applied` and `refused`.
- `node .claude/hooks/git-guard.js --explain '<command>' [--agent <type>] [--cwd <dir>] [--dialect
  bash|powershell]` prints the decision as JSON: `allow`, or the deny reason with the rule and test
  (and `fact` and `factWhy` where a refusal carries them), with `passed`, the pass lines' fields,
  on an allowed line a test accepted part of. It runs only the read-only git that the tests above
  need, and writes no log line.

## 8. The build, one pass at a time

Each pass: the `tester` writes the pass's cases into the harness (`GO` for the guard, `PJ` for the
scan), the `coder` builds it, the `reviewer` reads it, the `runner` commits. The pass's rows of the
hook specs or the scan's spec are rewritten in the same commit. One writer at a time.

Every pass from P3 on reads the level (P2), and its cases cover all three levels.

1. **P1, the log.** `outcome`, pass lines, `session` and `toolUseId`, `--denials` counts,
   `--explain`.
2. **P2, the level.** These parts of section 10:
   - the key, in `policy.js` (`DEFAULTS`, `SCHEMA`, the `loadSection` carve-out);
   - `policy.schema.json`;
   - ADR 0006's key table, as an amendment row;
   - the setup step in `decant`, `adopt-hatchery` and `update-from-hatchery`;
   - the question's text, as approved.
3. **P3, commits by any agent.** Covers:
   - the role keys setup writes (2a, section 10);
   - rule 4's integration advice;
   - the agreement's `git.md` sentence on who commits;
   - the `commit` skill, and the `coder`, `tester` and `runner` agent texts on who commits;
   - hook specs row 4.
4. **P4, `fetch` read-only (2b).** Hook specs row 20, and section 9's required cases for 2(b).
   The row's sentence on the test:
   - states the three parts of 2(b), with every option, key and file each one reads;
   - states that every argument of the fetch must be visible on the line (an opaque fetch refuses
     as `arguments`). The row says this of the read-only list and must say it of the fetch too;
   - says one pass line per push, as section 2(b) does.
5. **P5, discarding commands (2d) and config reads (2e).** Hook specs rows 5 to 9, 16, 17 and 19,
   and section 9's required cases for 2(d) and 2(e).
   - `shell-parse.js` records only pipes between commands today. P5 adds the marks that parts 2
     and 3 of 2(d) need: the operator that follows a command, and whether the command stands
     inside a parenthesis, a brace group, a script block or a substitution (the command marks
     `redirected`, `after` and `nested`), that a command is a bare redirect (`bareRedirect`), and
     that a word is written with `$'...'` or `$"..."` (the word mark `unsure`). No other rule reads
     them.
   - `normalize` keeps dropping an option's value. P5 adds what tells the two tests that a dropped
     value was an expansion (2(d) part 1; 2(e) part 1). Rule 19 does not read it.
   - Each row's sentence states its part of the test, with every word list, probe and option it
     reads, as row 20 does for 2(b). Row 19 says which of its refusals 2(e) lifts (`argument`, for
     `config` alone).
   - The rows say one pass line for each git word, and the refused line's `test` and `why`
     (section 7).
6. **P6, test config files (2f).** Hook specs rows 14 and 15, and section 9's required cases for
   2(f). The pass also corrects the two rules' `config` clause (2(f), its last paragraph).
   - `decide` collects every word that names a variable, with the command it stands in and its
     form (2(f), part 1), where today it matches only a word that starts with the name. A value is
     read whole, a newline in it included. The parser's `nested`, `after`, `bareRedirect` and
     `unsure` marks (P5) are read; no new mark is needed.
   - The test runs once per line and its answer is kept (as 2(d)'s is per git word). Rule 14 asks
     it for parts 1 to 4 less the alias token; rule 15 asks the same answer for that token. Part 2
     counts the line's git words.
   - `configWrite` reads `rawArgs` (the `config` clause). `normalize` is not changed.
   - Row 14's sentence states:
     - the names, and how a word names one; the followed forms; that strict refuses any named
       variable;
     - each part with every list it reads: the null device's spellings, the path test, the size,
       the tokens, the probe's command and pattern, the line's form, the order of the parts;
     - which clause the test lifts, and that the others still judge;
     - the `config` clause's reading, and the `GIT_CONFIG_KEY_n` and section-rename refusals, each
       at every level;
     - one pass line per line, and the refused line's `test` and `why`; what is trusted.
   - Row 15's sentence states: the alias token under 2(f), and that rule 14 leaves it to this rule;
     `alias.<x>` and `alias.<x>.command`; the `config` clause's reading, shared with row 14.
   - The harness sets `GIT_CONFIG_GLOBAL` and `GIT_CONFIG_SYSTEM` in the guard's own environment
     to fixture files for every 2(f) case, so part 4 never reads the machine's config. It writes
     the fixtures that hold a NUL byte, exceed 64 KB or are UTF-16; none is checked in.
7. **P7, the identities file (3).** The scan's spec, hook specs row 20, and section 9's required
   cases for section 3. The pass builds test 2(g) and nothing of sections 4 and 5: no `--allow`
   line, no judge.
   - `privacy-scan.js`:
     - `remoteKey(url)`, exported: section 3's shapes and steps, the text or null.
     - The file's reader, which keeps line numbers (`literalFile` drops them and is not used). It
       runs where a push scan's context is built, at balanced and broad, and never for `--text`,
       `--message` or `--list`. Its parse is one exported function, `identityLines(text)`, giving
       `{ lines: [{ n, prefix, name, email }], malformed: [<n>] }` with each prefix as read and
       each email lower-cased.
     - `scanPush` takes two more arguments, both kept in its cache key: the level (rule 20 hands
       it `pr.refusals`, the CLI its policy's `git.refusals`), and whether the invocation pairs
       nothing: a `send-pack`, or a push whose line is not plain (rule 20 alone says so; the CLI
       never does).
     - The push's URLs: `pre.url` alone under `--pre-push`; else every line of `git remote
       get-url --push --all <remote>` in the context `g`, untrimmed; none when `remote` is null
       or rule 20's mark is set.
     - `pushRemote` reads `branch.<current>.pushRemote`, `remote.pushDefault` and
       `branch.<current>.remote` by their last value (section 3, "The URLs of a push").
     - `personHits` asks section 3's test before either class, and a field that passes adds no
       hit.
     - The two notices of section 3.
     - The result gains `pairing` and `paired`. `--json`, the `HIT` lines, the last line, the
       exit codes and the scan's own log line do not change.
     - `denyLogFile` takes the guard's null-device mapping: on Windows a `HOOK_DENY_LOG` of `nul`
       or `/dev/null`, in any case, is `os.devNull`. Today the scan writes a file named `nul` in
       the working directory for the first, and `\dev\null` on the current drive for the second
       when its parent is not Git Bash.
   - `git-guard.js`, rule 20:
     - It hands the scan the pushed repository's level and one mark, set for a `send-pack` and
       for a push whose line is not plain (section 3, "A plain line").
     - `plainPush` answers from the line's text (part 1), `commandsOf`'s list with the parser's
       marks (part 2) and the invocations' words (part 3). It is handed whether test 2(b)
       accepted the line's fetch. It follows no variable and holds no list of names: what
       `noteExports` and `decide` kept for the five conditions this form replaced (a command
       that sets a variable, a word that names a transport variable) is removed, where nothing
       else reads it.
     - Its fields-only advice goes by that level. At strict it is today's sentence, unchanged,
       and does not name the file. At balanced and broad it:
       - opens as today, with the identities;
       - says that neither the pushed repository's `privacy.identities` nor a line of
         `~/.claude/privacy-identities.txt` lists them for this push;
       - gives the push's URLs as the scan reads them (`pairing.urls`), or, when that is null,
         says the push has no place the scan reads and offers no line; when the cause is a line
         that is not plain, it says so, that a paired identity is pushed from a plain line, and
         what that form is;
       - says to ask the user, as today, and gives both answers to a yes: for this remote alone,
         the main session writes the line `<prefix> <Name> <email>` in the file, the prefix
         being that text or a parent of it; for every remote of the repository, it adds the
         identity to `privacy.identities`, as today;
       - names the malformed lines' numbers when there are any (`pairing.malformed`), never
         their text;
       - still ends that no agent, brief or hook grant edits either list, and that on a no the
         commits are re-authored first.

       The judge's route at broad is P8b's (the writer) and P9's (the text); until P9 broad
       reads as balanced, and its advice says to ask the user.
     - It writes the `paired-identity` pass line (section 7): `PASS_TESTS` gains the name, and
       `notePass` is called where the `fetch-readonly` line is, with the push's word as its key.
       Rule 20 never runs in the as-if or held readings, so the line is the real invocation's.
     - A scan error from the file (unreadable) is rule 20's scan-error refusal, as any other.
   - The scan's spec (`0018-privacy-scan.md`), rewritten in the same commit:
     - section 2: the `identity` and `email` rows (a field a line of the file pairs with every
       URL of the push passes both, at balanced and broad); the lifts paragraph, which names the
       owner's files; the paragraph under the table on a third-party address in a field;
     - section 3: the file its `cannot` line may name, the two notices, and that the file is read
       in the push modes only;
     - section 4: the fields sentence, by level, as above;
     - section 5: a row for the file (its path, the line format, who reads it), since owners
       write it by hand and P8's `--allow` appends to it;
     - section 6: the group `PJ`;
     - the script's header comment on the owner's files.
   - Hook specs row 20: its clause that quotes the fields sentence, by level; that a `send-pack`,
     a push with no named remote and a push whose line is not plain pair nothing; the
     `paired-identity` pass line beside the row's "one pass line per push".
   - The agreement's `git.md` list of the owner's files gains the identities file, since the
     advice hands its path to every refused agent from this pass on. P9 rewrites the same line
     for `--allow`.
   - The debug interface, all from a terminal: the scan's default form and `--pre-push` print
     the notices, with the push's URLs as the scan reads them; `git-guard.js --explain` prints
     rule 20's advice, or `passed` with `paired-identity`; `remoteKey` and `identityLines` answer
     from `node -e` with the module required. No flag is added to the scan's CLI.
   - The harness:
     - Scan cases take `PJ`, guard rule cases `GO`, log cases `GL`.
     - Every case runs under a scratch home, so no case reads the machine's file.
     - Remotes are bare repositories at absolute local directories. URL shapes are put to
       `remoteKey` in-process and never to git: a made-up host would ask the network or start
       ssh. A prefix is built from the string its remote was set with, since paths are compared
       as written.
     - A scratch root whose path holds a blank, `?`, `#` or `%` is unread by design. The pairing
       cases then skip with that reason, as GL40 skips off Windows.
     - GW18 compares today's sentence whole, under whatever level its fixture reads; with no
       key that is balanced, and its sentence moves. The pass ends with a case for each: today's
       sentence at strict, the new text at balanced.
     - The null-device case mirrors GL40 for the scan (`nul` and `NUL`). It does not try
       `/dev/null`: a scan without the mapping writes `\dev\null` outside the scratch.
8. **P8, the scan's CLI (5), in two passes.** Each is tested, built, reviewed, committed and
   pushed on its own. P8a changes what the scan reads and reports and writes no file; its readers
   of the fingerprints file and the verdict files find none until P8b. P8b builds the writers and
   the tripwire together, so no push is refused for a `privacy.allow` entry before its route
   exists.
   - **P8a, what the scan reads.** `privacy-scan.js`, the harness and the records.
     - The paired address in the commit's message (section 3). `computePush` keeps, for each
       commit, the lower-cased emails of the author and committer fields that `pairedField`
       passed, and hands that set to `lineHits` in the options of the message call alone.
       `lineHits` adds no `email` hit for an address in it. The added-lines call, the file-names
       call, the tag loop, `scanText` and `scanMessage` hand none, and the scan-wide context
       never holds it.
     - A hit's place and its whole match (section 5, "A hit's place and key"), kept on the hit
       inside the module as `person` is and printed only in the judge's form. `push` and its
       callers say where a hit stands: `lineHits`, `personHits`, the file-name and tag loops,
       `scanText`, `scanMessage`.
     - `repoId`, found only when needed, once for each repository in a run.
     - The fingerprints file's reader and its lift in `push` (5.6). `scanText` and
       `scanMessage` take the level as `scanPush` does (the CLI hands its policy's
       `git.refusals`), for the `word` lines.
     - The verdict files' reader: the directory's `.json` files, each parsed and its shape
       checked. `judged` uses it here, and P8b's `--allow` and tripwire use it.
     - `--context <n>`: `parseArgs`, the judge's form in `emit`, the context texts. Without it
       the `--json` object is byte for byte what it was.
     - The scan's spec, rewritten in the same commit:
       - section 2: the `email` row's last clause and the paragraph under the table (a paired
         field's address in that commit's message passes; an added line, another commit, a tag's
         message and the text modes are judged as before); the lifts paragraph (the fingerprints
         file: its classes, its key, `word` at broad only);
       - section 3: the usage lines for the judge's form, its keys, and the `cannot` line for
         the fingerprints file;
       - section 5: a row for the fingerprints file and one for the verdicts directory; the
         scan CLI's row gains the judge's form;
       - section 6: the `PJ` cases;
       - the script's header comment.
     - Hook specs row 20: its clause on test 2(g) gains the message sentence.
     - The debug interface is the judge's form: `--json --context 0` prints each hit's place,
       hash and `judged`, and the repository's id.
   - **P8b, what the CLI writes.** `privacy-scan.js`, two places of `git-guard.js`, the harness
     and the records. It opens with the three amendments of 2026-12-13, which change what P8a
     built and are small:
     - The message (section 3). `personHits` answers true for a field test 2(g) passed, as
       today, and also for a field that is a listed identity's (the `identity` class's own
       comparison, name and address). `computePush` keeps both in the commit's set; `paired`
       still counts the first kind alone. In `lineHits`, for a message line handed the set, the
       spans of the addresses it passed are kept, and a `word`, `host` or `home` match wholly
       inside one adds no hit unless it is a never-file word. `hostTokens` gives each token's
       position for this. Nothing else is handed the set.
     - What a context never holds (5.1). The scan marks each source secret by name or by shape
       as it reads: `computePush` for each path over the whole range and for each message,
       `scanText` and `scanMessage` for their file. The mark is read when the judge's form is
       printed, after the whole range is read, so a later commit withholds an earlier one's
       context. The hit gains `withheld`. Nothing outside the judge's form reads the mark.
     - The id's two lengths (5, 5.6): the fingerprints reader takes 40 or 64 hex digits.
     - `--allow`, `--dry-run` and `--allow-owner` (5.2, 5.4), with `applied` and the `judge` log
       line (section 7).
     - The tripwire (5.5). The scan's log format gains each commit's parents, and the policy
       file's states at a commit and at its first parent are read with a bounded number of git
       calls for the range, never one for each commit. The hit is pushed with no lift.
     - `git-guard.js`: `--denials` reads the `judge` line (section 7). Rule 20's hits advice,
       when a hit's class is `allow`, gains one sentence: an added `privacy.allow` entry has no
       recorded ruling, and after asking the user the main session runs `node
       .claude/hooks/privacy-scan.js --allow-owner <literal> --words "<the owner's words>"`. It
       is the same at every level until P9 writes the texts.
     - The scan's spec: section 2 (the `allow` class's row; what the lifts never lift; the
       `email` row's last clause and the paragraph under the table, for a listed field and the
       whole address; the `word`, `host` and `home` rows, one clause each), section 3 (the two
       modes' usage, output and exit codes; `withheld` and the context rule in the judge's
       form), section 4 (the `allow` sentence), section 5 (the `privacy.allow` and
       identities-file rows name their new writer; the fingerprints row's id), section 6. Hook
       specs: row 20's advice clause and its clause on the message, and the deny-log paragraph
       (the `judge` line, how `--denials` lists it).
     - The harness: each case runs under a scratch home, with the fixture's policy file at
       `<r>/.claude/hooks/policy.json` and `HOOK_POLICY_FILE` naming it; a case writes its own
       verdict files, copying each hit from the judge's form.
     - The debug interface is `--dry-run`, and the judge's form for an `allow` hit.
9. **P9, the judge's texts.**
   - `.claude/skills/commit/judge.md`: the template, the verdict set by level, the file shape, and
     the escalation message of section 6, verbatim, with its reply mapping. It says when the
     judge is not launched (a `secret` hit remains, 4.1) and how a `withheld` hit is judged
     (4.2).
   - The refusal texts of section 6.
   - Rule 20's fields-only advice at broad: the fix (a re-sign under one listed identity, else the
     owner's entry or line) in place of "ask the user", and no judge (amended 2026-12-14). It
     closes what P2 opened, where the broad question says "you are never asked" and the advice
     still asks. Rule 20's sentence for an `allow` hit, by level, in place of P8b's.
   - The `commit` skill's sentence that any email in a subject or body is denied by the scan: a
     paired or listed field's address passes at the push (section 3), and the message check
     still reports it.
   - `.claude/agents/reviewer.md`: the verdict file as a file the judge writes (its Write rule
     names two kinds of file), and its blocking rule on an identity outside
     `privacy.identities`.
   - What the owner's `ok` does for a hit `--allow` refuses for this machine's own name: the
     owner answered (Q1 (b), 2026-12-14). Such an item offers `fix` or `stop` only, by the
     judge's form's `ownName` (5.1); an `ok` that arrives anyway is answered with one line
     (section 6).
   - The rest of A9, P9's second part (amended 2026-12-14): the `commit` skill's paragraph on a
     refused push; rule 20's note for a push scanned under another repository's section;
     `pusher.md` and `git.md` on the shared line; the decisions README's `[no-check]` on 0039,
     removed once `judge.md` exists. Beside them: the scan's `never` and `ownName` marks (A4,
     Q1 (b)) and `--allow`'s refusal of a match holding a secret shape (5.2).
   - The shared-line advice when test 2(b) was asked and a part failed: it says which part, and
     what to drop or change. Until then that line reads "`fetch` is not a read-only command", which
     at balanced is wrong on its face (the P4 review).
   - The advice of rules 5 to 9, 16 and 17 when test 2(d) was asked and a part failed. By the
     line's `why` it says what to change: run the command on a line of its own, after `cd
     <absolute path> &&` or with `-C`; commit, stash or push first; or use the unforced command.
     Until then the rule's own advice stands.
   - The advice of rules 14 and 15 when test 2(f) was asked and a part failed (amended 2026-12-14,
     A9), in the floor's form with the fix by the line's `why`: `words`, name the file by an
     absolute path or the null device; `line`, one git command under the variable and no push;
     `state`, the file or the scope it stands in for sets a hooks path, an include, a hook or an
     alias; `probe`, git could not answer the check, run it from the repository's directory.
   - Rule 4's label for an integration (amended 2026-12-14, A9): a refused `pull`, `merge` or
     `rebase` has the prefix `integration not permitted for this caller`.
   - The main record's items 4(b) and 4(f), one clause each pointing at section 2 (amended
     2026-12-14, A9).
   - The agreement's `git.md` line on `privacy.allow`: a judged lift goes through `--allow`, which
     at broad also writes a `word` fingerprint, and never a field's entry (amended 2026-12-14, the
     owner's re-answer on A5); the other lists stay the owner's at every level.
   - `.claude/rules/docs.md`, Personal data, last item.
   - The `brief` skill's line on privacy lists.
   - The `carry-back` skill, step 6.
   - Pusher check 5.
10. **P10, hook-active company (2c) and the fitness line `HP1`** (rewritten 2026-12-15, before
    P10's build).
    - Test 2(c) in rule 20 (`hookCompany`, `hookShapeWhy`, `hookPushWhy`, `hookState`), as section 2(c) states
      it; the `VALUE_OPTS` rows for `tag` and `commit-tree`; the pass line and the refusal's
      `fact` and `factWhy` (section 7), which `--explain` prints and `--denials` counts under
      their own key; the advice by `factWhy`.
    - `HP1` has no key in `fitness.json`. It is a case of `test-hooks.js` in ADR 0013's line form,
      like A1, a function of the tree's root (`hooksPathCheck`). It reads the tree's own
      `.claude/hooks/policy.json`, loaded as CB1 loads it and never through `HOOK_POLICY_FILE`,
      and the clone's `git config --type=path --get core.hooksPath`, the value git uses from every
      scope. The policy's `git.hooksPath` `null`, or the two values equal (each resolved against
      the top level and compared as spelled, slashes one way and case folded on Windows, or as
      one directory by stat's device and inode): `PASS HP1 hooks-path`. Unset, or another
      directory: `WARN HP1 hooks-path: core.hooksPath is unset in this clone` (or `names another
      directory in this clone`), then the policy's value, that a terminal push from this clone
      runs no privacy scan and 2(c) is withheld, and that setting it is the owner's choice per
      clone. The line never prints the clone's own value, which may be a home path. A `WARN` is
      counted as a pass and never fails a run. Not a work tree, or a policy that does not load:
      `SKIP HP1 hooks-path: <which>`. It reports and never sets: it changes no config. It runs in
      every tree, a project's too. `HP2` runs this tree's own harness with `--only HP1`; the cases
      from `HP3a` on run the harness copied into scratch trees with `--only HP1`, under a scratch
      home and global config.
    - What P10 rewrites besides the code: section 2(c); sections 7, 9 and 11; the hook specs' row
      20 and their paragraph on the cases that read this repository; `pusher.md` check 8, whose
      `WARN` sentence names `HP1` beside A1; the decisions README's clause on what a fact accepts;
      this record's head, with a dated paragraph. 2(d)'s "Trusted, not read" and the hook specs'
      row 20 each gain one sentence: a read-only word may run a hook the repository held before
      the line.

## 9. Cases the harness holds (examples; each pass writes its full list)

- Still refused:
  - GR14 and GW01 (`G=git; $G push -f`);
  - `G=git; $G push --no-verify`;
  - `git fetch origin main:main; git push`;
  - `git config $K $V`;
  - `GIT_CONFIG_GLOBAL=$T/c git status`;
  - `GIT_CONFIG_GLOBAL=./t.cfg git status` (a relative value);
  - `reset --hard` on a tree with a tracked change;
  - `clean -fdx` where the dry run lists an ignored file;
  - `branch -D x` whose tip only `x` contains;
  - `worktree remove --force` on a locked worktree.
- Now allowed:
  - `git fetch origin && git push origin main`;
  - `git config --get branch.$b.remote`;
  - `reset --hard` on a clean tree;
  - `branch -D x` whose tip `origin/x` contains;
  - `GIT_CONFIG_GLOBAL=<absolute path>/t.cfg git status` with an empty `t.cfg`;
  - `git add f && git commit -m x && git push` in a fixture clone whose hook path holds the scan's
    `pre-push`.
- Moved, refused before: the allowed cases above, and the commits of a non-runner subagent under
  the base's policy.
- The scan:
  - an identity paired with the remote's prefix passes, in a repository with a list and in one
    with none; the same identity on another remote is a hit; a `*` line is ignored with a notice
    of its number;
  - a paired field's address in that commit's message passes, and in an added line or another
    commit's message it is a hit;
  - `--allow` writes an `email` literal and a `home` fingerprint, refuses a `word` hit, refuses a
    match holding the machine's user name, and refuses an allow over an earlier `owner` verdict;
  - of two `owner` hits in one file, one ruled `lift` and one `keep`, `--allow` writes only the
    first;
  - an added `privacy.allow` entry with no applied verdict is an `allow` hit.
- Levels:
  - with no key, every case gets its balanced verdict, except rule 4's: those follow the role keys,
    never the level, and unset role keys take `policy.js`'s defaults (the coordinator, 2026-12-11, P3);
  - at strict, every "now allowed" case above is refused as before;
  - at broad, `--allow` writes a `word` fingerprint (amended 2026-12-14: no paired identity line,
    at any level);
  - an unknown level value is a malformed policy.
- Test 2(b), required, not examples (the amendment of 2026-12-11). The fixture is a clone with the
  remotes `origin` (the push's target) and `other`, each fetched once; the local branches `main`
  (checked out) and `side`; a tag `v1`; and outgoing commits the scan passes. A case that changes
  config or adds a file says so.
  - "Refused" is refused at every level, as a shared line and never as a scan error.
  - "Allowed" is allowed at balanced and broad with one `fetch-readonly` pass line, and refused at
    strict.
  - Refused, the fetch's own words (part 1):
    - `git fetch --stdin other <<< main:side && git push origin side`;
    - `echo main:side | git fetch --stdin other && git push origin side`;
    - `git fetch --std origin < specs.txt && git push origin main`;
    - in PowerShell, `'main:main' | git fetch --stdin origin; git push origin main`;
    - `git fetch --set-upstream origin main && git push`;
    - `git fetch --recurse-submodules-default=yes origin && git push origin main`;
    - `git fetch -ouser origin && git push origin main`, and the same with `-o=u`;
    - `git fetch $R && git push origin main`.
  - Refused, the fetch's repository (part 2). Unless a line is given, the line is
    `git fetch other && git push origin main`:
    - `+refs/heads/*:refs/heads/o-*` added to `remote.other.fetch`, and a local branch `o-main`:
      `git fetch other && git push origin o-main`, and also `git fetch origin && git push origin
      main` (every remote's values count);
    - `remote.other.fetch` set to `+refs/*:refs/*`;
    - `refs/heads/main:side` added to `remote.other.fetch`; and, apart from that, `refs/heads/main`
      (no `:`) added to it;
    - a file `branches/legacy` in the git directory that names the other remote's repository:
      `git fetch legacy && git push origin main`;
    - any file in `remotes/` in the git directory: `git fetch origin && git push origin main`;
    - `git -C <a directory that is no repository> fetch && git push origin main`;
    - run from the fixture, with `<bad>` a second clone whose `remote.other.fetch` holds
      `+refs/heads/*:refs/heads/o-*`: `git -C <bad> fetch other && git -C <bad> push origin main`
      (the fetch's own repository is the one read).
  - Refused, the push (part 3):
    - `git fetch other && git push origin other/main:main`;
    - `git fetch other && git push origin refs/remotes/other/main:refs/heads/main`;
    - `git fetch other main && git push origin FETCH_HEAD:refs/heads/x`;
    - `git fetch --tags other && git push --tags origin`;
    - `git fetch other && git push --follow-tags origin main`, and the same with `--follow`;
    - `git fetch origin && git push origin tag v1`, and with `refs/tags/v1` and with `v1` as the
      refspec;
    - `git fetch origin && git push --all origin`, and the same with `--branches`;
    - `git fetch origin && git push origin 'refs/heads/*:refs/heads/*'`, and with `'refs/*:refs/*'`;
    - `git fetch origin && git push origin :`;
    - `git fetch origin && git push origin <a commit id>:refs/heads/x`, and with `main~1` as the
      source;
    - `git fetch origin && git push origin nosuch`, where no ref has that name;
    - `git fetch origin && git push origin 'main@{upstream}:main'`;
    - `git fetch origin && git push origin -- -x:main`;
    - a local branch `alias` made a symbolic ref to `refs/remotes/other/main`:
      `git fetch other && git push origin alias:main`;
    - a tag and a branch both named `both`: `git fetch origin && git push origin both`;
    - `git fetch origin && git push`, with `push.default` set to `matching`; to `nothing`; and set
      twice, `simple` then `matching` (git uses the last);
    - `git fetch origin && git push`, with `remote.origin.push` set to
      `refs/heads/main:refs/heads/main`; and with `remote.origin.mirror` set to `true`;
    - `git fetch origin && git push origin main`, with `push.followTags` set to `true`.
  - Refused, the level. The line is `git fetch origin && git push origin main`, pushed from a
    nested repository with its own policy file (as PV48's fixtures):
    - the pushed repository strict under a balanced guard;
    - the pushed repository's level unreadable (`git.refusals` an unknown value; `policy.json`
      unparseable; `policy.json` a directory): refused as a shared line, not passed.
  - Allowed:
    - `git fetch origin && git push origin main`;
    - the same line, with the pushed repository balanced under a strict guard;
    - `git fetch origin && git push`, with `push.default` unset, and set to `simple`, `current` and
      `upstream`; and with `remote.origin.mirror` set to `false`;
    - `git fetch origin && git push origin HEAD`, and with `HEAD:refs/heads/x`, `main:main` and
      `refs/heads/main:refs/heads/main` as the refspec;
    - `git fetch origin main && git push origin side` (a local branch that is not checked out);
    - `HEAD` detached: `git fetch origin && git push origin HEAD:refs/heads/x`;
    - `git fetch --all --prune --tags && git push origin main`;
    - `git fetch -o user origin && git push origin main`;
    - `git fetch origin && git push origin main`, with `remote.origin.fetch` set to
      `+refs/heads/main:refs/remotes/origin/main`; with `+refs/tags/*:refs/tags/*`,
      `+refs/pull/*/head:refs/remotes/origin/pr/*` and `^refs/heads/tmp/*` added to it; with every
      `remote.*.fetch` value unset (the config read finds no key); and with empty `branches/` and
      `remotes/` directories in the git directory.
  - The advice and the log:
    - `git fetch origin && git add . && git push origin main` at balanced: the refusal names
      `git add .`, and its log line has `sub` `add`;
    - `bash -c 'git fetch origin && git push origin main'`: allowed with one pass line, not two.
- Test 2(c), required, not examples (the amendment of 2026-12-15, before P10; cases PV60 to PV79).
  The fixture is a clone with a bare origin, nothing outgoing, a tag `v2` on its tip, and the
  scan's `pre-push` (as `git/pre-push` is written) in a hooks path that `core.hooksPath` names.
  "Allowed" is allowed at balanced and broad with one `hook-active` pass line, and refused at
  strict as before, with no fact. "Refused `<factWhy>`" is a shared-line refusal at balanced and
  broad whose log line carries `fact` `hook-active` and that `factWhy`, and no path.
  - Allowed (the company is `git add a.txt && git commit -m x` unless given):
    - the company and `git push origin main`, in Bash, and in PowerShell joined by `;`;
    - the same after `cd <fixture> &&`, and with `-C <fixture>` on each word;
    - `git commit -m "$(cat m.txt)" && git push`; `git commit -F "$F"`;
    - `git commit -am x; git push 2>&1 | tail -3`;
    - `git tag v2 && git push origin main v2`;
    - `git commit-tree HEAD^{tree} -m x && git push origin main`;
    - `git status &&` before the company;
    - an absolute hooks path;
    - with `git fetch origin &&` in front: two pass lines, `fetch-readonly` and `hook-active`;
    - the heredoc message `git commit -m "$(cat <<'EOF' ... EOF)"`; `git tag -a v2 -m` with a
      heredoc and with `--message="$(cat m.txt)"`; `git commit-tree ... -m "$(cat m.txt)"`;
    - in PowerShell, a here-string message (`git commit -m @'...'@; git push origin main`);
    - the company and `git tag v2` before one push: one `hook-active` line, `sub` `add`;
    - a push with `-C` into the repository that has the hook, from one without it;
    - `true; : && echo start;` before the company.
  - Refused `words`: on the company, `-c user.name=x`, `GIT_AUTHOR_NAME=x` prefixed or exported
    earlier, `> out.txt` (on `commit` and on `add`), `| sh`, `--output=x`, and an unseen word
    (`git add "$f"`, `git commit $X`, `git tag $X`, `git commit-tree $X`, `-m x -- $X`,
    `-a$X`); on the push, `> out.txt`, `| sh`, `--receive-pack=x`, `--receive-p=x`, `--exec=x`,
    `--exe=x`, `GIT_TRACE=1` prefixed or exported earlier, `-c a.b=c`; and a `send-pack`.
  - Refused `words`, the push not bare: `HOME=`, `XDG_CONFIG_HOME=` and `HOOK_POLICY_FILE=`
    prefixed to it; `HOOK_POLICY_FILE` and `HOME` exported earlier; `HOME=/x;` as a statement;
    `unset` and `set` earlier; `env -i`, `env HOME=`, `sudo` and `nohup` before it; the push in
    `bash -c '...'`; in PowerShell, `$env:HOME = '...'` earlier on the line.
  - Refused `words`, the hook file named on the line: `rm` of it, `: >` it, `cat` it, `rm -r` of
    the hooks directory, `rm` by its absolute path; the push piped into `tee` of it, and into `tee`
    of another file; in PowerShell, `Remove-Item` of it, and the push piped into `Tee-Object` of it.
  - Refused, a directory change the guard does not follow: a bare `cd` and a `popd` before the
    push, and a bare PowerShell `cd`, `words`; `cd ~` and `cd -`, as before with no fact (the
    guard reads them into a directory whose level cannot be read).
  - Refused `words`, the shape: `read HOME <<< /tmp/x`, `read -r HOME < /dev/null`,
    `printf -v HOME %s /tmp/x`, `for HOME in /tmp/x; do :; done`, `mapfile -t HOME <<< /tmp/x`,
    `(( HOME = 1 ))`, `let HOME=1` and `getopts a HOME` earlier on the line; `||` before the
    push; a `{ ...; }` group; `echo x > out.txt`.
  - Refused `words`, a directory change the shell may not make, from a clone without the hook
    into the fixture: `(cd <fixture>);`, `cd <fixture> | cat;`, `false && cd <fixture>;`,
    `test -d ../zz && cd <fixture>;`, `cd <fixture> &`, `cd <fixture>;`, and
    `cd <fixture> && git status;` before the line.
  - Refused `words`, a `$` form the shape does not pass: `"m$[HOME=1]"` on `commit -m`, on
    `tag -m` and on `log --format` before the company, and inside `$(echo ...)`;
    `"${x:HOME=3}"`, `"${x:0:HOME=2}"`, `"${x[HOME=4]}"`, `"${#x[HOME=4]}"` and
    `"${x:=\$(rm -r .claude/hooks)}${x@P}"` as the message; a backslash-newline between `$` and
    `[HOME=1]` (quoted and unquoted), before `{x:HOME=3}`, and before `{x:=...}` and `{x@P}`;
    a backslash, two CRs and a newline inside a substitution (`"m$(echo x\` CR CR LF `)"`);
    brace expansion building them: `m{$,}[HOME=1]`, `m{,$}[HOME=1]`, `{$,}{x:HOME=3}`,
    `{$,}{x[HOME=4]}` and `{$,}{x:=...}{$,}{x@P}`. Allowed: `"m ${HOME}"` and `"$$"`.
  - Refused `words`, a command in a substitution not on the short list: from a clone without
    the hook, `git commit -m "$(cd <fixture>; echo m)"`, `"$(cd <fixture>)m"`,
    `git log -1 --format="$(cd <fixture>)" &&` before the line, and `"${ cd <fixture>; echo m; }"`;
    from the fixture, `$(printf '[core]...' >> .git/config; echo msg)`, `$(rm -r .claude/hooks;
    echo msg)`, the same in backticks, `$(echo $(rm -r .claude/hooks))`, and in PowerShell
    `$(Add-Content .git\config "..."; 'm')`. Allowed: `"$(echo $(cat m.txt))"` and
    `"$(git rev-parse --short HEAD)"` as the message.
  - PowerShell's pipe: allowed into `Select-Object -Last 3`; refused `words` into `cat`, `tail -3`
    and `Select-Object -Skip 1`.
  - Refused as before, with no fact: `checkout`, `pull` or `stash` beside the four; a fetch that
    2(b)'s part 1 refuses (`git fetch origin a:b`) beside them, which keeps 2(b)'s refusal and
    writes no pass line.
  - Refused `state`:
    - the hooks path unset, with and without the scan's `pre-push` under `.git/hooks`;
    - a hooks path with no `pre-push`; a `pre-push` that is a directory;
    - a text lacking `privacy-scan.js`, or `--pre-push`; a chain hook that names
      `.claude/hooks/git/pre-push` only;
    - a push with `-C` into a repository without the hook, from one that has it;
    - a linked worktree whose top level lacks the hook file;
    - off Windows, a `pre-push` with no execute bit (a `SKIP` on Windows).
  - Refused `probe`: a `pre-push` over 64 KB; one holding a NUL byte.
  - Refused as before, with no fact, the level: a bare repository pushed by `--git-dir` (no top
    level, so its policy, and with it the level, cannot be read); the pushed repository strict
    under a balanced session; its policy unparseable. Allowed: the pushed repository balanced
    under a strict session.
  - Other rules: `--no-verify` on the push, and `commit -n`, are rule 13's, with no pass line, at
    balanced and broad; an outgoing commit with a hit is rule 20's `hits`; a first commit and its
    push on one line is the scan's error.
  - The log: the pass line's keys (`outcome`, `rule`, `test`, `sub`, `caller`, `dialect`, `hash`,
    `session`, `toolUseId`; no fact, no path); a `state` refusal's `why` `subcommand`, `sub` `add`,
    `fact` and `factWhy`; `words` and `probe` likewise; two pass lines with a fetch; one with two
    words of the four. `--explain`: an allowed line's one `passed` entry, and with a fetch two; a
    refusal's `fact` and `factWhy`; at strict, neither. `--denials` counts each `factWhy` apart, a
    plain shared refusal apart, and the pass.
  - The advice, at balanced and broad: each `factWhy` names its part and the line-of-its-own fix,
    in place of "is not a read-only command"; the `state` sentence holds no `git config`; at
    strict, today's sentence.
- `HP1` and its cases, required (the amendment of 2026-12-15, before P10): `HP1` on this tree is
  one `PASS`, `WARN` or `SKIP` line, never `FAIL`, with no path of the clone. In scratch trees
  running `--only HP1` under a scratch home and global config: the policy `null` is `PASS`, with
  the path unset and with another directory; the policy names a path and the clone has none:
  `WARN ... is unset in this clone`, with the policy's value, the scan, 2(c) and the owner, counted
  as a pass (1 passed, 0 failed); the clone sets the policy's value, relatively and by an absolute
  path: `PASS`; another directory: `WARN ... names another directory`, holding neither the clone's
  value nor its path; the value set in the global scope only: `PASS`; not a work tree, and a policy
  that does not load: `SKIP`; a `HOOK_POLICY_FILE` naming another policy changes nothing; and the
  clone's and the global config files are byte for byte what they were.
- Tests 2(d) and 2(e), required, not examples (the amendment of 2026-12-11, before P5). Each
  fixture is a repository of its own, in the state its case names, with `main` checked out, pushed
  to `origin` and fetched, a tracked `tracked.txt` and `sub/inner.txt`, and `*.log` ignored. `<c>`
  is the clean fixture's absolute path and `<m>` that of one with an edited `tracked.txt`.
  - "Refused" is the command's own rule, at balanced and broad, with the `why` its group gives.
    "Allowed" is allowed at balanced and broad with one pass line (`clean-tree`; `reachable` for
    `branch -D`; `config-read` for 2(e)) and refused at strict, where no probe runs. With no
    `git.refusals` key, `git reset --hard` in `<c>` is allowed with its pass line.
  - Allowed, the tree commands, in `<c>` unless another directory is named:
    - `git reset --hard`, and with `HEAD`, `--merge`, `--ha` and `--hard --quiet`;
    - `git reset --hard HEAD~1`, and with `main` and `origin/main` (`origin/main` holds `HEAD`);
    - `git checkout -- .`, `git checkout .`, `git checkout -- :/`, `git checkout HEAD -- .`,
      `git checkout main -- .`;
    - `git restore .`, `git restore --staged --worktree .`, `git restore --source=HEAD~1 .`;
    - `git checkout -f`, `git checkout -f main`, `git checkout -f -b newb`, `git switch -f main`,
      `git switch --discard-changes main`;
    - `git reset --hard` with only an ignored `junk.log` in the tree;
    - with one commit on `main` that is not pushed: `git reset --hard` and `git reset --hard HEAD`;
      and `git reset --hard HEAD~1` once a second branch, or a tag, holds that commit;
    - run in `<m>`: `git -C <c> reset --hard`, `cd <c> && git reset --hard`, `cd <c>/sub && git
      reset --hard`; run in `<c>`: `cd ./sub && git reset --hard` and `git -C sub reset --hard`; in
      PowerShell, `Set-Location <c>; git reset --hard` with `<c>` as a drive path;
    - `git status; git log -1 && git reset --hard`, `git reset --hard 2>&1`, `git reset --hard >
      /dev/null`.
  - Refused, the state (`why` `state`):
    - `git reset --hard`, `git checkout -- .`, `git restore .` and `git checkout -f main`, each
      with: an edited tracked file; a staged change; a staged new file; a deleted tracked file; a
      staged removal; one untracked file; one untracked directory;
    - the same four with `tracked.txt` marked `--assume-unchanged` and edited, with `sub/inner.txt`
      marked `--skip-worktree`, and with a committed index entry of mode `160000`;
    - with one commit on `main` that is not pushed: `git reset --hard HEAD~1`, `git reset --hard
      origin/main` and `git reset --hard @`; and the first of these when only `refs/stash` also
      holds the commit;
    - `HEAD` detached at a commit no ref holds: `git reset --hard main`;
    - `HEAD` on a branch `al` that is a symbolic ref to `refs/heads/sx`: `git reset --hard HEAD~1`;
    - run in `<c>`: `cd <m> && git reset --hard`, `git -C <m> reset --hard`, `git -C <m>/sub reset
      --hard`, and in PowerShell `Set-Location <m>; git reset --hard` (the check runs where the
      command will).
  - Refused, a probe that cannot run (`why` `probe`): `git reset --hard`, `git clean -fd`, `git
    checkout .`, `git restore .` and `git checkout -f main` with a corrupt index; `git reset
    --hard`, `git clean -fd` and `git branch -D x` in a directory that is no repository, as `cwd`
    and as `-C`.
  - Refused, the invocation's own words (`why` `words`), each in `<c>`:
    - `bash -c 'git reset --hard'`, `eval 'git reset --hard'`, `sh -c 'git clean -fd'`, `bash -c
      'cd <m> && git reset --hard'`, and in PowerShell `powershell -Command "git reset --hard"`;
    - `sudo git reset --hard`, `env git reset --hard`, `time git reset --hard`, `FOO=1 git reset
      --hard`, `GIT_DIR=<m>/.git GIT_WORK_TREE=<m> git reset --hard`, `GIT_INDEX_FILE=<a file> git
      reset --hard`, `GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.worktree GIT_CONFIG_VALUE_0=<m> git
      reset --hard`;
    - `git --git-dir=<m>/.git --work-tree=<m> reset --hard`, `git -c core.worktree=<m> reset
      --hard`, `git -c user.name=x reset --hard`, `git --config-env=user.name=NAME reset --hard`,
      `git --no-pager reset --hard`;
    - `git reset --hard $X`, `git checkout -f $B`, `git restore --source=$S .`, `git clean -fd $P`,
      `git clean -fd -e $P`, `git branch -D x $B`, `git worktree remove --force $W`: each refused
      by its own rule (5, 16, 8, 6, 6, 9, 17), never by rule 19;
    - `git -C $D reset --hard`, `git -C ~/x reset --hard`, `git -C ../x reset --hard`;
    - `git reset --hard > out.txt`.
  - Refused, the line (`why` `line`), each in `<c>` unless a fixture is named:
    - `git stash pop && git reset --hard` (a fixture with a stash), `git apply p.diff && git reset
      --hard`, `git add new.txt && git reset --hard`, `git reset --soft HEAD~1 && git reset --hard`,
      `git reset HEAD~1 && git checkout -- .`, `git rm --cached tracked.txt && git clean -fd`,
      `git fetch origin && git reset --hard origin/main`;
    - `echo x >> tracked.txt && git reset --hard`, `sed -i s/base/x/ tracked.txt && git reset
      --hard`, `touch new.txt && git clean -fd`, and in PowerShell `'x' >> tracked.txt; git reset
      --hard`;
    - `git reset --hard && echo done`, `git reset --hard | tail -3`, `X=1; git reset --hard`,
      `git config --get user.name && git reset --hard`, `git log -1 $(echo x); git reset --hard`,
      `bash -c 'git log -1'; git reset --hard`;
    - `git reset --hard; git clean -fd` (two discarding commands, each with nothing to discard);
    - `> new.txt; git clean -fd`, in Bash and in PowerShell (a redirection with no command word);
    - `export GIT_DIR=<m>/.git; export GIT_WORK_TREE=<m>; git reset --hard`.
  - Refused, a directory change outside the form (`why` `line`):
    - run in `<m>`: `(cd <c>); git reset --hard`, `cd <c> & git reset --hard`, `true || cd <c>; git
      reset --hard`, `git status || cd <c>; git reset --hard`, `git status && cd <c>; git reset
      --hard`, `{ cd <c>; } & git reset --hard`, `cd <c> | git status; git reset --hard`,
      `pushd <c>; popd; git reset --hard`, `cd <c> > log.txt && git reset --hard`;
    - `cd $D && git reset --hard`, `cd - && git reset --hard`, `cd && git reset --hard`, `cd <c> x
      && git reset --hard`, `cd -P <c> && git reset --hard`, `cd ~/x && git reset --hard`, and in
      `<c>` `cd sub && git reset --hard` (a bare name), and `cd $'./sub' && git reset --hard`;
    - on Windows: in Bash `cd /tmp/x && git reset --hard`; in PowerShell `Set-Location /c/x; git
      reset --hard` and `Set-Location C:x; git reset --hard`.
  - `clean`:
    - allowed where the dry run lists nothing: `git clean -fd`, `-f`, `-fdx`, `--force -d`,
      `-ffdx`, `-fd sub`, `-fdX` and `--for -d` in `<c>`; `-fd` and `-f` with only an ignored file;
      `-f` with only an untracked directory; `-fd sub` with an untracked file outside `sub`;
      `-fd -e a.tmp` where `a.tmp` is the one untracked file; `-fd` with a nested repository;
    - refused, `why` `state`: `-fd`, `-f`, `--force`, `-fdx` and `-fd -- new.txt` with an untracked
      `new.txt`; `-fd` with an untracked directory; `-fdx`, `-fdX` and `-fX` with an ignored file;
      `-ffd`, `-f -f -d` and `--force --force -d` with a nested repository;
    - refused, `why` `words`: `git clean -d` and `git clean -x` (no `-f`); `-fdi`; `-fdq` and
      `-fd --quiet`, each with an untracked file; `-fd -e '*.tmp'`, `-fd '*.tmp'` and `-fd ~/x`;
      `-fd $'\x2e'` with one untracked top-level file (`-fd x2e` there is allowed); in PowerShell
      `-fd -e '' sub` and `-fd -e 'x" .'` with one untracked top-level file;
    - on Windows, with only an untracked `keep/k.txt`: `-fd -e /keep`, `-fd -e/keep` and `-fd
      --exclude=/keep` refused in Bash, `why` `words` (Git Bash rewrites the pattern), and allowed
      in PowerShell; `-fd -e keep` allowed in Bash; and `git checkout -- :/` in `<c>` stays allowed
      in Bash.
  - `worktree remove --force`. The fixture has linked worktrees that are clean, locked, edited,
    with an untracked file and with a staged change, and one made inside the main work tree:
    - allowed: the clean one by its absolute path with `--force`, `-f` and `--for`; with `-C <the
      repository>` from another directory; in PowerShell; with an edited file in the main work
      tree; by the last segment of its path alone; the inner one by its relative path;
    - refused, `why` `state`: the locked one with `--force`, `-f -f`, `-ff` and `--force --force`;
      the edited one; the one with an untracked file; the one with a staged change; one with a
      file marked `--assume-unchanged` and edited; one with an index entry of mode `160000`; a
      path that is no worktree; a path inside the main work tree; the main work tree itself; a
      last segment that two worktrees share; a clean one on a detached `HEAD` with a commit no ref
      holds, by its absolute path and by its last segment;
    - allowed: a clean one on a detached `HEAD` at `main`'s tip;
    - refused, `why` `words`: a path with a `..` segment, to a clean worktree and to the locked
      one; two paths; `git worktree remove --force --reason x <path>`; held in `bash -c`;
    - on Windows, the locked one named with backslashes and in another case: refused, `state`.
  - `branch -D`. The fixture has branches `x` (a commit nothing else has), `px` (pushed and
    fetched), `lt` (a tag at its tip), `y1` and `y2` (one tip, nothing else has it), `z` (at
    `main`'s tip), `sx` with a symbolic ref `refs/heads/al` to it, `dual` with a tag `dual` at
    another commit, `st` (a stash made on its tip, nothing else has it), and `pr` (pushed, fetched,
    then deleted on the remote):
    - allowed: `git branch -D px`, `-D lt`, `-D z`, `-D px lt z`, `--delete --force px`, `-d -f
      px`, `-D -q px`; `-D y1` (`y2` holds it); with `-C` and after `cd` to that repository;
    - refused, `why` `state`: `-D x`, `-D px x`, `-D y1 y2`, `-D sx`, `-D al`, `-D dual`, `-D st`,
      `-D nosuch`;
    - refused, `why` `words`: `-D -r origin/px`, `-D --no-color px`, `bash -c 'git branch -D px'`,
      `-D $'\x78'` (Bash reads `x`);
    - refused, `why` `line`: `git branch -D y1; git branch -D y2`, `git tag -d lt-tag && git
      branch -D lt`, `git fetch --prune origin && git branch -D pr`;
    - with `git.branchDelete` set to `{ "branches": ["task/*"], "requireMergedPr": true }`: `-D px`
      and `-D task/T2` (its pull request not merged) are refused by the list at every level, with
      no `test` and no `why` on the line; a listed branch whose pull request is merged passes as
      today, with no pass line.
  - Test 2(e), allowed (`K`, `V`, `P`, `U`, `X` and `b` are variables the line does not set):
    - `git config --get $K`, `--get "$K"`, `--get branch.$b.remote`, `--get-all $K`, `--get-regexp
      "$P"`, `--get-urlmatch $K $U`, `-l $X`, `--global --get $K`, `--type=bool --get $K`,
      `--show-origin --get $K`, `--get $K $V`, `--type bool --get $K`, `-f x.cfg --get $K`, and
      `--get-urlmatch http.proxy https://example.com $K` in Bash on Windows (`://` is not
      rewritten);
    - `git config get $K`, `get --all $K`, `list $X`;
    - in PowerShell, `git config --get $env:K`; `bash -c 'git config --get $K'` and `sh -c 'git
      config --get $K'`, each with one pass line, not two.
  - Test 2(e), refused by rule 19:
    - no read form: `git config $K $V`, `git config $K get`, `git config $K $V get`;
    - a write form: `--add $K $V`, `--unset $K`, `--edit $F`, `set $K $V`, `unset $K`, and beside a
      read form `--get --add $K $V`, `-l -e $F`, `-le $F`, `--get --repl $K $V`, `get --add $K $V`;
    - the read form is a value: `--comment --get $K $V`, `--comm --get $K $V`, `-f --list $K $V`;
    - a word before the read form is unseen: `git config $X --get k`, `git config --file $F --get
      $K`; and `--` stands before it: `git config -- $K --get`;
    - a word before the read form is no option, so git reads the form as a value: `git config k
      --get $K`, `git config user.email --get $K`, `git config --global k --get $K`, `git config k
      -l $X`, `git config - --get $K`;
    - a word the shell hands git otherwise: `git config --get $'a.b' $K`, `git config --get
      $"a.b" $K`, and in PowerShell `git config --file '' --get $K $V`;
    - held text the line expanded into, or that a joining runner parses again: `bash -c "git
      config --get $K"`, `eval "git config --get $K"`, `eval 'git config --get $K'`; and beside a
      single-quoted copy of the same text, `bash -c 'git config --get $K'; bash -c "git config
      --get $K"`, `bash -c 'git config --get $K'; eval "git config --get $K"` and, in PowerShell,
      `'git config --get $K' | Out-Null; powershell -Command "git config --get $K"` (each string
      is judged where it stands, not by its text);
    - opaque another way: `git $S --list`, `git -c $X config --get a`, `git --config-env=$X config
      --get a`, `echo user.name | xargs git config --get`;
    - the read-only tests: `git -c user.name=x config --get $K`, `GIT_DIR=x git config --get $K`,
      `git config --get $K | sh`, `git config --get $K > out.txt`;
    - `git config --get $K && git config $K $V`: refused for the second command, with no pass line;
    - `X=git; $X config --get $K`, and `X=git; $X reset --hard` in `<c>`: refused by rule 19, with
      no pass line.
  - Rules 14 and 15 come first: `GIT_CONFIG_GLOBAL=x git config --get $K` and `git -c
    core.hooksPath=x config --get $K` are rule 14's; `git -c alias.p=x config --get $K` is rule
    15's.
  - The log:
    - an allowed `git reset --hard`, `git branch -D px` and `git config --get $K` each write
      exactly one line: `outcome` `passed`; `rule` 5, 9 and 19; `test` `clean-tree`, `reachable`
      and `config-read`; the `sub`, the `session` and the `toolUseId`;
    - `git config --get $A; git config --get $B` writes two pass lines; `git status; git log -1 &&
      git reset --hard` writes one;
    - `git checkout -f -- .` in `<c>` writes one pass line, `rule` 7;
    - a refused line writes one line and no pass line: `git reset --hard` in `<m>` (`rule` 5,
      `test` `clean-tree`, `why` `state`); `git checkout -f -B main` in `<c>` (`rule` 18); `git
      reset --hard && git push --force origin main` in `<c>` (`rule` 1);
    - at strict, `git reset --hard` in `<c>` and `git config --get $K` are each refused with one
      line, as today: no `why`, and no pass line;
    - a line the rule never refused writes nothing: `git reset --soft HEAD`, `git clean -n`, `git
      checkout main`, `git restore --staged .`, `git branch -d z`, `git config --get user.name`;
    - `--explain` prints `passed` with the same `rule` and `test` for an allowed case, a deny with
      the rule for a refused one, and writes no log line.
  - Left where they are, at every level: `git stash drop` (rule 11), `git reflog expire` and `git
    update-ref -d` (12), `git branch -f main HEAD~1` (18), `git push --force` (1), `git rebase -i`
    (10), `git push origin --delete px` (2).
- Test 2(f), required, not examples (the amendment of 2026-12-11, before P6). `<r>` is a repository
  with one commit on `main` and a branch `other`; in the push cases it is 2(b)'s fixture. `<f>` is
  a directory outside it with `empty.cfg` (no bytes) and `user.cfg` (`[user]`, `name = T`). The
  guard's own environment names `<f>/real-global.cfg` and `<f>/real-system.cfg` as its global and
  system config, both empty unless a case says so. Lines run in `<r>` as the main session, unless
  a caller is named.
  - "Allowed" is allowed at balanced and broad with one `config-file` pass line, and refused at
    strict by rule 14 with no `test` and no `why`. "Refused" is rule 14 at every level, at balanced
    and broad with `test` `config-file` and the `why` its group gives. With no `git.refusals` key,
    `GIT_CONFIG_GLOBAL=/dev/null git status` is allowed with its pass line.
  - At strict, rule 14's variable clause refuses every line below that names one of the four
    variables, with no `test` and no `why`, whichever rule the case names for balanced and broad:
    rule 14 is tried before rules 15 and 19. The one exception is a line an earlier rule refuses
    (rule 5, below), which is that rule's at every level.
  - Allowed:
    - `GIT_CONFIG_GLOBAL=<f>/empty.cfg git status`, and with `user.cfg`; with a file that holds a
      BOM, CRLF line ends, comment lines and `[core]` `autocrlf = false`;
    - `GIT_CONFIG_GLOBAL=/dev/null git status`, `GIT_CONFIG_SYSTEM=/dev/null git status`,
      `GIT_CONFIG_NOSYSTEM=1 git status`, and with `0` and `false` as the value,
      `GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1 git log -1`, `FOO=1
      GIT_CONFIG_GLOBAL=/dev/null git status`, `GIT_CONFIG=<f>/user.cfg git config --get
      user.name`;
    - `GIT_CONFIG_GLOBAL=<f>/user.cfg git commit --allow-empty -m x`, and `git config --global
      user.name U` and `git worktree list` under the same prefix;
    - `export GIT_CONFIG_GLOBAL=/dev/null; git status; git log -1`, `export
      GIT_CONFIG_GLOBAL=<f>/user.cfg && git commit --allow-empty -m x`, `cd <r> &&
      GIT_CONFIG_GLOBAL=<f>/empty.cfg git status` run elsewhere, `GIT_CONFIG_GLOBAL=<f>/empty.cfg
      git -C <r> status`;
    - the null device with any company: `GIT_CONFIG_GLOBAL=/dev/null git add f.txt &&
      GIT_CONFIG_GLOBAL=/dev/null git commit -m x; echo done`, `echo x > f.txt; export
      GIT_CONFIG_GLOBAL=/dev/null; git add f.txt`, `GIT_CONFIG_GLOBAL=/dev/null git status >
      out.txt`;
    - in PowerShell: `$env:GIT_CONFIG_GLOBAL = '<f>\empty.cfg'; git status` with a drive path,
      `$env:GIT_CONFIG_NOSYSTEM = '1'; git status`, and on Windows `$env:GIT_CONFIG_GLOBAL = 'nul';
      git status`;
    - on Windows in Bash: `<f>` written `/c/...`; `GIT_CONFIG_GLOBAL=nul git status`, and `NUL`;
    - with `real-global.cfg` holding `[user]` and `[core]` `autocrlf`: the first case; with it
      holding `[core]` `hooksPath = /h`: `GIT_CONFIG_SYSTEM=/dev/null git status` and
      `GIT_CONFIG=<f>/user.cfg git config --get user.name`.
  - Refused, the variable and its value (`why` `words`):
    - with an empty `t.cfg` in `<r>`: `GIT_CONFIG_GLOBAL=./t.cfg git status`, and `t.cfg` and
      `../t.cfg`;
    - `GIT_CONFIG_GLOBAL=~/t.cfg git status`, `GIT_CONFIG_GLOBAL= git status`,
      `GIT_CONFIG_NOSYSTEM= git status`, `GIT_CONFIG_NOSYSTEM=$V git status`,
      `GIT_CONFIG_GLOBAL=$T/c git status`, `GIT_CONFIG_GLOBAL="$PWD/t.cfg" git status`,
      `GIT_CONFIG_GLOBAL=$(pwd)/t.cfg git status`, `GIT_CONFIG_GLOBAL=$'<f>/empty.cfg' git status`,
      a value with a `..` segment, a value with `*`;
    - on Windows: in Bash `/tmp/t.cfg`; in PowerShell `/c/x/t.cfg` and `C:t.cfg`. Elsewhere: `nul`;
    - `env GIT_CONFIG_GLOBAL=/dev/null git status`, `declare -x GIT_CONFIG_GLOBAL=/dev/null; git
      status`, `GIT_CONFIG_GLOBAL=/dev/null; export GIT_CONFIG_GLOBAL; git status`, `unset
      GIT_CONFIG_GLOBAL; git status`, `echo GIT_CONFIG_GLOBAL=/dev/null; git status`, `git status;
      GIT_CONFIG_GLOBAL=/dev/null true`, `(export GIT_CONFIG_GLOBAL=/dev/null; git status)`,
      `bash -c 'GIT_CONFIG_GLOBAL=/dev/null git status'`, `git log --grep=GIT_CONFIG_GLOBAL`;
    - `G=git; GIT_CONFIG_GLOBAL=/dev/null $G status`: the word after the assignment is not a git
      word, so the form fails before rule 19 is reached;
    - in PowerShell: `Set-Item env:GIT_CONFIG_GLOBAL nul; git status`, `si env:GIT_CONFIG_GLOBAL
      nul; git status`, `${env:GIT_CONFIG_GLOBAL} = 'nul'; git status`,
      `[Environment]::SetEnvironmentVariable('GIT_CONFIG_GLOBAL','nul'); git status`,
      `$env:GIT_CONFIG_GLOBAL = $null; git status`, `Remove-Item env:GIT_CONFIG_GLOBAL; git status`;
    - a value that holds a newline, in double quotes, before `git commit -m x`;
    - `GIT_CONFIG_GLOBAL=/proc/self/cwd/t.cfg git status`, `GIT_CONFIG_GLOBAL=/dev/fd/3 git status`,
      and in PowerShell `$env:GIT_CONFIG_GLOBAL = '\\.\<f>\empty.cfg'; git status` on Windows;
    - in PowerShell: `$env:GIT_CONFIG_GLOBAL = '<f>/e’+‘mpty.cfg'; git commit -m x` (a file of that
      name exists and is empty), a double-quoted `"<f>/empty.cfg"`, and a value holding a backtick;
    - each of these is refused at strict too, with no `test` and no `why`. Before this pass the
      PowerShell spellings without `$env:`, the newline value and the `--grep=` line passed at
      every level.
  - Refused, the line (`why` `line`):
    - as the `pusher`: `GIT_CONFIG_GLOBAL=/dev/null git push origin main`,
      `GIT_CONFIG_GLOBAL=<f>/empty.cfg git push origin main`, `GIT_CONFIG_NOSYSTEM=1 git push`;
    - `printf '[user]\nname = T\n' > <f>/new.cfg; GIT_CONFIG_GLOBAL=<f>/new.cfg git status`;
    - `GIT_CONFIG_GLOBAL=<f>/empty.cfg git status && echo done`, and with `| tail -3`, with `>
      out.txt`, and after `> <f>/empty.cfg;`;
    - `export GIT_CONFIG_GLOBAL=<f>/user.cfg; git add f.txt && git commit -m x`;
    - `GIT_CONFIG_GLOBAL=<f>/user.cfg git config --global zz.a 1 && GIT_CONFIG_GLOBAL=<f>/user.cfg
      git commit --allow-empty -m x`;
    - `git checkout other && GIT_CONFIG_GLOBAL=<f>/empty.cfg git commit --allow-empty -m x`;
    - `GIT_CONFIG_GLOBAL=<f>/empty.cfg git status; bash -c 'git log -1'`;
    - two git words, a writer first (the review of the build): `export GIT_CONFIG_GLOBAL=<r>/f.cfg;
      git apply <patch>; git status`, `GIT_CONFIG_GLOBAL=<r>/f.cfg git apply <patch> &&
      GIT_CONFIG_GLOBAL=<r>/f.cfg git status`, `export GIT_CONFIG_GLOBAL=<r>/f.cfg; git checkout
      other; git status`, with `f.cfg` tracked and clean; and `export GIT_CONFIG_GLOBAL=<f>/empty.cfg;
      git status; git log -1`, two read-only words;
    - `export FOO=1; GIT_CONFIG_GLOBAL=<f>/empty.cfg git status` (a statement of another variable).
  - Refused, the file (`why` `state`), each as `GIT_CONFIG_GLOBAL=<the file> git status`:
    - `[core]` then `hooksPath = /h`; `[core] hooksPath = /h` on one line; `[CORE]` then
      `HOOKSPATH=/h`; the first with CRLF and with a BOM; `[x]` then `hooksPath = /h`; a comment
      line `# hookspath`;
    - `[include]` then `path = x`; `[includeIf "gitdir:**"]` then `path = x`; `[hook "pre-commit"]`
      then `enabled = false`;
    - by rule 15 at balanced and broad (rule 14 at strict): `[alias]` then `zz = status`; `[ALIAS]
      ZZ = status`; `[alias "zz"]` then `command = status`; `[alias.zz]` then `command = status`.
      A file with a hooks path and an alias is rule 14's.
  - Refused, the file (`why` `probe`): `<f>/nosuch.cfg`; `<f>` itself; a file over 64 KB; a file
    with a NUL byte; a UTF-16 file; a file with `[core]`, `hooksPath = /h` and a NUL byte; a file
    over 64 KB that holds `hookspath`.
  - Refused, what the file stands in for. `GIT_CONFIG_GLOBAL=<f>/empty.cfg git status` and
    `GIT_CONFIG_GLOBAL=/dev/null git status`, with `real-global.cfg` holding:
    - `[core]` `hooksPath = /h`; `[include]` `path = x`; `[includeIf "gitdir:~/w/"]` `path = x`;
      `[hook "chk"]` `event = pre-commit` and `command = true`: `why` `state`;
    - `[core` alone: `why` `probe`.

    With `real-system.cfg` holding `[core]` `hooksPath = /h`: `GIT_CONFIG_SYSTEM=/dev/null git
    status`, `GIT_CONFIG_NOSYSTEM=1 git status` and `GIT_CONFIG_NOSYSTEM=0 git status` are refused,
    `state` (the last by the test's conservative reading: git keeps the scope there), and
    `GIT_CONFIG_GLOBAL=/dev/null git status` is allowed.
  - Other rules keep their say, with no `config-file` pass line. Each verdict is given for
    balanced and broad, then for strict:
    - `GIT_CONFIG_GLOBAL=<f>/user.cfg git config --global core.hooksPath /x` and
      `GIT_CONFIG_GLOBAL=/dev/null git -c core.hooksPath=/x status`: rule 14 by its `config` and
      `-c` clauses, no `test`; at strict rule 14 by its variable clause, no `test`;
    - `GIT_CONFIG_GLOBAL=/dev/null git config --global alias.zz status`: rule 15, no `test`; at
      strict rule 14, no `test`;
    - `GIT_CONFIG_GLOBAL=/dev/null git config --get $K`: rule 19 (2(e), part 3); at strict rule
      14, no `test`;
    - `G=git; export GIT_CONFIG_GLOBAL=/dev/null; $G status`: rule 19 (the command word); at
      strict rule 14, no `test`;
    - `GIT_CONFIG_GLOBAL=/dev/null git reset --hard` in a clean tree: rule 5, which is tried
      before rule 14, with `test` `clean-tree` and `why` `words`; at strict rule 5, with neither;
    - `GIT_CONFIG_PARAMETERS=x git status`: rule 14 at every level, no `test`.
  - The `config` clause, the same at every level, with no `test` and no `why`:
    - rule 14: `git config core.hooksPath --get`, and with `--list`, `--`, `-`, `--file x` and
      `--type path` in its place; `git config -- core.hooksPath --get`; `git config --local
      core.hooksPath --get`; `git config set core.hooksPath --get`; `git config set --
      core.hooksPath --get`; `git config include.path --get`; `bash -c 'git config core.hooksPath
      --get'`; the first in PowerShell; and as before `git config core.hooksPath /x`, `--unset
      core.hooksPath` and `unset core.hooksPath`;
    - rule 15: `git config alias.zz --get`, `git config set alias.zz --get`;
    - rule 14: `git config --remove-section core`, `remove-section core`, `--rename-section core
      old`, `--rename-section zz core`, `rename-section zz core`, `--rename-section zz include`,
      `--rename-section zz 'includeIf.gitdir:/x/'`, `--rename-section zz hook`, `--rename-section
      zz CORE`, `remove-section --local core`; rule 15: `--rename-section zz alias`, `--rename-section
      zz alias.p`, `rename-section --local zz alias`, `rename-section -f x.cfg zz alias`,
      `rename-section -- zz alias` and `--rename-section --global zz alias`;
    - rule 14: `GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=$K GIT_CONFIG_VALUE_0=x git status`; in
      PowerShell `Set-Item env:GIT_CONFIG_COUNT 1; Set-Item env:GIT_CONFIG_KEY_0 core.hooksPath;
      Set-Item env:GIT_CONFIG_VALUE_0 C:/evil; git status`, `${env:GIT_CONFIG_KEY_0} =
      'core.hooksPath'; $env:GIT_CONFIG_COUNT = '1'; git status`,
      `[Environment]::SetEnvironmentVariable('GIT_CONFIG_KEY_0','alias.zz'); git status` and
      `$env:GIT_CONFIG_KEY_0 = 'user.name'; git status`; `env GIT_CONFIG_COUNT=1
      GIT_CONFIG_KEY_0=user.name git status`;
    - allowed, with no pass line: `git config core.hooksPath`, `git config --get core.hooksPath`,
      `git config get core.hooksPath`, `git config --get-all core.hooksPath`, `git config --default
      core.hooksPath --get user.name`, `git config user.name core.hooksPath`, `git config
      alias.zz`, `git config --get alias.zz`, `git config --rename-section zz yy`, `git config
      --remove-section zz`, `git config --remove-section alias`, `git config --rename-section alias
      old`, `git config rename-section --local alias old`, `GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=user.name
      GIT_CONFIG_VALUE_0=x git status`, `export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=user.name; git status`; and with `git.hooksPath` set to `.githooks`, `git config core.hooksPath .githooks`.
  - The log:
    - an allowed line writes exactly one line: `outcome` `passed`, `rule` 14, `test`
      `config-file`, the first git word's `sub`, the `session` and the `toolUseId`. `export
      GIT_CONFIG_GLOBAL=/dev/null; git status; git log -1` writes one, with `sub` `status`;
    - a refused line writes one line and no pass line; an alias file's has `rule` 15 at balanced
      and broad, and `rule` 14 at strict;
    - at strict the refused line has no `test` and no `why`;
    - a line that names no variable writes nothing: `git status`, `git commit -m
      "GIT_CONFIG_GLOBAL in tests"`;
    - no line holds a value, a path or a token;
    - `--explain` prints `passed` with the rule and test for an allowed case, and the deny with
      `rule`, `test` and `why` for a refused one, and writes no log line.
- Section 3, required, not examples (the amendment of 2026-12-12, before P7, and the one after
  the review of its build, whose cases are marked "(review)" where they stand alone).
  - The fixture. `<r>` is a repository with a bare `origin` at the absolute directory `<o>`, one
    pushed commit by the listed scratch identity, and one outgoing commit whose author and
    committer are `<A>`: a name of two words and an address the `email` class reads (as PV58a's).
    `<o2>` is a second bare directory beside `<o>`. `<k>` and `<k2>` are `remoteKey` of `<o>` and
    `<o2>`. `<home>` is the case's scratch home, and "the file" is
    `<home>/.claude/privacy-identities.txt`. "A line for `<A>` under `<p>`" is the line `<p>`,
    `<A>`'s name, `<A>`'s address. The policy lists the scratch identity and sets no level,
    unless a case names `empty` (no identities) or a level. Scan cases run the default form in
    `<r>` unless another form is named.
  - `remoteKey`, called in-process. Read, each giving `host.example/acct/repo`:
    - `https://host.example/acct/repo`; with `http://`, `ssh://git@` and `git://`;
    - `https://<user>:<tok>@Host.Example/acct/repo/`;
    - `git@host.example:acct/repo`, `alice@host.example:acct/repo`, `host.example:acct/repo`.
  - `remoteKey`, read, each giving `host.example/acct/repo.git`, the `.git` kept (review):
    - `https://host.example/acct/repo.git`; with `http://`, `ssh://git@` and `git://`;
    - `https://<user>:<tok>@Host.Example/acct/repo.git/`, and `https://host.example/acct/repo.git//`;
    - `git@host.example:acct/repo.git`.
  - `remoteKey`, read, with the text given:
    - `ssh://git@host.example:2222/acct/repo.git`: `host.example:2222/acct/repo.git`;
    - `https://host.example:443/acct/repo`: `host.example:443/acct/repo`; and
      `ssh://git@host.example:22/acct/repo`: `host.example:22/acct/repo` (review: a written
      port is kept, a scheme's own included);
    - `host.example:2222/acct/repo`: `host.example/2222/acct/repo`;
    - `host.example:/srv/acct/repo.git`: `host.example//srv/acct/repo.git`;
    - `https://host.example/Acct/Repo`: `host.example/Acct/Repo`;
    - `https://host.example/acct/repo.git.git`: `host.example/acct/repo.git.git`;
    - `https://host.example/acct/repo.wiki.git`: `host.example/acct/repo.wiki.git`;
    - `https://host.example` and `https://host.example/`: `host.example`;
    - `https://host.example.git`, `ssh://git@host.example.git/` and `host.example.git:`:
      `host.example.git`; and `host.example.git:acct/repo`: `host.example.git/acct/repo`
      (review: a host is never shortened);
    - `https://host.example/team-a.git` and `host.example:team-a.git`: `host.example/team-a.git`
      (review);
    - `evil.example:x@host.example/acct/repo.git`: `evil.example/x@host.example/acct/repo.git`;
    - elsewhere than on Windows, `/srv/git/acct/repo.git/`: `/srv/git/acct/repo.git`; and
      `/x/team.git`: `/x/team.git`;
    - on Windows, `C:\work\acct\repo.git` and `C:/work/acct/repo.git/`: `c:/work/acct/repo.git`;
      and `\\server\share\repo.git` and `//server/share/repo.git`: `//server/share/repo.git`;
    - elsewhere, `C:/work/acct/repo.git`: `c//work/acct/repo.git` (a short ssh form for the host
      `c`).
  - `remoteKey`, unread (null), from the review:
    - a remote helper's address, and any `::`: `foo::bar/x`, `host.example::acct/repo`,
      `git@host.example::acct/repo`, `https://host.example/acct/a::b`;
    - nothing is trimmed: a URL with a leading blank, and one with a trailing blank;
    - a segment that is `.git` alone: `/work/proj/.git`, `/.git`,
      `https://host.example/acct/.git`, `https://host.example/.git/x`, `host.example:.git`;
    - on Windows, a directory with no drive: `/srv/git/acct/repo.git`, `/x/team.git`, `/x`,
      `\srv\repo.git`.
  - `remoteKey`, unread (null):
    - the empty string; a URL with a blank; one with a tab; `/` alone;
    - `https://host.example/acct/../other/repo.git`, `git@host.example:acct/../other/repo`,
      `/srv/acct/../other`, `https://host.example/acct/./repo`;
    - `https://host.example/acct/%2e%2e/other/repo`, `https://host.example/acct/repo?x=1`;
    - `https://a.example?@host.example/acct/repo`, and with `#` for `?`;
    - `https://host.example\acct\@evil.example/x.git`, `https://host.example/acct\..\other/repo`;
    - `https://a@b@host.example/acct/repo`, `x@y@host.example:acct/repo`;
    - `[host.example]:acct/repo`, `ssh://[::1]/x`, `-oProxyCommand=x:acct/repo`,
      `https:///acct/repo`, `:acct/repo`, `https://host.example:22a/acct/repo`,
      `https://host.example:/acct/repo`, `https://host_x.example/acct/repo`;
    - `file:///srv/x.git`, `git+ssh://git@host.example/acct/repo`, `SSH://host.example/acct/repo`,
      `ext::sh -c x`, `persistent-https::https://host.example/acct/repo`;
    - `../repo.git`, `repo.git`, `origin`, `./a:b`; on Windows, `C:repo.git`.
  - `identityLines`, called in-process, for prefixes no local remote can stand behind. The
    prefix as read:
    - `Host.Example/Acct/`: `host.example/Acct`; `HOST.EXAMPLE`: `host.example`;
    - `host.example:2222/acct/`: `host.example:2222/acct`;
    - `host.example/acct/repo.git/`: `host.example/acct/repo.git` (review: the `.git` is kept);
    - `/Srv/Git/`: `/Srv/Git`; `C:\Work\Acct\`: `c:/Work/Acct`; `\\Server\Share\`:
      `//Server/Share`, on every platform.

    And the line numbers it gives: a file of a comment, a blank line, a good line, a malformed
    line and a good line gives lines 3 and 5 and the malformed number 4.
  - The file's lines. Each case holds one line for `<A>` under `<k>/` beside the line it names,
    and passes (exit 0) with the notice it names:
    - no notice: comment lines, blank lines, a byte-order mark, CRLF, tabs between the fields; a
      name of three words (the commit's name the same); a line whose name holds `#`;
    - a notice with the line's number, and neither the name nor the address in it: a line of two
      fields; `*` in the prefix; a last field with no `@`; with two; `<` and `>` around the email;
      a prefix `https://host.example/acct/`; `git@host.example:acct/`; `host.example/acct/../x/`;
      `/` alone; a line holding a NUL; and, from the review, a prefix `foo::bar/` and a prefix
      `host.example/acct/.git/`;
    - twelve malformed lines: the notice names ten numbers and says two more.
  - With only the malformed line in the file: the push is a hit, and the notice is printed. A
    file saved as UTF-16 that holds the good line: a hit, and the notice names its lines.
  - Passing (exit 0), the file holding one line for `<A>` with the prefix: `<k>/`; `<k>`; the
    parent of `<k>` and `/`; on Windows the same with `\` for `/`, and with the drive letter in
    upper case; the email in another case.
  - Passing: under `empty`, the same line (the `identity` class's notice is still printed); an
    annotated tag pushed whose tagger is `<A>`; the author `<A>` and a committer `GitHub` with its
    own address, as before; at broad, and with the level set to `balanced`.
  - A hit (exit 1), with the file as given:
    - absent, and empty: the hits are today's, and no notice names the file;
    - a line for `<A>` under `<k2>/`; under `<k>-two/`; under `<k>/` with one letter of a
      directory's name in another case;
    - the name in another case; the name with a word more; the name's two words with two blanks
      between them; another address;
    - the author's line present and the committer another identity: the hits are the committer's
      only;
    - under `empty`, no line: `email` at author and at committer, as PV58a;
    - the fields paired, and `<A>`'s address in the message (`Signed-off-by:`) and in an added
      line: `email` at the added line alone, none at the message or the fields (the owner's
      answer of 2026-12-12; P7 was built expecting `email` at the message too, and P8a moves the
      case);
    - at strict, the line under `<k>/` present: the hits are today's, and no notice names the
      file, with a malformed line beside it too;
    - `--no-remote`;
    - `origin` with the two push URLs `<o>` and `<o2>`, and a line under `<k>/` only. With a line
      for each, and with one line under their common parent: passing;
    - `origin`'s URL set to `short:<name of o>`, with `url.<parent of o>/.insteadOf` set to
      `short:`, and a line under `short/<name of o>/` (what the URL would read as before git
      rewrites it). With a line under `<k>/`: passing;
    - `origin`'s URL set to `<o>/../<name of o>`: the URL is unread.
  - From the review, the `.git` kept. `<t>` is a fixture like `<r>` whose `origin` is a bare
    directory `<d>/team.git`:
    - a hit: a line under `<d>/team/`, and one under `<d>/team` (the sibling: `team.git` is not
      below `team/`, and is not `team`);
    - passing: a line under `<d>/team.git/`, under `<d>/team.git`, and under `<d>/`;
    - `--pre-push origin <d>/team.git/inner`, git's line on stdin: a hit with a line under
      `<d>/team.git/` (a prefix that ends in `.git` matches that text alone), passing with a
      line under `<d>/`.
  - From the review, nothing trimmed and no helper, each with a line under `<k>/`, and the last
    also with a line under `host.example/`:
    - `--pre-push origin` with `<o>` behind one leading blank as its second argument: a hit;
    - `origin`'s `pushurl` set to `<o>` behind one leading blank (git keeps a quoted blank):
      never passing. It is a hit, or the scan's error where it cannot ask a remote at that text;
    - `--pre-push origin host.example::acct/repo`: a hit.
  - From the review, the CLI has no line: the default form started with `GIT_SSH_COMMAND` and
    `https_proxy` set in its environment, a line under `<k>/`: passing.
  - With a line that is not malformed and a field still a hit, the notice gives the push's URLs
    as text; with the unread URL it says the push has none the scan reads.
  - `--pre-push origin <o2>`, git's line on stdin: passing with a line under `<k2>/`, a hit with
    a line under `<k>/` only (the argument is read, not the remote's config).
  - The file a directory: the default form and `--pre-push` exit 2, `cannot read
    ~/.claude/privacy-identities.txt`, with the outgoing commit by `<A>` and with it by the listed
    identity. `--text` and `--message` on a file holding `<A>`'s address exit 1 with their hit,
    and `--list` exits 0, whatever the file is. At strict the default form runs as if the file
    were absent.
  - `--text` and `--message` with a good line and a malformed one in the file: the address is a
    hit and no notice names the file.
  - `--json` holds the keys it holds today, with a field paired and with none.
  - Rule 20, as the `pusher`, `git push origin main` in `<r>` unless a line is given:
    - a line for `<A>` under `<k>/`: allowed at balanced, at broad and with no level;
    - no file: refused; the advice names the file, gives `<k>`, gives the line's form, and names
      `privacy.identities`;
    - a malformed line only: refused; the advice gives its number and not its text;
    - a hit in an added line beside the unpaired fields: the general advice, as GW19;
    - at strict, the line present: refused with today's sentence whole, which does not name the
      file;
    - the pushed repository strict under a balanced guard: refused. Balanced under a strict
      guard: allowed (the fixtures of 2(b)'s level cases);
    - `git push <o> main`, the line present: refused, and the advice says the push has no place
      the scan reads and gives no line to write;
    - `git send-pack <o> main` and `git send-pack origin main`, the line present: refused;
    - `git -c remote.origin.pushurl=<o2> push origin main`: refused with a line under `<k>/` and
      with a line under `<k2>/`, and the advice gives no line to write (review: the line is not
      plain; before it, the second was allowed);
    - the file a directory: refused as a scan error, not as hits; at strict the refusal is the
      hits', with today's sentence.
  - Rule 20, from the review, a line that is not plain. The line under `<k>/` is present and the
    level is balanced. None is allowed. Where rule 20 is the rule that refuses, its advice says
    the line is not plain, gives no line to write, and holds no value from the line:
    - `git -c core.sshCommand=ssh push origin main`; with `http.proxy=http://127.0.0.1:9`; with
      `color.ui=false` (any key);
    - `git --exec-path=<a directory> push origin main`; and, a global option the form does not
      name, `git --literal-pathspecs push origin main`;
    - `git push --receive-pack=git-receive-pack origin main`; with `--exec=`; with `--receive=`;
    - `GIT_SSH_COMMAND=ssh git push origin main`; with `GIT_SSH`, `GIT_PROXY_COMMAND`,
      `https_proxy` and `FOO` for the name;
    - `env FOO=1 git push origin main`; `command git push origin main`; `git` named by a path;
    - `export GIT_SSH_COMMAND=ssh; git push origin main`; `FOO=1; git push origin main`;
      `unset FOO; git push origin main`; `set -a; git push origin main`;
    - in PowerShell: `$env:GIT_SSH_COMMAND = 'ssh'; git push origin main`;
      `Remove-Item env:FOO; git push origin main`; and a line that sets `GIT_SSH_COMMAND` by a
      .NET call before the push;
    - `read GIT_PROXY_COMMAND < <a file>; git push origin main`.
  - Rule 20, from the fix-check, the closed form. The same fixture, level and checks: none is
    allowed, and where rule 20 is the rule that refuses, its advice says the line is not plain.
    `<d>` is an absolute scratch directory written with `/`, and `e.sh` a file the case writes.
    `...` stands for `git push origin main`:
    - the text, a statement after the push or a joiner that is not `&&`: `...; FOO=1` (plain
      before this form); `...;`; `... &`; the line with a newline after it; `cd <r>; ...`;
      `cd <r> & ...`;
    - the text, a redirection, a pipe, a comment, a quote: `... 2>&1`; `... > <d>/out.txt`;
      `... | cat`; `... # note`; `git push origin "main"`; `git push origin 'main'`;
    - the text, a word the shell expands: `git push origin mai?`; `git push origin ~x`; in
      PowerShell `git push origin main,x` and `git push origin main --% x`;
    - the text, a group: `(...)`; `{ ...; }`; `echo $(...)`; `x=$(...)`; in PowerShell
      `& { ... }`, `Start-Job { ... }` and `& ...`;
    - the text, a script block run elsewhere (PowerShell): `Invoke-Command -ComputerName h
      -ScriptBlock { ... }`;
    - the text, an alias on an earlier line: `alias git='git -c core.sshCommand=ssh'`, a
      newline, `...`;
    - the text, a variable set behind a keyword or a builtin, each followed by `; ...`:
      `if true; then export HOME=<d>; fi`; `if true; then unset HOME; fi`;
      `for i in 1; do export HOME=<d>; done`; `! export HOME=<d>`; `PATH+=:<d>`;
      `builtin export HOME=<d>`; `command export PATH=<d>`;
    - the text, a variable set in another spelling, each followed by `; ...`:
      `declare HOME=<d>`; `readonly HOME=<d>`; `export XDG_CONFIG_HOME=<d>`;
      `printf -v PATH %s <d>`; `read -r HOME <<< <d>`; `for PATH in <d>; do :; done`;
      `trap 'export HOME=<d>' DEBUG`; `eval 'export PATH=<d>'`; `source ./e.sh`; `. ./e.sh`;
    - the text, in PowerShell, each followed by `; ...`: `$env:PATH += ';<d>'`;
      `${env:HOME} = '<d>'`; `$env:USERPROFILE = '<d>'`; `New-Item env:HOME -Value <d>`;
      `[Environment]::SetEnvironmentVariable('HOME', '<d>')`; `iex '$env:HOME="<d>"'`;
    - the text, in PowerShell, a one-dash word holding `.`: `git push -u.x origin main`;
    - the commands alone, each a line whose text part 1 passes, followed by `&& ...`:
      `export HOME=<d>`; `builtin export HOME=<d>`; `declare HOME=<d>`; `HOME=<d>`;
      `unset HOME`; `set -a`; `source ./e.sh`; `. ./e.sh`; `alias git=echo`; `echo x`;
      `git status`; in PowerShell `New-Item env:HOME -Value <d>`;
    - the commands alone, the order and the count: `... && cd <r>`;
      `cd <r> && cd . && ...`; `git fetch origin && cd <r> && ...`;
    - the words: `Git push origin main`; `time ...`; `exec ...`; from `<r>`,
      `git -C ../<name of r> push origin main` and
      `git --git-dir=../<name of r>/.git push origin main` (a `..` in a path git resolves).
  - Rule 20, plain lines. Each is allowed with the line under `<k>/`, and `--explain` prints
    `passed` with `paired-identity`: `git push origin main`; `git -C <r> push origin main` from
    another directory; `cd <r> && git push origin main` from another directory;
    `git --no-pager push origin main`; `git fetch origin && git push origin main`;
    `cd <r> && git fetch origin && git push origin main` from another directory;
    `pushd <r> && git push origin main` from another directory; in PowerShell
    `git push origin main`, `git.exe push origin main` and, on Windows,
    `git -C <r> push origin main` with `<r>` written with `\`. The cases that write `<r>` on the
    line write it unquoted, with `/` unless stated, and skip with that reason when it holds a
    character part 1 does not allow (a blank, `~`, a parenthesis).
  - Rule 20, from the review, the remote git picks. `<r>` has a second remote `other` at `<o2>`
    and `push.default` `current`, and the line is `git push`:
    - `remote.pushDefault` is `origin` in the scratch home's global config and `other` in the
      repository's: refused with a line under `<k>/` only (the push goes to `other`), allowed
      with a line under `<k2>/`;
    - `branch.main.pushRemote` set twice in the repository's config, `origin` then `other`: the
      same two.
  - The log:
    - the allowed push writes exactly one line: `outcome` `passed`, `rule` 20, `test`
      `paired-identity`, `sub` `push`, the `session` and the `toolUseId`, though two fields were
      paired;
    - in 2(b)'s fixture with an outgoing commit by `<A>` and the line present, `git fetch origin
      && git push origin main` writes two pass lines, `fetch-readonly` and `paired-identity`;
    - no pass line: the file absent and the push clean; the line present and the outgoing commit
      by the listed identity; a refused push, which writes today's line (`test` `hits`,
      `classes`), a push refused because its line is not plain included;
    - `--explain` prints `passed` with `rule` 20 and `test` `paired-identity` for the allowed
      push and writes no line; `--denials` counts the pass under its test;
    - the scan run as a CLI on the paired push writes no line;
    - no line of any case holds a name, an address, a prefix or a URL.
  - `HOOK_DENY_LOG` `nul` and `NUL`, on Windows, the scan run with `--text` on a file with a hit:
    exit 1 and no file left in the working directory.
- Section 3, the message, required, not examples (the owner's answer of 2026-12-12; P8a). The
  fixture is section 3's, with a line for `<A>` under `<k>/` in the file unless a case says
  otherwise. `<B>` is a second identity like `<A>`. "The trailer commit" is an outgoing commit
  by `<A>` whose message ends in the line `Signed-off-by:`, `<A>`'s name, `<A>`'s address in
  angle brackets.
  - Passing (exit 0): the trailer commit; the address in a `Co-authored-by:` line; in the
    subject; in a body line; in upper case; twice on one line; the author `<A>` and the
    committer the listed identity; the committer `<A>` and the author the listed identity; under
    `empty`; at broad, and with the level `balanced`; `--pre-push origin <o>` with git's line on
    stdin.
  - A hit (exit 1), with exactly the hits given:
    - the trailer commit also adds a line holding the address: `email` at the added line alone
      (section 3's own case, moved);
    - it adds a file whose name holds the address: `email` at the file;
    - its message also holds `<B>`'s address: one `email`, at the message;
    - the same, with a line for `<B>` under `<k>/` in the file as well: the same one hit (only
      the commit's own fields count);
    - two outgoing commits, the first by `<A>`, the second by the listed identity with a
      `Co-authored-by:` line for `<A>`: one `email`, at the second commit's message;
    - the author `<A>`, the committer `<B>` with no line for `<B>`, both addresses in the
      message: the committer's hits and one `email` at the message;
    - a line under `<k2>/` only; at strict; `--no-remote`: the fields' hits and `email` at the
      message, as before the amendment;
    - an annotated tag by `<A>` whose message holds the address, pushed: `email` at `tag v1
      message`, none at the tagger;
    - the never file holding the first word of the address's user part: `word` at the message,
      and no `email` there;
    - `--message` and `--text` on a file holding the trailer line: `email`.
    - Moved to passing by the owner's answer of 2026-12-13 (the block below): an identity whose
      address's user part is the OS user name, its fields paired, as the trailer commit. P8a
      built it as `word` at the message.
  - `--json` on the trailer commit holds the keys it holds today.
  - Rule 20, as the `pusher`, with the trailer commit outgoing: `git push origin main` is
    allowed at balanced and at broad, `--explain` prints `passed` with `paired-identity`, and the
    log has that one pass line; at strict it is refused. `git -c color.ui=false push origin main`
    (not plain) is refused, and where rule 20 is the rule that refuses, its hits are the fields'
    and the message's and its advice the general one, not the fields-only one.
- Section 3, the message, whole and listed, required, not examples (the owner's answers of
  2026-12-13; P8b). The fixture is the block's above. `<U>` is an identity like `<A>` whose
  address's user part is the OS user name, with a line under `<k>/`; its cases skip where that
  name is generic or shorter than three characters. `<H>` is one whose address's domain starts
  with a generated computer name, built from pieces, with a line under `<k>/`. `<L>` is the
  listed identity, the fixture's `privacy.identities` entry, with no line in the file. "`<X>`'s
  trailer commit" is an outgoing commit by `<X>` whose message ends in its own `Signed-off-by:`
  line.
  - Whole, passing (exit 0): `<U>`'s trailer commit (the P8a case, changed in place); `<H>`'s
    trailer commit; `<U>`'s address twice on one line; in upper case.
  - Whole, a hit, with exactly the hits given:
    - `<U>`'s trailer commit with the user name once more on the trailer line, outside the
      address: one `word`, at the message;
    - `<H>`'s trailer commit with the computer name in a body line: one `host`, at the message;
    - `<U>`'s trailer commit that also adds a line holding the address: `email` and `word` at
      the added line, none at the message;
    - the never file holding the OS user name: `word` at the message and no `email`; the clone's
      never file holding it: the same; the never file holding the first word of `<A>`'s user
      part: the same (the P8a case, unchanged);
    - `<U>`'s trailer commit at strict, and with a line under `<k2>/` only: the fields' hits,
      and `email` and `word` at the message.
  - Listed, passing (exit 0), each at strict, at balanced and at broad: `<L>`'s trailer commit;
    its address in the subject; in a body line in upper case; in a `Co-authored-by:` line of
    its own commit; `--no-remote`; `--pre-push origin <o>` with git's line on stdin.
  - Listed, passing: the author `<L>` and the committer `<A>`, both addresses in the message,
    at balanced; a listed identity whose address's user part is the OS user name, its trailer
    commit, at strict.
  - Listed, a hit, with exactly the hits given:
    - a commit by `<A>` whose message holds `<L>`'s address: one `email`, at the message;
    - `<L>`'s trailer commit that also adds a line holding the address: `email` at the added
      line alone; a file whose name holds it: `email` at the file;
    - a commit whose author and committer have `<L>`'s address and another name, the address
      in its message: `identity` at each field and `email` at the message;
    - an annotated tag by `<L>` whose message holds the address, pushed: `email` at `tag v1
      message`;
    - under `empty`, an identity no line pairs, its address in the message: `email` at each
      field and at the message;
    - `--message` and `--text` on a file holding `<L>`'s trailer line, at each level: `email`.
  - Unchanged: a listed `users.noreply.github.com` address in an added line and in another
    commit's message passes, as PV28 has it.
  - The result's `paired` is 0 for `<L>`'s trailer commit, and `--json` holds the keys it holds
    today.
  - Rule 20, as the `pusher`, with `<L>`'s trailer commit outgoing: `git push origin main` is
    allowed at strict, at balanced and at broad, and the log gains no `paired-identity` line;
    `git -c color.ui=false push origin main` (not plain) is not refused for a hit of the scan,
    since a listed field needs no plain line.
- Sections 4 and 5, required, not examples (the amendment of 2026-12-12, before P8).
  - The fixture. `<r>` is section 3's repository with its policy file at
    `<r>/.claude/hooks/policy.json`, which `HOOK_POLICY_FILE` names; the level is balanced
    unless a case names one. `<id>` is its `repoId`, `<home>` the case's scratch home, `<v>` the
    directory `<home>/.claude/git-guard-verdicts/` and `<fp>` the file
    `<home>/.claude/privacy-fingerprints.txt`. "A verdict for a hit" is a file in `<v>`, in
    4.4's shape, whose hit is copied from the judge's form, with the verdict the case names.
    Sample values are built from pieces, as the `PV` group's are. Cases that need this machine's
    user name take it from the running process and skip where it is generic or shorter than
    three characters.
  - P8a, the judge's form (`--json --context 2` unless another number is given). An outgoing
    commit adds a file of seven lines whose fourth holds an address the `email` class reads:
    - the object has `repoId` `<id>`; the hit has `path` the file, `line` 4, `field` and
      `person` null, `matchHash` the first 16 hex digits of the address's SHA-256, `judged` null,
      and a `context` whose `line` is the fourth line, `before` the second and third and `after`
      the fifth and sixth;
    - `--context 0`: `before` and `after` are empty; `--context 3` on a hit in the third line:
      `before` has two lines;
    - two files in the commit, and the file's lines spread over two commits: no context text
      comes from another file or another commit;
    - a hit in a message's third line: `path` `<message>`, `line` 3, `before` and `after` empty;
      in a tag's message: `path` `<message>`;
    - a file whose name holds the address: `path` the path, `line` null, `context` null;
    - under `empty`, the unlisted author: class `email`, `field` `author`, `path` and `line`
      null, `person` the name and the address, `context` null; with a list, the `identity` hit
      the same; a tagger: `field` `tagger`;
    - a key shape in the line before the address: `before` shows its first eight characters and
      three dots (changed in place by P8b: the address's hit is withheld, 5.1, and the shape is
      in the output only as the `secret` hit's own match, cut to eight); a `secret` hit has
      `matchHash` null and `context` null;
    - a line of a thousand characters with the address near its end: `line` is 240 characters
      long and holds the address;
    - an address longer than the cap: `match` ends in three dots, and `matchHash` is the hash of
      the whole address;
    - `--text` on a file inside `<r>`, named by an absolute path: `path` is relative, with `/`;
      on a file outside `<r>`: `<text>`; `--message`: `<message>`, `before` and `after` empty;
    - `repoId`: after joining an unrelated history whose root is older, the older root; null in
      a shallow clone, in a repository with no commit (`--text`) and outside a repository
      (`--text`);
    - usage errors, exit 2: `--context 2` without `--json`; with `--list`; with `--pre-push`;
      `--context` with `x`, `-1`, `11` and no value;
    - `--json` without `--context` holds the keys it holds today, with a hit and with none, and
      prints the same with `<v>` replaced by a file.
  - P8a, the fingerprints file. An outgoing commit adds `a.txt` holding a home path of another
    user and `b.txt` holding the same path:
    - `<fp>` holds the line for `<id>`, `home`, `a.txt` and the match's hash: one hit, at
      `b.txt`, in the default form, `--pre-push` and rule 20; `--text a.txt` passes;
    - no lift: a line with another repository's id; with class `host`; with the hash of another
      match; at strict the line still lifts (it is read at every level);
    - a path with a blank is lifted by its line;
    - a `host` hit and its line: lifted;
    - `<message>`: a line lifts a message hit in the push and under `--message`, and not the
      same match in a file; `<text>`: a line lifts `--text` on a file outside `<r>`, and not a
      message hit;
    - a `word` line for this machine's user name in an added line: lifted at broad, a hit at
      balanced and at strict; a never-file word with a `word` line, at broad: a hit;
    - malformed, each ignored with a notice of its number and never its text, the hit staying:
      a line with class `email`; with three fields; with a hash of 15 digits; with an id of 39;
    - no notice: comment lines, blank lines, a byte-order mark, CRLF;
    - `<fp>` a directory: exit 2, `cannot read ~/.claude/privacy-fingerprints.txt`, in the
      default form and `--text`; rule 20 refuses as a scan error;
    - in a shallow clone the line lifts nothing;
    - absent: every case of the `PV` and `PJ` groups runs as before.
  - P8a, `judged`. A verdict in `<v>` for the hit, with any verdict: `judged` is that file's
    name, and the exit code, the count and the `HIT` lines are unchanged. With another `line`
    in the verdict: still judged. With another path, class or hash, or another `repoId`: null.
    Two files naming it: the first by name. A file in `<v>` that is not JSON: one notice with
    its name, and `judged` null. A file in the place of `<v>`: one notice, and `judged` null.
  - P8b, what a context never holds (5.1; `--json --context 3`). "The key block" is a BEGIN
    line, two body lines and an END line, built from pieces. "Withheld" is: the hit's `context`
    is null and its `withheld` is `secret`, and the whole output holds no text of the lines
    named:
    - by name, a `.env`: an outgoing commit adds `.env` whose first line sets a name to an
      address and whose next two lines set values: the `email` hit is withheld, and neither
      value is in the output;
    - by name, a key file: it adds `id.pem` holding the key block and, under it, a line with an
      address: withheld, and no body line is in the output; a file named `x.key` the same;
    - by shape, the key block in `notes.txt` with the address under the END line: withheld, no
      body line; with the address above the BEGIN line: the same;
    - by shape, out of the window: another key shape on the first line of `conf.txt` and the
      address on its sixth: withheld;
    - by shape, lifted: the same with the key shape in `privacy.allow`, so that no `secret` hit
      is left: still withheld;
    - across the range: one outgoing commit adds `notes.txt` with an address on its first line,
      and the next adds the key block below it: the first commit's hit is withheld; the same
      with the order of the two commits turned;
    - a message: a commit whose message holds a key shape on one line and an address on
      another: withheld; the next commit's message, with an address and no shape: not withheld;
    - `--text` on a file named `.env`, inside `<r>` and outside it; `--text` on `notes.txt`
      holding the key block; `--message` on a file holding a key shape and an address:
      withheld;
    - not withheld: `readme.txt` with an address, added by the commit that adds `.env`:
      `context` as P8a's first case has it and `withheld` null;
    - every hit of the judge's form has the key `withheld`; it is null for a field's hit, a
      file name's and a `secret` hit, whose `context` is null as before;
    - `--json` without `--context` on the `.env` commit holds the keys it holds today.
  - P8b, the id's two lengths (5, 5.6). In a repository made with `--object-format=sha256`
    (skipped where git cannot make one): `repoId` is 64 hex digits; a line of `<fp>` with it
    lifts its hit and adds no notice; `--allow` on a `home` hit there writes that line, and the
    scan then passes. In any repository, a line whose id is 41 or 63 hex digits is malformed.
  - P8b, `--allow` at balanced. The verdict holds three `allow` hits: an `email`, a `home` of
    another user and a `host`:
    - exit 0; `privacy.allow` gains the address; `<fp>` gains two lines; `applied` lists all
      three; the default form then exits 0; the output names each place and target and holds no
      match; the log gains one `judge` line with `applied` 3 and `refused` 0;
    - `--dry-run`: three `would write` lines, no file changed, `applied` still null, no log
      line;
    - run a second time: nothing is appended twice, exit 0;
    - the policy file sets no `privacy.allow`, and sets no `privacy` key: the list written is
      `user` and the address;
    - the policy file in a compact layout: it loads after the run and holds the entry;
    - refused (exit 1, a `refused` line with the place and no match, that entry not written and
      the others written): a `word` hit; an `identity` hit; an `email` hit whose `field` is
      `author`; a `secret` and a `session` hit; an `email` hit whose match is a host token, and
      one whose match is a key shape; a `matchHash` that is another match's; an address longer
      than the cap; a `home` hit whose match holds this machine's user name; a `host` hit whose
      match holds a never-file line; another verdict file naming the same key with `owner` and
      no ruling, and one with `fix`;
    - written: the same key in another verdict file with `owner` and a `lift` ruling;
    - a verdict whose `repoId` is another repository's: every entry refused;
    - passed over, exit 0: of two `owner` hits, one ruled `lift` and one `keep`, the first is
      written; an `allow` the owner answered `keep`;
    - at strict: an `allow` with no ruling is refused; with a `lift` ruling it is written;
    - exit 2, nothing written: the verdict file outside `<v>`; not JSON; a hit lacking `field`;
      another file of `<v>` not JSON; `HOOK_POLICY_FILE` naming a copy of the policy outside
      `<r>`; a shallow clone; `--allow` with a ref; with `--json`; `<fp>` a directory.
  - P8b, `--allow` at broad:
    - a `word` hit of this machine's user name: a fingerprint line; the scan then passes at
      broad;
    - an `identity` hit: the line `<k>/`, the name, the address in the identities file, and
      `git push origin main` is then allowed by rule 20 with a `paired-identity` pass line;
    - under `empty`, the `email` hit with `field` `author`: the same line, and nothing in
      `privacy.allow`;
    - a name of three words; the line already in the file: not appended twice;
    - `origin` with two push URLs: two lines; with one of them unread (`<o>/../<name of o>`):
      refused and no line written; `--remote other`: the line is under `<k2>/`; `origin` at a
      bare directory whose name holds `@`: refused;
    - an `allow` hit of the tripwire: the policy is unchanged, `applied.literals` holds the
      entry, and the push then passes; the same verdict at balanced: refused.
  - P8b, `--allow-owner`:
    - `--allow-owner <literal> --words ok`: a file `<id7>-text-<date>-1.json` in `<v>` with the
      one hit, the words and `applied.literals`; the policy gains the literal; exit 0; a second
      literal the same day takes `-2`;
    - the literal already in the policy: the policy unchanged, the verdict written;
    - a judge's `fix` for that entry in another verdict file: still written;
    - refused (exit 1, no verdict file, the policy's bytes unchanged): a literal with `*`
      (`policy.js` does not load it, and the file is restored); with `/`; holding this machine's
      user name; holding a never-file line;
    - exit 2: no `--words`; empty words; a ref beside it; a shallow clone.
  - P8b, the tripwire. `<r>`'s policy file is tracked:
    - an outgoing commit adds an entry to `privacy.allow`: `allow` at `.claude/hooks/policy.json`,
      exit 1, in the default form and `--pre-push`; rule 20 refuses, and its advice names
      `--allow-owner`;
    - after `--allow-owner` for that entry: exit 0, and with the entry's letters in another case;
    - the entry is in `privacy.allow` (as it must be), in the user allow file and in `<fp>`:
      still a hit;
    - the parent sets no `privacy.allow` and the commit sets it to `user` and one more: one hit;
    - the commit removes an entry, reorders the list, or changes another key only: none;
    - the commit adds the policy file with two entries beyond the default: two hits; the same
      as a root commit pushed to an empty remote: two hits;
    - an entry added by one outgoing commit and removed by the next: a hit at the first;
    - a commit whose policy file does not parse: no `allow` hit at it; the next commit, which
      mends it and holds `user` and an entry: two hits, `user` and the entry (5.5: it is compared
      with a parent that had none);
    - a merge whose first parent lacks an entry its other parent holds: a hit at the merge;
    - an applied verdict of another `repoId`, and one whose `applied` is null: still a hit;
    - `<v>` holding a file that is not JSON: the hit stays and the scan does not fail;
    - an address applied by `--allow` at balanced, then the policy edit committed: the push
      passes.
  - P8b, the log: `--allow` that writes two entries and refuses one appends one line, `hook`
    `judge`, `applied` 2, `refused` 1 and `classes` by class, with no match, place or literal;
    `--denials` over that log lists it under `judge` and counts no denial and no pass for it;
    a dry run and an exit 2 append none; with `HOOK_DENY_LOG` `nul`, on Windows, no file is left.

## 10. The level: key, setup, question

**The key.** `git.refusals`, of type `"broad" | "balanced" | "strict"`, default `"balanced"`.
- It goes in `policy.js` `DEFAULTS` and `SCHEMA` and in `policy.schema.json`, plus a row in ADR
  0006's key table.
- `loadSection` reads this one key beside the privacy section when rule 20 scans another
  repository. An unknown value there is an error naming the file, as for its privacy section.
- An older guard rejects the key as unknown and denies every git command. So the key is written
  only after the hooks that know it are in place: by `decant` and `adopt-hatchery` after the copy,
  and by `update-from-hatchery` after the patch applies.

**Setup.** The main session asks the owner once, with `AskUserQuestion` (a closed choice), and
writes the answer:
- `decant`: a step after the policy is written.
- `adopt-hatchery`: the same.
- `update-from-hatchery`: one step after the patch, only when the project's policy has no
  `git.refusals`.

No answer leaves the key unset, which reads as balanced. Setup also writes the role keys for the
level. A project that already set role keys is shown them and keeps them unless the owner says
otherwise.

| Level | `git.commit.subagents` | `git.integrate.subagents` | `git.push.subagents` |
|---|---|---|---|
| strict | `["runner"]` | `null` (takes commit's) | `["pusher"]` |
| balanced | `"any"` | `["runner"]` | `["pusher"]` |
| broad | `"any"` | `"any"` | `["pusher"]` |

**The question.** It is what a person sees at setup; the owner approved this text on 2026-12-11.
The `AskUserQuestion` header is `Safety` (the owner, 2026-12-11).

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

The Broad option's last sentence names the floor's main items; the whole floor, which holds at
every level, is in section 1.

## 11. Migration (ADR 0013)

| Tree | Arrives by update | The project edits | When | Check |
|---|---|---|---|---|
| Hatchery | n/a | nothing; no key reads balanced, and the base's own role keys follow the balanced row | with P3 | `node .claude/hooks/policy.js`; the harness passes |
| A tree with no `git.refusals` | hooks, skills, agreement, records | the update's setup step asks; the answer and its role keys are written after the patch | its next update | `node .claude/hooks/policy.js` prints the level |
| A tree whose policy lists commit roles | the same | shown at the setup step; kept unless the owner says otherwise | its next update | the same |
| A tree with unpushed commits that add `privacy.allow` lines | the scan | records them through `--allow-owner` after asking the owner, before pushing | before its next push | `privacy-scan.js --json HEAD` has no `allow` hit |
| A tree whose `git-guard.js`, `privacy-scan.js` or `policy.js` is a departure | a three-way patch | resolves it; the key's carve-out kept | its next update | its harness groups pass |
| A machine | two owner files the scan reads (absent is empty) | the owner writes identity lines when wanted | any time | the scan's `--json` |
| A worktree on an older base, after its main checkout set the key | nothing | nothing: its own `policy.json` has no key until it updates | n/a | n/a |
| A tree that never updates | nothing | nothing | n/a | n/a |
| A clone whose policy names `git.hooksPath` and whose `core.hooksPath` is unset or another directory (P10) | the harness's `HP1` | nothing; setting the path is the owner's choice per clone, and until then 2(c) is withheld there | its next harness run | `HP1` prints one `WARN` on every run, and each push report quotes it, until the path is set or the policy's value is cleared |

## 12. Evidence

Deny log, current guard only, 2026-12-07T23:07Z to 12-10T05:52Z: 86 lines. Set aside: 24 lines of
the scan's CLI, and 12 guard lines in two probe bursts (seven within a minute at 12-08T17:00, five
within 7 s at 12-09T18:40). That leaves 50 live refusals:

| Rule | n | What |
|---|---|---|
| 4 | 14 | 12 commits, 1 merge, 1 pull |
| 20, shared line | 11 | company `fetch` 5, `add` 2, `commit`, `commit-tree`, `rebase`, `pull` 1 each |
| 19 | 7 | argument 4, command word alone 2, value 1 |
| 5, 7, 9, 11, 17 | 6 | `branch -D` 2 (pushed branches), the others 1 each |
| 14 | 3 | `GIT_CONFIG_GLOBAL` in tests |
| 20, hits | 3 | the owner's own identity, repositories with no list |
| 20, error | 2 | a fork remote the scan could not query |
| 21 | 2 | scratch clones |
| 3 | 1 | scratch |
| 13 | 1 | `--no-verify` on an amend: the one real catch |

By the tests of section 2, (a), (b), (d), (f) and (g) cover 12, 5, about 4, about 2 and 3 of these.
The scan lines of 12-08T21:31 and 21:41 were the owner's own terminal pushes (the owner, 2026-12-09).
A first count over every transcript (498 refusals, 290 of them rule 19) mixed in guards older than
ADR 0035 and is not evidence for this record.

Verified by the critic: the scan lifts a `home` hit by its user segment and checks `privacy.allow`
before any class; `transport.c` feeds `pre-push` unforced refs with `REJECT_FETCH_FIRST`,
`REJECT_NEEDS_FORCE` and `REJECT_ALREADY_EXISTS`; `test-hooks.js` sends its guard runs to a scratch
log. Checked here: `core.hooksPath` unset in four of six downstream clones; ADR 0021 items 2 and 3
unbuilt (no `localHistory` under `.claude/hooks/`).
