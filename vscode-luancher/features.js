'use strict';
// Editor features for Luancher scripts: language detection (mLua / mPy), CodeLens, colour picker for Color3,
// go to require(...) and local functions, the outline and new scripts from templates.
const vscode = require('vscode');
const fs = require('fs');
const path = require('path');

const cfg = key => vscode.workspace.getConfiguration('luancher').get(key);
const LUA_IDS = ['lua', 'mlua', 'mblock'];
const { SCRIPT_RE, templates, learningTemplates } = require('./templates');

// ------------------------------------------------------------------ language detection
const LIBS = ['pathing', 'build', 'macro', 'stats', 'tools', 'esplib', 'humancam', 'inventory', 'waypoints', 'timers',
  'hudstats', 'quickkeys', 'speedrun', 'profiler', 'panels', 'charts'];
const MLUA_HINT = new RegExp('\\b(Services|Enum)\\s*\\.\\s*[A-Z]\\w*|\\b(UDim2|Color3|Vector3)\\s*\\.\\s*(new|from\\w+)\\b'
  + '|\\brequire\\s*\\(?\\s*["\'](' + LIBS.join('|') + ')["\']');

/** true when the text (or where the file lives) says it is a Luancher script */
function looksLikeLuancher(doc, instanceOfFile) {
  if (instanceOfFile(doc.fileName)) return true;
  return MLUA_HINT.test(doc.getText().slice(0, 60000));
}

const manual = new Set();   // files the user switched by hand: not switched again

function detect(doc, instanceOfFile) {
  if (!cfg('detectLanguage') || doc.uri.scheme !== 'file' || manual.has(doc.uri.toString())) return;
  if (/\.blocks\.lua$/i.test(doc.fileName)) return;
  let to = null;
  if (doc.languageId === 'lua' && /\.lua$/i.test(doc.fileName) && looksLikeLuancher(doc, instanceOfFile)) to = 'mlua';
  else if (doc.languageId === 'python' && /\.py$/i.test(doc.fileName) && looksLikeLuancher(doc, instanceOfFile)) to = 'mpy';
  if (to) vscode.languages.setTextDocumentLanguage(doc, to).then(undefined, () => {});
}

async function switchLanguage() {
  const ed = vscode.window.activeTextEditor;
  if (!ed) return vscode.window.showInformationMessage('Luancher needs an open Lua or Python file to switch its language.');
  const doc = ed.document;
  const pairs = { lua: 'mlua', mlua: 'lua', python: 'mpy', mpy: 'python' };
  const to = pairs[doc.languageId];
  if (!to) return vscode.window.showInformationMessage('Open a Lua, mLua, Python or mPy document to switch its language.');
  manual.add(doc.uri.toString());
  await vscode.languages.setTextDocumentLanguage(doc, to);
  vscode.window.setStatusBarMessage('Luancher: ' + path.basename(doc.fileName) + ' is now ' + ({ mlua: 'mLua', lua: 'plain Lua', mpy: 'mPy', python: 'plain Python' })[to], 3000);
}

// ------------------------------------------------------------------ CodeLens
class Lenses {
  constructor() { this._ev = new vscode.EventEmitter(); this.onDidChangeCodeLenses = this._ev.event; }
  refresh() { this._ev.fire(); }
  provideCodeLenses(doc) {
    if (!cfg('codeLens')) return [];
    const top = new vscode.Range(0, 0, 0, 0);
    const lenses = [
      new vscode.CodeLens(top, { title: '$(play) Execute', command: 'luancher.runFile', tooltip: 'Save and run this script (F5)' }),
    ];
    if (LUA_IDS.includes(doc.languageId) && doc.languageId !== 'mblock') {
      lenses.push(new vscode.CodeLens(top, { title: '$(debug-alt) Debug', command: 'luancher.debugFile', tooltip: 'Run with breakpoints (Ctrl+F5)' }));
    }
    lenses.push(new vscode.CodeLens(top, { title: '$(discard) Clear', command: 'luancher.resetGame', tooltip: 'Stop this script and undo its game changes' }));
    if (doc.languageId === 'mblock') lenses.push(new vscode.CodeLens(top, { title: '$(extensions) Open blocks', command: 'luancher.openBlocks', arguments: [doc.uri] }));
    return lenses;
  }
}

