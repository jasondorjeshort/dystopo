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
| Author, committer or tagger not listed | Owner | Fact 2(g), else Owner | Fact 2(g), else Judge (the CLI writes a paired line) |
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
owner's. Broad differs from balanced in four cells: `word`, the unlisted identity, the tripwire,
and an unsure judge. It also differs in integration roles. The floor's rows are the same at every
level (the owner, 2026-12-11).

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
  - When a part fails, the advice and the log line are the ones the line gets without the test.
    Saying which part failed is P9's (section 8).
  - A push the test let through, and the scan then passed, writes one pass line (section 7),
    however many readings the push has.

  Trusted, not read: a program the repository's config already names for a remote (an `ext::` URL,
  `remote.<name>.uploadpack`). The rest of the read-only list trusts the repository's config the
  same way (`ls-remote` by a remote's name), and config set on the line refuses. A fetch may still
  write tags, or move them with `--force`; part 3 is why no push here sends one.

  Deferred: the over-refusals above (a short word holding `u`; a repository with an older remote
  file; a push of a set, or to a mirror). Revived when the deny log of a repository at balanced or
  broad holds 5 or more shared-line refusals with `sub` `fetch` in 30 days.
- **(c) Hook-active company.** Rule 20 passes company whose subcommands are all among `add`,
  `commit`, `commit-tree` and `tag`, each meeting the read-only list's option tests, when all of
  these hold:
  - the push's repository has `git config core.hooksPath`;
  - that path, resolved against its top level, holds a regular file `pre-push`;
  - the file's text contains both `privacy-scan.js` and `--pre-push`.

  A `send-pack` push never passes by (c). Known gap: a `pre-commit` hook run by such company could
  delete the hook file. This is accepted as an accident path.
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
  - When a part fails, the refusal and its advice are the rule's own, as without the test. Its log
    line carries `test` and `why` (section 7). Advice that says which part failed is P9's (section
    8).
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
  - another process that changes the tree between the check and the command.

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
  - When a part fails, the refusal and its advice are the rule's own; its log line carries `test`
    and `why`. Advice that says which part failed is P9's.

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
session after asking, as the user allow file is, and an absent file means no lines. At broad,
`--allow` also appends a judged line (5.2). Format: one entry per line, `#` starts a comment, blank
lines are ignored:

```
<remote prefix> <Name> <email>
github.com/<account>/ <Name> <address>
```

The prefix is the first field. The email is the last field and must hold one `@`. The name is
everything between them, trimmed. A line with fewer than three fields, or with a `*` anywhere in the
prefix, is malformed: the scan prints a notice naming the line number (never the line) and ignores
that line.

