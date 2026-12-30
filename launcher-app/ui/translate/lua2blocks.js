'use strict';
// Lua -> ScratchCode blocks for the editor's language switch. It turns what it understands into real blocks (events,
// actions, game values, if / loops / variables / math / text / functions) and keeps everything else as "Lua code"
// blocks (one per line, or one expression), so nothing is lost and the script still runs the same.
(function (root) {
  const luaparse = root.luaparse || (typeof require === 'function' ? require('luaparse') : null);
  const T = root.CodeTranslate = root.CodeTranslate || {};

  // names Blockly's Lua generator renames when they are variables, so they stay Lua code instead
  const RESERVED = new Set(('and,break,do,else,elseif,end,false,for,function,goto,if,in,local,nil,not,or,repeat,return,then,true,until,while,'
    + '_,__inext,assert,bit,colors,colours,coroutine,debug,dofile,error,getfenv,getmetatable,ipairs,load,loadfile,loadstring,math,module,'
    + 'next,os,package,pairs,pcall,print,rawequal,rawget,rawset,require,select,setfenv,setmetatable,string,table,tonumber,tostring,type,'
    + 'unpack,xpcall,Services,Enum,game,script,wait,spawn,Vector3,Color3,hookfunction,hookmetamethod,getnamecallmethod').split(','));

  // A raw expression still refers to the original 'file', 'index', etc. Keep those
  // declarations in Lua instead of letting the block generator silently rename them.
  for (const name of T.luaReservedWords || []) RESERVED.add(name);

  const ME = { OnDamage: 1, OnDeath: 1, OnRespawn: 1, OnJump: 1, OnAttack: 1 };
  const STAT = ['GetHealth', 'GetMaxHealth', 'GetHunger', 'GetArmor', 'GetXP', 'GetFallDistance'];
  const AM_I = ['IsOnGround', 'IsInAir', 'IsInWater', 'IsInLava', 'IsFlying', 'CritPossible'];
  const TOGGLES = ['SetFly', 'Sneak', 'Sprint', 'SetNoFall', 'SetAutoSprint', 'SetCriticals'];
  const PROPS = { Name: 'Name', Health: 'Health', Distance: 'Distance', TypeName: 'TypeName', ArmorValue: 'ArmorValue' };
  const CMP = { '==': 'EQ', '~=': 'NEQ', '<': 'LT', '<=': 'LTE', '>': 'GT', '>=': 'GTE' };
  const ARITH = { '+': 'ADD', '-': 'MINUS', '*': 'MULTIPLY', '/': 'DIVIDE', '^': 'POWER' };
  // what each block gives (output check), so a block that does not fit an input stays Lua code instead of failing
  const OUT = {
    math_number: 'Number', text: 'String', logic_boolean: 'Boolean', logic_compare: 'Boolean', logic_operation: 'Boolean', logic_negate: 'Boolean',
    math_arithmetic: 'Number', math_single: 'Number', math_round: 'Number', math_modulo: 'Number', math_random_int: 'Number', math_random_float: 'Number',
    text_join: 'String', lists_create_with: 'Array', lists_length: 'Number',
    lc_command_words: 'Array', lc_chat_message: 'String', lc_event_player: 'Entity', lc_my_stat: 'Number', lc_my_pos: 'Number', lc_am_i: 'Boolean',
    lc_key_down: 'Boolean', lc_holding: 'Boolean', lc_held_name: 'String', lc_nearest: 'Entity', lc_looked_at: 'Entity', lc_players: 'Array',
    lc_exists: 'Boolean', lc_time: 'Number',
  };
  const fits = (check, out) => !check || !out || [].concat(check).includes(out);
  const norm = s => s.replace(/\s+/g, ' ').replace(/\( /g, '(').replace(/ \)/g, ')').trim();

  class Lua2Blocks {
    constructor(src) {
      this.src = src;
      this.ast = luaparse.parse(src, { comments: true, scope: true, locations: true, ranges: true, luaVersion: '5.1' });
      this.comments = (this.ast.comments || []).slice().sort((a, b) => a.range[0] - b.range[0]);
      this.ci = 0;
      this.vars = new Map();
      this.procs = new Map();
      this.raw = 0;
      this.real = 0;
      const B = T.BLOCKS;
      this.keys = B ? new Set(B.KEYS.map(k => k[1])) : null;
      this.colors = B ? B.COLORS : [];
      this.api = (B && B.apiIndex) || {};
      this.assigned = new Set();
      this.top = new Set(this.ast.body);
      this.globals = new Set(this.ast.globals.map(v => v.name));
      this.scoped = new Set();
      const names = new Set();
      for (const st of this.ast.body) {
        if (st.type !== 'LocalStatement') continue;
        for (const v of st.variables) {
          if (names.has(v.name)) this.scoped.add(v.name);
          names.add(v.name);
        }
      }
      this.caseOwner = new Map();
      this.collectAssigned(this.ast.body);
      this.aliases = this.findAliases(this.ast.body);
      this.ctx = [];
    }

    text(n) { return this.src.slice(n.range[0], n.range[1]); }
    path(n) {
      if (!n) return null;
      if (n.type === 'Identifier') return n.name;
      if (n.type === 'MemberExpression') { const b = this.path(n.base); return b ? b + (n.indexer === ':' ? ':' : '.') + n.identifier.name : null; }
      return null;
    }
    dot(n) { const p = this.path(n); return p ? p.replace(/:/g, '.') : null; }
    args(n) { return n.arguments ? (Array.isArray(n.arguments) ? n.arguments : [n.arguments]) : n.argument ? [n.argument] : []; }
    isCall(n) { return n && (n.type === 'CallExpression' || n.type === 'StringCallExpression' || n.type === 'TableCallExpression'); }

    collectAssigned(body) {
      // A variable in the header would hide a global of the same name, even before its declaration.
      const binding = v => { if (this.globals.has(v.name)) this.scoped.add(v.name); };
      const walk = n => {
        if (!n || typeof n !== 'object') return;
        if (Array.isArray(n)) { n.forEach(walk); return; }
        if (n.type === 'LocalStatement' || n.type === 'ForGenericStatement') n.variables.forEach(binding);
        if (n.type === 'ForNumericStatement') binding(n.variable);
        if (n.type === 'FunctionDeclaration') n.parameters.forEach(binding);
        if (n.type === 'LocalStatement' || n.type === 'AssignmentStatement') n.variables.forEach(v => v.type === 'Identifier' && this.assigned.add(v.name));
        if (n.type === 'ForNumericStatement') this.assigned.add(n.variable.name);
        if (n.type === 'ForGenericStatement') n.variables.forEach(v => this.assigned.add(v.name));
        if (n.type === 'FunctionDeclaration') n.parameters.forEach(v => v.type === 'Identifier' && this.assigned.add(v.name));
        for (const k of Object.keys(n)) if (k !== 'loc' && k !== 'range' && n[k] && typeof n[k] === 'object') walk(n[k]);
      };
      walk(body);
    }
    findAliases(body) {
      const out = new Map();
      for (const st of body) {
        if (st.type === 'LocalStatement' && st.variables.length === 1 && st.init.length === 1) {
          const p = this.path(st.init[0]);
          if (p && /^Services\.\w+$/.test(p)) out.set(st.variables[0].name, p);
        }
      }
      const sets = new Map();
      const walk = n => {
        if (!n || typeof n !== 'object') return;
        if (Array.isArray(n)) { n.forEach(walk); return; }
        if (n.type === 'LocalStatement' || n.type === 'AssignmentStatement') {
          n.variables.forEach(v => v.type === 'Identifier' && sets.set(v.name, (sets.get(v.name) || 0) + 1));
        }
        if (n.type === 'FunctionDeclaration') n.parameters.forEach(v => v.type === 'Identifier' && sets.set(v.name, (sets.get(v.name) || 0) + 2));
        if (n.type === 'ForNumericStatement') sets.set(n.variable.name, 2);
        if (n.type === 'ForGenericStatement') n.variables.forEach(v => sets.set(v.name, 2));
        for (const k of Object.keys(n)) if (k !== 'loc' && k !== 'range' && n[k] && typeof n[k] === 'object') walk(n[k]);
      };
      walk(body);
      for (const name of [...out.keys()]) if (sets.get(name) !== 1) out.delete(name);
      return out;
    }
    // "ps.X" -> "Services.PlayerService.X" for the aliases above
    apiPath(n) {
      const p = this.dot(n);
      if (!p) return null;
      const i = p.indexOf('.');
      if (i > 0 && this.aliases.has(p.slice(0, i))) return this.aliases.get(p.slice(0, i)) + p.slice(i);
      return p;
    }
    apiInfo(c) {
      const p = this.apiPath(c.base);
      const info = p && this.api[p];
      return info && info.kind !== 'event' ? info : null;
    }
    // a block for a service function (any of the 479), or null when the arguments do not fit
    svcBlock(info, c) {
      const a = this.args(c);
      const rest = info.params.length && info.params[info.params.length - 1].rest;
      if (a.length > info.params.length && !rest) return null;
      const inputs = {};
      for (let i = 0; i < info.params.length; i++) {
        const p = info.params[i];
        if (p.rest) {
          if (a.length > i) {
            if (a.length - i > 1) return null;
            inputs[p.name] = { block: this.expr(a[i]) };
          }
          break;
        }
        if (a[i]) inputs[p.name] = { block: this.expr(a[i]) };
        else if (!p.optional) return null;
      }
      return this.B(info.type, null, inputs);
    }
    isVar(name) {
      if (!this.assigned.has(name) || this.scoped.has(name) || RESERVED.has(name) || this.procs.has(name)) return false;
      // Blockly variable names ignore case: only the first of "h" and "H" can be a variable
      const low = name.toLowerCase();
      if (!this.caseOwner.has(low)) this.caseOwner.set(low, name);
      return this.caseOwner.get(low) === name;
    }
    varField(name) {
      if (!this.vars.has(name)) this.vars.set(name, 'v' + (this.vars.size + 1) + '_' + name.replace(/[^A-Za-z0-9_]/g, ''));
      return { id: this.vars.get(name) };
    }

    // ---------------------------------------------------------------- block helpers
    B(type, fields, inputs, extraState) {
      const b = { type };
      if (fields && Object.keys(fields).length) b.fields = fields;
      if (inputs && Object.keys(inputs).length) b.inputs = inputs;
      if (extraState) b.extraState = extraState;
      if (!/^lc_lua/.test(type)) this.real++;
      return b;
    }
    in(block) { return block ? { block } : undefined; }
    chain(blocks) {
      const list = blocks.filter(Boolean);
      for (let i = list.length - 2; i >= 0; i--) {
        let last = list[i];
        while (last.next) last = last.next.block;
        last.next = { block: list[i + 1] };
      }
      return list[0] || null;
    }
    rawLines(text) {
      const lines = text.replace(/\r/g, '').split('\n');
      const indent = Math.min(...lines.filter(l => l.trim()).map(l => l.match(/^\s*/)[0].length));
      this.raw++;
      return lines.filter(l => l.trim()).map(l => ({ type: 'lc_lua', fields: { CODE: l.slice(Number.isFinite(indent) ? indent : 0).replace(/\t/g, '  ') } }));
    }
    rawStmt(n) {
      // the statement's own full lines, so indentation inside it is kept
      const start = this.src.lastIndexOf('\n', n.range[0] - 1) + 1;
      const firstIndent = this.src.slice(start, n.range[0]);
      const pad = /^\s*$/.test(firstIndent) ? firstIndent : '';
      const text = pad + this.src.slice(n.range[0], n.range[1]);
      // comments inside it go along with it
      while (this.ci < this.comments.length && this.comments[this.ci].range[0] < n.range[1]) this.ci++;
      const trail = this.comments[this.ci];
      let extra = '';
      if (trail && trail.loc.start.line === n.loc.end.line) { extra = ' ' + trail.raw; this.ci++; }
      const blocks = this.rawLines(text + extra);
      return this.chain(blocks);
    }
    rawExpr(n) {
      let s = this.src.slice(n.range[0], n.range[1]);
      // drop comments inside the expression, then keep it on one line
      for (const c of this.comments) if (c.range[0] >= n.range[0] && c.range[1] <= n.range[1]) s = s.replace(c.raw, ' ');
      s = s.replace(/\s*\n\s*/g, ' ');
      this.raw++;
      return { type: 'lc_lua_expr', fields: { CODE: s } };
    }
    num(v) { return this.B('math_number', { NUM: v }); }
    textB(v) { return this.B('text', { TEXT: v }); }

    // ---------------------------------------------------------------- comments between statements
    comments_(beforePos) {
      const out = [];
      while (this.ci < this.comments.length && this.comments[this.ci].range[0] < beforePos) {
        const c = this.comments[this.ci++];
        if (/^--\[==\[SCRATCHCODE/.test(c.raw)) continue;
        out.push(...this.rawLines(c.raw));
        this.raw--;
      }
      return out;
    }

    // ---------------------------------------------------------------- statements
    references(n, names) {
      if (!n || typeof n !== 'object') return false;
      if (n.type === 'Identifier') return names.has(n.name);
      if (n.type === 'MemberExpression') return this.references(n.base, names);
      if (n.type === 'TableKeyString') return this.references(n.value, names);
      return Object.keys(n).some(k => k !== 'loc' && k !== 'range' && this.references(n[k], names));
    }
    run() {
      // Procedures are emitted above the main code. Keep captures of raw locals in source order,
      // including a second local function that calls one of those closures.
      const rawLocals = new Set();
      for (const st of this.ast.body) {
        if (st.type === 'LocalStatement' && (st.variables.some(v => !this.isVar(v.name))
          || (st.variables.length === 1 && st.init[0] && st.init[0].type === 'FunctionDeclaration'))) {
          st.variables.forEach(v => rawLocals.add(v.name));
        }
        if (st.type !== 'FunctionDeclaration' || !st.identifier || st.identifier.type !== 'Identifier') continue;
        const name = st.identifier.name;
        if (RESERVED.has(name) || !st.parameters.every(p => p.type === 'Identifier' && this.isVar(p.name))
          || (rawLocals.size && this.references(st.body, rawLocals))) {
          if (st.isLocal) rawLocals.add(name);
          continue;
        }
        const last = st.body[st.body.length - 1];
        this.procs.set(name, { params: st.parameters.map(p => p.name), returns: !!(last && last.type === 'ReturnStatement' && last.arguments.length === 1) });
      }
      const tops = [];
      let loose = [];
      const flush = () => { if (loose.length) { tops.push(this.chain(loose)); loose = []; } };
      for (const st of this.ast.body) {
        const cm = this.comments_(st.range[0]);
        if (st.type === 'LocalStatement' && (!st.init.length || st.variables.length > 1)
          && st.variables.every(v => this.isVar(v.name))) {
          // Procedures are emitted above the main code. Declare captured locals in the header
          // and keep the simultaneous assignment (including multiple return values) in place.
          st.variables.forEach(v => this.varField(v.name));
          loose.push(...cm);
          if (st.init.length) loose.push(this.rawStmt({ ...st, range: [st.variables[0].range[0], st.range[1]] }));
          continue;
        }
        const hat = this.hat(st) || this.procDef(st);
        if (hat) { loose.push(...cm); flush(); tops.push(hat); continue; }
        loose.push(...cm, ...[].concat(this.stmt(st, false)));
      }
      loose.push(...this.comments_(Infinity));
      flush();
      let y = 30;
      const blocks = tops.filter(Boolean).map(b => {
        b.x = 30; b.y = y;
        y += 60 + 34 * this.count(b);
        return b;
      });
      const state = { blocks: { languageVersion: 0, blocks } };
      if (this.vars.size) state.variables = [...this.vars].map(([name, id]) => ({ name, id }));
      return { state, raw: this.raw, real: this.real };
    }
    count(b) {
      let n = 1;
      if (b.inputs) for (const v of Object.values(b.inputs)) if (v.block) n += this.count(v.block) - (v.block.inputs || v.block.next ? 0 : 1);
      if (b.next) n += this.count(b.next.block);
      return n;
    }

    body(stmts, endPos) {
      const out = [];
      stmts.forEach((st, i) => {
        out.push(...this.comments_(st.range[0]));
        out.push(...[].concat(this.stmt(st, i === stmts.length - 1)));
      });
      out.push(...this.comments_(endPos));
      return this.chain(out);
    }

    fnArg(call, i) { const a = this.args(call)[i]; return a && a.type === 'FunctionDeclaration' ? a : null; }
    paramsFix(fn, want) {
      // a hat gives its values fixed names; other names get copied from them first
      const got = fn.parameters.map(p => (p.type === 'Identifier' ? p.name : '...'));
      // A fixed hat parameter must not capture an outer variable used inside the callback.
      const extra = new Set(want.filter(w => !got.includes(w)));
      if (extra.size && this.references(fn.body, extra)) return null;
      const pairs = got.map((g, i) => [g, want[i]]).filter(([g, w]) => w && g !== w);
      if (got.length > want.length || got.includes('...')) return null;
      return pairs.length ? this.rawLines(`local ${pairs.map(p => p[0]).join(', ')} = ${pairs.map(p => p[1]).join(', ')}`) : [];
    }
    hatBody(fn, want, skip = 0) {
      const fix = this.paramsFix(fn, want);
      if (fix === null) return undefined;
      this.ctx.push(want);
      const body = this.body(fn.body.slice(skip), fn.range[1]);
      this.ctx.pop();
      return this.chain([...fix, body]);
    }
    hat(st) {
      if (st.type !== 'CallStatement') return null;
      const call = st.expression;
      const p = this.dot(call.base);
      const a = this.args(call);
      const fn0 = this.fnArg(call, 0);
      const done = (type, fields, inputs, body) => (body === undefined ? null : this.B(type, fields, Object.assign({}, inputs, body ? { DO: { block: body } } : {})));
      if (p === 'Services.RunService.Spawn' && fn0 && a.length === 1) {
        const b = fn0.body;
        // every N seconds: while true do wait(N) ... end
        if (b.length === 1 && b[0].type === 'WhileStatement' && b[0].condition.type === 'BooleanLiteral' && b[0].condition.value
          && b[0].body[0] && b[0].body[0].type === 'CallStatement' && this.dot(b[0].body[0].expression.base) === 'wait' && this.args(b[0].body[0].expression).length === 1) {
          const secs = this.expr(this.args(b[0].body[0].expression)[0], 'Number');
          const inner = this.body(b[0].body.slice(1), b[0].range[1]);
          return this.B('lc_every', null, { SECONDS: { block: secs }, ...(inner ? { DO: { block: inner } } : {}) });
        }
        return done('lc_on_start', null, null, this.hatBody(fn0, []));
      }
      if (p === 'Services.RunService.Heartbeat.Connect' && fn0 && a.length === 1) {
        const b = fn0.body;
        const guard = b[0] && b[0].type === 'IfStatement' && norm(this.text(b[0])) === 'if not Services.PlayerService.InGame() then return end' ? 1 : 0;
        // The tick block adds an in-world guard. An unrestricted callback belongs to the Heartbeat event.
        if (guard && !fn0.parameters.length) return done('lc_on_tick', null, null, this.hatBody(fn0, [], guard));
      }
      if (p === 'Services.BindService.CreateBind' && a.length === 1 && a[0].type === 'TableConstructorExpression') {
        const f = {};
        for (const x of a[0].fields) { if (x.type !== 'TableKeyString') return null; f[x.key.name] = x.value; }
        const keys = Object.keys(f).sort().join(',');
        const key = f.bind && this.dot(f.bind);
        const mode = f.bindtype ? this.dot(f.bindtype) : 'Enum.BindType.Press';
        if (!key || !/^Enum\.KeyCode\.\w+$/.test(key) || !/^Enum\.BindType\.(Press|Hold|Toggle)$/.test(mode || '')) return null;
        const k = key.split('.').pop(), m = mode.split('.').pop();
        if (this.keys && !this.keys.has(k)) return null;
        const field = m === 'Press' ? 'bindstart' : 'whileactive';
        const want = ['bind', 'bindtype', field].filter(x => f[x]).sort().join(',');
        if (keys !== want || !f[field] || f[field].type !== 'FunctionDeclaration') return null;
        return done('lc_on_key', { KEY: k, MODE: m }, null, this.hatBody(f[field], []));
      }
      if (p === 'Services.ChatService.CreateCommand' && a.length === 2 && a[0].type === 'StringLiteral' && a[1].type === 'FunctionDeclaration') {
        return done('lc_on_command', { NAME: T.luaStrValue(a[0].raw) }, null, this.hatBody(a[1], ['args', 'raw']));
      }
      if (p === 'Services.ChatService.MessageReceived.Connect' && fn0) return done('lc_on_chat', null, null, this.hatBody(fn0, ['message', 'sender']));
      const pm = p && p.match(/^Services\.Players\.(PlayerAdded|PlayerRemoving)\.Connect$/);
      if (pm && fn0) return done('lc_on_player', { WHAT: pm[1] }, null, this.hatBody(fn0, ['player']));
      const me = p && p.match(/^Services\.PlayerService\.(On\w+)\.Connect$/);
      if (me && ME[me[1]] && fn0) return done('lc_on_me', { WHAT: me[1] }, null, this.hatBody(fn0, ['thing', 'event']));
      const ev = this.apiPath(call.base);
      const info = ev && /\.Connect$/.test(ev) && this.api[ev.replace(/\.Connect$/, '')];
      if (info && info.kind === 'event' && fn0 && a.length === 1) return done(info.type, null, null, this.hatBody(fn0, info.params));
      return null;
    }

    procDef(st) {
      if (st.type !== 'FunctionDeclaration' || !st.identifier || st.identifier.type !== 'Identifier') return null;
      const info = this.procs.get(st.identifier.name);
      if (!info) return null;
      const params = info.params.map(name => ({ name, id: this.varField(name).id }));
      const stmts = info.returns ? st.body.slice(0, -1) : st.body;
      this.ctx.push(info.params);
      const body = this.body(stmts, info.returns ? st.body[st.body.length - 1].range[0] : st.range[1]);
      const ret = info.returns ? this.expr(st.body[st.body.length - 1].arguments[0]) : null;
      this.ctx.pop();
      const inputs = {};
      if (body) inputs.STACK = { block: body };
      if (ret) inputs.RETURN = { block: ret };
      return this.B(info.returns ? 'procedures_defreturn' : 'procedures_defnoreturn', { NAME: st.identifier.name }, inputs, { params });
    }

    stmt(st, isLast) {
      try {
        const r = this.stmtInner(st, isLast);
        if (r) return r;
      } catch (e) { /* fall back to Lua code */ }
      return this.rawStmt(st);
    }
    stmtInner(st, isLast) {
      switch (st.type) {
        case 'LocalStatement': case 'AssignmentStatement': {
          if (st.variables.length !== 1 || st.init.length > 1) return null;
          const t = st.variables[0], v = st.init[0];
          // Only a script-level local can move to the header. Each call, branch and loop iteration
          // needs its own binding, even for a single declaration captured by a later callback.
          if (st.type === 'LocalStatement' && !this.top.has(st)) return null;
          if (t.type === 'Identifier' && this.isVar(t.name)) {
            if (!v) return this.B('variables_set', { VAR: this.varField(t.name) }, { VALUE: { block: this.B('logic_null') } });
            // x = x + n  ->  change x by n
            if (v.type === 'BinaryExpression' && (v.operator === '+' || v.operator === '-') && v.left.type === 'Identifier' && v.left.name === t.name) {
              const d = v.operator === '+' ? this.expr(v.right, 'Number') : this.B('math_single', { OP: 'NEG' }, { NUM: { block: this.expr(v.right, 'Number') } });
              return this.B('math_change', { VAR: this.varField(t.name) }, { DELTA: { block: d } });
            }
            if (v.type === 'BinaryExpression' && v.operator === '..' && v.left.type === 'Identifier' && v.left.name === t.name) {
              return this.B('text_append', { VAR: this.varField(t.name) }, { TEXT: { block: this.expr(v.right) } });
            }
            if (v.type === 'FunctionDeclaration') return null;
            return this.B('variables_set', { VAR: this.varField(t.name) }, { VALUE: { block: this.expr(v) } });
          }
          if (t.type === 'IndexExpression' && v && st.type === 'AssignmentStatement') {
            if (t.index.type === 'StringLiteral') return null;
            return this.B('lists_setIndex', { MODE: 'SET', WHERE: 'FROM_START' }, { LIST: { block: this.expr(t.base, 'Array') }, AT: { block: this.expr(t.index, 'Number') }, TO: { block: this.expr(v) } });
          }
          return null;
        }
        case 'CallStatement': return this.callStmt(st.expression);
        case 'IfStatement': {
          let elseIf = 0, hasElse = false;
          const inputs = {};
          st.clauses.forEach((c, i) => {
            const end = st.clauses[i + 1] ? st.clauses[i + 1].range[0] : st.range[1];
            if (c.type === 'ElseClause') { hasElse = true; const b = this.body(c.body, end); if (b) inputs.ELSE = { block: b }; return; }
            const k = c.type === 'IfClause' ? 0 : ++elseIf;
            inputs['IF' + k] = { block: this.expr(c.condition, 'Boolean') };
            const b = this.body(c.body, end);
            if (b) inputs['DO' + k] = { block: b };
          });
          return this.B('controls_if', null, inputs, elseIf || hasElse ? Object.assign({}, elseIf ? { elseIfCount: elseIf } : {}, hasElse ? { hasElse: true } : {}) : undefined);
        }
        case 'WhileStatement': {
          const forever = st.condition.type === 'BooleanLiteral' && st.condition.value;
          const last = st.body[st.body.length - 1];
          if (forever && isLast && last && last.type === 'CallStatement' && norm(this.text(last)) === 'wait()') {
            const b = this.body(st.body.slice(0, -1), last.range[0]);
            return this.B('lc_forever', null, b ? { DO: { block: b } } : null);
          }
          const b = this.body(st.body, st.range[1]);
          return this.B('controls_whileUntil', { MODE: 'WHILE' }, Object.assign({ BOOL: { block: this.expr(st.condition, 'Boolean') } }, b ? { DO: { block: b } } : {}));
        }
        case 'ForNumericStatement': {
          if (!this.isVar(st.variable.name)) return null;
          // Blockly's auto-direction counter would run backwards for an empty Lua range.
          const from = Number(this.text(st.start)), to = Number(this.text(st.end));
          const by = st.step ? Number(this.text(st.step)) : 1;
          const signed = !Number.isFinite(from + to + by) || by === 0 || (to - from) * by < 0;
          const b = this.body(st.body, st.range[1]);
          return this.B(signed ? 'lc_numeric_for' : 'controls_for', { VAR: this.varField(st.variable.name) }, Object.assign({
            FROM: { block: this.expr(st.start, 'Number') }, TO: { block: this.expr(st.end, 'Number') }, BY: { block: st.step ? this.expr(st.step, 'Number') : this.num(1) },
          }, b ? { DO: { block: b } } : {}));
        }
        case 'ForGenericStatement': {
          const it = st.iterators[0];
          if (st.iterators.length !== 1 || !this.isCall(it) || this.dot(it.base) !== 'ipairs' || st.variables.length !== 2 || st.variables[0].name !== '_') return null;
          const v = st.variables[1].name;
          if (!this.isVar(v)) return null;
          const b = this.body(st.body, st.range[1]);
          return this.B('controls_forEach', { VAR: this.varField(v) }, Object.assign({ LIST: { block: this.expr(this.args(it)[0], 'Array') } }, b ? { DO: { block: b } } : {}));
        }
        case 'BreakStatement': return this.B('controls_flow_statements', { FLOW: 'BREAK' });
        case 'DoStatement': {
          // do local t = X if t then Services.X.Y(t[, extra]) end end  (attack / look / highlight blocks)
          const b = st.body;
          if (b.length === 2 && b[0].type === 'LocalStatement' && b[0].variables.length === 1 && b[0].init.length === 1 && b[1].type === 'IfStatement'
            && b[1].clauses.length === 1 && b[1].clauses[0].body.length === 1 && b[1].clauses[0].body[0].type === 'CallStatement'
            && norm(this.text(b[1].clauses[0].condition)) === b[0].variables[0].name) {
            const call = b[1].clauses[0].body[0].expression;
            const args = this.args(call);
            if (args[0] && args[0].type === 'Identifier' && args[0].name === b[0].variables[0].name) {
              const fake = Object.assign({}, call, { arguments: [b[0].init[0]].concat(args.slice(1)) });
              delete fake.argument;
              return this.callStmt(fake);
            }
          }
          return null;
        }
        default: return null;
      }
    }

    callStmt(c) {
      const p = this.dot(c.base);
      const a = this.args(c);
      const S = (type, fields, inputs) => this.B(type, fields, inputs);
      const E = i => this.expr(this.unTostring(a[i]));
      const one = (type, name, check) => (a.length === 1 ? S(type, null, { [name]: { block: this.expr(this.unTostring(a[0]), check) } }) : null);
      switch (p) {
        case 'print': return a.length === 1 ? S('lc_print', null, { TEXT: { block: this.expr(a[0]) } }) : null;
        case 'Services.ChatService.Show': return one('lc_show', 'TEXT');
        case 'Services.ChatService.Send': {
          if (a.length !== 1) return null;
          const t = norm(this.text(a[0]));
          const m = t.match(/^"\/" \.\. tostring\((.*)\):gsub\("\^\/", ""\)$/);
          if (m && a[0].right) { const inner = a[0].right.base && a[0].right.base.base; if (inner) return S('lc_command', null, { CMD: { block: this.expr(this.unTostring(inner)) } }); }
          if (a[0].type === 'StringLiteral' && T.luaStrValue(a[0].raw).startsWith('/')) return S('lc_command', null, { CMD: { block: this.textB(T.luaStrValue(a[0].raw).slice(1)) } });
          return one('lc_say', 'TEXT');
        }
        case 'wait': return a.length <= 1 ? S('lc_wait', null, { SECONDS: { block: a.length ? this.expr(a[0], 'Number') : this.num(0.05) } }) : null;
        case 'Services.TitleService.Show': return a.length >= 1 && a.length <= 2 ? S('lc_title', null, { TITLE: { block: E(0) }, SUB: { block: a[1] ? E(1) : this.textB('') } }) : null;
        case 'Services.PlayerService.Jump': return a.length ? null : S('lc_jump');
        case 'Services.PlayerService.UseItem': return a.length ? null : S('lc_use_item');
        case 'Services.PlayerService.SetSpeed': return one('lc_speed', 'MULT', 'Number');
        case 'Services.InventoryService.SelectSlot': return one('lc_select_slot', 'SLOT', 'Number');
        case 'Services.CameraService.SetZoom': return one('lc_zoom', 'Z', 'Number');
        case 'Services.CameraService.ClearSilentLook': return a.length ? null : S('lc_stop_look');
        case 'Services.RenderService.ClearHighlights': return a.length ? null : S('lc_clear_highlights');
        case 'Services.PlayerService.Click': {
          if (a.length !== 1 || a[0].type !== 'StringLiteral') return null;
          const b = T.luaStrValue(a[0].raw);
          return ['Left', 'Right', 'Middle'].includes(b) ? S('lc_click', { BUTTON: b }) : null;
        }
        case 'Services.EntityService.Attack': return one('lc_attack', 'TARGET', 'Entity');
        case 'Services.CameraService.SilentLookAt': return a.length === 1 ? S('lc_look', { HOW: 'silent' }, { TARGET: { block: E(0) } }) : null;
        case 'Services.CameraService.LookAt': return a.length >= 1 ? S('lc_look', { HOW: 'camera' }, { TARGET: { block: E(0) } }) : null;
        case 'Services.RenderService.Highlight': {
          if (a.length !== 2) return null;
          const col = this.colors.find(([, code]) => norm(code) === norm(this.text(a[1])));
          if (!col && this.colors.length) return null;
          return S('lc_highlight', { COLOR: col ? col[1] : this.text(a[1]) }, { TARGET: { block: this.expr(a[0], 'Entity') } });
        }
        case 'table.insert':
          if (a.length === 2) return this.B('lists_setIndex', { MODE: 'INSERT', WHERE: 'LAST' }, { LIST: { block: this.expr(a[0], 'Array') }, TO: { block: this.expr(a[1]) } });
          return null;
      }
      const tm = p && p.match(/^Services\.PlayerService\.(\w+)$/);
      if (tm && TOGGLES.includes(tm[1]) && a.length === 1 && a[0].type === 'BooleanLiteral') return S('lc_toggle', { WHAT: tm[1], ON: String(a[0].value) });
      if (c.base.type === 'Identifier' && this.procs.has(c.base.name)) return this.procCall(c, false);
      const info = this.apiInfo(c);
      if (info) {
        const b = this.svcBlock(info, c);
        if (b && info.kind === 'value') return this.B('lc_call', null, { VALUE: { block: b } });
        return b;
      }
      return null;
    }
    procCall(c, value) {
      const info = this.procs.get(c.base.name);
      const a = this.args(c);
      if (a.length > info.params.length) return null;
      const inputs = {};
      a.forEach((x, i) => { inputs['ARG' + i] = { block: this.expr(x) }; });
      return this.B(value ? 'procedures_callreturn' : 'procedures_callnoreturn', null, inputs, { name: c.base.name, params: info.params });
    }
    unTostring(n) {
      if (n && n.type === 'CallExpression' && this.dot(n.base) === 'tostring' && n.arguments.length === 1) return n.arguments[0];
      return n;
    }

    // ---------------------------------------------------------------- expressions
    expr(n, check) {
      const before = this.real;
      try {
        const r = this.exprInner(n);
        if (r && fits(check, OUT[r.type])) return r;
      } catch (e) { /* Lua code */ }
      this.real = before;
      return this.rawExpr(n);
    }
    exprInner(n) {
      const E = x => this.expr(x);
      const t = norm(this.text(n));
      switch (n.type) {
        case 'NumericLiteral': return this.num(n.value);
        case 'StringLiteral': return this.textB(T.luaStrValue(n.raw));
        case 'BooleanLiteral': return this.B('logic_boolean', { BOOL: n.value ? 'TRUE' : 'FALSE' });
        case 'NilLiteral': return this.B('logic_null');
        case 'Identifier': {
          const ctx = this.ctx[this.ctx.length - 1] || [];
          if (n.name === 'player' && ctx.includes('player')) return this.B('lc_event_player');
          return this.isVar(n.name) ? this.B('variables_get', { VAR: this.varField(n.name) }) : null;
        }
        case 'UnaryExpression':
          if (n.operator === 'not') return this.B('logic_negate', null, { BOOL: { block: this.expr(n.argument, 'Boolean') } });
          if (n.operator === '#') return this.B('lists_length', null, { VALUE: { block: this.expr(n.argument, ['String', 'Array']) } });
          if (n.argument.type === 'NumericLiteral') return this.num(-n.argument.value);
          return this.B('math_single', { OP: 'NEG' }, { NUM: { block: this.expr(n.argument, 'Number') } });
        case 'LogicalExpression': {
          if (t === '(args or {})' || t === 'args or {}') return this.B('lc_command_words');
          if (n.operator === 'and' && n.left.type === 'Identifier' && n.right.type === 'MemberExpression') {
            const r = norm(this.text(n.right));
            const m = r.match(new RegExp('^' + n.left.name + '\\.(?:Position\\.)?(\\w+)$'));
            if (m && (PROPS[m[1]] || /^[XYZ]$/.test(m[1]))) return this.B('lc_entity_prop', { PROP: m[1] }, { TARGET: { block: E(n.left) } });
          }
          if (n.operator === 'or' && n.right.type === 'NumericLiteral' && n.right.value === 0 && this.isCall(n.left)) {
            const sm = (this.dot(n.left.base) || '').match(/^Services\.PlayerService\.(\w+)$/);
            if (sm && STAT.includes(sm[1])) return this.B('lc_my_stat', { WHAT: sm[1] });
          }
          return this.B('logic_operation', { OP: n.operator.toUpperCase() }, { A: { block: this.expr(n.left, 'Boolean') }, B: { block: this.expr(n.right, 'Boolean') } });
        }
        case 'BinaryExpression': {
          if (n.operator === '~=' && n.right.type === 'NilLiteral') return this.B('lc_exists', null, { THING: { block: E(n.left) } });
          if (n.operator === '==' && n.right.type === 'BooleanLiteral' && n.right.value) {
            const inner = this.amI(n.left);
            if (inner) return inner;
          }
          if (CMP[n.operator]) return this.B('logic_compare', { OP: CMP[n.operator] }, { A: { block: E(n.left) }, B: { block: E(n.right) } });
          if (n.operator === '/' && norm(this.text(n.left)) === 'Services.RunService.GetTick()' && n.right.type === 'NumericLiteral' && n.right.value === 20) return this.B('lc_time');
          if (ARITH[n.operator]) return this.B('math_arithmetic', { OP: ARITH[n.operator] }, { A: { block: this.expr(n.left, 'Number') }, B: { block: this.expr(n.right, 'Number') } });
          if (n.operator === '%') return this.B('math_modulo', null, { DIVIDEND: { block: this.expr(n.left, 'Number') }, DIVISOR: { block: this.expr(n.right, 'Number') } });
          if (n.operator === '..') {
            const parts = [];
            const flat = x => { if (x.type === 'BinaryExpression' && x.operator === '..') { flat(x.left); flat(x.right); } else parts.push(x); };
            flat(n);
            const inputs = {};
            parts.forEach((p, i) => { inputs['ADD' + i] = { block: E(this.unTostring(p)) }; });
            return this.B('text_join', null, inputs, { itemCount: parts.length });
          }
          return null;
        }
        case 'TableConstructorExpression':
          if (n.fields.every(f => f.type === 'TableValue')) {
            const inputs = {};
            n.fields.forEach((f, i) => { inputs['ADD' + i] = { block: E(f.value) }; });
            return this.B('lists_create_with', null, inputs, { itemCount: n.fields.length });
          }
          return null;
        case 'MemberExpression': {
          if (n.indexer !== '.') return null;
          const pm = t.match(/^Services\.PlayerService\.GetPosition\(\)\.([XYZ])$/);
          if (pm) return this.B('lc_my_pos', { AXIS: pm[1] });
          if (PROPS[n.identifier.name]) return this.B('lc_entity_prop', { PROP: n.identifier.name }, { TARGET: { block: E(n.base) } });
          if (/^[XYZ]$/.test(n.identifier.name) && n.base.type === 'MemberExpression' && n.base.identifier.name === 'Position') {
            return this.B('lc_entity_prop', { PROP: n.identifier.name }, { TARGET: { block: E(n.base.base) } });
          }
          return null;
        }
        case 'IndexExpression':
          if (n.index.type === 'StringLiteral') return null;
          return this.B('lists_getIndex', { MODE: 'GET', WHERE: 'FROM_START' }, { VALUE: { block: this.expr(n.base, 'Array') }, AT: { block: this.expr(n.index, 'Number') } }, { isStatement: false });
        case 'CallExpression': case 'StringCallExpression': case 'TableCallExpression': return this.callExpr(n, t);
        default: return null;
      }
    }
    amI(n) {
      const p = this.isCall(n) ? this.dot(n.base) : null;
      const m = p && p.match(/^Services\.PlayerService\.(\w+)$/);
      if (m && AM_I.includes(m[1]) && !this.args(n).length) return this.B('lc_am_i', { WHAT: m[1] });
      return null;
    }
    callExpr(n, t) {
      const E = x => this.expr(x);
      const p = this.dot(n.base);
      const a = this.args(n);
      // the shapes the block editor writes
      if (n.base.type === 'FunctionDeclaration') return this.iife(n, t);
      const sm = p && p.match(/^Services\.PlayerService\.(\w+)$/);
      if (sm && STAT.includes(sm[1]) && !a.length) return this.B('lc_my_stat', { WHAT: sm[1] });
      if (sm && AM_I.includes(sm[1]) && !a.length) return this.B('lc_am_i', { WHAT: sm[1] });
      if (p === 'Services.UserInputService.IsKeyDown' && a.length === 1) {
        const k = this.dot(a[0]);
        if (k && /^Enum\.KeyCode\.\w+$/.test(k) && (!this.keys || this.keys.has(k.split('.').pop()))) return this.B('lc_key_down', { KEY: k.split('.').pop() });
        return null;
      }
      if (p === 'Services.Players.GetNearestPlayer' && a.length === 1) return this.B('lc_nearest', { KIND: 'player' }, { RANGE: { block: this.expr(a[0], 'Number') } });
      if (p === 'Services.EntityService.GetTarget' && !a.length) return this.B('lc_looked_at');
      if (p === 'Services.Players.GetPlayers' && !a.length) return this.B('lc_players');
      if (p === 'math.random' && a.length === 2) return this.B('math_random_int', null, { FROM: { block: this.expr(a[0], 'Number') }, TO: { block: this.expr(a[1], 'Number') } });
      if (p === 'math.random' && !a.length) return this.B('math_random_float');
      if (p === 'math.floor' && a.length === 1) return this.B('math_round', { OP: 'ROUNDDOWN' }, { NUM: { block: this.expr(a[0], 'Number') } });
      if (p === 'math.ceil' && a.length === 1) return this.B('math_round', { OP: 'ROUNDUP' }, { NUM: { block: this.expr(a[0], 'Number') } });
      if (p === 'math.abs' && a.length === 1) return this.B('math_single', { OP: 'ABS' }, { NUM: { block: this.expr(a[0], 'Number') } });
      if (p === 'math.sqrt' && a.length === 1) return this.B('math_single', { OP: 'ROOT' }, { NUM: { block: this.expr(a[0], 'Number') } });
      if (t === 'tostring(message or "")') return this.B('lc_chat_message');
      if (p === 'tostring' && a.length === 1) return this.B('text_join', null, { ADD0: { block: E(a[0]) } }, { itemCount: 1 });
      if (n.base.type === 'Identifier' && this.procs.has(n.base.name) && this.procs.get(n.base.name).returns) return this.procCall(n, true);
      const info = this.apiInfo(n);
      if (info && info.kind === 'value') return this.svcBlock(info, n);
      return null;
    }
    // (Services.PlayerService.GetHealth() or 0), (... == true), and the function shapes of the block generator
    iife(n, t) {
      const fn = n.base;
      const a = this.args(n);
      if (fn.parameters.length === 1 && fn.parameters[0].name === 'e' && a.length === 1 && fn.body.length === 2) {
        const m = norm(this.text(fn)).match(/^function\(e\) if e == nil then return nil end return e\.(?:Position\.)?(\w+) end$/);
        if (m) return this.B('lc_entity_prop', { PROP: m[1] }, { TARGET: { block: this.expr(a[0]) } });
      }
      if (!fn.parameters.length && !a.length) {
        const s = norm(this.text(fn));
        const held = s.match(/^function\(\) local it = Services\.ItemService\.GetHeldItem\(\) return (.*) end$/);
        if (held) {
          const r = held[1];
          if (r === 'it == nil or it.Empty') return this.B('lc_holding', { WHAT: 'EMPTY' });
          if (r === 'it ~= nil and it.Food ~= nil') return this.B('lc_holding', { WHAT: 'FOOD' });
          if (r === 'it and not it.Empty and it.Name or ""') return this.B('lc_held_name');
          const w = r.match(/^it ~= nil and not it\.Empty and \(it\.Id or ""\):match\("([^"]+)"\) ~= nil$/);
          if (w) return this.B('lc_holding', { WHAT: w[1] });
        }
        const loop = fn.body[1];
        if (fn.body.length === 3 && loop && loop.type === 'ForGenericStatement') {
          const it = loop.iterators[0];
          const inner = it && this.isCall(it) && this.args(it)[0];
          if (inner && this.isCall(inner) && this.dot(inner.base) === 'Services.EntityService.GetLiving') {
            const range = this.args(inner)[0];
            const cond = norm(this.text(loop.body[0])).match(/^if (e\.TypeName ~= "Player"|e\.TypeName == "(\w+)") and/);
            if (cond) return this.B('lc_nearest', { KIND: cond[2] || 'mob' }, { RANGE: { block: this.expr(range, 'Number') } });
          }
        }
      }
      return null;
    }
  }

  // parenthesised "X or 0" and "X == true" come back from luaparse without the parentheses, so they are handled above
  T.luaToBlocks = function (src) {
    const r = new Lua2Blocks(T.cleanBlocksLua ? T.cleanBlocksLua(src, true) : src).run();
    return r;
  };
})(typeof window !== 'undefined' ? window : globalThis);
