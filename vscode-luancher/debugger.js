'use strict';
// The Luancher debugger: a small Debug Adapter (run inside the extension) on top of the game bridge's /debug routes.
// Breakpoints go to the game per script, the script runs with /execute, and while a script stands on a breakpoint
// /debug/state gives its line, variables and call stack. Continue = "continue", every step = "step", stop = "stop".
const vscode = require('vscode');
const path = require('path');

const THREAD = 1;

class LuancherDebugSession {
  constructor(api) {
    this.api = api;                 // { findBridge, request, scriptName(file, bridge), log(text) }
    this.seq = 1;
    this._ev = new vscode.EventEmitter();
    this.onDidSendMessage = this._ev.event;
    this.breakpoints = new Map();   // script name -> lines
    this.bridge = null;
    this.program = null;
    this.paused = null;
    this.lastId = 0;
    this.timer = null;
    this.vars = new Map();          // variablesReference -> list
    this.resetOnStop = true;
  }

  send(msg) { msg.seq = this.seq++; this._ev.fire(msg); }
  event(event, body) { this.send({ type: 'event', event, body }); }
  reply(req, body, ok = true, message) {
    this.send({ type: 'response', request_seq: req.seq, command: req.command, success: ok, body, message });
  }

  async handleMessage(m) {
    if (m.type !== 'request') return;
    try {
      const h = this['on_' + m.command];
      if (h) await h.call(this, m, m.arguments || {});
      else this.reply(m, {});
    } catch (e) {
      this.reply(m, undefined, false, String(e && e.message || e));
    }
  }

  // ------------------------------------------------------------------ setup
  async on_initialize(req) {
    this.reply(req, {
      supportsConfigurationDoneRequest: true,
      supportsTerminateRequest: true,
      supportsSteppingGranularity: false,
      supportsEvaluateForHovers: false,
    });
    this.event('initialized');
  }

  async on_launch(req, args) {
    this.program = args.program;
    this.resetOnStop = args.resetOnStop !== false;
    this.bridge = this.api.findBridge(this.program);
    if (!this.bridge) {
      this.reply(req, undefined, false, 'The game is not running. Start a Minecraft 26.3 instance from the Luancher launcher first.');
      this.event('terminated');
      return;
    }
    this.name = this.api.scriptName(this.program, this.bridge);
    if (!this.name) {
      this.reply(req, undefined, false, 'Breakpoints work for scripts in the instance\'s scripts folder (' + path.join(this.bridge.dir, 'scripts') + ').');
      this.event('terminated');
      return;
    }
    this.reply(req, {});
  }

  async on_setBreakpoints(req, args) {
    const file = args.source && args.source.path;
    const lines = (args.breakpoints || []).map(b => b.line);
    const b = this.bridge || this.api.findBridge(file);
    const name = b && this.api.scriptName(file, b);
    let verified = false;
    if (b && name) {
      this.breakpoints.set(name, lines);
      try { await this.api.request(b, 'POST', '/debug/breakpoints', { name, lines }); verified = true; } catch { /* the game is busy */ }
    }
    this.reply(req, { breakpoints: lines.map(line => ({ verified, line })) });
  }

  async on_configurationDone(req) {
    this.reply(req, {});
    try {
      const r = await this.api.request(this.bridge, 'POST', '/execute', { name: this.name });
      if (r.ok === false) throw new Error(r.error || 'could not run');
      this.event('output', { category: 'console', output: 'Running ' + this.name + ' in the game. Breakpoints: ' + ((this.breakpoints.get(this.name) || []).join(', ') || 'none') + '\n' });
    } catch (e) {
      this.event('output', { category: 'stderr', output: 'Luancher: ' + e.message + '\n' });
      this.event('terminated');
      return;
    }
    this.timer = setInterval(() => this.poll(), 250);
  }

  async poll() {
    if (this.polling) return;
    this.polling = true;
    try {
      const st = await this.api.request(this.bridge, 'GET', '/debug/state');
      if (st.paused && st.id !== this.lastId) {
        this.lastId = st.id;
        this.paused = st;
        this.vars.clear();
        this.event('stopped', { reason: this.lastCmd === 'step' ? 'step' : 'breakpoint', threadId: THREAD, allThreadsStopped: true,
          description: 'Paused at line ' + st.line + ' of ' + st.script });
      } else if (!st.paused && this.paused) {
        this.paused = null;
        this.event('continued', { threadId: THREAD, allThreadsContinued: true });
      }
      // the script ended: the session ends too
      const status = await this.api.request(this.bridge, 'GET', '/status');
      if (!st.paused && Array.isArray(status.running) && !status.running.includes(this.name)) {
        if (++this.idle > 3) { this.event('output', { category: 'console', output: this.name + ' ended.\n' }); this.stop(false); }
      } else this.idle = 0;
    } catch {
      if (!this.api.findBridge(this.program)) { this.event('output', { category: 'console', output: 'The game closed.\n' }); this.stop(false); }
    } finally { this.polling = false; }
  }