The push's remote URL comes from `git remote get-url --push <remote>`, or from pre-push's second
argument. It is normalised as follows:
- drop the scheme;
- drop credentials (`user@`, `user:pass@`);
- turn `git@host:path` into `host/path`;
- lower-case the host;
- use `/` for `\`;
- drop a trailing `.git` and a trailing `/`.

A line matches when the normalised URL equals the prefix less its trailing `/`, or starts with the
prefix followed by `/`. An author, committer or tagger field passes when some matching line has the
same name and the same email; the email is compared case-insensitively. Otherwise the field is
judged as before (ADR 0036 item 6). The second account stays a hit on remotes no line pairs it with.
Text and message modes have no fields to pass.

## 4. The judge

1. **Launch.** On a refused push, or a text or message refusal, whose remaining hits include
   `email`, `host` or `home`, the coordinator launches a fresh `reviewer` with the brief template in
   `.claude/skills/commit/judge.md`. Any refused agent reports the refusal unchanged and launches
   nothing. The template takes three values: the repository's path, the checked sha (or the file and
   its mode), and today's date. The coordinator adds nothing.
2. **Input.** The judge runs `node .claude/hooks/privacy-scan.js --json --context 3 <sha>` (or
   `--text`/`--message <file> --json --context 3`) in that repository. It reads nothing else about
   the change. A hit already named in a verdict file (5.3) is left out by the scan's `--json`
   `judged` field, and the judge does not judge it.
3. **Verdict per hit.** One of:
   - `allow`, with reason `placeholder`, `vendor-or-package`, `generated-fixture`, `public-name`, or
     `other` plus a one-line note;
   - `fix`, with the replacement shape: `~`, `<repo>`, a role, or delete;
   - `owner`, with a one-line note. Used for anything the judge is unsure of.

   The level shapes the set:
   - **strict:** every verdict is a draft for the owner, and an `allow` is applied only under
     `ownerRuling`.
   - **balanced:** as listed.
   - **broad:** there is no `owner` verdict. Unsure is `fix`. The judge also takes `word` hits and
     unlisted identities: `allow` writes a fingerprint, or a paired identity line, through the CLI.
4. **The verdict file.** `~/.claude/git-guard-verdicts/<repoId7>-<sha7|text>-<YYYYMMDD>-<n>.json`,
   never tracked:
   ```
   { "t": "<iso>", "repoId": "<root commit sha40>", "range": "<a>..<b>" | null, "file": "<path>" | null,
     "judge": { "agent": "reviewer", "model": "<model>" },
     "hits": [ { "class", "path", "line", "match", "matchHash", "verdict", "reason", "note",
                 "ownerRuling": null | { "t", "answer": "lift" | "fix" | "keep", "words": "<owner's words>" } } ],
     "applied": null | { "t", "literals": ["..."], "fingerprints": ["..."], "identities": ["..."] } }
   ```
   - `repoId` is the oldest root commit of HEAD.
   - `<n>` in the name is the lowest number that leaves the name unused.
   - `matchHash` is the first 16 hex digits of the SHA-256 of the match, UTF-8.
   - `path` is relative to the top level, or `<message>`. For an `identity` hit it is the field
     (`author`, `committer` or `tagger`), with `line` null and `match` as `<Name> <<email>>`.
   - `ownerRuling` sits on the hit, because the owner answers per number (section 6). The
     coordinator writes it from the owner's reply, by section 6's mapping; "all" writes the same
     ruling on every hit the message listed. Nothing else edits the file after the judge, except
     `--allow`, which sets `applied` (5.2).
5. **Report.** The judge reports per hit: class, path:line, verdict, reason. It never quotes the
   match.

## 5. The scan's CLI

1. **`--context <n>`** (with `--json`) adds `context` to each hit: up to `n` added lines before and
   after it in the same file of the same commit, or the message line holding it.
2. **`--allow <verdict-file> [--dry-run]`.** For each `allow` hit, and each hit whose own
   `ownerRuling.answer` is `"lift"`, the CLI writes one entry:
   - `email`: the whole address, appended to `privacy.allow` in the repository's
     `.claude/hooks/policy.json`. The file is parsed, the entry added if absent, written with
     two-space indent, then re-loaded through `policy.js`; a failed re-load restores the file and
     exits 1.
   - `host` and `home`: the line `<repoId> <class> <path> <matchHash>` appended to
     `~/.claude/privacy-fingerprints.txt` if absent. The scan lifts a hit whose four values equal a
     line, in every mode.
   - `word`, at broad only: a fingerprint line as for `host` and `home`, with `word` as its class.
   - `identity` (an author, committer or tagger not listed), at broad only: one line of section 3's
     format, `<prefix> <Name> <email>`, appended to `~/.claude/privacy-identities.txt` if absent.
     - The name and the email are the hit's `match`, split at its last ` <`.
     - The prefix is the push URL of this repository's remote, normalised as in section 3, with a
       trailing `/`. The line pairs the identity with this repository alone, never with an account.
     - The remote is the one a push from this clone goes to, as the scan's push mode picks it
       (`pushRemote`), or the one `--remote <name>` names. A remote with several push URLs gets one
       line for each.
     - With no named remote to resolve, the entry is refused.

   It refuses an entry, printing `refused <class> <path>:<line>: <reason>` and never the match, when:
   - the class is not `email`, `host` or `home`, nor, at broad, `word` or `identity`;
   - below broad, the match contains this machine's user or host name; at any level, it contains a
     never-list line;
   - at strict, the hit has no `ownerRuling.answer: "lift"`;
   - the verdict file's `repoId` is not this repository's;
   - an earlier verdict file (`t` earlier) names the same `repoId`, class, path and `matchHash` with
     `fix` or `owner` and no `ownerRuling.answer: "lift"`.

   On success it sets `applied`: `literals` for `privacy.allow` entries, `fingerprints` and
   `identities` for the lines written. `--dry-run` prints what it would write and changes nothing;
   it is the debug interface.

   Exit codes: 0 all written; 1 any refused (the rest written); 2 bad arguments or unreadable files.
3. **The `judged` field.** `--json` marks a hit `judged: "<verdict file name>"` when a verdict file
   names it, so a hit is never judged twice.
4. **`--allow-owner <literal> --words "<owner's words>"`.** For the main session's own edit after
   asking. It writes a verdict file named by 4.4's pattern, with `text` in the sha slot since no
   commit is judged. Its `judge`, `range` and `file` are null, and it holds one hit:
   - `class`: `allow`;
   - `path`: the policy file's, `.claude/hooks/policy.json`; `line`: null;
   - `match`: the literal, and its `matchHash`;
   - `verdict`: `owner`; `reason` and `note`: null;
   - `ownerRuling`: `answer: "lift"` with the words.

   It then applies the literal as in 2, with no class test, and sets `applied.literals` to it, which
   is what the tripwire (5) reads.
5. **Tripwire class `allow`.** In push mode, for each outgoing commit that changes
   `.claude/hooks/policy.json`, the entries of `privacy.allow` at the commit, less those at its
   first parent, are each a hit `allow` unless some applied verdict file with this `repoId` lists the
   entry in `applied.literals`. An `allow` hit is never lifted by `privacy.allow` or a fingerprint.
   Its route is `--allow-owner` after asking the owner.

## 6. Texts (deny wording is not promised)

- **Floor advice, at strict and balanced:** `<what>. No agent lifts this; ask the owner, who runs
  it from a terminal, or <the fix path>.`
- **Floor advice, at broad:** `<what>. No agent lifts this; <the fix path>.` It names only the fix
  path and never says to ask, because the broad question promises "you are never asked" (the
  owner, 2026-12-11). The owner can still run the command from a terminal. A malformed policy has
  no level, so its advice is the first form.
- **Route advice:** today's, naming the role.
- **Rule 20 hits, pre-push and pusher check 5:** `Report this refusal unchanged. If the text is
  yours and plainly personal, fix it and fold it into the unpushed commit; otherwise the coordinator
  has it judged (commit skill, judge.md). Never edit privacy.allow yourself.`
- **The escalation message, one per held push or judged text.** The owner approved this wording on
  2026-12-11. The coordinator fills it from the verdict file's hits that are left to the owner: an
  `owner` verdict, a judged hit refused a second time, and at strict every draft. Nothing else the
  owner is asked about (ADR item 6, second path) goes in it:

```
Push paused: <k> item(s) in <repo> may be personal.
  1. <path>:<line> — <what it looks like, e.g. "an email address">. Judge: "<note>".
  2. ...
