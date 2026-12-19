# 0035, sibling: the guard's tests, refusals, deny log and cases

Companion to [ADR 0035](0035-guard-refuses-what-runs-git.md). Sections 1 to 5 are what a coder
builds from; section 6 points to the case list, the harness group `GV`; section 7 is what a
project does at its update. Code is cited as `.claude/hooks/git-guard.js`
stood at commit `00ac373`; where a number has moved, the function or constant name is the
reference. Figures are from the record's evidence: one month of recorded denials, 193 of them
rule 19 on an expansion in command position, each replayed through the hook and through a
patched copy of it. The tests below allow 187 of the 193.

## 1. Rule 19: an expansion in command position

Replaces `opaqueCommand` (825), called from `decide` (923). The gate is unchanged: the branch runs
only when the line names git (`mentionsGit`, 908). Everything below can only refuse; nothing here
lifts a deny that another rule gives.

### 1.1 Marks the reader adds (`shell-parse.js`, `lex`, PowerShell only)

The flat reader ends a command at `;`, `|`, `&`, a parenthesis, and in PowerShell a brace. It
gains four marks on a command:

- `call`: the command follows a call operator. An `&` is one when it is not one of a pair: in a
  run of `&` characters of odd length, the last (so `&`, and the third of `&&&`, on any PowerShell
  version). A `.` is one where a command can start (no word yet in the command, or the last word
  is `=`) when white space, `$`, a quote or `(` follows it: `. $g`, `.$g`, `. ($g)`, `$x = . $g`.
  Not `.\x.ps1`, not the `.` of `git add .`.
- `mid`: the command starts after a parenthesis, opening or closing, inside a statement that
  already has a word. A statement ends at `;`, a newline, `|`, `&`, `{` or `}`.
- `head`: the first word of the command's statement.
- `group`: right after a call operator, a parenthesised group is that call's command word. When
  the group holds one variable, one quoted literal or one bare word, the parentheses are read as
  if absent: `& ('git') reset --hard` is `git reset --hard` to every rule, `& ($g)` is `& $g`.
  Any other group is read as one opaque word (its inner text is also read as commands, as `$(...)`
  is today), the mark keeps its text, and the words after the closing parenthesis, a glued
  `.Member` included, are the command's arguments.
- `kw`: the command opens the parenthesis right after a statement keyword (`if`, `elseif`,
  `while`, `until`, `for`, `foreach`, `switch`), or a parenthesis that opens right inside that
  one (`if (($a) -and $b)`).

On every command, in both dialects, the reader also keeps: the text of each `$(...)` or backtick
substitution, per word, one inside a Bash `${...}` included (`${X:-$(cmd)}`, whose commands are
listed too, since they run); whether an output redirection writes a file (any target but an fd, `-`,
`/dev/null`, `$null` or `NUL`); and the command its output is piped into. A word with an escaped
space or tab (`git\ reset`) is data, as a quoted string is, since a shell handed it reads it as a
command line.

### 1.2 Which word is the command word

1. Skip leading `NAME=value` words and `PREFIX_WORDS` (103), as `invocations` does (256). In Bash,
   step over `function NAME`. In PowerShell, a leading `.` word is a call operator.
2. A wrapper is stepped over with its options: a word of `WRAPPERS` (100), `coproc` or `stdbuf`,
   then each word that starts with `-`, is `/x` (one letter), is a number or a duration (`10`,
   `2.5`, `30s`), or is `NAME=value`; likewise the options after a skipped prefix word (`nice -n
   5`, `env -i`). A wrapper's option may take the next word as its value, so a literal word right
   after a word that starts with `-` and holds no `=` is read both ways: as the command (a
   literal, nothing to judge), and as that option's value, the stepping going on (`sudo -u x $G`).
   A word reached only through that second reading is marked so (1.4).
3. The first word reached that is an expansion is the command word. A literal word reached first
   ends the matter: not judged.
