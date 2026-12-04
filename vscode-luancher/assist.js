'use strict';
// Typing help on top of the Luancher API list: the Lua and Python language itself (keywords, the standard library,
// the names in the open file, require("…") library names) and suggestions that open by themselves while typing,
// also when VS Code's own quick suggestions are slow or off (editor.quickSuggestionsDelay).
const vscode = require('vscode');
const fs = require('fs');
const path = require('path');

// ---------------------------------------------------------------- the language: keywords and the standard library
const LUA_KEYWORDS = ['and', 'break', 'do', 'else', 'elseif', 'end', 'false', 'for', 'function', 'if', 'in', 'local', 'nil', 'not',
  'or', 'repeat', 'return', 'then', 'true', 'until', 'while'];
const PY_KEYWORDS = ['and', 'as', 'break', 'class', 'continue', 'def', 'elif', 'else', 'except', 'False', 'finally', 'for', 'from',
  'global', 'if', 'import', 'in', 'is', 'lambda', 'None', 'nonlocal', 'not', 'or', 'pass', 'raise', 'return', 'True', 'try', 'while', 'with'];

// Lua 5.1 (the game runs Lua 5.1): name -> signature
const LUA_STD = {
  '': {
    print: '(...)', pairs: '(t)', ipairs: '(t)', tostring: '(v)', tonumber: '(v, base?)', type: '(v)', pcall: '(f, ...)',
    xpcall: '(f, handler)', error: '(message, level?)', assert: '(v, message?)', select: '(n, ...)', unpack: '(t, i?, j?)',
    setmetatable: '(t, mt)', getmetatable: '(t)', rawget: '(t, k)', rawset: '(t, k, v)', rawequal: '(a, b)', next: '(t, k?)',
    require: '(name)', tick: '()', string: '', table: '', math: '', os: '', coroutine: '',
  },
  string: { byte: '(s, i?, j?)', char: '(...)', find: '(s, pattern, init?, plain?)', format: '(fmt, ...)', gmatch: '(s, pattern)',
    gsub: '(s, pattern, repl, n?)', len: '(s)', lower: '(s)', match: '(s, pattern, init?)', rep: '(s, n)', reverse: '(s)',
    sub: '(s, i, j?)', upper: '(s)' },
  table: { concat: '(t, sep?, i?, j?)', insert: '(t, [pos,] value)', remove: '(t, pos?)', sort: '(t, comp?)', maxn: '(t)' },
  math: { abs: '(x)', ceil: '(x)', floor: '(x)', max: '(x, ...)', min: '(x, ...)', random: '(m?, n?)', randomseed: '(x)',
    sqrt: '(x)', sin: '(x)', cos: '(x)', tan: '(x)', asin: '(x)', acos: '(x)', atan: '(x)', atan2: '(y, x)', pow: '(x, y)',
    fmod: '(x, y)', modf: '(x)', log: '(x)', log10: '(x)', exp: '(x)', deg: '(x)', rad: '(x)', pi: '', huge: '' },
  os: { time: '(t?)', clock: '()', date: '(format?, time?)', difftime: '(t2, t1)' },
  coroutine: { create: '(f)', resume: '(co, ...)', yield: '(...)', status: '(co)', wrap: '(f)', running: '()' },
};
// What a string value has after ":" (s:upper())
const STRING_METHODS = ['byte', 'find', 'format', 'gmatch', 'gsub', 'len', 'lower', 'match', 'rep', 'reverse', 'sub', 'upper'];

const PY_STD = {
  print: '(*values)', len: '(x)', range: '(start, stop?, step?)', str: '(x)', int: '(x)', float: '(x)', bool: '(x)', list: '(x?)',
  dict: '(**kw)', tuple: '(x?)', set: '(x?)', abs: '(x)', min: '(*x)', max: '(*x)', round: '(x, n?)', sum: '(x)', sorted: '(x)',
  reversed: '(x)', enumerate: '(x)', zip: '(*x)', isinstance: '(x, type)', type: '(x)', any: '(x)', all: '(x)', map: '(f, x)',
  filter: '(f, x)', input: '()', wait: '(seconds)',
};