Reply per number, or "all":
  ok   — not personal, push it
  fix  — replace it, then push
  stop — don't push
```

What goes with the message:
- **The first line.** It opens `Push paused:` only when a push is held. When the judge was launched
  on a text or message refusal with no push (4.1), it opens `Paused:`, and the rest of the line is
  unchanged.
- **Filling it.** `<repo>` is the repository's folder name. The coordinator writes each hit's kind
  in the plain words of the table below, never the class name and never the matched text.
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
- A pass line is written for tests 2(b) to 2(f) and carries:
  - `rule`;
  - `test`: `fetch-readonly`, `hook-active`, `clean-tree`, `reachable`, `config-read` or
    `config-file`. Of test 2(d), `clean-tree` is the name for rules 5, 6, 7, 8, 16 and 17 and
    `reachable` the name for rule 9; `config-read` is rule 19's (2(e)); `config-file` is rule
    14's (2(f));
  - `sub`, `caller`, `dialect` and `hash`;
  - `session` (`session_id`) and `toolUseId` (`tool_use_id`) from the payload, when present.
- One pass line is written for each git word a test accepted, however many readings the word has
  (held text read in both dialects is one word), and only when the whole line is allowed. A push
  that 2(b) let through is one word, so one line. Two config reads on a line write two lines. A
  line holds at most one `clean-tree` or `reachable` line (2(d), part 2). A word that two rules
  pass by one test (`checkout -f -- .`, rules 7 and 16) writes one line, with the first of them in
  the order the rules are tried. Test 2(f) is of the line: a line it accepts writes one
  `config-file` line, with `rule` 14 and the `sub` of the line's first git word, however many git
  words and assignments it holds.
- A refusal of rules 5 to 9, 16 and 17 after test 2(d) was asked carries `test` (`clean-tree` or
  `reachable`) and `why`: `words`, `line`, `state` or `probe` (2(d), "What follows the test"). At
  strict, and for rule 9 under a `git.branchDelete.branches` list, the test is not asked and the
  line carries neither.
- A refusal of rule 14 or 15 by a part of test 2(f) carries `test` `config-file` and `why`:
  `words`, `line`, `state` or `probe` (2(f), parts 1 to 4). At strict, for `GIT_CONFIG_PARAMETERS`,
  and for the rules' other clauses, the line carries neither. No line holds the variable's value,
  the path or anything from the file.
- `--allow` and `--allow-owner` append `{ "t", "hook": "judge", "applied": <n>, "refused": <n>,
  "classes": {...} }`.
- `--denials` counts by outcome, rule and test.
- `node .claude/hooks/git-guard.js --explain '<command>' [--agent <type>] [--cwd <dir>] [--dialect
  bash|powershell]` prints the decision as JSON: `allow`, or the deny reason with the rule and test.
  It runs only the read-only git that the tests above need, and writes no log line.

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
7. **P7, the identities file (3).** The scan's reader and notices; rule 20's fields-only advice
   names the file; the scan's spec, identity section.
8. **P8, the scan's CLI (5).** `--context`, the fingerprints reader, `--allow`, `--dry-run`,
   `--allow-owner`, the `judged` field, and the `allow` tripwire. The scan's spec, sections 2 to 4.
9. **P9, the judge's texts.**
   - `.claude/skills/commit/judge.md`: the template, the verdict set by level, the file shape, and
     the escalation message of section 6, verbatim, with its reply mapping.
   - The refusal texts of section 6.
   - The shared-line advice when test 2(b) was asked and a part failed: it says which part, and
     what to drop or change. Until then that line reads "`fetch` is not a read-only command", which
     at balanced is wrong on its face (the P4 review).
   - The advice of rules 5 to 9, 16 and 17 when test 2(d) was asked and a part failed. By the
     line's `why` it says what to change: run the command on a line of its own, after `cd
     <absolute path> &&` or with `-C`; commit, stash or push first; or use the unforced command.
     Until then the rule's own advice stands.
   - The agreement's `git.md` line on `privacy.allow`: a judged lift goes through `--allow`, which
     at broad also writes a paired line in the identities file and a `word` fingerprint; the other
     lists stay the owner's at every level.
   - `.claude/rules/docs.md`, Personal data, last item.
   - The `brief` skill's line on privacy lists.
   - The `carry-back` skill, step 6.
   - Pusher check 5.
10. **P10, hook-active company (2c) and the fitness line `HP1`.** `HP1` is a key in `fitness.json`
    read by `test-hooks.js`. It reports, never sets, a clone whose policy names `git.hooksPath` and
    whose `core.hooksPath` differs.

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
  - an identity paired with the remote's prefix passes; the same identity on another remote is a
    hit; a `*` line is ignored with a notice;
  - `--allow` writes an `email` literal and a `home` fingerprint, refuses a `word` hit, refuses a
    match holding the machine's user name, and refuses an allow over an earlier `owner` verdict;
  - of two `owner` hits in one file, one ruled `lift` and one `keep`, `--allow` writes only the
    first;
  - an added `privacy.allow` entry with no applied verdict is an `allow` hit.
- Levels:
  - with no key, every case gets its balanced verdict, except rule 4's: those follow the role keys,
    never the level, and unset role keys take `policy.js`'s defaults (the coordinator, 2026-12-11, P3);
  - at strict, every "now allowed" case above is refused as before;
  - at broad, `--allow` writes a `word` fingerprint and a paired identity line;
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
