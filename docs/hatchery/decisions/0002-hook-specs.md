# ADR 0002 companion: hook specifications

[length: its length is the exact commands, messages and harness cases a pass needs]

Behaviour of the scripts under `.claude/hooks/` and of `.claude/statusline.js`, as implemented and
tested on 2026-10-13 (`node .claude/hooks/test-hooks.js` runs every case and prints the count). The code is the reference;
this document describes it exactly enough to re-implement or extend it. What each project may choose
lives in `.claude/hooks/policy.json`, read through `policy.js`; its schema, defaults and fail modes
are ADR 0006. Every script: Node, `'use strict'`, standard library only, SPDX header, reads all of
stdin as JSON, runs under Git Bash and PowerShell on Windows and bash on Linux. Hook contract:
https://code.claude.com/docs/en/hooks; status line: https://code.claude.com/docs/en/statusline.

Facts the design relies on (from those pages): exit 0 with JSON on stdout means "the fields decide";
exit 1 is a non-blocking error; exit 2 blocks, with stderr as the reason; `hookSpecificOutput` must
wrap `additionalContext`; `agent_type` (the agent's name) and `agent_id` are present only when the
hook fires inside a subagent; a matcher such as `Bash|PowerShell` is an exact list of tool names;
`onFailure: "block"` (Claude Code 2.1.295 and later) turns a crash, timeout or missing interpreter
into a block, and without it only exit 2 blocks. The status line refreshes on events (session
start, each assistant message, `/compact`, a rate-limit reset), debounced 300 ms, and also every
`refreshInterval` seconds when that is set; `rate_limits` appears only on claude.ai plans, only
after the first API response, and each window may be absent on its own.

## 1. `git-guard.js` (PreToolUse, matcher `Bash|PowerShell`, `"onFailure": "block"`)

Input: `tool_input.command`, `tool_name`, `agent_type`, `cwd`. Caller: `agent_type` when it is a
non-empty string, otherwise the main session; an empty string counts as absent, because it carries
no identity and must not lock the main session out. A missing or non-string command allows.

Parsing (`shell-parse.js`). `tool_name` `PowerShell` selects PowerShell rules, anything else Bash.
The reader splits the line into simple commands at `;`, `|`, `&`, `&&`, `||`, newlines and
parentheses (and, in PowerShell, braces), and gives each its dequoted words. Bash: single quotes are
literal, `$'...'` takes backslash escapes, double quotes take `\` escapes, backslash escapes outside
quotes, `{` and `}` as words are grouping, `#` at a word start is a comment. PowerShell: single
quotes double a quote to escape it, double quotes and bare words take backtick escapes, `@'...'@`
and `@"..."@` here-strings, `#` and `<# #>` comments; a backslash is literal. Redirections (`>`,
`2>&1`, `*>`, `<`, ...) and their targets are not words. Bash heredocs (`<<`, `<<-`, quoted or not)
are read at the next newline; their bodies, quoted strings and here-strings are *data*. Commands
inside `$(...)`, backticks and `<(...)`, and in an unquoted heredoc's `$(...)`, are listed as
commands, because they run; their value in the enclosing word is unknown. A word is *opaque* when
it holds something the reader cannot see: a substitution, a variable (`$X`, `${F:-...}`, a `$name`
inside double quotes), a Bash brace expansion (`{-f,}`, `{1..3}`), or a PowerShell splat (`@a`).
An opaque word *splits* when the shell may make several words of it: in Bash an expansion outside
quotes (`$X`, `${X}`, `$(...)`, backticks) or a brace expansion, and `"$@"` or `"${a[@]}"` inside
them; in PowerShell a variable or `$(...)` outside quotes (an array is one argument per element) or
a splat, but not `$env:NAME`, which is always one string. A quoted expansion is one word. Each word also keeps its source text, quotes and escapes
as written, from which an alias's expansion is written (below).
Data becomes commands only when a runner runs in the line: `sh`, `bash`, `zsh`, `dash`, `ksh`,
`fish`, `pwsh`, `powershell`, `cmd`, `wsl`, `eval`, `iex`, `Invoke-Expression`, `Invoke-Command`,
`Start-Process`, `xargs`, `source`, `.` or `[scriptblock]::Create`, as a command word or after a
wrapper (`sudo`, `env`, `xargs`, `timeout`, `nohup`, `Start-Process`, ...), and `env` with a split
string (below); a runner's name as a plain argument runs nothing, except the script-block makers (`[scriptblock]::Create`, a word ending
`.AddScript`, `.InvokeScript`, `.NewScriptBlock` or `.ExpandString`) and PowerShell's dot operator, which count wherever they stand in
their command (ADR 0035). In PowerShell the reader marks a command that follows a call operator (a
lone `&`, the third of `&&&`, a `.` where a command can start), one that starts after a parenthesis
inside a statement, its statement's first word, and the command that opens a statement keyword's
own parenthesis; right after a call operator a parenthesised group is the command word, read as if
the parentheses were absent when it holds one variable, one quoted literal or one bare word. Every
command keeps the text of its words' substitutions (one inside a Bash `${...}` included, whose
commands are listed too), whether an output redirection writes a file (a
target other than an fd, `/dev/null`, `$null` or `NUL`), and the command its output is piped
into; for test 2(d) alone (row 5) it also marks whether the command has any redirection, the
operator that ends it (`&&`, `||`, `|`, `&`, `;`, a newline or a bracket), and whether it stands
inside a parenthesis, a Bash brace group, a PowerShell brace or script block, or a substitution, and apart whether it stands inside a substitution (read by the directory walk, which in Bash follows no directory change there, and by row 20's test 2(c)); a word with an escaped space or tab (`sh -c git\ reset`) is data. A process substitution
that is a redirection's target (`done < <(cmd)`) completes that redirection. A runner that joins its
arguments (`eval`, `cmd`, `iex`, `Invoke-Expression`) also has its dequoted arguments, after `cmd`'s
`/x` and `iex`'s `-Command`, read joined by spaces as one data string (`eval "git reset" --hard` is
`git reset --hard`). Then every data string is parsed with both dialects, three levels
deep. So `git commit -m "fix git push -n"`, a heredoc commit message and `echo "git push --force"`
allow, while `bash -c "git reset --hard"` and `echo "git push -f" | sh` are read as the git commands
they run. `Start-Process git -ArgumentList "push --force"` (or `"push","--force"`) is reassembled
into the git command it starts.

Data is all or nothing: once a runner appears, every quoted string and heredoc body in the line is
read as commands, even one that only `echo` or `cat` holds, because which text reaches the runner
(a pipe, a loop or function body, `tee >(sh)`, a file written and then run) cannot be told from the
line. So `cat <<'EOF'` with a `git push origin $B` body, beside a `| xargs ...` pipeline, is rule 19's;
split such a call in two.

Commands git runs. The command of every `git rebase --exec <cmd>`, `--exec=<cmd>`, `-x <cmd>` or
`-x<cmd>` (each repeat, and `--exec` abbreviated) is a command line of its own, read whether or not
a runner appears: parsed as Bash, because git hands it to `sh`, its own data and runners read as
above, and every rule applied with the line's caller. A deny quotes the inner command and carries the
note. A substitution of the outer line inside it (`-x "git push $(...)"`) makes the word holding it
opaque. A reassembled `Start-Process` command is read the same way; its `-ArgumentList` string splits
at whitespace and commas, with double quotes grouping. The `--exec` of `push` and `send-pack` names a
program on the remote and is not read.

Commands env runs. `env` splits the text of `-S <text>`, `-S<text>` (also at the end of a short
cluster, `-iS`), `--split-string <text>` or `--split-string=<text>` (any prefix from `--s`) into
words, puts them in its argument list where the option stood and goes on reading its options there,
so the command it runs is the split words and then every word that followed the text on the line
(`env -S 'git reset' --hard` is `git reset --hard`). The words env makes of the text never split
again; a word that followed the text on the line keeps its own mark (`env -S 'git commit -m' $M`
splits). The reader does the same, for every `env` that
runs as a command (the command word after `NAME=value` words and keywords, or after a wrapper:
`sudo env -S`), whether or not a runner appears, and judges what results as one command by every
rule, as a reassembled `Start-Process` command is; it is never parsed as a shell line, because env
runs no shell: `;`, `|`, `>` and `&` in the text are words (`env -S 'git reset > --hard'` is a hard
reset). The splitting is GNU env's: whitespace separates words, and so does `\_` outside double
quotes (`env -S 'git\_push\_-f'` is a force push); `'...'` keeps every character but `\\` and `\'`;
`"..."` keeps whitespace and makes `\_` a space; `\"`, `\#`, `\$`, `\'` and `\\` are the character
and `\f`, `\n`, `\r`, `\t`, `\v` control characters; `\c` outside double quotes and a `#` that starts
a word end the text, the words after it on the line still following; `${NAME}` is env's own
expansion. Text env would refuse (an open quote, a bad escape) is read as far as it goes; reading
too much only errs toward a deny. The split words' leading options are env's, so a `-S` among them
splits again. Options end at `--` or at the first word that does not start with `-` (then a lone
`-` and `NAME=value` words); `-u`, `-C`, `-a`, `--unset`, `--chdir` and `--argv0` take the next word, and a short one the
rest of its cluster, so `-uS` unsets `S` and `-uXS` unsets `XS`, and neither has a split string.