  // ------------------------------------------------------------------ what VS Code shows while paused
  async on_threads(req) {
    this.reply(req, { threads: [{ id: THREAD, name: this.name || 'script' }] });
  }

  sourceFor(script) {
    const file = path.join(this.bridge.dir, 'scripts', ...String(script).split('/'));
    return { name: path.basename(file), path: file };
  }

  async on_stackTrace(req) {
    const p = this.paused;
    if (!p) { this.reply(req, { stackFrames: [], totalFrames: 0 }); return; }
    const frames = [{ id: 0, name: (p.stack && p.stack[0] || 'main').split(':')[0] || 'main', line: p.line, column: 1, source: this.sourceFor(p.script) }];
    (p.stack || []).slice(1).forEach((f, i) => {
      const cut = f.lastIndexOf(':');
      const line = cut > 0 ? parseInt(f.slice(cut + 1), 10) || 0 : 0;
      frames.push({ id: i + 1, name: cut > 0 ? f.slice(0, cut) : f, line, column: 1, source: line ? this.sourceFor(p.script) : undefined,
        presentationHint: line ? 'normal' : 'subtle' });
    });
    this.reply(req, { stackFrames: frames, totalFrames: frames.length });
  }

  async on_scopes(req) {
    const p = this.paused;
    const groups = new Map();
    for (const v of (p && p.variables) || []) {
      const scope = v.scope || 'local';
      if (!groups.has(scope)) groups.set(scope, []);
      groups.get(scope).push(v);
    }
    const scopes = [];
    let ref = 1;
    const names = { local: 'Locals', upvalue: 'Upvalues', global: 'Globals' };
    for (const [scope, list] of groups) {
      this.vars.set(ref, list);
      scopes.push({ name: names[scope] || scope, variablesReference: ref, expensive: scope === 'global', presentationHint: scope === 'local' ? 'locals' : undefined });
      ref++;
    }
    this.reply(req, { scopes });
  }

  async on_variables(req, args) {
    const list = this.vars.get(args.variablesReference) || [];
    this.reply(req, { variables: list.map(v => ({ name: v.name, value: String(v.value), type: v.type, variablesReference: 0 })) });
  }

  async on_evaluate(req) { this.reply(req, undefined, false, 'Evaluating is not supported while paused: use the Variables view'); }

  // ------------------------------------------------------------------ continue, step, stop
  async command(req, cmd) {
    this.lastCmd = cmd;
    try { await this.api.request(this.bridge, 'POST', '/debug/command', { command: cmd }); } catch { /* not paused any more */ }
    this.paused = null;
    this.reply(req, cmd === 'continue' ? { allThreadsContinued: true } : {});
  }
  on_continue(req) { return this.command(req, 'continue'); }
  on_next(req) { return this.command(req, 'step'); }
  on_stepIn(req) { return this.command(req, 'step'); }
  on_stepOut(req) { return this.command(req, 'continue'); }
  on_pause(req) { this.reply(req, undefined, false, 'Set a breakpoint to pause a script'); }

  async on_terminate(req) { this.reply(req, {}); await this.stop(true); }
  async on_disconnect(req) { await this.stop(true); this.reply(req, {}); }

  async stop(byUser) {
    if (this.stopped) return;
    this.stopped = true;
    clearInterval(this.timer);
    const b = this.bridge;
    if (b) {
      try { await this.api.request(b, 'POST', '/debug/clear'); } catch { /* game gone */ }
      if (byUser && this.resetOnStop) { try { await this.api.request(b, 'POST', '/reset'); } catch { /* game gone */ } }
    }
    this.event('terminated');
  }

  dispose() { clearInterval(this.timer); }
}

function register(context, api) {
  context.subscriptions.push(
    vscode.debug.registerDebugAdapterDescriptorFactory('luancher', {
      createDebugAdapterDescriptor: () => new vscode.DebugAdapterInlineImplementation(new LuancherDebugSession(api)),
    }),
    vscode.debug.registerDebugConfigurationProvider('luancher', {
      // F5 with no launch.json: debug the open file
      resolveDebugConfiguration(folder, config) {
        if (!config.type && !config.request && !config.name) {
          const ed = vscode.window.activeTextEditor;
          if (!ed) return undefined;
          config = { type: 'luancher', request: 'launch', name: 'Run in Minecraft', program: ed.document.fileName };
        }
        if (!config.program) {
          const ed = vscode.window.activeTextEditor;
          config.program = ed && ed.document.fileName;
        }
        return config;
      },
    }),
  );
}

module.exports = { register, LuancherDebugSession };
