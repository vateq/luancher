'use strict';
const path = require('path');
const vscode = require('vscode');

function describe(row) {
  const who = { callback: 'Callback', main: 'Main script', console: 'Console', log: 'Log' }[row.errorKind] || 'Script';
  const state = { running: 'still running', finished: 'finished', cleared: 'cleared', error: 'stopped' }[row.lastStatus];
  const count = row.errorCount > 1 ? ' · ' + row.errorCount + ' errors' : '';
  return who + (state ? ' · ' + state : '') + count + '\n' + row.lastError;
}

// Keep live game diagnostics separate from the syntax checker. Track only runs
// started in this editor and never apply a file's previous execution to a rerun.
class RuntimeErrors {
  constructor(request, findBridge, sameGame) {
    this.sameGame = sameGame;
    this.request = request;
    this.findBridge = findBridge;
    this.problems = vscode.languages.createDiagnosticCollection('luancher-runtime');
    this.files = new Map();
    this.pending = new Set();
  }
  describe(row) { return describe(row); }
  begin(game, name) {
    const file = path.join(game.dir, 'scripts', name);
    const uri = vscode.Uri.file(file);
    const doc = vscode.workspace.textDocuments.find(d => d.uri.toString() === uri.toString());
    this.forget(uri);
    if (doc?.isDirty || !vscode.workspace.getConfiguration('luancher').get('diagnostics', true)) return;
    const run = { game, name, file, uri, version: doc?.version, key: uri.toString() };
    this.files.set(run.key, run);
    return run;
  }
  current(run) {
    return run && this.files.get(run.key) === run;
  }
  forget(uri) {
    this.files.delete(uri.toString());
    this.problems.delete(uri);
  }
  clear(game, name) {
    for (const run of this.files.values()) {
      if ((!name || run.name === name) && (!game || this.sameGame(run.game, game))) this.forget(run.uri);
    }
  }
  started(run, execution, error) {
    if (!this.current(run)) return;
    if (!Number.isSafeInteger(execution) && !error) return this.forget(run.uri); // Older bridge.
    run.execution = execution;
    run.error = error;
    run.watch = true;
    if (error) this.publish(run, { lastError: error });
    this.poll(run.game);
  }
  publish(run, row) {
    const doc = vscode.workspace.textDocuments.find(d => d.uri.toString() === run.key);
    if (doc?.isDirty || (run.version != null && doc?.version !== run.version)) return this.forget(run.uri);
    const msg = describe(row);
    const line = Number.isSafeInteger(row.errorLine) && row.errorLine > 0 ? row.errorLine - 1 : 0;
    const at = doc && line >= doc.lineCount ? 0 : line;
    const stamp = at + '\n' + msg;
    if (run.stamp === stamp) return;
    run.stamp = stamp;
    const text = doc?.lineAt(at).text || '';
    const diagnostic = new vscode.Diagnostic(new vscode.Range(at, Math.max(0, text.search(/\S/)), at, text.length),
      msg, vscode.DiagnosticSeverity.Error);
    diagnostic.source = 'Luancher runtime';
    this.problems.set(run.uri, [diagnostic]);
    vscode.window.setStatusBarMessage('$(error) ' + run.name + (row.errorLine ? ' line ' + row.errorLine : '') +
      ' · Open Problems to inspect the error.', 6000);
  }
  async poll(game) {
    if (!game || this.pending.has(game.token)) return;
    const watching = [...this.files.values()].filter(r => r.watch && this.sameGame(game, r.game));
    if (!watching.length) return;
    this.pending.add(game.token);
    try {
      const rows = await this.request(game, 'GET', '/scripts');
      if (!Array.isArray(rows)) return;
      const byName = new Map(rows.map(s => [s.name, s]));
      for (const run of watching) {
        if (!this.current(run)) continue;
        if (!this.sameGame(game, this.findBridge(run.file))) { this.forget(run.uri); continue; }
        const row = byName.get(run.name);
        // POST /execute omits the ID on immediate failure. Only enrich that
        // diagnostic if the server still reports the exact same error text.
        if (run.execution == null && run.error && row?.lastError === run.error) run.execution = row.lastExecution;
        if (!row || run.execution == null || row.lastExecution !== run.execution) {
          if (run.error && run.execution == null) run.watch = false;
          else this.forget(run.uri);
          continue;
        }
        if (row.lastStatus === 'cleared') { this.forget(run.uri); continue; }
        if (row.lastError) this.publish(run, row);
        if (row.lastStatus !== 'running') {
          run.watch = false;
          if (!row.lastError) this.forget(run.uri);
        }
      }
    } catch { /* A paused or busy game will be checked on the next tick. */ }
    finally { this.pending.delete(game.token); }
  }
  refresh() {
    const games = new Map();
    for (const run of this.files.values()) {
      if (!this.sameGame(run.game, this.findBridge(run.file))) this.forget(run.uri);
      else if (run.watch) games.set(run.game.token, run.game);
    }
    return Promise.all([...games.values()].map(game => this.poll(game)));
  }
  dispose() {
    this.files.clear();
    this.problems.dispose();
  }
}
module.exports = { RuntimeErrors };