4. After a runner (`isRunner`, 128: `eval`, `bash -c`, `cmd /c`, `Start-Process`) the same
   stepping finds the runner's command word. It takes test (b), since the runner's quoted text is
   already read as commands (`commandsOf`, 772). After a runner that joins its arguments into the
   line it runs (`eval`, `cmd`, `iex`, `Invoke-Expression`), the words after it are not quoted
   text, so the word takes test (d) as well: `git status; eval $G reset --hard` is refused.

### 1.3 Not judged, and judged in part

Not judged: a literal command word; a PowerShell assignment (`$x = ...`, `$x=...`); the path
exemption exactly as it stands today (a path whose last segment is a literal file name other than
git, or is git with nothing after it that reads as git), so `$g.x`, `$g[0]` and `$g.Trim()` are
command words; and a PowerShell expansion with neither `call` nor `mid`, which starts a statement.
PowerShell prints such an expansion or calls its method and runs no command named by it (`$out`,
`$r.Length`, `$list.Add($x)`; `$g push` is a parse error). A method that runs text is the
exception, and is a script-block maker (section 2), so its text is read as commands.

Judged in part: a PowerShell expansion with `mid` and no `call` (`cmd /c ($g) reset --hard`,
`Start-Process -FilePath ($g)`, `iex ($g + " reset --hard")`, `Start-Process -Wait:($true) $g`).
It is an argument of whatever its statement runs and takes test (b) only. Exception: the command
with `kw`, which opens the keyword's own parenthesis, is a condition or a loop header and is not
judged (`foreach ($t in "git", "node") { Get-Command $t }` passes). A group nested inside it is
judged as any `mid` word is (`$g = "git"; if (cmd /c ($g) reset --hard) { 1 }` is refused).

### 1.4 The tests, in order

(a) Hidden text. The command is text git itself hands to `sh` (`hidden`, 794: the command of
`rebase -x`). Refused.

(b) The value test. The command word's first variable is set on this line from written-out text
that names git. Refused.

- Set, by assignment: Bash `N=value`, `N+=value`, `for N in list` (with `export`, `declare`,
  `local` before it or not); PowerShell `$N = value`, `$N += value`, with a scope (`$env:N`,
  `$global:N`, `$script:N`), a multiple assignment (`$N, $M = values`; each name is taken to hold
  any of the values), `foreach ($N in list)`.
- Set, by copy: the value names another variable that this test would refuse (`D=$C`, `D="$C"`,
  `$h = $g`, `C="$C reset"`), followed through at most eight names, each name once.
- Written-out text: in Bash, the value or list with `$(...)` and backtick substitutions taken
  out; in PowerShell, the quoted strings of the value.
- Names git: holds `git` or `git.exe` as a word of its own, alone or as a path's last segment
  (`isGit`, 108, over the text split at white space, commas, quotes, brackets, `=`, `@` and `$`).
- A command's output is not text (`M=$(git rev-parse HEAD)`, `$h = & git log -1`), except a
  lookup of git: `which`, `command -v`, `type -P`, `where`, `Get-Command` or `gcm` followed by
  git.