const isPyDoc = doc => doc.languageId === 'python' || doc.languageId === 'mpy';

function item(label, kind, detail, insert) {
  const it = new vscode.CompletionItem(label, kind);
  if (detail) it.detail = detail;
  if (insert) it.insertText = insert;
  return it;
}

/** Completions of the language itself for `parent` ('' = a bare name). */
function languageItems(doc, parent, line, unknown) {
  const out = [];
  const K = vscode.CompletionItemKind;
  if (isPyDoc(doc)) {
    if (parent) return out;
    for (const k of PY_KEYWORDS) { const it = item(k, K.Keyword); it.sortText = '~' + k; out.push(it); }
    for (const [k, sig] of Object.entries(PY_STD)) out.push(item(k, K.Function, k + sig, new vscode.SnippetString(k + '($0)')));
    return out;
  }
  const lib = LUA_STD[parent.replace(/\.$/, '')];
  if (lib) {
    for (const [k, sig] of Object.entries(lib)) {
      const fn = sig.startsWith('(');
      const it = item(k, fn ? K.Function : parent ? K.Constant : K.Module, (parent || '') + k + sig, fn ? new vscode.SnippetString(k + '($0)') : undefined);
      out.push(it);
    }
  }
  if (!parent) {
    for (const k of LUA_KEYWORDS) { const it = item(k, K.Keyword); it.sortText = '~' + k; out.push(it); }
  } else if (unknown && /:\w*$/.test(line)) {
    // "text":upper(), name:sub(…) on a value the API does not know: the string methods
    for (const k of STRING_METHODS) out.push(item(k, K.Method, 'string:' + k + LUA_STD.string[k], new vscode.SnippetString(k + '($0)')));
  }
  return out;
}

/** Names declared in the open file: locals, functions, parameters and loop variables (Lua and Python). */
function documentNames(doc, word) {
  const text = doc.getText();
  if (text.length > 400000) return [];
  const names = new Map();
  const K = vscode.CompletionItemKind;
  const add = (n, kind) => { if (n && n !== word && !names.has(n)) names.set(n, kind); };
  let m;
  const res = isPyDoc(doc)
    ? [[/\bdef\s+([A-Za-z_]\w*)\s*\(([^)]*)\)/g, K.Function, true], [/\bclass\s+([A-Za-z_]\w*)/g, K.Class],
       [/^[ \t]*([A-Za-z_]\w*)\s*=(?!=)/gm, K.Variable], [/\bfor\s+([A-Za-z_]\w*(?:\s*,\s*[A-Za-z_]\w*)*)\s+in\b/g, K.Variable],
       [/\bimport\s+([A-Za-z_]\w*)/g, K.Module]]
    : [[/\bfunction\s+([A-Za-z_][\w.:]*)\s*\(([^)]*)\)/g, K.Function, true], [/\blocal\s+function\s+([A-Za-z_]\w*)/g, K.Function],
       [/\blocal\s+([A-Za-z_]\w*(?:\s*,\s*[A-Za-z_]\w*)*)/g, K.Variable], [/^[ \t]*([A-Za-z_]\w*)\s*=(?!=)/gm, K.Variable],
       [/\bfor\s+([A-Za-z_]\w*(?:\s*,\s*[A-Za-z_]\w*)*)\s*(?:=|\bin\b)/g, K.Variable]];
  for (const [re, kind, params] of res) {
    while ((m = re.exec(text))) {
      for (const n of m[1].split(',')) {
        const name = n.trim();
        if (name.includes('.') || name.includes(':')) continue;  // function M.foo / obj:bar: not a bare name
        add(name, kind);
      }
      if (params && m[2]) for (const p of m[2].split(',')) add(p.trim().replace(/[=:].*$/, '').replace(/^\*+/, '').trim(), K.Variable);
    }
  }
  names.delete('self');
  names.delete('...');
  return [...names].filter(([n]) => /^[A-Za-z_]\w*$/.test(n) && !LUA_KEYWORDS.includes(n) && !PY_KEYWORDS.includes(n))
    .map(([n, kind]) => { const it = item(n, kind, 'in this file'); it.sortText = '0' + n; return it; });
}

