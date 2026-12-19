// SPDX-License-Identifier: GPL-3.0-or-later
// Quote-aware reading of a Bash or PowerShell command line, enough for git-guard to tell the words
// a command runs with from text that is only data. Not a shell: no expansion, no aliases, no
// functions. Spec: docs/hatchery/decisions/0002-hook-specs.md section 1, Parsing.
//
// parse(text, dialect) with dialect 'bash' or 'powershell' returns { commands, data }:
//   commands  every simple command, in source order, as { words, opaque, text, stdin }: words are
//             the dequoted words (redirections removed; an unknown substitution reads as SUBST);
//             opaque[k] is true when word k holds an expansion whose value the reader cannot see
//             (a variable, a substitution, a Bash brace expansion, a PowerShell splat); text is
//             the source slice for messages; stdin the heredoc and here-string bodies fed to it.
//             Commands inside $(...), backticks, <(...), (...) and, in PowerShell, $(...),
//             @(...) and {...} script blocks are listed too, because they run.
//             PowerShell commands carry marks for git-guard's rule 19 (ADR 0035, sibling 1.1):
//             call (after a call operator: a lone &, the third of &&&, or a . where a command can
//             start; dot: that operator was the .), mid (starts after a parenthesis inside a
//             statement that already has a word), head (the statement's first word), group (the
//             text of a parenthesised group read as the command word right after a call operator;
//             a group of one variable, one quoted literal or one bare word is read as if the
//             parentheses were absent), kw (the command opens the parenthesis right after a
//             statement keyword: if, elseif, while, until, for, foreach, switch).
//             Every command may carry: subs (per word index, the text of each $(...) or backtick
//             substitution in that word, one inside ${...} included), writes (an output redirection to a file other than an
//             fd, /dev/null, $null or NUL), pipeInto (the command its output is piped into),
//             redirected (any redirection, 2>&1 and the null device included), after (the
//             operator that ends it: '&&', '||', '|', '&', ';', a newline, or the bracket that
//             follows it; absent at the end of the text), nested (it stands inside a parenthesis,
//             a Bash brace group, a PowerShell brace or script block, or a substitution), unsure (per
//             word index, true for a Bash word written with $'...' or $"...", whose value this reader
//             does not decode as Bash does). The last four are read by git-guard's tests 2(d) and 2(e)
//             alone (ADR 0039, contract sections 2(d) and 2(e)). split (per word index, true for a
//             word the shell may turn into several words: in Bash an expansion outside quotes, $X,
//             ${X}, $(...), backticks or a brace expansion, or "$@" and "${a[@]}" inside them; in
//             PowerShell a variable other than $env:NAME, or $(...), outside quotes, which may hold
//             an array, or a splat).
//             raw (per word index, the word's source text, quotes and escapes kept: git-guard writes
//             an alias's expansion from it). inSubst: it stands inside a
//             substitution ($(...), backticks, <(...) or one inside ${...}; in PowerShell also a
//             called group), at any depth; read by git-guard's directory walk and test 2(c).
//   bareRedirect  true when the text holds a redirection with no command word (> new.txt;), which
//             the shell performs although no command is listed for it (test 2(d), part 2).
//   dataOf    per index of data, for a string that is a whole word of a command on its own (one
//             quoted string, nothing joined to it): { cmd, k, lit }, cmd the command, k the word's
//             index, lit true when it was single-quoted (Bash '...', PowerShell '...' or @'...'@),
//             so the shell expanded nothing in it. Read by git-guard's test 2(e) alone (ADR 0039).
//   data      quoted strings, heredoc / here-string bodies, and words with an escaped space or tab
//             (sh -c git\ reset). Not code unless a command hands them to a shell; git-guard
//             decides that.
'use strict';