// ------------------------------------------------------------------ Color3 colours
const COLOR_RE = /Color3\s*\.\s*(fromRGB|new|fromHex)\s*\(\s*([^)]*)\)/g;
const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
const colorProvider = {
  provideDocumentColors(doc) {
    if (!cfg('colorPicker')) return [];
    const out = [];
    const text = doc.getText();
    let m;
    COLOR_RE.lastIndex = 0;
    while ((m = COLOR_RE.exec(text))) {
      const kind = m[1];
      const args = m[2].trim();
      let r, g, b;
      if (kind === 'fromHex') {
        const h = args.match(/^["']#?([0-9a-fA-F]{6}|[0-9a-fA-F]{3})["']$/);
        if (!h) continue;
        let hex = h[1];
        if (hex.length === 3) hex = hex.split('').map(c => c + c).join('');
        r = parseInt(hex.slice(0, 2), 16) / 255; g = parseInt(hex.slice(2, 4), 16) / 255; b = parseInt(hex.slice(4, 6), 16) / 255;
      } else {
        const n = args.split(',').map(s => Number(s.trim()));
        if (n.length !== 3 || n.some(x => !Number.isFinite(x))) continue;
        const k = kind === 'fromRGB' ? 255 : 1;
        [r, g, b] = n.map(x => clamp(x / k, 0, 1));
      }
      const start = doc.positionAt(m.index);
      const end = doc.positionAt(m.index + m[0].length);
      const info = new vscode.ColorInformation(new vscode.Range(start, end), new vscode.Color(r, g, b, 1));
      info.kind = kind;
      out.push(info);
    }
    return out;
  },
  provideColorPresentations(color, ctx) {
    const old = ctx.document.getText(ctx.range);
    const to255 = v => Math.round(clamp(v, 0, 1) * 255);
    const r = to255(color.red), g = to255(color.green), b = to255(color.blue);
    const hex = '#' + [r, g, b].map(v => v.toString(16).padStart(2, '0')).join('').toUpperCase();
    const three = v => String(Math.round(v * 1000) / 1000);
    const all = [
      new vscode.ColorPresentation(`Color3.fromRGB(${r}, ${g}, ${b})`),
      new vscode.ColorPresentation(`Color3.fromHex("${hex}")`),
      new vscode.ColorPresentation(`Color3.new(${three(color.red)}, ${three(color.green)}, ${three(color.blue)})`),
    ];
    // keep the way it was written first
    const first = /fromHex/.test(old) ? 1 : /\.new/.test(old) ? 2 : 0;
    return [all[first], ...all.filter((_, i) => i !== first)];
  },
};

// ------------------------------------------------------------------ go to definition
function libraryFile(fromFile, mod, instanceOfFile) {
  const inst = instanceOfFile(fromFile);
  const dirs = [];
  if (inst) {
    const s = path.join(inst, 'scripts');
    dirs.push(path.join(s, 'libraries'), path.join(s, 'addons'), s);
  }
  dirs.push(path.dirname(fromFile), path.join(path.dirname(fromFile), 'libraries'));
  const rel = mod.replace(/\./g, '/');
  for (const d of dirs) for (const ext of ['.lua', '.mlua', '/init.lua', '/init.mlua']) {
    const f = path.join(d, rel + ext);
    if (fs.existsSync(f)) return f;
  }
  return null;
}

function definitionProvider(instanceOfFile) {
  return {
    provideDefinition(doc, pos) {
      const line = doc.lineAt(pos.line).text;
      // require("name")
      const re = /require\s*\(?\s*["']([\w./-]+)["']/g;
      let m;
      while ((m = re.exec(line))) {
        if (pos.character >= m.index && pos.character <= m.index + m[0].length + 1) {
          const f = libraryFile(doc.fileName, m[1], instanceOfFile);
          return f ? new vscode.Location(vscode.Uri.file(f), new vscode.Position(0, 0)) : null;
        }
      }
      // a function or local of this file
      const range = doc.getWordRangeAtPosition(pos, /[A-Za-z_][\w]*/);
      if (!range) return null;
      const word = doc.getText(range);
      const text = doc.getText();
      const defs = [
        new RegExp('function\\s+(?:[\\w.]+[.:])?' + word + '\\s*\\(', 'g'),
        new RegExp('local\\s+function\\s+' + word + '\\b', 'g'),
        new RegExp('local\\s+(?:[\\w\\s,]*,\\s*)?' + word + '\\b(?=[\\w\\s,]*=)', 'g'),
        new RegExp('^def\\s+' + word + '\\s*\\(', 'gm'),
      ];
      for (const d of defs) {
        const hit = d.exec(text);
        if (hit) {
          const at = doc.positionAt(hit.index + hit[0].lastIndexOf(word));
          if (at.line === pos.line && Math.abs(at.character - range.start.character) < 1) continue;
          return new vscode.Location(doc.uri, at);
        }
      }
      return null;
    },
  };
}

// ------------------------------------------------------------------ outline
const symbolProvider = {
  provideDocumentSymbols(doc) {
    const out = [];
    const py = doc.languageId === 'python' || doc.languageId === 'mpy';
    for (let i = 0; i < doc.lineCount; i++) {
      const line = doc.lineAt(i).text;
      let m;
      const add = (name, kind, detail) => {
        const r = new vscode.Range(i, 0, i, line.length);
        out.push(new vscode.DocumentSymbol(name, detail || '', kind, r, r));
      };
      if (py) {
        if ((m = line.match(/^\s*def\s+(\w+)\s*\(([^)]*)/))) add(m[1], vscode.SymbolKind.Function, '(' + m[2] + ')');
        else if ((m = line.match(/^\s*class\s+(\w+)/))) add(m[1], vscode.SymbolKind.Class);
      } else {
        if ((m = line.match(/^\s*(local\s+)?function\s+([\w.:]+)\s*\(([^)]*)/))) add(m[2], m[2].includes(':') || m[2].includes('.') ? vscode.SymbolKind.Method : vscode.SymbolKind.Function, '(' + m[3] + ')');
        else if ((m = line.match(/^\s*local\s+(\w+)\s*=\s*function\s*\(([^)]*)/))) add(m[1], vscode.SymbolKind.Function, '(' + m[2] + ')');
        else if ((m = line.match(/^local\s+(\w+)\s*=\s*require\s*\(?\s*["']([\w./-]+)/))) add(m[1], vscode.SymbolKind.Module, 'require "' + m[2] + '"');
        else if ((m = line.match(/^local\s+(\w+)\s*=\s*Services\.(\w+)/))) add(m[1], vscode.SymbolKind.Namespace, 'Services.' + m[2]);
        else if ((m = line.match(/^local\s+(\w+)\s*=\s*\{\s*\}?\s*$/))) add(m[1], vscode.SymbolKind.Object);
      }
      if ((m = line.match(/CreateCommand\s*\(\s*(?:name\s*=\s*)?["']([\w-]+)["']/))) add('/' + m[1], vscode.SymbolKind.Event, 'chat command');
      if ((m = line.match(/CreateBind\s*\(.*?bind\s*=\s*Enum\.(?:KeyCode|UserInputType)\.(\w+)/))) add('Bind ' + m[1], vscode.SymbolKind.Key, 'key bind');
      if ((m = line.match(/\b\w+\.(\w+)\s*[.:]\s*(Connect|Once)\s*\(/))) {
        add(m[1], vscode.SymbolKind.Event, m[2] === 'Once' ? 'once' : 'event');
      }
      if ((m = line.match(/Create\s*\(\s*["'](LocalGui|Frame|TextButton|ImageLabel|ImageButton|ScrollingFrame)["']/)) && (m = line.match(/local\s+(\w+)\s*=\s*.*Create\s*\(\s*["'](\w+)["']/))) add(m[1], vscode.SymbolKind.Field, m[2]);
    }
    return out;
  },
};

// ------------------------------------------------------------------ new script from a template
async function openExample(entries, lessons) {
  const options = learningTemplates(entries, lessons);
  if (!options.length) return vscode.window.showWarningMessage('Luancher documentation is missing. Reinstall the extension.');
  const pick = await vscode.window.showQuickPick(options, {
    placeHolder: lessons ? 'Choose a Lua lesson' : 'Choose a Lua recipe',
    matchOnDetail: true, matchOnDescription: true,
  });
  if (!pick) return;
  const doc = await vscode.workspace.openTextDocument({ language: 'mlua', content: pick.body() });
  return vscode.window.showTextDocument(doc, { preview: false });
}

async function newScript(ctx) {
  const tpl = await vscode.window.showQuickPick(templates(ctx.lessons, ctx.recipes), { placeHolder: 'What kind of script?', matchOnDetail: true });
  if (!tpl) return;
  let dir = await ctx.scriptsDir();
  if (!dir) return;
  if (tpl.folder) dir = path.join(dir, tpl.folder);
  const defExt = tpl.lang === 'py' ? '.mpy' : tpl.lang === 'block' ? '.mblock' : '.mlua';
  const name = await vscode.window.showInputBox({
    prompt: 'Name of the new script: .mlua / .lua, .mpy / .py, .mblock / .block (no extension = ' + defExt + ')',
    value: 'my_script' + defExt,
    valueSelection: [0, 'my_script'.length],
    validateInput: v => {
      const n = v.trim();
      if (!n) return 'Enter a script name, for example height' + defExt;
      if (n.split('/').some(part => !part || part === '.' || /[. ]$/.test(part))) return 'Use a file name or a relative folder/name inside scripts.';
      if (/[<>:"\\|?*]/.test(n) || n.includes('..')) return 'Use a relative name inside scripts. Remove reserved characters and parent directory references.';
      const file = path.join(dir, SCRIPT_RE.test(n) ? n : n + defExt);
      if (fs.existsSync(file)) return { message: path.basename(file) + ' already exists. Press Enter to open it without replacing the file.', severity: vscode.InputBoxValidationSeverity ? vscode.InputBoxValidationSeverity.Warning : undefined };
      return null;
    },
  });
  if (!name) return;
  const n = name.trim();
  const file = path.join(dir, SCRIPT_RE.test(n) ? n : n + defExt);
  try {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    if (!fs.existsSync(file)) fs.writeFileSync(file, tpl.body(path.basename(file)), { encoding: 'utf8', flag: 'wx' });
  } catch (error) {
    return vscode.window.showErrorMessage('Could not create ' + path.basename(file) + ' in ' + dir + '. Check the name and folder permissions. ' + error.message);
  }
  if (/\.(mblock|block|blocks\.lua)$/i.test(file)) await vscode.commands.executeCommand('vscode.openWith', vscode.Uri.file(file), 'luancher.blocks');
  else await vscode.window.showTextDocument(await vscode.workspace.openTextDocument(file));
  ctx.refreshTree();
}

// ------------------------------------------------------------------ register everything
function register(context, ctx) {
  const lenses = new Lenses();
  const selector = [
    { language: 'lua' }, { language: 'mlua' }, { language: 'mblock' }, { language: 'mpy' },
    { language: 'python', pattern: '**/scripts/**/*.py' },
  ];
  const scriptSel = [{ language: 'mlua' }, { language: 'mpy' }, { language: 'mblock' }, { language: 'lua', pattern: '**/scripts/**' }, { language: 'python', pattern: '**/scripts/**' }];

  // the language badge in the status bar
  let badge = null;
  if (vscode.languages.createLanguageStatusItem) {
    badge = vscode.languages.createLanguageStatusItem('luancher.lang', [{ language: 'mlua' }, { language: 'mpy' }, { language: 'mblock' }]);
    badge.name = 'Luancher';
    badge.text = '$(rocket) Luancher script';
    badge.detail = 'Services, Enum and the libraries complete here';
    badge.command = { title: 'Switch', command: 'luancher.setLanguage', tooltip: 'Switch between mLua and plain Lua / Python' };
    context.subscriptions.push(badge);
  }

  vscode.workspace.textDocuments.forEach(d => detect(d, ctx.instanceOfFile));
  context.subscriptions.push(
    vscode.workspace.onDidOpenTextDocument(d => detect(d, ctx.instanceOfFile)),
    vscode.languages.registerCodeLensProvider(scriptSel, lenses),
    vscode.languages.registerColorProvider(selector, colorProvider),
    vscode.languages.registerDefinitionProvider(selector, definitionProvider(ctx.instanceOfFile)),
    vscode.languages.registerDocumentSymbolProvider(selector, symbolProvider),
    vscode.commands.registerCommand('luancher.setLanguage', switchLanguage),
    vscode.commands.registerCommand('luancher.openLesson', () => openExample(ctx.lessons, true)),
    vscode.commands.registerCommand('luancher.openRecipe', () => openExample(ctx.recipes, false)),
    vscode.commands.registerCommand('luancher.newScript', () => newScript(ctx)),
    vscode.commands.registerCommand('luancher.toggleRunOnSave', async () => {
      const on = !cfg('runOnSave');
      await vscode.workspace.getConfiguration('luancher').update('runOnSave', on, vscode.ConfigurationTarget.Global);
      vscode.window.setStatusBarMessage(on ? 'Luancher will execute saved scripts in a connected instance. Toggle Run on Save again to disable it.' : 'Run on save is off. Press F5 to execute the open script.', 3000);
    }),
    vscode.workspace.onDidSaveTextDocument(ctx.saveRuns.saved),
    vscode.workspace.onDidCloseTextDocument(ctx.saveRuns.cancel),
    vscode.workspace.onDidChangeConfiguration(e => { if (e.affectsConfiguration('luancher')) lenses.refresh(); }),
  );
}

module.exports = { register, looksLikeLuancher, colorProvider, symbolProvider, SCRIPT_RE };