/** Library names for require("…") / import: the instance's scripts/libraries folder. */
function requireItems(doc, line, instanceOfFile, extraDirs) {
  const m = line.match(/\brequire\s*\(?\s*["']([\w./-]*)$/) || line.match(/^\s*(?:from|import)\s+([\w.]*)$/);
  if (!m) return null;
  const dirs = [];
  const inst = instanceOfFile(doc.fileName);
  if (inst) dirs.push(path.join(inst, 'scripts', 'libraries'), path.join(inst, 'scripts'));
  for (const d of extraDirs()) dirs.push(path.join(d, 'scripts', 'libraries'));
  const seen = new Set();
  const out = [];
  for (const dir of dirs) {
    let list = [];
    try { list = fs.readdirSync(dir, { withFileTypes: true }); } catch { continue; }
    for (const e of list) {
      let name = null;
      if (e.isFile() && /\.(m?lua|m?py)$/i.test(e.name)) name = e.name.replace(/\.(m?lua|m?py)$/i, '');
      else if (e.isDirectory() && (fs.existsSync(path.join(dir, e.name, 'init.lua')) || fs.existsSync(path.join(dir, e.name, 'init.mlua')))) name = e.name;
      if (!name || seen.has(name)) continue;
      seen.add(name);
      const it = item(name, vscode.CompletionItemKind.Module, 'library ' + path.join(path.basename(path.dirname(dir)), path.basename(dir), name));
      it.sortText = '0' + name;
      out.push(it);
    }
  }
  return out;
}

// ---------------------------------------------------------------- suggestions that open by themselves
const OURS = new Set(['lua', 'mlua', 'mpy', 'mblock']);
function ours(doc) {
  return OURS.has(doc.languageId) || (doc.languageId === 'python' && /[\\/]scripts[\\/]/.test(doc.fileName));
}

/** Is `col` on this line inside a string or a comment? (one-line check, good enough for typing) */
function inStringOrComment(text, col, py) {
  let quote = null;
  for (let i = 0; i < col; i++) {
    const ch = text[i];
    if (quote) { if (ch === '\\') i++; else if (ch === quote) quote = null; continue; }
    if (ch === '"' || ch === "'") quote = ch;
    else if (!py && ch === '-' && text[i + 1] === '-') return true;
    else if (py && ch === '#') return true;
  }
  return !!quote;
}

function registerAutoSuggest(context) {
  let timer = null;
  context.subscriptions.push(vscode.workspace.onDidChangeTextDocument(e => {
    const ed = vscode.window.activeTextEditor;
    if (!ed || e.document !== ed.document || !ours(e.document) || e.contentChanges.length !== 1) return;
    if (!vscode.workspace.getConfiguration('luancher').get('autoSuggest', true)) return;
    const ch = e.contentChanges[0];
    if (ch.text.length !== 1 || ch.rangeLength !== 0) return;          // only plain typing of one character
    const c = ch.text;
    const line = e.document.lineAt(ch.range.start.line).text;
    const col = ch.range.start.character;
    const before = line[col - 1] || '';
    const word = /[A-Za-z0-9_]/;
    let go = false;
    if (c === '.' || c === ':') go = word.test(before) || before === ')' || before === ']' || before === '"' || before === "'";
    else if (/[A-Za-z_]/.test(c)) go = !word.test(before) && before !== '.' && before !== ':' ? true : false;
    if (c === ':' && isPyDoc(e.document)) go = false;                  // "if x:" / "def f():" in Python
    if (c === '.' && /\d$/.test(line.slice(0, col))) go = false;      // 1.5
    // `require("` / `"` start: library names
    if ((c === '"' || c === "'") && /\brequire\s*\(?\s*$/.test(line.slice(0, col))) go = true;
    else if (inStringOrComment(line, col, isPyDoc(e.document))) go = false;
    if (!go) return;
    clearTimeout(timer);
    timer = setTimeout(() => vscode.commands.executeCommand('editor.action.triggerSuggest'), 30);
  }));
}

module.exports = { languageItems, documentNames, requireItems, registerAutoSuggest, inStringOrComment };