- A `group` command word, or a command word holding a `$(...)` or backtick substitution, is
  refused when that text holds such a lookup, writes git (a command in it has git as an argument,
  not as its command word: `$(echo git)`, `& (Write-Output git)`), quotes text that names git, or
  names a variable this test would refuse (`& (gcm git) status`, `& ($g + ".exe")`, `$(command -v
  git) $S --force`, `` `which git` $S --hard ``). Git's own output still is not text: `& (git
  rev-parse --show-toplevel)\tools\x.ps1` passes. A variable's value is read as before, so `C=$(echo
  git reset); $C --hard` stays the third form of 1.6.

Not read by (b): a variable that something other than an assignment writes (`read`, `printf -v`,
`mapfile`, a command substitution), an assignment inside an expansion (`${N:=text}`), the
positional parameters. Those fall to (c), (d) or the third form of 1.6.

(c) Alone. The line's own command (not text re-read from data) is the expansion and nothing else
(`$X`, `"$X"`, `& $x`). Refused: nothing on the line says what it runs. Because the reader ends a
command at a method call's parenthesis, this also refuses `& $x.Trim() reset --hard`. Not asked of
a `group` word, whose text the line shows, nor of a word reached only by a wrapper option's
second reading.

(d) The as-if reading. `invocations` (248) reads the command with `git` in place of the command
word, so with the same option tables and `globalReadings` (217). Every reading is put to every
rule in `RULES` (529) except 19 and 20, with the caller's context and the line's exported
variables. Refused when a rule refuses a reading, or a reading's subcommand is in `DESTRUCTIVE`
(93). A reading whose subcommand cannot be seen refuses nothing. A rule added later, in the base
or in a project's own guard, is covered when it is in `RULES`.

Then the command read as a shell, since the expansion may hold one (`$SHELL -c '...'`, `&
$env:ComSpec /c "..."`): each of its own arguments that holds `git` or an expansion is read as a
command line, in both dialects, exactly as a literal `bash -c`'s text is read. Its commands are put
to every rule but 20, rule 19 included (an unseen subcommand or argument, and a command word that is
an expansion, by these same tests, with the argument as part of the line test (b) reads); the text
is one level of held text, so the depth limit counts it, and text past the last level is refused. A
push in it is refused as well, since rule 20 cannot scan through a shell it cannot see. So `$SHELL
-c 'git push --force origin main'`, `$(which bash) -c 'git reset --hard'`, `"$B" -c 'git clean
-fdx'`, `$SHELL -c 'git reset "$M"'` and `$SHELL -c 'G=git; $G reset --hard'` are refused, and
`$SHELL -c 'git status'` and `"$PY" -c 'print(1)'` pass; `$SHELL -c 'git status; $X'` passes as its
twin `bash -c 'git status; $X'` does (form 1 of 1.6). Measured on the evidence: no line of the 193,
the 55 or the 342 changes verdict.

A runner's command word takes (b), and (d) after a runner that joins its arguments; a `mid` word
takes (b) only; a word reached by a wrapper option's second reading takes (b) and (d).

Rule 20's count (section 3): a command word that is an expansion, refused or not, counts as git
that can change what a push sends. Included: a runner's command word (`eval $X`), and a `mid`
word whose `head` is a runner or a wrapper. Not counted: a word the path exemption passes (`bash
"$ROOT/tools/check.sh"`), a word reached only by the second reading, a `mid` word after any
other head, an expansion that starts a PowerShell statement.

### 1.5 The refusal

Prefix unchanged (`unexpanded argument`). Sentence: `The command word is an expansion on a line
that names git, and <why>. If it runs git, write git by name with its arguments spelled out; if
it runs another program, name the program, or give a path that ends in its file name; or ask the
user.` `<why>` is one of: `the line sets it from text that names git`; `its parenthesised group or
substitution looks git up or names it`; `nothing follows it to show what it runs`; `read as git,
what follows would be refused (<that rule's prefix>)`; `read as a shell, its own text would be
refused (<reason>)`; `git hands this text to a shell`. The held reading's `<reason>` is that rule's
prefix; for rule 19, `unexpanded argument`, with the test's own why after a colon when a command
word refused it; `a push the scan cannot read through it`; or `shells nest deeper than the guard
reads`.

### 1.6 What passes by design

Each was denied before only because its line also named git; the same command on a line without
that word was always allowed. Each is a harness `allow` whose comment names it.

1. Re-read text that is an expansion the line does not set (`git status; eval "$X"`). Keeping it
   denied would keep 86 of the 187 cleared denials.
2. An expansion whose first argument is another expansion (`git status; $X $Y -f`); the argument is
   never resolved, set on the line or not (`S=push; $X $S --force`; the Deferred item on resolving
   values). Keeping it costs 3 lines, or 10 with re-read text, and refuses `$PY "$SCRIPT"`.
3. An expansion that (b) does not see set, with no guarded subcommand in sight: options or plain
   words after it (`$X --hard`, `$X -q`, `$X --force origin main`, `$X "$@"`, `& $x --hard`).
   The variable has to hold git and its subcommand together; a quoted guarded command after it no
   longer passes (`$SHELL -c 'git push --force origin main'`, test (d) read as a shell, costing
   none of the 193 lines). Two switches were measured and not taken. Refusing the line's own
   command that is an expansion followed by options only costs 1 line; it closes `$X --hard`,
   `$X -q`, `$X --`, leaves `$X --force origin main` and `$X "$@"` open, and refuses `"$B"
   --version` and `$PY -c "..."` on every line that names git. Counting a command substitution's
   text in (b) costs 3 lines and refuses `T=$(git config --get x.tool); $T run`.