const SUBST = '\u0000';
// The character after a "$" that makes it an expansion rather than a literal dollar.
const VAR_START = { bash: /[A-Za-z_{0-9@*#?!$-]/, powershell: /[A-Za-z_{:?]/ };
// A Bash brace expansion in a word's unquoted characters: {a,b} or {1..3}.
const BRACE_EXPANSION = /\{[^{}]*(,|\.\.)[^{}]*\}/;
// PowerShell statement keywords whose parenthesis holds a condition or a loop header.
const KEYWORDS = new Set(['if', 'elseif', 'while', 'until', 'for', 'foreach', 'switch']);
// An output redirection's target that writes no file: an fd (2>&1), a close (>&-), the null device.
const NO_FILE = /^(\d+|-|\/dev\/null|\$null|nul)$/i;

// Index of the bracket closing the one at open, skipping quoted text. Returns src.length when
// unbalanced (the rest of the line is then treated as inside).
function matchClose(src, open, dialect) {
  const o = src[open];
  const c = o === '(' ? ')' : '}';
  let depth = 0;
  for (let i = open; i < src.length; i++) {
    const ch = src[i];
    if (ch === (dialect === 'bash' ? '\\' : '`')) { i++; continue; }
    const hd = dialect === 'bash' && /^<<-?[ \t]*(['"]?)([A-Za-z0-9_]+)\1/.exec(src.slice(i, i + 80));
    if (hd && src[i + 2] !== '<') {
      // A heredoc body is text, so its quotes and brackets do not count: skip to its delimiter line.
      let pos = src.indexOf('\n', i);
      while (pos >= 0 && pos < src.length) {
        let e = src.indexOf('\n', pos + 1);
        if (e < 0) e = src.length;
        const line = src.slice(pos + 1, e);
        if ((hd[0].startsWith('<<-') ? line.replace(/^\t+/, '') : line) === hd[2]) { i = e - 1; break; }
        pos = e < src.length ? e : -1;
      }
      if (pos < 0) return src.length;
      continue;
    }
    if (ch === "'") { const j = src.indexOf("'", i + 1); i = j < 0 ? src.length : j; continue; }
    if (ch === '"') {
      for (i++; i < src.length && src[i] !== '"'; i++) if (src[i] === (dialect === 'bash' ? '\\' : '`')) i++;
      continue;
    }
    if (ch === o) depth++;
    else if (ch === c && --depth === 0) return i;
  }
  return src.length;
}

function parse(text, dialect) {
  const out = { commands: [], data: [] };
  lex(String(text).replace(/\r\n?/g, '\n'), dialect === 'powershell' ? 'powershell' : 'bash', out);
  return out;
}

// Scans text that expands substitutions but is otherwise literal (inside double quotes, an
// unquoted heredoc, a PowerShell @"..."@): lexes each $(...) or backtick body as code. Returns
// the value with substitutions replaced by SUBST, and opaque when a variable or substitution was
// expanded. stopAtQuote: end at an unescaped '"'.
function expandable(src, start, dialect, out, stopAtQuote) {
  const ps = dialect === 'powershell';
  let v = '';
  let i = start;
  let opaque = false;
  let split = false; // Bash "$@", "${@...}" or "${a[@]...}": one word per element, quotes or not
  const subs = [];
  while (i < src.length) {
    const ch = src[i];
    if (stopAtQuote && ch === '"') {
      if (ps && src[i + 1] === '"') { v += '"'; i += 2; continue; }
      return { value: v, end: i + 1, opaque, subs, split };
    }
    if (!ps && ch === '\\' && i + 1 < src.length) {
      const n = src[i + 1];
      if (n === '\n') { i += 2; continue; }
      v += '$`"\\'.includes(n) ? n : ch + n; i += 2; continue;
    }
    if (ps && ch === '`' && i + 1 < src.length) { v += src[i + 1]; i += 2; continue; }
    if (ch === '$' && src[i + 1] === '(') {
      const j = matchClose(src, i + 1, dialect);
      lex(src.slice(i + 2, j), dialect, out, true);
      subs.push(src.slice(i + 2, j));
      v += SUBST; opaque = true; i = j + 1; continue;
    }
    if (!ps && ch === '`') {
      let j = i + 1;
      while (j < src.length && src[j] !== '`') j += src[j] === '\\' ? 2 : 1;
      lex(src.slice(i + 1, j), dialect, out, true);
      subs.push(src.slice(i + 1, j));
      v += SUBST; opaque = true; i = j + 1; continue;
    }
    if (ch === '$' && VAR_START[dialect].test(src[i + 1] || '')) opaque = true;
    if (!ps && ch === '$' && (src[i + 1] === '@' || (src[i + 1] === '{' && /^\{!?[A-Za-z_0-9@]*(\[@\]|@)/.test(src.slice(i + 1, i + 80))))) split = true;
    v += ch; i++;
  }
  return { value: v, end: src.length, opaque, subs, split };
}

// nested: the text is a substitution's body (every command in it is nested).
function lex(src, dialect, out, nested) {
  const ps = dialect === 'powershell';
  const n = src.length;
  const fresh = () => ({ words: [], opaque: [], text: '', stdin: [] });
  let cur = fresh();
  let word = null;
  let quoted = false;
  let opq = false; // the current word holds an expansion
  let bare = ''; // the current word's unquoted characters, for Bash brace expansion
  let start = 0;
  let redirect = null; // pending redirection whose target is the next word
  const heredocs = []; // bash heredocs waiting for the next newline
  // PowerShell marks (sibling 1.1 of ADR 0035).
  let callNext = false; // the next command follows a call operator
  let dotNext = false; // ... and that operator was the dot
  let stmt = false; // the statement has had a word
  let head = null; // the statement's first word
  let midNext = false; // the next command starts after a parenthesis inside a statement
  let group = null; // the text of a called group, for the command being read
  const skip = new Set(); // closing parentheses of a simple called group, read as absent
  let kwNext = false; // the next command opens a statement keyword's parenthesis
  let subs = []; // the current word's substitution texts
  let escWs = false; // the current word has an escaped space or tab
  let pipeSrc = null; // the command whose output the next command reads
  // Marks for test 2(d) of ADR 0039 (git-guard, parts 2 and 3).
  let depth = 0; // open parentheses, Bash group braces and PowerShell braces around the current command
  let after = null; // the operator that ends the command being ended
  let unsure = false; // the current word holds $'...' or $"..." (Bash)
  let whole = null; // { i, lit }: the current word so far is the one quoted string at data index i
  let spl = false; // the current word may split into several (split)
  let wstart = 0; // where the current word starts in src (raw)

  const flush = () => {
    if (word === null) return;
    const w = word;
    word = null;
    if (redirect) {
      if (redirect.kind === 'heredoc') heredocs.push({ delim: w, strip: redirect.strip, quoted, cmd: cur });
      else if (redirect.kind === 'herestring') { cur.stdin.push(w); out.data.push(w); }
      else if (redirect.out && !NO_FILE.test(w)) cur.writes = true;
      redirect = null;
    } else if (!ps && !quoted && (w === '{' || w === '}')) {
      // Bash group braces: not words of the command they enclose.
      depth = w === '{' ? depth + 1 : Math.max(0, depth - 1);
    } else {
      if (depth > 0) cur.nested = true;
      if (subs.length > 0) (cur.subs = cur.subs || [])[cur.words.length] = subs;
      if (unsure) (cur.unsure = cur.unsure || [])[cur.words.length] = true;
      if (whole) (out.dataOf = out.dataOf || [])[whole.i] = { cmd: cur, k: cur.words.length, lit: whole.lit };
      if (spl || (!ps && BRACE_EXPANSION.test(bare))) (cur.split = cur.split || [])[cur.words.length] = true;
      (cur.raw = cur.raw || [])[cur.words.length] = src.slice(wstart, i);
      // A word with an escaped blank is one word here, and a command line to a shell handed it.
      if (escWs) out.data.push(w);
      cur.words.push(w);
      cur.opaque.push(opq || (!ps && BRACE_EXPANSION.test(bare)));
    }
    quoted = false;
    opq = false;
    bare = '';
    subs = [];
    escWs = false;
    unsure = false;
    whole = null;
    spl = false;
  };
  const end = (at) => {
    flush();
    // A redirection never reaches past its command (its target, a process substitution, was read).
    redirect = null;
    if (cur.words.length > 0) {
      cur.text = src.slice(start, at === null ? n : at).trim();
      if (ps) {
        if (callNext) cur.call = true;
        if (dotNext) cur.dot = true;
        if (midNext) cur.mid = true;
        if (group !== null) cur.group = group;
        if (kwNext) cur.kw = true;
        if (!stmt) head = cur.words[0];
        cur.head = head;
        stmt = true;
      }
      if (pipeSrc) { pipeSrc.pipeInto = cur; pipeSrc = null; }
      if (nested || depth > 0) cur.nested = true;
      if (nested) cur.inSubst = true;
      if (after !== null) cur.after = after;
      out.commands.push(cur);
    } else if (cur.redirected) out.bareRedirect = true;
    if (ps) { callNext = false; dotNext = false; midNext = false; group = null; kwNext = false; }
    after = null;
    cur = fresh();
    if (at !== null) start = at;
  };
  const add = (s) => { if (word === null) wstart = i; word = (word === null ? '' : word) + s; whole = null; };
  // After a quoted string is added: the word is that string alone when it started there.
  const quotedWord = (started, lit) => { if (started) whole = { i: out.data.length - 1, lit }; };

  let i = 0;
  while (i < n) {
    const ch = src[i];
    if (ch === '\n') {
      after = '\n';
      end(i);
      stmt = false;
      i++;
      while (heredocs.length > 0) i = readHeredoc(src, i, heredocs.shift(), dialect, out);
      start = i;
      continue;
    }
    if (ch === ' ' || ch === '\t') { flush(); i++; continue; }
    if (ch === '#' && word === null) {
      const j = src.indexOf('\n', i);
      i = j < 0 ? n : j;
      continue;
    }
    if (ps && ch === '<' && src[i + 1] === '#') {
      const j = src.indexOf('#>', i + 2);
      i = j < 0 ? n : j + 2;
      continue;
    }
    const esc = ps ? '`' : '\\';
    if (ch === esc) {
      if (src[i + 1] === '\n') { i += 2; continue; }
      if (src[i + 1] === ' ' || src[i + 1] === '\t') escWs = true;
      add(src[i + 1] || ''); quoted = true; i += 2; continue;
    }
    if (ch === "'" || (!ps && ch === '$' && src[i + 1] === "'")) {
      // Single quotes are literal; PowerShell doubles a quote to escape it; Bash $'...' takes \'.
      const ansi = ch === '$';
      if (ansi) unsure = true;
      let j = i + (ansi ? 2 : 1);
      let v = '';
      while (j < n) {
        if (src[j] === "'" && ps && src[j + 1] === "'") { v += "'"; j += 2; continue; }
        if (src[j] === "'") break;
        if (ansi && src[j] === '\\' && j + 1 < n) { v += src[j + 1]; j += 2; continue; }
        v += src[j]; j++;
      }
      const started = word === null;
      add(v); out.data.push(v); quoted = true; i = j + 1; quotedWord(started, !ansi); continue;
    }
    if (ps && ch === '@' && (src[i + 1] === "'" || src[i + 1] === '"') && src[i + 2] === '\n') {
      const q = src[i + 1];
      const close = src.indexOf(`\n${q}@`, i + 2);
      const body = src.slice(i + 3, close < 0 ? n : close);
      const r = q === '"' ? expandable(body, 0, dialect, out, false) : { value: body, opaque: false };
      const started = word === null;
      add(r.value); out.data.push(r.value); quoted = true; opq = opq || r.opaque; quotedWord(started, q === "'");
      i = close < 0 ? n : close + 3; continue;
    }
    if (ch === '"') {
      const r = expandable(src, i + 1, dialect, out, true);
      const started = word === null;
      add(r.value); out.data.push(r.value); quoted = true; opq = opq || r.opaque; spl = spl || r.split; subs.push(...r.subs); i = r.end; quotedWord(started, false); continue;
    }
    if (ch === '$' && src[i + 1] === '(') {
      const j = matchClose(src, i + 1, dialect);
      lex(src.slice(i + 2, j), dialect, out, true);
      subs.push(src.slice(i + 2, j));
      add(SUBST); opq = true; spl = true; i = j + 1; continue;
    }
    if (!ps && ch === '`') {
      let j = i + 1;
      while (j < n && src[j] !== '`') j += src[j] === '\\' ? 2 : 1;
      lex(src.slice(i + 1, j), dialect, out, true);
      subs.push(src.slice(i + 1, j));
      add(SUBST); opq = true; spl = true; i = j + 1; continue;
    }
    if (!ps && ch === '$' && src[i + 1] === '{') {
      const j = matchClose(src, i + 1, dialect);
      // A substitution inside the expansion runs too (${X:-$(cmd)}): listed, and kept in subs.
      for (let k = i + 2; k < j; k++) {
        if (src[k] === '\\') { k++; continue; }
        let e = -1;
        if (src[k] === '$' && src[k + 1] === '(') { e = matchClose(src, k + 1, dialect); subs.push(src.slice(k + 2, e)); }
        else if (src[k] === '`') {
          e = k + 1;
          while (e < j && src[e] !== '`') e += src[e] === '\\' ? 2 : 1;
          subs.push(src.slice(k + 1, e));
        }
        if (e < 0) continue;
        lex(subs[subs.length - 1], dialect, out, true);
        k = e;
      }
      add(src.slice(i, j + 1)); opq = true; spl = true; i = j + 1; continue;
    }
    if (!ps && (ch === '<' || ch === '>') && src[i + 1] === '(') {
      const j = matchClose(src, i + 1, dialect);
      flush();
      // The process substitution is the target of a pending redirection (done < <(cmd)): without
      // this the next command's first word was taken as that target (ADR 0035, Deferred).
      redirect = null;
      lex(src.slice(i + 2, j), dialect, out, true);
      i = j + 1; continue;
    }
    if (ps && skip.has(i)) { i++; continue; }
    if (ps && ch === '.' && word === null && /[ \t$("']/.test(src[i + 1] || '') &&
        (cur.words.length === 0 || cur.words[cur.words.length - 1] === '=')) {
      // The dot operator where a command can start: a call operator, as & is (`. $g`, `$x = . $g`).
      if (cur.words.length > 0) end(i);
      callNext = true;
      dotNext = true;
      i++;
      continue;
    }
    if (ps && ch === '(' && callNext && word === null && cur.words.length === 0) {
      // A parenthesised group right after a call operator is that call's command word.
      const j = matchClose(src, i, dialect);
      const inner = src.slice(i + 1, j).trim();
      if (/^(\$[\w:.[\]{}]+|'[^']*'|"[^"$`]*"|[\w./\\:-]+)$/.test(inner)) { skip.add(j); i++; continue; }
      lex(inner, dialect, out, true);
      add(SUBST); opq = true; spl = true; quoted = true;
      group = group === null ? inner : `${group} ${inner}`;
      i = j + 1;
      continue;
    }
    const op = /^(&>>|&>|<<<|<<-|<<|<>|<&|>&|>>|>\||\*>>|\*>|<|>)/.exec(src.slice(i, i + 3));
    if (op && (ch !== '*' || (ps && word === null)) && (ch !== '&' || !ps)) {
      // Redirection: a numeric fd just before it belongs to it; the next word is its target
      // (a file, an fd such as the 1 of 2>&1, a heredoc delimiter, or a here-string).
      if (word !== null && /^\d+$/.test(word) && !quoted) word = null;
      flush();
      cur.redirected = true;
      i += op[1].length;
      if (op[1] === '<<<') redirect = { kind: 'herestring' };
      else if (op[1] === '<<' || op[1] === '<<-') redirect = { kind: 'heredoc', strip: op[1] === '<<-' };
      else redirect = { kind: 'file', out: op[1].includes('>') };
      continue;
    }
    if (ch === ';' || ch === '|' || ch === '&' || ch === '(' || ch === ')' ||
        (ps && (ch === '{' || ch === '}'))) {
      flush();
      // The command after a keyword's parenthesis, or after one right inside it (if (($a) -and $b)).
      const opensKw = ps && ch === '(' && ((!stmt && cur.words.length > 0 && KEYWORDS.has(cur.words[0].toLowerCase())) ||
        (kwNext && cur.words.length === 0));
      const before = out.commands.length;
      after = ch === '&' && src[i + 1] === '&' ? '&&' : ch === '|' && src[i + 1] === '|' ? '||' : ch;
      end(i);
      if (ch === '(' || (ps && ch === '{')) depth++;
      else if (ch === ')' || (ps && ch === '}')) depth = Math.max(0, depth - 1);
      if (opensKw) kwNext = true;
      // A pipe, not ||: the next command reads this one's output.
      if (ch === '|' && src[i + 1] !== '|' && src[i - 1] !== '|' && out.commands.length > before) pipeSrc = out.commands[before];
      if (ps && ch === '&') {
        // An & that is not one of a pair (&& is a chain) is the call operator: a lone &, and the
        // last of a run of odd length (the third of &&&), on any PowerShell version.
        let a = i;
        while (src[a - 1] === '&') a--;
        let b = i;
        while (src[b + 1] === '&') b++;
        if (i === b && (b - a + 1) % 2 === 1) callNext = true;
      }
      if (ps && (ch === '(' || ch === ')')) midNext = stmt;
      else if (ps) stmt = false;
      i++;
      start = i;
      continue;
    }
    // A PowerShell environment variable is always one string: it does not split.
    if (ch === '$' && VAR_START[dialect].test(src[i + 1] || '')) { opq = true; if (!(ps && /^\$\{?env:/i.test(src.slice(i, i + 6)))) spl = true; }
    if (!ps && ch === '$' && src[i + 1] === '"') unsure = true; // a locale string, read here as $ and the text
    if (ps && ch === '@' && word === null && /[A-Za-z_]/.test(src[i + 1] || '')) { opq = true; spl = true; } // splatting
    add(ch); bare += ch; i++;
  }
  end(null);
  // A heredoc whose newline never came (the command ends on the same line) has an empty body.
}

// Reads one heredoc body starting at i (just after a newline); returns the index after its
// delimiter line. An unquoted delimiter means the body expands substitutions.
function readHeredoc(src, i, h, dialect, out) {
  const lines = [];
  let pos = i;
  while (pos < src.length) {
    let e = src.indexOf('\n', pos);
    if (e < 0) e = src.length;
    const line = src.slice(pos, e);
    pos = e + 1;
    if ((h.strip ? line.replace(/^\t+/, '') : line) === h.delim) break;
    lines.push(line);
  }
  const body = lines.join('\n');
  const v = h.quoted ? body : expandable(body, 0, dialect, out, false).value;
  h.cmd.stdin.push(v);
  out.data.push(v);
  return Math.min(pos, src.length);
}

module.exports = { parse, SUBST };