Fail closed. An expansion or a substitution anywhere in env's argument list before its command
word, quoted or not, can make env run anything, so the reader does not guess what it holds: as an
option (`env "$X"`, which may be `-S` itself: `X=-S; env "$X" 'git reset' --hard` is a hard
reset), as an option's value (an unquoted one is split by the shell first and can carry `-S`:
`X='Y -S'; env -u $X 'git reset' --hard`, `env -C $(echo . -S) ...`), as a split string (`env -S
"$X"`, `--split-string="$X"`), as a word a split string makes there or its command word (`env -S
'${X}'`, `env -S '${G} reset'`), or in a `NAME=value` word (split the same way, it can carry the
command: `X='x git'; env A=$X reset --hard`). On a line that names git (rule 19's gate) such an
`env` is refused under rule 19, whatever else the line holds, exactly as a command word that is an
expansion. Only an expansion after env's command word, among the command's own arguments (`env -S
'git status ${X}'`, `env -S 'git log' "$X"`), is an opaque word judged as any; past `--` the
expansion is the command word, left to ADR 0035's tests as before. Over-deny by design, since env's
reading does not use the quoting the parser records: `env "$X" -S 'git status'`, `env -u "$X" -C "$D" -S 'git status'`,
`env -C "$D" git status` and `env GIT_DIR="$D" git status` are refused on a line that names git.
More than 256 words read in env's options fails closed too: rule 19 refuses it as text nested
deeper than the guard reads.

What the command runs in turn is read as for a parsed command: its words as data when it runs text
(`env -S 'sh -c "git push -f"'`), a joining runner's line, a rebase command, and an `env -S` inside
it, as deep as the depth limit (past it, refused). env, not git, runs the text, so it is not
hidden. A command whose text, written as a shell line, is one of the line's data strings is keyed
as that string, so a git command in both counts once (rule 20's shared line); one that also takes
words after the text is a second command (a pusher's `env -S 'git push' origin main` is a shared
line). An `env` with a split string, or one refused above, is also a command that runs text: a
runner for the line's data, because what it runs (`env -S 'sh -e'`) can read that text, and, as
the command a pipe feeds, it makes the command before it write (rule 20's read-only test).

Aliases defined on the line. A Bash alias (`alias NAME=VALUE`, after `--` and options, also after
`builtin` or `command` with their options; `BASH_ALIASES[NAME]=VALUE`) or a PowerShell one (`Set-Alias`,
`sal`, `New-Alias`, `nal`, a module qualifier allowed, their parameters by any unambiguous prefix or with
a colon; `Set-Item`, `si`, `New-Item` or `ni` on `alias:NAME`; `$alias:NAME = VALUE`), defined anywhere
in the line, at any level of data and in any order, is expanded where a command of the same dialect
names it: in Bash in command position, past `NAME=value` words, prefix words that are no alias
themselves (`alias sudo=git` makes `sudo` the alias) and `coproc` with its name, quoted or not; in
PowerShell any word of the command, case-insensitive (an assignment of any kind, `return` and the like
put a command anywhere, and every unquoted git word is read as one anyway). The command is read again,
as a line of its own one level down, with the alias's value in that word's place and the other words as
written, so `alias g=git` and then `g push -f` is `git push -f`, `alias g='git push'` and then `g -f`
too, and `Set-Alias g git; $x += g push -f`. A Bash value is shell text (`alias g='cd x; git'`, a `#`
in it ends the line); one that ends in a blank has the next word expanded as well (`alias s='sudo '`);
an alias is not expanded again inside its own expansion, as Bash does (`alias ls='ls --color'`). A
command word that is an expansion is read as if it were `alias` (Bash: its `NAME=VALUE` words; `x=alias;
$x g=git`) or `Set-Alias` (PowerShell: its arguments, when they read so; `& $sa g git`). A PowerShell
function defined from a string (`Set-Item` or `New-Item` on `function:NAME`, `$function:NAME = '...'`)
has the string read as a PowerShell command line one level down, as an alias's value is; a function
whose body is written in braces needs none of this, its body is commands already. Over-reads by
design: a definition reaches commands before it and in other shells of the line, `alias g=git; g ...`
on one Bash line counts although Bash expands only on a later line, `sudo g` or `\g` counts too, and in
PowerShell a word that names an alias as an argument is read in its value's place. Fail closed: a
definition the reader cannot read is refused under rule 19 on a line that names git (rule 19's gate,
as for `$X push -f`; test `alias`), and so is an expansion past the depth limit. Unread are: an
expansion in the name or the value, an option or parameter the reader does not know, a positional
argument too many, a wildcard name, any other word that writes `BASH_ALIASES` (`read`, `printf -v`,
`declare -n r=BASH_ALIASES`, an array assignment), `source` or `.` of a process substitution, stdin or
`-`, `Import-Alias`, an item cmdlet that names `alias:` or `function:` and can write there other than
`Set-Item` and `New-Item` (`ITEM_WRITERS_PS` in the code), a drive variable written another way, and
`${alias:NAME}` or `${function:NAME}`, which the reader takes in pieces.

Depth. Data and rebase commands are read three levels deep. Text still unread past the third level
fails closed: it becomes one invocation with an unknown subcommand, which rule 19 denies with advice
that the shells nest deeper than the guard reads. Known limit: commands read from data or a rebase
command are judged in the directory the line ends in; a `git -C <dir>` around them is not followed.

Locating git. In each command every word whose base name is `git` or `git.exe` (any case) starts an
invocation; a word that is a path ending in it (`/usr/bin/git`, `<dir>/git`) does so only when the
word after it is an option or a git subcommand, so `cat <dir>/git` and `<var>/.claude/hooks/git
<arg>` are file names while `timeout 10 /usr/bin/git push -f` is git. Words after it that start with `-` are global options; `-C`, `-c`,
`--git-dir`, `--work-tree`, `--namespace`, `--config-env`, `--attr-source`, `--shallow-file` and
`--super-prefix` take the next word, and `--opt=value` is split. An option in neither the
value table nor the table of known flags (`GLOBAL_FLAGS` in the code) is read both ways, as a flag and
as taking the next word, and each reading is an invocation judged on its own, so an option a newer
git adds cannot hide the subcommand behind its value; past `MAX_READINGS` readings of one git word it is opaque
(rule 19, with a sentence of its own). The next word is the subcommand; a git word with nothing after it is not
an invocation, unless a word read as an option's value is an expansion (`git -C $V --hard`): the shell may
split it into the subcommand, so that reading is opaque (rule 19). An option or option's value among the
global options that splits (`git -C $V status`, `--git-dir=$D`, `-$X`) may hold the subcommand, the written
one then only its argument (`V='. push'` makes `git -C . push status`): the word gets a second reading,
opaque, beside the written one (rule 19, test `split`); `git -C "$V" status` is one word and is not
refused. Arguments are normalised: a short cluster becomes single flags (`-nm x` is `-n -m`);
an abbreviated long option, from one letter after the dashes, becomes every guarded option it starts
(`--h` is `--hard`, `--f` is each `--force*` and `--follow-tags`, `--m` on a push `--mirror`),
because git accepts any unambiguous prefix and refuses an ambiguous one; and
each subcommand's value-taking options drop their value (`VALUE_OPTS` in the code), so `-m "-n"` and
`-mnote` are a message, not `-n`, and `-m "add $f"` is not opaque; but a value that splits (`-m $M`,
`-m$M`, `--message=$M`, `-m "$@"`; `M='x -n'` makes `-m x -n`), and a `--name=value` word that splits
whatever the name, leaves the invocation opaque (rule 19, test `split`). An invocation is opaque when a
remaining argument is, when a `-c`/`--config-env` value is, or when `xargs` runs it (xargs appends
arguments from stdin). A command whose command word is an expansion, in a line that names git, is
judged by rule 19's command-word tests (ADR 0035).

An invocation is *first* when only `NAME=value`
words or prefix words (`sudo`, `env`, `time`, `then`, `do`, ...) precede it and it did not come
from data. Its directory is the input `cwd`, moved by earlier `cd`, `pushd`, `Set-Location` or
`sl` commands in the line and then by `-C`; Git Bash `/c/...` resolves as `C:/...` on Windows.

Policy. The guard loads the policy once. A malformed file denies every command that contains a git
invocation, with reason `git-guard: policy file is malformed (<error>): `<text>`. Every git command
is denied until it is fixed. No agent lifts this; ask the owner, who runs it from a terminal, or fix
the file with the Edit tool.` (the floor's first form whatever the level, since none can be read), and
allows commands without one.

Rules, tried in order, each over every invocation in source order. "Branch patterns" match a whole
name with `*` matching anything, `/` included. "Targets" of a push are the destinations of its
refspecs (`HEAD` and no refspec mean the current branch, read with `git rev-parse --abbrev-ref
HEAD`); `--all`, `--branches`, `--tags`, `--mirror` and `--follow-tags`, a detached HEAD or an
unreadable branch match no pattern list but `*`.

| # | Denies ... | Reason prefix |
|---|---|---|
| 1 | `push` or `send-pack` with `--force`, `--force=...`, `-f` or `+<refspec>`; or `--force-with-lease`/`--force-if-includes` unless `git.push.forceWithLease` lists patterns matching every target of a `push` | `force push` |
| 2 | `push` or `send-pack` with `--mirror` or `--prune`; or `--delete`, `-d` or `:<ref>`, unless every deleted branch matches `git.branchDelete.branches` and, when `requireMergedPr`, GitHub shows a merged PR from it | `remote branch deletion` |
| 3 | `push` or `send-pack` from the main session when `git.push.mainSession` is false; from a subagent not allowed by `git.push.subagents`; from an allowed subagent when `git.push.branches` is not `["*"]` and some target matches none of them | `push not permitted for this caller` |
| 4 | `commit`, `cherry-pick`, `revert`, `am` or `replay` from a subagent not allowed by `git.commit.subagents`, or on a current branch matching `git.commit.protectedBranches`; `pull`, `merge` or `rebase` the same under `git.integrate`, each of whose keys left `null` (the default) takes `git.commit`'s value, so by default all eight are judged alike (`replay` writes commits and is never judged by `git.integrate`; the refs it moves are rule 12's); none with `--abort` or `--quit`. A refused `pull`, `merge` or `rebase` has the prefix `integration not permitted for this caller` (ADR 0039 P9). The advice is the base's until a project sets the deciding `git.integrate` key apart, and then names `git.integrate`; a commit refused on a branch the caller may integrate adds that a merge or rebase in progress there ends with `git merge --continue` or `git rebase --continue`. The level (`git.refusals`, ADR 0039) is not read here: it acts through the role keys setup writes for it (contract section 10: strict, commits and integrations by the `runner`; balanced, commits by any agent and integrations by the `runner`, so a subagent refused an integration is pointed at `git.integrate`; broad, both by any agent; the `pusher` pushes at every level), and a project's own role keys decide whatever its level. Cases GI, GK, GW26 | `commit not permitted for this caller`; for a `pull`, `merge` or `rebase`, `integration not permitted for this caller` |
| 5 | `reset` with `--hard` or `--merge`, unless test 2(d) passes it (ADR 0039; contract, section 2(d)). The test, for rules 5 to 9, 16 and 17 alike: asked at balanced and broad, the level being the guard's own `git.refusals`, only when the rule would otherwise refuse, and never in rule 19's test (d) as-if or held readings (there, and at strict, the rule refuses as before). It passes when the command, run now, discards nothing (no tracked change, no untracked file git does not ignore, no commit that no branch, remote-tracking ref or tag holds afterwards) and the check read the state the command acts on, by four parts (`discardWhy`). (1) The invocation's own words: written on the line itself, not in held text (`bash -c`, `eval`, `Start-Process`, a `rebase --exec` command, an `env -S` string); its git word opens its command (no `NAME=value`, prefix word or wrapper before it, no PowerShell call operator); one reading; no global option but `-C`, any number, each value passing the path test; every word visible, an option's value included (which `normalize` drops, marking `valueOpaque`); no output redirected to a file (`2>&1` and the null device pass); its words within the command's row; and no word the shell may hand git otherwise than the parser read it (`unsureWords`): in Bash a word written with `$'...'` or `$"..."` (the parser's `unsure`), and on Windows a word Git Bash rewrites (`msysRewrites`: it starts with `/` or with punctuation and then `/`, opens with one `-` and holds a `/`, has a `/` right after `=`, `"`, `,` or `;`, or after its last `=` has a `:` or `;` followed by `/` other than at its start, after a drive letter or as `://`), a `-C` value and the worktree's path excepted, since the path test reads them as Git Bash rewrites them; in PowerShell an empty word, a word holding `"`, or one holding a blank and ending in `\`, which Windows PowerShell 5.1 drops or splices. (2) The line (`lineWhy`): every other command `commandsOf` lists is a git word that opens its command at the top level and that rule 20's read-only test passes as it stands (without 2(b)), or a directory change in part 3's form; anything else refuses wherever it stands (another git command, a second discarding command, another program, an assignment, a command in a substitution, held text, a redirection with no command word, the parser's `bareRedirect`), and the invocation itself stands at the top level. (3) The directory (`cdForm`, `pathOk`): the probes run in the hook's `cwd` moved by the line's directory changes, then by the invocation's `-C` values. A directory change is followed only as `cd` or `pushd` (in PowerShell also `chdir`, `Set-Location` and `sl`, in any case) opening its command with exactly one more word and no redirection, at the top level (the parser's `nested` mark), before every git word on the line, followed by `&&`, `;` or a newline (`after`), its word passing the path test and, in Bash, not written with `$'...'` or `$"..."`. The path test: no `*`, `?` or `[` and no leading `~` or `-`; absolute is, on Windows, a drive letter, `:` and a slash, in Bash also `/<letter>` or `/<letter>/...`, elsewhere a leading `/`, and every other rooted form on Windows refuses (`/tmp`, `\x`, `C:x`); a directory change's relative word is `.` or `..` or starts with `./` or `../` (in PowerShell also `.\` or `..\`), never a bare name; a `-C` value or a worktree's path may be any relative path and holds no `..` segment. (4) The state, by read-only git with the hook's environment and a timeout (`gitProbe`). The tree is clean when `git --no-optional-locks -C <dir> status --porcelain --untracked-files=normal --ignore-submodules=none` prints nothing and every line of `git -C <dir> ls-files -v --stage -- :/` (the whole tree, from a subdirectory too) starts with `H ` and has no mode `160000`. A commit is held when `git -C <dir> for-each-ref --format=%(refname)%00%(symref) --contains <commit>` prints a ref under `refs/heads/`, `refs/remotes/` or `refs/tags/` that is not symbolic and not set aside (`refs/stash` holds nothing; a set-aside ref that is symbolic refuses). This row: the tree is clean and, unless its words after `reset` are only `--hard`, `--merge`, `-q`, `--quiet` and `HEAD`, the commit of `git rev-parse --verify --quiet HEAD^{commit}` is held with the branch `git symbolic-ref -q HEAD` prints set aside (exit 1, a detached `HEAD`, sets nothing aside). A part that fails or cannot run keeps the rule's refusal; its log line carries `test` (`clean-tree`; `reachable` for rule 9) and `why`: `words` (part 1, a `-C` value, or words outside the row), `line` (part 2, or a directory change outside part 3's form), `state` (a probe answered and something is at stake) or `probe` (a probe failed, timed out or gave output the test cannot read); at strict the line carries neither. Its advice goes by that `why`, in place of the rule's own, with no ask (ADR 0039 P9, `discardAdvice`): `words`, write the words the rule's row lists and a `-C` value or a worktree's path as an absolute path with no `..` segment; `line`, run it on a line of its own, after `cd <absolute path> &&` or with `-C`; `state`, what is at stake, by rule (5, 7, 8 and 16, commit or stash first, and for a reset that moves the branch off a commit no other ref holds, another ref must hold its commits; 6, list with `-n`, then delete the named files; 9, the branch holds commits no other ref holds, or does not exist: push or merge it first, or use `git branch -d`; 17, commit or stash in that worktree, then remove it without `--force`); `probe`, git could not answer the check here, run it from the repository's directory. The rule's own advice, which asks the user, shows only at strict, where the test is not asked (rule 9 under a `git.branchDelete` list has that list's sentence, which never asked). A pass leaves every later rule to judge the line (rule 18 refuses `checkout -f -B main`) and adds one pass line (`outcome` `passed`, `test` `clean-tree` or `reachable`, `sub`) for the git word, written only when the whole line is allowed; a word two rules pass writes one, with the first rule tried (`checkout -f -- .`, rule 7). Trusted, not read: the payload's `cwd`, the hook's environment, the repository's own config, a shell function or alias named `cd` or `git`, another process. Cases GO | `destructive reset` |
| 6 | `clean` without `-n` or `--dry-run`, unless test 2(d) (row 5) passes it: its words are `-f` or `--force` (at least one; in clusters and abbreviations), `-d`, `-x`, `-X`, `-e` or `--exclude` with a pattern, `--` and pathspecs, and nothing else (`-q` silences the dry run, `-i` asks, and without `-f` git removes only when `clean.requireForce` is off, which is not read); no pattern or pathspec holds `*`, `?` or `[` or starts with `~`; and `git -C <dir> clean -n <its words as written>` exits 0 and prints nothing (every `-f` kept: `-ffd` lists a nested repository that `-fd` skips). The tree is not otherwise read. Cases GO | `git clean deletes untracked files` |
| 7 | `checkout` whose pathspec (words after `--`, else the last argument) covers the whole tree: `.`, `./.`, `*`, `:/`, `:(top)`, or a path that `..` walks back to the start (`src/..`, `..`), unless test 2(d) (row 5) passes it: the tree is clean (the target is never read: a clean tree has no file in any target's way). Cases GO | `whole-tree checkout discards edits` |
| 8 | `restore` with one of those pathspecs (after `--`, else any non-dash argument), unless `--staged`/`-S` without `--worktree`/`-W`, or test 2(d) (row 5) passes it: the tree is clean. Cases GO | `whole-tree restore discards edits` |
| 9 | `branch` with `-D`, or a delete flag and a force flag. With a `git.branchDelete.branches` list, unless the branches pass the rule-2 test: the list decides alone at every level (no test, no pass line, no `test` or `why`). With none, unless test 2(d) (row 5) passes it, under the name `reachable`: its words are `-D`, `-d`, `--delete`, `-f`, `--force`, `-q` and `--quiet` (in clusters and abbreviations) and one name or more (`-r` is not among them), and for every name the commit of `git rev-parse --verify --quiet refs/heads/<name>^{commit}` is held (row 5), `refs/heads/<name>` set aside for every name on the command; no such branch is `state`. Cases GO | `forced branch delete` |
| 10 | `rebase` with `-i`, `--interactive` or `--interactive=...` | `interactive rebase is unsupported here` |
| 11 | `stash` whose first positional is `drop` or `clear` | `stash drop/clear is unrecoverable` |
| 12 | `filter-branch`, `filter-repo`, `update-ref`, `replace` unless it is `-l` or `--list` with at most one pattern and no opaque argument (a listing), `reflog expire`/`delete`, or `replay` unless its last `--ref-action` is `print` (it moves the branches its range, `--advance`, `--revert` or `--contained` name, which rule 4's current-branch test cannot see; printed lines reach a ref only through `update-ref`; on a git older than `--ref-action`, which printed by default and refuses the option, every replay is denied) | `history rewrite` |
| 13 | `--no-verify` on `commit`, `push`, `merge`, `pull`, `rebase`, `am`, `cherry-pick` or `revert`; `commit -n` (`push -n` is `--dry-run` and allowed) | `hooks bypass` |
| 14 | Four clauses, each at every level, the as-if and held readings of rule 19's test (d) included, unless said. (1) The variable clause: a line with a word that names `GIT_CONFIG`, `GIT_CONFIG_GLOBAL`, `GIT_CONFIG_SYSTEM`, `GIT_CONFIG_NOSYSTEM` or `GIT_CONFIG_PARAMETERS`. A word names one when it holds the name as a token, in any case (as `REPO_ENV_WORD` reads `GIT_DIR`: `git log --grep=GIT_CONFIG_GLOBAL` names one); a word with a blank only when it starts with the name and `=`, after `$env:` in PowerShell (a commit message that mentions one does not). `GIT_CONFIG_PARAMETERS` refuses at every level, and at strict, and in the as-if and held readings, so does any of the other four. At balanced and broad, by the guard's own `git.refusals`, test 2(f) (ADR 0039; contract, section 2(f); `configFileWhy`, asked once per line) lifts this clause, and no other, when four parts hold, tried in order, the first that fails naming the `why`. (`words`) Every naming word is an assignment of that name in a followed form, on the line itself at the top level (no held text, parenthesis, brace or substitution): in Bash the `NAME=value` words that open a command whose next word is a git word (other variables may stand among them), or the command `export NAME=value ...` holding nothing else; in PowerShell the statement `$env:NAME = '<value>'`, the value one whole single-quoted string (the parser's `dataOf`) holding none of U+2018 to U+201F (PowerShell's other quote characters) and no backtick; an `export` or `$env:` statement is followed by `&&`, `;` or a newline. So `env NAME=value git`, `declare -x`, a bare `NAME=value` with `export NAME`, `unset`, `Set-Item env:`, `si env:`, `${env:NAME}`, a .NET call, `$env:NAME = $null`, a double-quoted or unquoted PowerShell value, `Remove-Item env:` and a word that only mentions the name refuse. The value is visible, not a Bash `$'...'` or `$"..."` word, holds no control character (a newline), and is the null device (`/dev/null`, and on Windows `nul` in any case) or an absolute path that passes row 5's path test for a `-C` value (on Windows a drive path, and in Bash `/c/...`, read as the drive; a relative path, an empty value, a `~` at the start or after `:`, a `..` segment, `*`, `?` or `[`, and in Git Bash a value MSYS rewrites as a path list, refuse; so does, on every platform, a path under `/proc/` or under `/dev/` other than `/dev/null` itself, and on Windows a `\\.\` or `\\?\` device-namespace path). `GIT_CONFIG_NOSYSTEM` takes any visible value that is not empty, and is read as `GIT_CONFIG_SYSTEM` set to the null device (so `0` refuses beside a system scope with a hooks path, where git keeps the scope). (`line`) No git word on the line, held text and every reading included, is `push` or `send-pack` (one whose subcommand cannot be seen is rule 19's). When a value names a file, also: every command on the line (`commandsOf`) is an `export` or `$env:` statement as above that sets only the four variables (any other refuses), a directory change in row 5's form standing before every git word, or a git word that opens its command at the top level after `NAME=value` words only (none in PowerShell); no output goes to a file and no redirection stands without a command word (`bareRedirect`); and the line holds exactly one git word (a read-only word runs hooks too: `git status` runs `post-index-change`, from a file an `apply` or `checkout` before it rewrote). The null device takes any company but a push. (`probe`, then `state`) Each file named, the path as written, is a regular file of at most 64 KB with no NUL byte: missing, a directory, unreadable, larger, or holding a NUL byte (so UTF-16) is `probe`, and no token is looked for. Its bytes, ASCII case folded, hold none of `hookspath`, `[include` and `[hook`, or it is `state`; no config syntax is read, so a token in a comment or a value refuses; `[alias` is left to row 15. (`state`; `probe` when git fails) For `GIT_CONFIG_GLOBAL`, and for `GIT_CONFIG_SYSTEM` or `GIT_CONFIG_NOSYSTEM`, the scope the file stands in for: `git -C <cwd> config --global` (or `--system`) `--name-only --get-regexp '^(core\.hookspath$|hook\.|include\.|includeif\.)'`, run with the hook's own environment, never the line's, with a timeout, exits 1 with no output; exit 0 or any output is `state`, anything else `probe`. Not asked of `GIT_CONFIG`, which reaches only `git config` and stands in for no scope. A line the test accepts writes one pass line (`outcome` `passed`, `rule` 14, `test` `config-file`, the `sub` of the line's first git word), only when the whole line is allowed; a refusal by a part carries `test` `config-file` and that `why` (never at strict, for `GIT_CONFIG_PARAMETERS`, or by another clause); no log line holds a value, a path or anything from a file. A refusal by a part has the floor's advice (Deny output, below) with the fix by `why` (ADR 0039 P9, `CFG_WHY`): `words`, name the file by an absolute path or the null device; `line`, one git command under the variable, and no push; `state`, the file or the scope it stands in for sets a hooks path, an include, a hook or an alias, so run the command without that setting (rule 15's own refusal when it is an alias); `probe`, a readable file, run from the repository's directory. Trusted, not read: the hook's environment is the shell's; a git word that writes the file it runs under; a shell function or alias named `git` or `export`; another process; an alias of a lower scope that one in the dropped scope shadowed, which dropping the scope exposes (part 4 reads no aliases). (2) `core.hooksPath`, `include.*` or `includeIf.*.path` set by `-c`, `--config-env` or `GIT_CONFIG_KEY_n`, and any `GIT_CONFIG_KEY_n` whose key cannot be seen: its value holds an expansion, or a word names `GIT_CONFIG_COUNT` or `GIT_CONFIG_KEY_n` as a token, in any case (as clause (1) names its five), and is not a Bash `NAME=value` word among those that open its command or an `export`'s (`Set-Item env:`, `${env:...}`, a .NET call, `$env:`, `env NAME=value` and held text read as PowerShell all refuse). Only those Bash words' keys are read. (3) The `config` clause: its words are read as git reads them, from the words as written (`rawArgs`, `configWords`): options, each with its value (after `-f` or `-t`, or `--file`, `--blob`, `--type`, `--default` or `--comment` in any abbreviation without `=`), up to the first word that is not an option (a lone `-` included) or to `--`; from there every word is positional, whatever it starts with. A key the rule names is written unless it is the last word, the next word being its value; `set` or `unset` as the first positional is the subcommand, and `--unset` or `--unset-all` in any abbreviation unsets. Refused: writing `include.path` or `includeIf.*.path`, unsetting `core.hooksPath`, or setting it to anything but `git.hooksPath` (null: any value). So `config core.hooksPath --get` (and with `--list`, `--`, `-`, `--file x` or `--type path` in its place), `config -- core.hooksPath --get`, `config --local core.hooksPath --get`, `config set core.hooksPath --get` and `config include.path --get` refuse, while `config core.hooksPath`, `config --get core.hooksPath`, `config get core.hooksPath`, `config --get-all core.hooksPath`, `config --default core.hooksPath --get user.name` and `config user.name core.hooksPath` read. (4) `--rename-section` or `--remove-section` in any abbreviation, or `rename-section` or `remove-section` as the first positional, with `core`, `include`, `includeIf` or `hook` as either name, with or without a subsection, in any case; in both forms the options, `--` included, are read before the names as clause (3) reads them (git 2.56.1 takes them only there: `rename-section --local zz alias`). Cases GO | `hooks path override` |
| 15 | `alias.*` (`alias.<x>`, and `alias.<x>.command`) set by `-c`, `--config-env` or `GIT_CONFIG_KEY_n`; `git config` writing an `alias.*` key, its words read as row 14's `config` clause reads them (`config alias.zz --get` and `config set alias.zz --get` write; `config alias.zz` and `config --get alias.zz` read; unsetting one is allowed); a section renamed to `alias`, with or without a subsection, its options read before the names as row 14's clause (4) reads them, and any name after the first read as the new one (`--rename-section zz alias`, `--rename-section zz alias.p`, `rename-section --local zz alias`, `rename-section -f x.cfg zz alias`; removing an alias section, or renaming it away, defines none and is allowed). Every level, the as-if and held readings included. And, at balanced and broad, a line on which test 2(f) (row 14) lifted rule 14's variable clause but a file it read holds `[alias`, ASCII case folded (`[alias]`, `[ALIAS] ZZ = ...`, `[alias "x"]`, `[alias.x]`): rule 14 leaves that token to this rule, whose refusal then carries `test` `config-file` and `why` `state` (a file with a hooks path and an alias is rule 14's; at strict rule 14 refuses first). Cases GO | `git alias definition` |
| 16 | `checkout` with `-f`/`--force`; `switch` with `-f`, `--force` or `--discard-changes`; unless test 2(d) (row 5) passes it: the tree is clean. `checkout -B` and `switch -C` stay rule 18's. Cases GO | `forced checkout discards edits` |
| 17 | `worktree remove` with `-f` or `--force`, unless test 2(d) (row 5) passes it: its words after `remove` are `-f` or `--force` (any number; in clusters and abbreviations) and one path that passes the path test; `git -C <dir> worktree list --porcelain` names exactly one block by it (the block's path is the directory the word resolves to against `<dir>`, compared by `dirId`, else `normPath`, or ends with the word after a `/`, slashes one way and case folded on Windows); that block is not the first (the main work tree) and has no `locked` line, whether the command has one `--force` or two; that worktree's tree is clean; and when the block has a `detached` line, the commit of its `HEAD` line is held (row 5), nothing set aside. Cases GO | `forced worktree removal` |
| 18 | `checkout -B <b>`, `switch -C`/`--force-create <b>`, or `branch -f <b>` (not deleting, moving or copying) when `<b>` is the current branch or matches `git.commit.protectedBranches` | `forced branch reset` |
| 19 | an invocation with an unknown subcommand; or an opaque invocation of `push`, `send-pack`, `reset`, `checkout`, `switch`, `restore`, `clean`, `branch`, `worktree`, `stash`, `config`, `reflog` or a rule-4 subcommand. Other subcommands (`log`, `diff`, `add`, ...) stay allowed. Text past the depth limit counts as an unknown subcommand, and so does a git word with no subcommand after a global option whose value is an expansion. The reading a split global option adds is refused with its own advice (test `split`: quote it, or write the value out), and so is a guarded invocation opaque because an option's value splits. On a line that names git, an alias definition the reader cannot read, or an alias expansion past the depth limit, is refused too (test `alias`; Parsing, aliases). A git word whose global options read more than `MAX_READINGS` ways (unknown options read both ways, above) is denied with its own advice, in the floor's form: drop the options git does not have, and write a value-taking one as `--option=value`. And, on a line that names git, a command word that is an expansion (ADR 0035, sibling 1). The word is found past `NAME=value` and prefix words, wrappers (`WRAPPERS`, `coproc`, `stdbuf`) with their options (a literal right after an option without `=` is read both ways: the command, and that option's value), `function NAME` in Bash, a runner, and in PowerShell a call operator. Not judged: a literal command word; a PowerShell assignment; a path whose last segment is a literal file name other than git, or is git with nothing after it that reads as git; a PowerShell expansion that starts a statement with no call operator (printed, or its method called). A runner's command word takes test (b), and (d) after a runner that joins its arguments (`eval`, `cmd`, `iex`, `Invoke-Expression`); a PowerShell expansion after a parenthesis inside a statement takes test (b) only, and the command that opens a statement keyword's own parenthesis (`if`, `elseif`, `while`, `until`, `for`, `foreach`, `switch`) is not judged, a group nested in it is. Refused when, in order: (a) git hands the text to a shell (`rebase -x`); (b) the line sets the variable from written-out text that names git (Bash `N=`, `N+=`, `for N in`; PowerShell `$N =`, `$N +=`, a scope, a multiple assignment, `foreach ($N in`; copies followed through at most eight names; a command's output is not text, except a lookup of git by `which`, `command -v`, `type -P`, `where`, `Get-Command` or `gcm`), or a called group, or a substitution in the word (`$(command -v git)`, a backtick `which git`, one inside `${...}`), looks git up, writes git (a command in it has git as an argument: `$(echo git)`, `& (Write-Output git)`; git's own output is not text), quotes text naming git or names such a variable; (c) the line's own command is the expansion and nothing else (not asked of a group, nor of a word reached only by an option's second reading); (d) read with `git` in its place, by `invocations` and every rule in `RULES` but 19 and 20 with the caller's context, a reading is refused or its subcommand is in `DESTRUCTIVE` (a reading whose subcommand cannot be seen refuses nothing); or, read as a shell (`$SHELL -c '...'`), an argument of its own that holds `git` or an expansion, read in both dialects exactly as a literal `bash -c`'s text is (every rule but 20, rule 19 and these tests included, the argument counted as one level of held text against the depth limit), is refused or holds a push. Also refused on such a line: an `env` with an expansion or substitution anywhere before its command word ("Commands env runs" above; `<why>`: env reads it as an option or splits it into the command it runs). The forms that pass by design: the sibling's 1.6. Advice, in the floor's form: `The command word is an expansion on a line that names git, and <why>. No agent lifts this; [ask the owner, who runs it from a terminal, or ]write git by name with its arguments spelled out (another program: name it, or give a path that ends in its file name).`, `<why>` naming the test. Every advice of rule 19 is in the floor's form: its own first sentence, then its own way on (write git by name, run the inner command on a line of its own, write `--option=value`, write the values out). Test 2(e) (ADR 0039; contract, section 2(e); `configRead`) lifts the `argument` refusal, of `config` alone, at balanced and broad by the guard's own `git.refusals`, never in test (d)'s as-if or held readings, when three parts hold. (1) Git takes a read form as the action: `get` or `list`, visible, as the first word after `config`; or `--get`, `--get-all`, `--get-regexp`, `--get-urlmatch`, `--list` or `-l` (in a short cluster too) among its words and no option's value (the word after `-f` or `-t`, or after `--file`, `--blob`, `--type`, `--default` or `--comment` in any abbreviation without `=`, is a value), with every word before it visible and an option or an option's value: a word that does not start with `-`, `--` and a lone `-` refuse, since git stops reading options there (`config k --get $K` sets `k`). (2) No visible word is a write form: `--add`, `--unset`, `--unset-all`, `--replace-all`, `--rename-section`, `--remove-section` or `--edit` in any abbreviation, or `-e` alone or in a cluster, anywhere; or `set`, `unset`, `rename-section`, `remove-section` or `edit` as the first word. (3) The expansion is among the words after `config` (not a hidden `-c` or `--config-env` value, `xargs`, an unseen subcommand or a global option's value), the git word has one reading, and it meets the read-only list's option, variable, redirection and pipe tests (row 20; `runsOrWrites`), and no word from the git word on is one row 5's part 1 says the shell may hand git otherwise (`unsureWords`). The test reads words and no repository, so held text that is one whole single-quoted word of a runner that does not join its arguments (judged by where the string stands, the parser's `dataOf`, never by its text) (`bash -c 'git config --get $K'`), passes as the line's own words do; text the line expanded into (`bash -c "git config --get $K"`, a heredoc, a here-string), text `eval`, `cmd`, `iex` or `Invoke-Expression` runs, and text read from either refuse (`commandsOf`'s `outer`: an expansion there is code). A pass adds one pass line per git word (`outcome` `passed`, `rule` 19, `test` `config-read`, `sub` `config`; held text read in both dialects is one), written only when the whole line is allowed; when a part fails, the refusal, its advice and its log line are as without the test. Rules 14 and 15 are tried first. Not the test's: `git config --file $F --get user.name` is allowed, since `normalize` drops an option's value unread and nothing kept is opaque (rule 19's own gap). Cases GO | `unexpanded argument` |
| 20 | tried right after rules 3 and 21: `push` or `send-pack` from any caller, the main session and `--dry-run` included, when something else on its line can change what it sends, or when `privacy-scan.js` reports a hit or an error for the commits the push sends (an opaque push is left to rule 19). The shared line (ADR 0035, sibling 3): git words are counted, not readings (the readings of one git word are one command), and the push is refused for its company only when another git word has a reading that is not read-only, or the line holds a command word that is an expansion rule 19 counts (any it judges, a runner's included, and in PowerShell one after a parenthesis whose statement starts with a runner or a wrapper; not one the path exemption passes or one reached only by an option's second reading); order on the line is not read. Read-only: the subcommand is `status`, `log`, `show`, `diff`, `diff-tree`, `rev-parse`, `rev-list`, `ls-remote`, `ls-files`, `ls-tree`, `cat-file`, `describe`, `merge-base`, `for-each-ref`, `show-ref`, `name-rev`, `blame`, `shortlog`, `count-objects`, `version` or `var`, every argument is seen, and it has no `-c`, `--config-env` or `--exec-path` global option, no `GIT_*` or `PAGER` variable prefixed or exported earlier on the line, no option that is or abbreviates `--output`, `--ext-diff`, `--upload-pack` or `--exec`, no output redirected to a file and no pipe into a command that runs text, and for `ls-remote` no `-u` and no argument holding `::`. Test 2(b) (ADR 0039; contract, section 2(b)): at balanced and broad, the level being the pushed repository's (its `git.refusals` as `privacyFor` reads it below: the guard's own for its own repository, else that repository's policy file's, balanced when it sets none), `fetch` beside a push is read-only too when three parts hold, so that no ref the push sends is one a fetch on the line can write. (1) The fetch's own words (`fetchWrites`): every argument is seen (an opaque fetch refuses as `arguments`, as for the list), no argument after the subcommand holds `:` (a refspec `a:b` or `+a:b`, a URL, `--filter=tree:0`), no single-dash word holds `u` (`-u` alone, bundled or glued: `-pu`, `-up`, `-ouser`, `-o=u`), no option is, abbreviates or extends one of `FETCH_WRITES` (`--update-head-ok`, `--refmap`, `--upload-pack`, `--recurse-submodules`, `--set-upstream`, `--stdin`; `--recurse-submodules-default` included), and it meets the list's option, variable, redirection and pipe tests above. (2) The fetch's repository (`fetchRepoWrites`), read for each fetch part 1 accepts, in its resolved directory with its own `-C`, `--git-dir` and `--work-tree`: `git rev-parse --git-common-dir` succeeds; that directory's `branches/` and `remotes/` hold no entry (absent or empty passes); and every value `git config --null --get-regexp '^remote\..*\.fetch$'` prints, for every remote (exit 1 with no output is none), starts with `^` or, less one leading `+`, has after its first `:` a destination under `refs/remotes/` or `refs/tags/` (unqualified, empty or no `:` refuses). (3) The push (`pushSendsBranches`), read in the scan's context for it: none of `SENDS_MORE` (`--tags`, `--follow-tags`, `--all`, `--branches`, `--mirror`) in any abbreviation, and no `--recurse-submodules` without `=`; `git config --type=bool --get push.followTags` unset or `false`; with no refspec, the remote `pushRemote` picks has no `remote.<r>.push`, its `remote.<r>.mirror` (`--type=bool`) is unset or `false`, and `push.default` is unset, `simple`, `current` or `upstream` in any case (each by `git config --get`, the last value set); with refspecs (the words after the repository, all words after `--` included), none is `tag` or `:`, no source (before the first `:`, less one `+`) holds `*` or starts with `-`, an empty source with a destination is skipped, and every other source makes `git rev-parse --verify --symbolic-full-name <source>` exit 0 with exactly one line, `HEAD` or one starting `refs/heads/`. A `send-pack` push is not read and refuses. Every git these parts run is read-only with a timeout, and none asks the network. The test runs only when the company would otherwise refuse and reading `fetch` so changes the answer; at strict, when the level cannot be read (the pushed repository's policy cannot be established, or the scan module does not load), or when a part fails or cannot run (git failing or timing out, a directory unreadable), the refusal and its log line are the ones the line gets without the test, and the scan does not run. When every part holds, the shared-line advice names the company that still refuses (`git add .` beside an accepted fetch, not the fetch). A push the test let through and the scan then passes adds one pass line (`outcome` `passed`, `rule` 20, `test` `fetch-readonly`, `sub` `fetch`), one per push however many readings it has (held text read in both dialects is one push), written only when the whole line is allowed; rule 20 never runs in test (d)'s as-if or held readings, so they note none. Test 2(c) (ADR 0039 P10; contract, section 2(c)): at balanced and broad, the level read as for 2(b), company of `add`, `commit`, `commit-tree` and `tag` passes beside a push whose repository's hooks path holds the scan's `pre-push`, so that git runs the scan, from the file the guard read, on what the push sends. It is asked only when the company would otherwise refuse and holds one of the four, with no other word that refuses but a fetch 2(b)'s part 1 accepts (`hookCompany`); otherwise, at strict, and where the level cannot be read (a repository with no top level among them), the refusal and its log line are the ones the line gets without it. Parts, the first that fails deciding: (1) `words`: first the line's shape (`hookShapeWhy`): the test reads a line only in one known shape and refuses anything else, with no list of what can change the environment to keep: the line's own simple commands joined by `&&`, `;` or a newline (no `\|\|`, `&`, subshell, `{ }` group, `(( ))`, loop, `if`, `case`, function definition, `!`, PowerShell call or dot operator, bare redirection or held text; a command in a substitution only in a git word's own words, and only `cat`, `echo`, `printf` without `-v` (in PowerShell `cat`, `echo` or `Write-Output` with no option) or a read-only git word, with no redirection out, a substitution inside one read the same way; a `cd` in a Bash substitution, a subshell, is not read as moving the line), in Bash no backslash-newline (any CRs between them included), and a `$` anywhere in the line's text, quoted or not, passes only by the character after it (`shapeDollars`): a name start or a digit, one of `@*#?$!-` (the second `$` of `$$` skipped), `'`, `(` not followed by `(`, or `{` opening `${NAME}`, `${1}` or a special parameter in braces; any other (`[`, `((`, another `{` such as `${x:=...}`, `${x:HOME=3}`, `${x[HOME=4]}` or `${x@P}`, `"`, a blank, the end, `\`, `,`, `}`) refuses, since Bash runs such an expansion in the shell itself, where arithmetic assigns and a prompt expansion runs a substitution, the parser lists none of it, and Bash builds one from a backslash-newline it removes or a brace expansion (`{$,}[HOME=1]`); a literal `$` before a blank or a closing quote refuses too, one pipe at most, from the push into `tail`, `head` or `cat` with no file argument (in PowerShell into `Select-Object -First` or `-Last <n>` only), and each command `git` opening its command (the push may carry more, read below), a directory change in 2(d) part 3's form before the push and joined by `&&` to every command up to it, or `true`, `:`, `echo` or `printf` with every word seen, no redirection and no `-v` (in PowerShell `echo`, `Write-Output` or `Write-Host` with no option), so `read`, `mapfile`, `let`, `getopts`, `printf -v`, `export` and every other builtin or program refuse, and a `cd` or `pushd` with no directory, `-` or a word starting `~`, or a `popd`, refuses with its own sentence (`unsureDirChange`); then each of the four meets the list's tests above with every word seen but an option's dropped value (after a `VALUE_OPTS` option, whose rows include `tag`'s `-m`, `-F`, `-u`, `--message`, `--file`, `--local-user` and `commit-tree`'s `-m`, `-F`, `-p`, or in `--name=value`), and the push is `push`, never `send-pack`, meets the list's option, variable, redirection and pipe tests, is piped into no command that writes a file (`tee`, `Tee-Object`, `Out-File` and the like, `PIPE_WRITERS`), has no option that is or abbreviates `--receive-pack` or `--exec`, and stands as a bare git push word (`hookPushWhy`): no variable of any name prefixed to it, no word before its git word (`env`, `sudo`, `nohup`, `command`, `exec`, `time` and the like), not in held text, and no command anywhere on the line that sets the environment (`export`, `set`, `declare`, `typeset`, `unset`, `readonly`, `local`, `source`, `.`, a statement of assignments alone, a PowerShell `$env:` assignment, an `env:` item or `SetEnvironmentVariable`; `setsEnv`), any of which can change the config git reads, so the hooks path, or the policy and owner files the hook's scan reads; (2) a fetch beside them is 2(b)'s, its parts 2 and 3 run, and a failure there decides as without 2(c); (3) `state`, read in the push's scan context (`hookState`): `git config --type=path --get core.hooksPath` is set, that value resolved against `git rev-parse --show-toplevel` holds a regular file `pre-push`, off Windows executable by the user, whose text holds both `privacy-scan.js` and `--pre-push`, and then `words` again when any word on the line, or a redirection's target, resolved against its command's directory, is that hooks directory or a path under it (`rm`, `: >`, `tee`, `Remove-Item` or `Tee-Object` aimed at the hook; `namesHookPath`); (4) `probe`, git failing or timing out, no top level, or the file unreadable, over 64 KB or holding a NUL byte. When every part holds, rule 20's own scan still runs on the commits that exist (a first commit and its push on one line is the scan error; the line is not plain, so the push pairs nothing), and a push it passes adds one pass line (`outcome` `passed`, `rule` 20, `test` `hook-active`, `sub` the first company word the test accepted), beside `fetch-readonly` when 2(b) also held; rule 13 still decides `--no-verify` and `commit -n`. A refusal where 2(c) was asked and a part failed carries `fact` `hook-active` and `factWhy` (`words`, `state` or `probe`) on its log line, which `--denials` counts under its own key; no line holds a path or the hooks path's value. Trusted, not read: a hook or a config-named program that the company or a read-only word beside the push runs (`status`, `diff` and `describe --dirty` run `post-index-change` when they refresh the index), which is the repository's own, held before the line, since no git word such a line allows can write a hook file or a hooks path; an editor the company runs (the shape reads every command the line itself runs, a substitution's included); what the hook file does beyond naming the scan; and the pushed repository's own copy of the scan, which the hook runs. Test 2(g) (ADR 0039; contract, section 3) is the scan's: rule 20 hands it the pushed repository's level and one mark, that the push pairs nothing, and at balanced and broad a field a line of `~/.claude/privacy-identities.txt` pairs with every URL the push lands at (every line of `git remote get-url --push --all <remote>` in the push's own context, untrimmed, the remote with none on the line as git picks it, each key by its last value) passes, and the field's address then passes anywhere in that same commit's message, whole (no `email` hit, and inside it no `word`, `host` or `home` hit but a never-file word's), as a listed identity's does in its own commit's message at every level (contract, section 3; not in an added line, a file's name, another commit's message or a tag's message); a `send-pack`, a push with no named remote (a URL or path on the line) and a push whose line is not plain pair nothing. A line is plain (`plainPush`) only in one closed form, `[cd <dir> &&] [git <globals> fetch <words> &&] git <globals> push <words>`, every other line being not plain whatever it holds: (1) the whole command text holds only ASCII letters, digits, blanks, `_`, `-`, `.`, `/`, `:`, `=`, an `&` only as one of a pair `&&`, and in PowerShell `\`; it holds one `&&` for each command but the last; and in PowerShell no word that starts with one `-` (not two) holds a `.`; (2) the commands `commandsOf` lists are at most one directory change in test 2(d)'s part 3 form, at most one fetch that test 2(b) accepted for this push, and the push, in that order and nothing else, each on the line itself (not held text) at the top level, with no redirection, call or dot operator, opaque or unsure word, followed by `&&` unless it is the push, which ends the line, and the line has no redirection without a command word; (3) each git command's word is exactly `git` or `git.exe` opening its command, with one reading and one git word in the command, no global option but `-C`, `--git-dir`, `--work-tree` (each value passing 2(d)'s path test as a path git resolves) and `--no-pager` (so no `-c`, `--config-env` or `--exec-path`, whatever the key), and the push has no option that is or abbreviates `--receive-pack` or `--exec`. The test follows no variable and lists no name. A push the scan passed in which a line passed at least one field adds one pass line (`outcome` `passed`, `rule` 20, `test` `paired-identity`, `sub` `push`), one per push however many fields and commits, beside its `fetch-readonly` line when test 2(b) also let it through; a refused push writes only its refused line. Two git words are two commands even when their text is the same (a command is keyed by its place in the line; held text by its source text, so its two dialect readings are one; what an `env -S` runs, by the data string it matches, "Commands env runs" above). A `push` that sends no commit (`--delete`, `-d`, or every refspec `:<ref>`, with none of `--tags`, `--follow-tags`, `--all`, `--branches`, `--mirror` in any abbreviation) is not put to that test; rule 2 still decides who deletes. A push on a line of its own always passes it. The require and the scan sit in one try: any throw is this rule's deny, and no other rule is affected. Advice: shared line, `The push shares its line with <the other command, clipped>, which can change what the push sends (<why>); the scan reads only commits that exist when it runs. Run the push on a line of its own.`, where test 2(b) was asked at the pushed repository's level and a part failed, `<why>` and the last sentence say which part and what to drop or change (ADR 0039 P9, `FETCH_PART`; the log line is unchanged): part 1, the fetch names a refspec or URL with `:`, or an option or variable that can write a branch or run a program, or its output goes to a file or into a command, so drop that word, redirection or pipe; part 2, this repository's fetch config can write outside `refs/remotes/` and `refs/tags/`, or could not be read; part 3, the push must send the current branch or branches it names, and no tags, and this one sends more or could not be read so (a `send-pack` never is). When part 1 fails the level is read for that sentence alone; where test 2(c) was asked and a part failed (ADR 0039 P10, `HOOK_PART`), `<why>` and the last sentence say which: `words`, the option, variable, redirection, pipe or unseen word on the company word, or on the push (`--receive-pack`, `--exec`, a `send-pack`, a variable, wrapper or environment change, the push being passed only bare), a command or form the shape does not read, a directory change the guard does not follow, or a word naming the hooks path, to drop it or run the push on a line of its own; `state`, this clone's hooks path does not hold the scan's `pre-push`, so nothing would scan what the line commits, and the push goes on a line of its own (no sentence names a command that sets the hooks path); `probe`, git or the hook file could not be read here, and the same; strict, and a level that cannot be read, keep `<subcommand> is not a read-only command`; hits, the first three listed and, when there are more, the count by class, then by group from the hits present and the pushed repository's level (ADR 0039 P9, contract section 6; the scan's spec, section 4): a `secret` found anywhere is fixed first, nothing judged or asked about until the push is refused again without it; the fix (fold the edit into the unpushed commit); fix-only by name (`secret`, `session`, `transcript`, a hit the scan marks `never` (a field holding a never-file word re-authored, its `Signed-off-by` line with it), `word` at strict; at broad a field's hit, a field never being the judge's, fixed as the fields-only clause below says); the judge's (`email`, `host`, `home` outside a field, at broad also `word` and `allow`): the coordinator has it judged (`.claude/skills/commit/judge.md`), at strict the owner ruling on the drafts, at broad no one asked; where the guard's own tree holds no `judge.md` (`fs.existsSync` under the guard's `.claude/`, never the pushed repository's), the group's sentence instead reads `Judged classes (<labels>), and no judge is installed in this tree: report this refusal unchanged; the text is fixed, or the owner rules on it (node .claude/hooks/privacy-scan.js --allow-owner, from the main session after asking).`, at broad ending after `the text is fixed.` with no owner route; what is refused is the same either way (case GW30); the owner's, which ask the user (`word` at balanced, through the user allow file; below broad a field's hit beside others, the identities file's line offered at balanced only where the push has a place, with its URLs; and an `allow` hit with `An allow hit is a privacy.allow entry an outgoing commit adds with no recorded ruling; after asking the user, the main session runs node .claude/hooks/privacy-scan.js --allow-owner <literal> --words "<the owner's words>" in that repository for each such entry, and the push is run again.`); fields only (ADR 0036 item 6: every hit is an author, committer or tagger field, as the scan marks it, never told by its `where`, and none marked `never`, which takes the hits groups and is fix-only there), the list of hits and, in place of its fix, by the pushed repository's level: at strict, `Every hit is an author, committer or tagger of what this push sends (<name> <email>; ...), not listed in the pushed repository's privacy.identities; nothing in the files or messages is flagged.` and the ask, the main session's edit of `privacy.identities` and the re-author path, naming no identities file; at balanced, that neither `privacy.identities` nor a line of `~/.claude/privacy-identities.txt` lists them for this push, the push's URLs as the scan reads them (or that it has no place the scan reads, and no line offered; when its line is not plain, that it is not, that an identity the file pairs is pushed from a plain line, and that form, naming no value from the line; a `send-pack` keeps the no-place wording even when its line is not plain), the ask, both answers to a yes (the line `<prefix> <Name> <email>` in that file for this remote alone, or `privacy.identities` for every remote), malformed lines by number, and that no agent, brief or hook grant edits either list (the scan's spec, section 4); at broad no ask and no judge: the push's URLs, or with no place that a line pairs only a push from a plain line, then the fix (a commit made in this clone, its field equal to `user.name` and `user.email`, re-signed with the listed identity only when `privacy.identities` holds exactly one entry, the closing report naming each re-signed commit by short sha, else the push waits for the owner's entry or line); naming up to three distinct identities; an unreadable identities file is the error path; error (the scan threw, reported an error, or the pushed repository's policy could not be established), run the scan by hand and read its `cannot` line, under the prefix `cannot scan the outgoing commits` (fix the repository state, or ask the user, a clause dropped at broad by the guard's own level). Which privacy section (`privacyFor`, 2026-11-18; the other repository's section alone, and its fallbacks refusing, 2026-12-06): the pushed repository is told by its git common dir (`rev-parse --git-common-dir` with the push's own `-C`, `--git-dir`, `--work-tree` and `GIT_DIR`/`GIT_WORK_TREE`), never its work tree, and directories are compared by stat's device and inode, never by path, so a worktree of the guard's repository however its gitdir is spelled (a UNC share included), or its commits pushed through another work tree, keep the guard's section; when either common dir cannot be stat'ed (or reports no inode), the two paths are compared instead, resolved, slashes one way and case folded on Windows: equal keeps the guard's section, different is an error, since the push cannot be shown to be the guard's repository's. Once the push is shown to be in another repository, every path that cannot establish that repository's own policy is an error naming the fix, never the guard's section: a line that sets a repository-locating variable (below), or a top-level that is not its own (a `--work-tree` subdirectory or parent, no work tree; push it with `git -C <its top-level>` and no `--work-tree`). Another repository whose work-tree top-level is its own (a plain rev-parse at that top-level names the top-level itself and the same common dir, so not a `--work-tree` subdirectory) and holds `.claude/hooks/policy.json` is scanned under that file's privacy section alone, as a session started there loads it: the base defaults (`policy.js` `DEFAULTS.privacy`) with the keys that section sets (`loadSection`: only the privacy section is read, and beside it `git.refusals` (ADR 0039; no other `git` key), its other keys unread, an unknown key or wrong value inside `privacy`, or a `git.refusals` other than `broad`, `balanced` or `strict`, refused), so nothing of the guard's `allow` or `identities` reaches that push; a file that sets `identities` only has `allow` `["user"]`, and one that sets `allow` only, `{}` or no privacy key has the identity class off, so rule 20 agrees with that repository's own `privacy-scan.js` and pre-push hook when that file loads whole under both bases (its own scan refuses a file whose other keys its `policy.js` does not accept, and rule 20 a privacy key the guard's base does not know; the limit below). The never lists are read as before whatever section the scan is handed. That file unreadable, its section malformed or its level unknown is an error naming the file; no file, the guard's section as before. A line that sets a repository-locating variable the scan's git is not given (`GIT_COMMON_DIR`, `GIT_OBJECT_DIRECTORY`, `GIT_INDEX_FILE` and the rest of `REPO_LOCATE`) as a prefix or an export keeps the guard's section on a push of the guard's own repository (as told without it) and is an error on a push of another repository; one set some way the reader does not follow (`set -a`, `read`, `[Environment]::SetEnvironmentVariable`) is an error, as for `GIT_DIR`. When the scan ran under another repository's section, the hit advice adds: `Scanned under <file>'s privacy section alone, as a session in that repository scans, not this repository's: a lift for these commits goes in <file>; node .claude/hooks/privacy-scan.js run inside that repository reads the same section. The judge's form and --allow are run there too.`, its last sentence only where the guard's tree holds `judge.md` (case GW30). The limit: that policy is trusted as the other repository's own work tree has it, so a clone of the guard's repository with an edited `policy.json` can push the guard's commits to a shared remote, which is no stronger than editing the guard's own `policy.json`; a repository without a policy file is still scanned under the session's section, its `allow` included; and the scan's code is the guard's own whatever base that repository is on. Cases PV48, GO. | `personal data in the outgoing commits`; the error path `cannot scan the outgoing commits` |
| 21 | tried right after rule 3, before rule 20: from a subagent, a change to where a remote leads or which remote a branch or push goes to, which the main session and other agents trust when they fetch, pull and push by a remote's name: `remote set-url` (any form), `remote rename`, `remote remove`/`rm`, `remote add` of a name `git remote` already lists in the invocation's directory, or with any word the guard cannot see (a new name with a hidden URL included); `remote.<name>.url`, `remote.<name>.pushurl`, `url.<base>.insteadOf`, `url.<base>.pushInsteadOf`, `branch.<name>.remote`, `branch.<name>.pushRemote` or `remote.pushDefault` set by `-c`, `--config-env` or `GIT_CONFIG_KEY_n`, or written or unset by `git config` (`set`, `unset`, `--add`, `--unset`, ...; a `--get`, `--get-all`, `--get-regexp`, `--get-urlmatch`, `--list`, `get`, `list` or a key without a value reads and allows); `--remove-section`/`--rename-section` (or `remove-section`/`rename-section`) naming a `remote`, `url` or `branch` section; `git config --edit`, `-e` or `edit` (a scripted `core.editor` or `GIT_EDITOR` writes what the guard never sees). The `git config` words are read as git reads them, as rules 14 and 15 read them (`configWords`): options in any abbreviation up to the first other word, so a read option after the key is the value it sets (`git config remote.origin.url --get` writes `--get`); a read and a write option together are git's error; a `-c` or `--config-env` whose key, the text before its first `=`, holds an expansion (or starts with `@`) or cannot be seen, on any subcommand (an expansion only in the value, `-c safe.directory="$PWD"`, allows unless the key is one above); an opaque `remote` invocation other than `show`, `get-url`, `prune`, `update`, `set-head`, `set-branches` or a listing. This builds ADR 0021 item 3's repointing bullet; ADR 0039 scopes it to subagents (the Route row of its class table): the main session is not limited, as for rules 3 and 4, and runs decant's remote rename (decant step 2). The advice names who holds the change, the main session; at strict and balanced it adds the owner's word and asking the user, at broad it asks no one (ADR 0039 contract, section 6). | `remote URL change` |

The merged-PR check runs `gh pr list --head <branch> --state merged --json number --limit 1` in the
invocation's directory, once per branch; any failure counts as not merged. Test seam:
`GIT_GUARD_MERGED`, comma-separated branch names, replaces the call.

Deny output, exit 0. The advice is the rule's own sentence, or, for rules 1 to 4, 9, 14 and 18, a
sentence built from the policy (which agents may act, which branches); rule 19's says the guard
cannot see what the expansion becomes. The floor (rules 1, 2, 12 and 13; 14 and 15 outside test
2(f)'s lift; 19; a malformed policy) has two forms (ADR 0039 contract, section 6): at strict and
balanced `<what>. No agent lifts this; ask the owner, who runs it from a terminal, or <the fix
path>.`, at broad `<what>. No agent lifts this; <the fix path>.` The fix paths: rule 1, integrate the
remote changes and push normally; 2, leave the ref and report it; 12, make a new commit or a new
branch; 13, fix what the hook reports; 14, run the command without that setting; 15, run the git
command itself; 19, each advice's own. At broad no other advice of the guard says to ask either:
rules 3 (the main session, which then names the subagents that push), 10, 11 and 18 and the scan error
drop the clause that asks and keep their other way on; rules 5 to 9, 16 and 17 at broad always ask
test 2(d), whose advice by `why` asks no one (row 5). The level is the guard's own (`git.refusals` of the policy it loaded), in the as-if
and held readings too; the internal-error line has none and is unchanged. Cases GW21, GW22:

```json
{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"deny",
 "permissionDecisionReason":"git-guard: <reason prefix>: `<command text>`. <advice>[ <note>]"}}
```

The command text is the simple command's source, cut at 200 characters. The note is appended when
the invocation is not first: `git-guard reads the command line, not what runs: it counted this git
word as a command because it is unquoted or sits in text handed to a shell. If nothing here runs
git, tell the user it is a false positive.` Decision: the note asks for a report rather than a
rewording, so a deny message never teaches the reader how to get past the guard.

Deny log (ADR 0035 item 5, sibling 5; ADR 0039 item 7, sibling 7; a diagnostic, not a promised
surface). After the decision is on stdout, each deny appends one JSON line to
`<home>/.claude/git-guard-denials.jsonl` (the home is `HOME`, then `USERPROFILE`; with neither,
nothing is written), or to the file `HOOK_DENY_LOG` names (on Windows a value of `nul` or
`/dev/null` is the null device, since Git Bash hands `/dev/null` to node as `nul` and node would
open that as a file in the working directory): `t`, `hook`, `rule` (a number, or `policy` for a
malformed policy), `test` (rule 19: `hidden`, `value`, `group`, `alone`, `as-if` with `as` (and
`held`), `argument`, `split`, `subcommand`, `alias`, `env`, `depth`, `readings`; rule 20: `shared` with `why`; `hits` with
`classes`; `error`), `sub` (the subcommand judged, where seen; for a shared line the company's,
for git by name; `other` for a word that is no known git subcommand), `hash` (16 hex digits of the
SHA-256 of the command line, so repeats can be counted), `outcome` (`refused`), `caller`,
`dialect`, and `session` and `toolUseId` (the payload's `session_id` and `tool_use_id`, each
absent when the payload has none); never the command's text, a path or a match. When a line is
allowed, each of ADR 0039's tests 2(b) to 2(g) that accepted a part of it (`notePass`) appends a
pass line of the same shape with `outcome` `passed` and `test` one of `fetch-readonly`,
`hook-active`, `clean-tree`, `reachable`, `config-read`, `config-file` or `paired-identity`; a refused line writes no
pass line. Each write sits in a try of its own: a failure is dropped and changes no decision or
exit code.
The scan's CLI appends a line of its own to the same file for a run that ends in hits or an error (ADR 0036 item 7; the scan's spec, section 3): `t`, `hook` (`privacy-scan`), `mode`, `test` (`hits` or `error`) and with `hits` `classes`; rule 20's use of the module appends none.
Its writers, `--allow` and `--allow-owner` (ADR 0039, contract section 7), append instead one `judge`
line per run that is neither a dry run nor exit 2: `t`, `hook` (`judge`), `applied` and `refused`
(counts of entries) and `classes` (the applied ones by class); never a match, place, path or literal.
`node .claude/hooks/git-guard.js --denials [--json] [--days <n>]` reads it (30 days by default: a
head line counting denials, and passes when there are any; a count per outcome, rule and test, as
`<n>  <outcome>  git-guard rule <rule> <test>`, a line with no `outcome` (the scan's, or one
written before ADR 0039) counted as `refused`, a scan line under `privacy-scan <mode> <test>` with
its classes; a `judge` line is neither a denial nor a pass, left out of the head line's counts,
counted as `<n>  judge` and listed as `<t>  judge  applied <a>, refused <r> (classes ...)`; then
the lines, newest last, each with its outcome; `--json` the lines as stored),
and `--denials --prune <days>` rewrites it without its dated lines older than that, keeping lines
it cannot read, by a temporary file and rename (a symbolic link followed, an absent file left
absent, a failure reported in the CLI's own words with exit 1).
`node .claude/hooks/git-guard.js --explain '<command>' [--agent <type>] [--cwd <dir>] [--dialect
bash|powershell]` prints the hook's decision for that command as JSON, as the named agent (the
main session without `--agent`), in that directory (the current one without `--cwd`), in that
dialect (`bash` by default), under the policy the hook would load (`HOOK_POLICY_FILE` included):
`{ "decision": "allow" }`, with `passed` (the pass lines' fields) when a test accepted part of it,
or `{ "decision": "deny", "rule", ..., "reason" }`, the deny log's fields of that deny without the
hash, and the reason as the hook gives it. Both carry `level`: the `git.refusals` of the policy
the hook loaded (`"balanced"` where it sets no key), `null` where the policy is malformed and the
guard applies none. The update's level step (`update-from-hatchery` skill, which states the pass
condition) and decant's probe for it to learn that the guard in place reads the level, which
`policy.js` printing the key does not show. It exits 0 either way, runs only the read-only git (and
`gh`) the rules run, never the command, and writes no log line; an internal error exits 1 with
the reason on stderr (the hook would block that command). With an argument the script is one of
these CLIs and reads no stdin; a bad argument exits 2 with the usage.

Failure: any exception, unparseable stdin (empty included) or a missing module writes `git-guard:
internal error (<message>); command not run. Fix the hook or ask the user to run it.` to stderr and
exits 2. Decision: exit 2 blocks on every Claude Code version; `onFailure: "block"` stays as the
second layer for a crash before the handler is installed or a missing `node`.

Not covered, by design: aliases already in the user's git config, and shell aliases or functions
defined before the line (a profile, an earlier tool call); scripts that run git; another
interpreter running git (`node -e "...execSync('git push -f')"`, `python -c "os.system(...)"`),
whose code is text to the guard; `gh pr merge --delete-branch`; `branch -f` onto a branch that
is neither current nor protected (the reflog keeps the old commit); a remote repointed by
editing `.git/config` or another config file directly (rule 21 reads git commands only); a
test config file under test 2(f) (`GIT_CONFIG_GLOBAL=<file> git fetch origin`) that sets a remote's
URL or an `insteadOf`, which redirects that one command (2(f) reads the file for hooks paths,
includes and aliases only, and refuses any push under it); and, beside rule 21, `remote.*.push`,
`remote.*.mirror`, `remote.*.vcs`, `remote.*.proxy`, `remote.*.receivepack`/`uploadpack`,
`core.sshCommand`, `http.proxy`, submodule URLs, and an upstream set or unset by `branch`,
`push`, `fetch`, `pull`, `checkout` or `switch`.

Test groups: G01 to G25 and GX01 to GX25 are the original table (G24 now allows: quoted text is
data); GN covers rules 12 to 17, lease-as-force and rule 21 (GN52 to GN118: each way to repoint a
remote, the reads that stay allowed, the main session, PowerShell, a `-c` value with an
expansion, the config words as git reads them); GQ the parser in both shells; GR the shapes an
independent review reproduced as bypasses on 2026-10-13 (abbreviated options, opaque arguments, PowerShell launchers,
commit-making subcommands, config by environment and include, forced branch resets, `send-pack`,
whole-tree spellings), with the false positives they must not cause; GE `git rebase --exec` and
`-x` in both shells (repeats, `--exec=`, `-x<cmd>`, a shell or a
substitution inside, the depth limit at three and four levels, `Start-Process` with one argument
string); GA `git replace --list` (an audit false positive of 2026-10-17) and the shapes rule 19 keeps
denying, text held by `echo`, `cat` or a message while a runner can reach it (pipes, loop and
function bodies, groups, `tee >(sh)`, `| & iex`, a file written then run), which any exemption for
held text must still deny, then `env -S` and `--split-string` in their spellings (GA29 to GA102:
the text judged by every rule, nested, inside `sh -c` and `powershell -Command`, as a runner,
opaque, in PowerShell, split at `\_`, a pusher's push counted once, an expansion `env` expands,
`-uS` and `-uXS`, which have none, the words after the text joining its command, `;` and `>` as
words, `\c`, `#` and quotes, a long run of options, past the cap, and an expansion among the options, as
`-S`, as its text, as an option's value or in an assignment, refused, with the over-deny it costs); GB
aliases defined on the line (each Bash and PowerShell way to define one, each separator and shell
around the use, the over-reads, definitions refused unread, functions in braces and from strings,
and the aliases left alone);
GS expansions that split (as an option's value, among git's global options, through `env -S`, an
alias and `Start-Process`, in both shells, beside the quoted forms that stay values); GV the case list of ADR 0035 (its sibling's section 6 points here), each
line with its verdict (`allow*` cases name the form that passes by design), the misread line
reduced, and the reproductions of the build's review with an allow beside each; GW the refusal sentences of rule 19's tests and rule 20's shared line and error prefix; GL
the deny log, its reader and `--explain`; GF
malformed and absent policy files (GF07 and GF08 a malformed `git.integrate`); GI the
`git.integrate` entry (a subagent's `pull`, `merge --ff-only`, `merge`, `rebase` and their
`--continue` allowed on `main` under the task-branches example while `commit`, `cherry-pick`,
`revert` and `am` stay denied there; the default's behaviour and wording with no key set; each key
set apart; `git replay` judged by `git.commit`, never `git.integrate`, and as rule 12's for every
caller unless it only prints); GP one command set under the Hatchery policy, no policy, and the
two examples, in scratch repositories on `main` and on `task/T1`, which shows the absent file
behaving as the
Hatchery one. LIVE01 to LIVE04 check that the repository's own `policy.json` and the examples
load and that the harness's Hatchery fixture equals the loader's defaults; LIVE05 and LIVE06 that
`policy.js` prints `git.integrate`. H, HS and SL run every command hook of the repository's own
`.claude/settings.json` and its status line from a subfolder with no `.claude/`, as Claude Code runs
them (exec form without a shell, the placeholder substituted; shell form through Git Bash, PowerShell
when it is absent or the hook asks for it, or `sh -c`), in this checkout and in a copy under a path
with a space; each must name its script through `${CLAUDE_PROJECT_DIR}`, and H00 and SL00 are the
relative-path controls that fail there; H99 checks that the three hooks are named. Group F is the
reference fitness check of ADR 0013 (the dependency budget): F1 runs it on this repository and F2 to F6 run it
on scratch trees (a forbidden require, a skip entry present and absent, a vendored file with and
without its licence line). It counts a `require('<m>')` literal wherever it appears in a scanned
file, comments and strings included, by design. Group CB is the carry-back fitness check of ADR 0019:
CB1 checks that every author and committer on `main` is in `privacy.identities` or lifted by a
`privacy.allow` entry, and SKIPs in a project's tree (a `hatchery` remote or a base line, as the template check reads it, `SKIP CB1
identities: hatchery remote or base line`); its FAIL line gives the count and
the first bad sha on a separate `first:` line.

These cases read this repository instead of a scratch tree: F1 (`.claude/hooks/fitness.json` and the
files it names), O1 (the tracked paths against `ownership.json`), A1 (the line count of
`.claude/agreement/`), A2 (the pointers to `.claude/skills/handoff/hold.md` in the gating rule and
the default `holdAdvice`), A3 (the `paths:` frontmatter of every `.claude/rules/*.md`), CB1 (the
history of `main`), HP1 (ADR 0039 P10: the policy's `git.hooksPath` against the clone's
`core.hooksPath`, the value git uses; `PASS` when equal or the policy names none, a `WARN` counted
as a pass when unset or another directory, never printing the clone's value, `SKIP` outside a work
tree or when the policy does not load; it sets nothing, and runs in a project's tree too) and HP2
(this tree's own harness run with `--only HP1`); HP3a on check HP1 in scratch copies of the
harness; CB1b on check CB1 in a scratch copy with a base line and no remote. Groups H, HS and SL read its
`.claude/settings.json` (an absent one skips them). Every other case runs in a scratch tree: the
Hatchery policy is a fixture inside the harness, written there, and the docs it checks (a 41-line
handoff included) are synthetic. The harness needs
`.claude/statusline.js` beside the hooks. A project that copies `.claude/hooks/` and sets its own
policy and fitness config runs it unchanged.

Debug interface: `node .claude/hooks/test-hooks.js` runs every case for all hooks, printing a
`PASS`, `FAIL` or `SKIP` line per case plus a summary (a skip is not a failure); exit 1 on any
failure, 2 on a usage error. Flags: `--only <id-prefix>` (`--only deps` runs the reference check
alone, F1),
`--verbose`, `--keep`, `--input <file> <hook>` (reproduce one input from a file; `statusline` is
accepted as a hook name), and with `usage-gate` or `statusline` `--home <dir>` (HOME and
USERPROFILE set to it, `CLAUDE_CONFIG_DIR` removed) and `--config-dir <dir>` (`CLAUDE_CONFIG_DIR`
set to it). Every hook the harness spawns logs its denials to a scratch file (`HOOK_DENY_LOG`;
`--input` to the null device unless the caller sets it).
`node .claude/hooks/git-guard.js --denials` reads the guard's deny log, and `--explain '<command>'` prints the guard's decision for a command (above).
`node .claude/hooks/policy.js [file]` prints the effective policy or the error;
`node .claude/hooks/policy.js --cap-check <listfile>` is pusher check 7's per-file size line (ADR
0030: sizes are guidelines; one WARN per file over its guideline: `WARN <path>: N lines; guideline
40. Trim it, or split the stream (.claude/skills/handoff/size.md).` for a handoff file, marker or
not (`docs/HANDOFF.md` counted up to its generated block's marker line when it has one), `WARN
<path>: N bytes; guideline 6000. ...` for a `docs/handoff/*.md` over 6,000 bytes (`..., split point
12000. ...` over 12,000; ADR 0030), and `WARN <path>: N lines, over 300 without [length: <reason>]. Cut, move or split it, or
state the reason (.claude/rules/docs.md).` for any other doc over the threshold whose first 10
lines lack the marker (ADR 0023: the literal `[length:`, a reason with a non-blank character, `]`;
`[length: ]` is none); a `FAIL` only when it cannot run or read: `FAIL policy:` for a policy that
does not load, `FAIL <list>: cannot read the list`, `FAIL <path>: cannot read`. Exit 1 only on a
`FAIL`, 2 on a usage error, else 0; stdout always ends with `cap-check: <N> files, <W> over
guideline, <F> FAIL`, `N` counting the files checked, a marked doc over 300 included and exempt
ones not, and a run without that line is a FAIL). Group CAP runs it on a scratch tree and the
pusher's line through the guard.
`node .claude/hooks/policy.js --claude-check` is the other line of check 7: `FAIL` lines for
structure (a section neither imported nor replaced, imported twice, a replacement with no section,
an unresolved import), then `WARN` lines for sizes (`CLAUDE.md` over 40 lines or loading over 190,
silenced by `edit.capExempt` naming `CLAUDE.md`; `WARN handoff total: N lines; guideline 120. ...`
for `docs/HANDOFF.md` plus `docs/handoff/*.md`, not counted for a map with the marker line; `WARN
docs/HANDOFF.md: loads N bytes ...` over 6,000 for the map and every file it imports; for a map
with the marker line, the `WARN` lines of `handoff-map.js --check`, through its `check(root)`);
the last line `claude-check: <N> files, <M> FAIL`
counts `FAIL` lines only, and exit 1 only on a `FAIL`. Group CL.
`node .claude/hooks/handoff-map.js [--check] [<root>]` writes, or with `--check` only reports, the
generated block of a split-shape map (ADR 0030; contract, every line and exit code:
`0030-handoff-map.md`, section 2): stdout the stream `WARN` lines, then the last line
`handoff-map: ...`; exit 0 whatever is stale or over a guideline, 1 when `docs/HANDOFF.md` cannot be
read or written (the reason on stderr), 2 on a usage error. Group HM runs it on scratch trees.

## 2. `post-edit.js` (PostToolUse, matcher `Write|Edit`, no `onFailure`)

Input: `tool_input.file_path` (non-empty string, else nothing happens), `cwd`. Decision: the project
root is the input `cwd`, falling back to `process.cwd()`; `CLAUDE_PROJECT_DIR` is not used, because
`cwd` is what a relative `file_path` resolves against and the harness drives a scratch tree through
it. "Inside" means the path relative to the root does not start with `..`. The docs checks run only
for files inside, under `docs/`, ending in `.md`; the root `CLAUDE.md` has its own size guideline. The
formatter runs for any file whose lower-cased extension has one. Never exits non-zero; any
exception is swallowed. On Windows the `cwd` must be a Windows path (`C:/...`); a Git Bash
`/c/...` path resolves to a missing file and the hook stays silent. A malformed policy means the
base defaults here, since the hook only advises.

An edit to the root `CLAUDE.md`, `.claude/agreement/*.md` or `.claude/project/*.md` prints, as they
are, the FAIL and WARN lines of `node .claude/hooks/policy.js --claude-check` for the whole tree (a
section not imported once, an `@` line that does not resolve; as WARN, `CLAUDE.md` over 40 lines or
loading over 190 and the handoff total over 120; ADR 0016, ADR 0030).

Checks on `docs/**/*.md` (`<path>` from the root with forward slashes; line count as `wc -l`):

| Check | Message (one line each, joined with newlines) |
|---|---|
| over 300 lines without `[length: <reason>]` in the first 10 lines (ADR 0023), except under `docs/design/proposals/`, paths matching `edit.capExempt`, and the two handoff paths of the next row (`docCap` and `overLimit` in `policy.js`, shared with pusher check 7) | `post-edit: <path> is N lines, over the 300-line threshold without [length: <reason>] (ADR 0023, .claude/rules/docs.md). Ask what the doc is made of: cut an inventory or a settled deliberation, move rationale or a phase only some runs use one level deep; if it is one procedure read start to finish, or its length is the exact commands and checks a pass needs, put [length: <reason>] in its first 10 lines. Nothing refuses it; the pusher reports it.` |
| `docs/HANDOFF.md` or `docs/handoff/*.md` over 40 lines, `edit.capExempt` notwithstanding (the map counted up to and including its marker line when it has one, `handoffLines` in `policy.js`) | `post-edit: <path> is N lines; guideline 40. Trim it, or split the stream (.claude/skills/handoff/size.md).` |
| an edited `docs/handoff/*.md` over 6,000 bytes (`wc -c`), up to 12,000 | `WARN <path>: N bytes; guideline 6000. Trim: done work out (git has it), evidence to a finding, standing facts to docs/reference/, later work to docs/ideas/ (.claude/skills/handoff/size.md).` |
| the same over 12,000 bytes | `WARN <path>: N bytes; guideline 6000, split point 12000. Split it by workstream, or move its dated record to docs/reference/ and findings (.claude/skills/handoff/size.md).` |
| an edited `docs/handoff/*.md` in a tree whose map has the marker line, with no valid `Summary:` (none in the first six lines, a state outside the four, no clause, an `@`) or one over 120 characters | the stream's `WARN` lines of `0030-handoff-map.md`, section 3, as `handoff-map.js` prints them |
| when the edited file is either, and the map has no marker line, `docs/HANDOFF.md` plus every `docs/handoff/*.md` on disk (`.md` only) over 120 lines in total | `post-edit: the handoff loads N lines in total (docs/HANDOFF.md plus docs/handoff/*.md); guideline 120. Close a stream or trim.` |
| when the edited file is either, `docs/HANDOFF.md` plus every file its `@` lines reach inside the root at 4,800 bytes or more (`handoffLoaded` in `policy.js`) | `WARN docs/HANDOFF.md: loads N bytes with the K files it imports; guideline 6000. Replace @handoff/ lines by the generated block (.claude/skills/handoff/split.md, Migrate).`, or with nothing imported `WARN docs/HANDOFF.md: loads N bytes; guideline 6000. Close finished streams, shorten Summary: clauses, or trim the single file (.claude/skills/handoff/size.md).` |
| a `docs/handoff/*.md` with no line `@handoff/<name>` in `docs/HANDOFF.md`, where the map has no marker line (this replaces the README row for that directory, which has no README; the generated block lists every stream) | `post-edit: <path> is not imported by docs/HANDOFF.md. Add the line @handoff/<name> or delete the file.` |
| a line starting `@<target>`, outside fenced blocks, in `CLAUDE.md`, `docs/HANDOFF.md` or `docs/handoff/*.md`, whose target does not exist when resolved from the file's directory | `post-edit: <path> imports @<target>, which resolves to <resolved> and does not exist (an import resolves from the importing file's directory).` |
| `docs/findings/*.md` (not README) missing frontmatter `date:`, `status:` or `area:` | `post-edit: <path> lacks finding frontmatter (date, status, area). See the finding skill.` |
| `docs/reference/*.md` (not README) missing `verified:` | `post-edit: <path> lacks verified: frontmatter. See .claude/rules/docs.md.` |
| a file at least one directory below `docs/` (not `docs/handoff/*.md`, see the import row above), basename not `README.md` or `HANDOFF.md`, named in no `README.md` from its own folder up to `docs/<top>/README.md`, unless it is `docs/<dir>/<file>.md` and `docs/<dir>/README.md` carries the marker line of ADR 0017 (`0017-queue-list.md`, section 4) | `post-edit: <path> is not listed in <folder>/README.md. Add one line.` |
| `docs/<dir>/<file>.md` under a README with the valid marker for `<dir>`: each problem `read(<dir>, file)` of `queue-list.js` returns (a value outside the grammar that would list as `?`), after the frontmatter row | `post-edit: <path> would list as ? (<field> is "<value>"; allowed: <set>). See docs/<dir>/README.md.` (`<field> missing; allowed: <set>` for an absent value) |
| `docs/ideas/<file>.md` under a README with the valid marker for `ideas`: each line outside the frontmatter and outside fences starting `Came up again: `, `New: ` or `Use: ` (an entry, ADR 0026) that stands after the first line starting `Plan:`, `Question:` or `Waits:` (W1, `warnings` of `read`, after the `?` lines) | `post-edit: <path> line <n>: entry below the block (move it above; a line under a blank Answer: reads as the answer). See the brainstorm skill.` |
| the same file: each such entry line whose next line is non-blank and not an entry line (W2, after W1 for the same line) | `post-edit: <path> line <n>: entry not followed by a blank line or another entry (one physical line; a wrapped line that starts with a block word opens a block). See the brainstorm skill.` |
| the same file when the marker is valid but `queue-list.js` does not load, or its `read` throws (the index check is skipped too) | `post-edit: queue-list.js did not load; <path> was not checked.` |
| an edited `docs/<dir>/README.md` (three segments) with a line starting `Listed on demand:` that is not the marker for `<dir>` (wrong mode word, wrong shape); one message per README; deeper READMEs are not read | `post-edit: docs/<dir>/README.md carries a Listed on demand: line that is not "Listed on demand: node .claude/hooks/queue-list.js <dir>"; the directory counts as indexed.` |
| a backtick-quoted token holding `/` whose first segment is a top-level directory of the root (not `.git`), that does not exist | `post-edit: <path> names paths that do not exist: <list>. Fix them, or mark the paragraph [no-check: <reason>] (.claude/rules/docs.md).` |

After a Write or Edit of `docs/HANDOFF.md` or a `docs/handoff/*.md` in a tree whose map has the
marker line, the hook first runs `generate(root)` of `handoff-map.js` (required, never spawned; a
script that does not load drops the step and the `Summary:` row), then the checks above on the
file as it now stands; when the block was rewritten the last handoff message is `post-edit:
docs/HANDOFF.md stream lines regenerated from the streams (handoff-map.js); Read it again before
editing it.` When the script cannot read or write the map, the line is `post-edit: handoff-map:
cannot <read or write> docs/HANDOFF.md (<code>); its stream lines were not regenerated. Fix that,
then run: node .claude/hooks/handoff-map.js`, and the hook still exits 0. A map without the marker
line is never written; the marker line is found outside fenced blocks.

Path anchors skip files matching `edit.anchorExempt` (by default the closed records under
`docs/design/proposals/`, `docs/design/decisions/` and `docs/findings/`, which name paths as they
were), fenced code blocks (indented ones too), any paragraph (blank-line separated) or list item
containing `[no-check:` (a list item scopes it even without blank lines between items), and tokens
with `*`, `<`, `>`, `{`, `}`, `$`, `NNNN` or `YYYY`, and elided paths, a token with a segment that is
exactly `...` (`src/.../X.kt`, a task board's shorthand); a `#anchor` or `:line` suffix is dropped
before the lookup. Each missing path is listed once.

An edited `.claude/skills/<name>/SKILL.md` over 500 lines (whole file, as `wc -l`; not matching
`edit.capExempt`; a skill's other files are not counted; ADR 0023, item 5): `post-edit: <path> is N
lines; Anthropic advises a SKILL.md body under 500 lines, so split content into files the skill
names, one level deep (Claude may read only part of a file referenced from a referenced file).
Nothing fails.` No marker exists for it.

Frontmatter means the file starts with `---`, closes with `---` within 20 lines, and each named key
starts a line between them. Lines split on LF or CRLF.

Formatters: `edit.formatters` in the policy, keyed by lower-case extension with the dot, value an
argv array; the file's absolute path is appended. Test seam: a JSON object in
`POST_EDIT_FORMATTERS_JSON` is merged over them. Run as `spawnSync(argv[0], [...argv.slice(1), abs],
{ timeout: 20000 })`, no shell, except on Windows when `argv[0]` names or resolves to a `.cmd` or
`.bat` file (any case). The hook resolves it as cmd.exe would: in its own directory when it has one,
else in the current directory and then each `PATH` directory; with no extension, each `PATHEXT`
extension in turn; the first file found decides. A `.cmd` or `.bat` runs as `%ComSpec%` (else
`cmd.exe`) `/d /v:off /s /c "<line>"` with verbatim arguments, so an npm shim such as `prettier`
runs. Anything else (an `.exe` such as `rustfmt` or `node`, a name found nowhere, a cmd.exe builtin
name) spawns directly as before. In the line the batch file's full path, every argument and the
file's path are double-quoted, a trailing run of backslashes doubled. Inside the quotes
`& | < > ^ ( )`, spaces and (with `/v:off`) `!` are literal. The full path is used, never a bare
name: a batch file found on `PATH` under a quoted name gets a wrong `%~dp0`. cmd.exe expands `%`
even inside quotes and a `"` would end them, so a path or argument holding `"`, `%`, CR, LF or NUL is
not run: the detail is `not run: cmd.exe cannot be passed <char> safely`. On that route the timeout
ends cmd.exe, not what the batch file started, and the spawn error names cmd.exe.
Failure is a spawn error, a non-zero status or that refusal: `post-edit: formatter <argv[0]> failed
on <path>: <detail>`, the first 5 non-empty stderr lines, else the spawn error, else `killed by
<signal> (timeout 20 s?)`.

Output with at least one message, exit 0:
`{"hookSpecificOutput":{"hookEventName":"PostToolUse","additionalContext":"<messages>"}}`; none:
exit 0, no stdout. Harness cases P01 to P04 and PX01 to PX20 cover the checks above, the
formatter, the `CLAUDE.md` guideline, the `[length:]` marker (present, blank, on line 11) and the
`SKILL.md` warning; PW the cmd.exe route on Windows, one SKIP line elsewhere: `.cmd` and
`.BAT` shims given metacharacters, a bare name resolving to a `.cmd` and to an `.exe`, the `%` and
`"` refusals, an `.exe` still spawned directly, and builtin names (none on `PATH`: not run;
`echo.cmd` on `PATH`: the file, not the builtin); PA the path anchors, closed records, list-item scope and elided
paths (PA09); PC cap exemptions (an exempt unmarked doc, an exempt `SKILL.md`) and formatters from a policy file, a malformed policy, and the task-branches example;
PH the handoff paths (ADR 0014, ADR 0030): the stream and total guidelines, the map import, and the `@` line
resolution, and (PH18 to PH29) the generated map: regeneration, order, the suffix, the `Summary:`
warnings, a map without the marker left alone, the stream bytes, the loaded bytes from 4,800, the
map's 40 counted to its marker, and (PH30) a map the hook cannot write; each case in its own scratch root (`ph-<id>`) so P02 keeps its tree; Q the queue
listing and the marker switch (ADR 0017): `queue-list.js` run from scratch roots (Q01 to Q09) and
the three hook messages above (Q10 to Q13, Q13 on a scratch copy of the hooks whose
`queue-list.js` throws). The hook reads the README with CR removed, so a CRLF marker line is valid;
it loads `queue-list.js` only when that README holds a `Listed on demand:` line, uses its exported
`MARKER`, and keeps a copy of the regular expression for the case where the script does not load.

## 2b. `git/pre-push` (a git hook, not a Claude Code hook)

`.claude/hooks/git/pre-push`, POSIX sh, executable in git. Enabled per clone by `git config
core.hooksPath .claude/hooks/git`, the value `git.hooksPath` names (rule 14 allows exactly that
value). git passes the remote name and URL as arguments and the refs on stdin; the script finds the
top level and runs `privacy-scan.js --pre-push "$1" "$2"` with stdout redirected to stderr (`>&2`),
so its exit status is the scan's: 0 clean, 1 hits, 2 cannot compute; any non-zero refuses the push.
Git for Windows 2.56 shows only a hook's stderr, so without `>&2` the `HIT` lines are lost
(`docs/findings/2026-10-17-git-for-windows-hides-pre-push-stdout.md`). Node absent refuses the
push. The CLI and its output lines: ADR 0018's scan sibling, section 3. Harness group `PV`.

## 3. `usage-gate.js` and the status line

Moved on 2026-10-16 to `0002-hook-specs-usage.md`, still section 3: the per-session cache, the
account label, the status line's text and flags, the gate's thresholds, staleness, grants and pool
advice, and the harness cases U, UO,
UG, UX, UP, UF, PS and S. Other records that cite "section 3" of the
hook specs mean that file.