4. A .NET call that starts a program: `$p.Start()` on a process object whose file name the line
   sets, and `[Diagnostics.Process]::Start("git", "...")`. The second passed before as well. Same
   class as the existing case `GR35`: a program started through an API, not through a shell.

A value for 1 to 3 comes from the environment or a file the line reads; shell state does not
outlive a tool call. Known false refusals: (d) on a tool in a variable run with a word git guards
(`$MAKE clean` on a line that names git); (b) on a variable holding git text that is only printed
inside a group (`$g = "git"; Write-Output ($g)`).

## 2. Held text

Data stays all or nothing in `commandsOf` (772): a runner on the line makes its quoted text
commands. The cases `GA27` and `GA28` stay denied. One widening: `[scriptblock]::Create`, and a word
that ends in `.AddScript`, `.InvokeScript`, `.NewScriptBlock` or `.ExpandString` (which runs the
`$(...)` in its text), count as a runner wherever they stand in their command, not only as its
command word or after a wrapper, so `$sb = [scriptblock]::Create("<text>"); $sb.Invoke()` has its
text read as commands. And a runner that joins its arguments into the line it runs (`eval`, `cmd`,
`iex`, `Invoke-Expression`) has its dequoted arguments, after `cmd`'s `/x` options and `iex`'s
`-Command`, read joined by spaces as one more held text, so `eval "git reset" --hard` and `cmd /c
"git reset" --hard` are read as `git reset --hard`. A joined text equal to one of the line's
quoted strings is not read twice.

## 3. Rule 20: what may share a push's line

Replaces the `gitCount` test (572; `gitCount`, 941).

1. Git words are counted, not readings. An invocation is keyed on its command's place in the line
   (for held text, the text it came from and its own text, so its two dialect readings are one) and
   the index of its git word, so the readings `globalReadings` gives one word are one command: a
   lone `git --<unknown option> push origin main` goes to the scan, and two identical pushes on
   one line are two.
2. A push is refused for its company only when something else on the line can change what it
   sends: another git word any reading of which is not read-only, or a counted expansion (1.4).
   Order on the line is not read.
3. Read-only is a closed test on one reading. Its subcommand is one of `status`, `log`, `show`,
   `diff`, `diff-tree`, `rev-parse`, `rev-list`, `ls-remote`, `ls-files`, `ls-tree`, `cat-file`,
   `describe`, `merge-base`, `for-each-ref`, `show-ref`, `name-rev`, `blame`, `shortlog`,
   `count-objects`, `version`, `var`; every argument is seen (not opaque); its output goes to no
   file (an output redirection to anything but an fd or the null device) and into no command that
   runs text (`| sh`, `| iex`); and it has none of:
   `-c`, `--config-env` or `--exec-path` among its global options; a variable named `GIT_*` or
   `PAGER` prefixed to it or exported earlier on the line (`export`, `env`, `$env:`); an option
   that is or abbreviates `--output`, `--ext-diff`, `--upload-pack` or `--exec`; for `ls-remote`,
   `-u` (alone, bundled or glued) or an argument holding `::`. Anything else can change what is
   sent, `fetch` included; a new git command does until this list names it. Not judged: output
   that reaches a runner or a file through a later stage (`git log | grep x | sh`, `| tee
   .git/refs/heads/main`) or through a group (`(git log) | sh`), the same class as a non-git
   `cat x > .git/refs/heads/main`, which was never judged; the pre-push hook scans again.
4. A push that sends no commit is not put to the test: it has `--delete` or `-d`, or every
   refspec is `:<ref>`, and it has none of `--tags`, `--follow-tags`, `--all`, `--branches`,
   `--mirror`, in any abbreviation git accepts. Rule 2 still decides who may delete.

Refusal, prefix unchanged, replacing `SHARED_LINE` (487): `The push shares its line with <the
other command, clipped>, which can change what the push sends (<why>); the scan reads only
commits that exist when it runs. Run the push on a line of its own.` `<why>` is one of:
`<subcommand> is not a read-only command`; `an option or variable on it can run a program or
write a file`; `its arguments cannot be seen`; `its command word is an expansion`.

## 4. Rule 20's error path

When the scan could not run (it threw, it reported an error, or the pushed repository's policy
could not be established), the deny's prefix is `cannot scan the outgoing commits`. A hit and a
shared line keep `personal data in the outgoing commits`. The rule keeps its number; the harness
reads either prefix as rule 20.

## 5. The deny log

A diagnostic, not a promised surface: its fields may change with any update.

- File: `<home>/.claude/git-guard-denials.jsonl`, the home read as `ownerList` reads it
  (`privacy-scan.js:211`: `HOME`, then `USERPROFILE`), never `os.homedir()`; with neither set,
  nothing is written. When `HOOK_DENY_LOG` is set, that file instead.
- Writing: append only, one JSON object per line, in a `try` of its own after the decision has
  been written to stdout. A failed write is dropped: it changes no decision and no exit code.
- The guard, on every deny, exactly these fields: `t` (ISO 8601, UTC), `hook` (`git-guard`), `rule`
  (number), `test` (which test refused: for rule 19 `hidden`, `value`, `group`, `alone`, `as-if`
  with `as` the rule or `destructive`, and `held` when read as a shell, `argument`, `split`,
  `subcommand`, `alias`, `env`, `depth`, `readings`; for rule 20 `shared` with `why`, `hits` with `classes` (a count per class),
  `error`), `sub` (the git subcommand the rule judged, where it is seen; for a shared line, the
  company's, where it is git by name; a word that is not a known git subcommand, a path or an
  address in its place, is logged as `other`), `caller` (the agent type, or `main`), `dialect`,
  `hash` (the first 16 hex digits of the SHA-256 of the tool call's command line, so repeats can be
  counted). Never the command's text, never a path, never a match: a line can carry a token, an
  address or a home path, and the log outlives the session.
- The scan's own line (`privacy-scan.js` run as a CLI, on a run that ends in hits or an error)
  comes with the scan half of the proposal, deferred in the record.
- Reading: `node .claude/hooks/git-guard.js --denials [--json] [--days <n>]`, 30 days by default:
  a count per rule and test, then the lines, newest last; `--json` prints the lines as stored.
  `--denials --prune <days>` rewrites the file without its dated lines older than that, by
  temporary file and rename, keeping every line it cannot read; a symbolic link is followed, an
  absent file is left absent, and a failure is reported in the CLI's own words (exit 1). It is run
  by hand and may lose a line appended in that instant. With an argument the
  script is a CLI and reads no stdin.
- The harness sets `HOOK_DENY_LOG` to a scratch file for every hook it spawns, as it sets
  `HOOK_POLICY_FILE`, so its denials stay out of the owner's log. Cases: a deny appends one line
  with its rule, test and hash and no other field; an allow appends none; an unwritable path changes
  no verdict; with `HOOK_DENY_LOG` unset and the home redirected, the file appears under that home.

## 6. Cases

The case list is the harness group `GV` in `.claude/hooks/test-hooks.js`, written there from
this section before the hook changed; its header comment defines the verdicts (`deny`, `allow`,
`allow*` with the form named, `shared`, `scan`), and its comments name what each run of cases
covers. The refusal sentences are group `GW`, the deny log group `GL`.

## 7. What a project does at its update

No promised surface changes incompatibly, so this is guidance, not a migration.

| Tree | Arrives by update | The project edits | When | Check |
|---|---|---|---|---|
| Any tree with the base's `git-guard.js` | the hooks, the harness, the records | nothing | its next update | `node .claude/hooks/test-hooks.js --only G` |
| A tree whose `git-guard.js` is a departure | a three-way patch of the hook | keeps each rule of its own in `RULES`, where test (d) finds it; a rule kept elsewhere is not read by (d) | its next update | the same, and its own case for that rule with the git word as an expansion is denied |
| A tree that never updates | nothing | nothing | n/a | n/a |
