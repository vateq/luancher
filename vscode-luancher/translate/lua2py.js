'use strict';
// Lua -> Python (PyCode) translation for the editor's language switch. It parses with luaparse and writes Python that
// reads like a person wrote it: f-strings for "..", keyword arguments for option tables, `for x in list`, 0-based
// indexes, functions passed to signals become named `def`s. It is a best effort: the result should be read over.
(function (root) {
  const luaparse = root.luaparse || (typeof require === 'function' ? require('luaparse') : null);
  const T = root.CodeTranslate = root.CodeTranslate || {};

  const PY_KEYWORDS = new Set(['None', 'True', 'False', 'class', 'def', 'del', 'except', 'finally', 'from', 'global', 'import',
    'is', 'lambda', 'nonlocal', 'pass', 'raise', 'try', 'with', 'yield', 'assert', 'async', 'await', 'as', 'elif', 'continue']);
  const pyName = n => (PY_KEYWORDS.has(n) ? n + '_' : n);
  const STRING_METHODS = new Set(['upper', 'lower', 'sub', 'rep', 'len', 'format', 'find', 'gsub', 'match', 'gmatch', 'byte',
    'reverse', 'split', 'trim', 'startswith', 'endswith', 'contains']);

  function luaStrValue(raw) {
    if (raw[0] === '[') {
      const m = raw.match(/^\[(=*)\[\r?\n?/);
      return raw.slice(m[0].length, raw.length - m[1].length - 2);
    }
    const s = raw.slice(1, -1);
    let out = '';
    const map = { n: '\n', t: '\t', r: '\r', a: '\x07', b: '\b', f: '\f', v: '\v', '\\': '\\', '"': '"', "'": "'", '\n': '\n' };
    for (let i = 0; i < s.length; i++) {
      const c = s[i];
      if (c !== '\\') { out += c; continue; }
      const d = s[++i];
      if (d in map) out += map[d];
      else if (/[0-9]/.test(d)) {
        let k = d;
        while (k.length < 3 && /[0-9]/.test(s[i + 1] || '')) k += s[++i];
        out += String.fromCharCode(+k);
      } else out += d;
    }
    return out;
  }

  function pyStr(s, q = '"') {
    let o = '';
    for (const c of s) {
      if (c === '\\') o += '\\\\';
      else if (c === q) o += '\\' + q;
      else if (c === '\n') o += '\\n';
      else if (c === '\t') o += '\\t';
      else if (c === '\r') o += '\\r';
      else if (c < ' ') o += '\\x' + c.charCodeAt(0).toString(16).padStart(2, '0');
      else o += c;
    }
    return q + o + q;
  }
  const norm = s => s.replace(/\s+/g, '');
  const snake = s => s.replace(/([a-z0-9])([A-Z])/g, '$1_$2').replace(/[^A-Za-z0-9_]/g, '_').toLowerCase();

  // python operator precedence (bigger binds tighter)
  const P = { lambda: 1, ifexp: 2, or: 3, and: 4, not: 5, cmp: 6, add: 11, mul: 12, unary: 13, pow: 14, atom: 16 };
  const BIN = {
    '+': ['+', P.add], '-': ['-', P.add], '*': ['*', P.mul], '/': ['/', P.mul], '%': ['%', P.mul], '^': ['**', P.pow],
    '==': ['==', P.cmp], '~=': ['!=', P.cmp], '<': ['<', P.cmp], '<=': ['<=', P.cmp], '>': ['>', P.cmp], '>=': ['>=', P.cmp],
  };

  class Lua2Py {
    constructor(src, opts = {}) {
      this.src = src;
      this.opts = opts;
      this.ast = luaparse.parse(src, { comments: true, locations: true, ranges: true, luaVersion: '5.1' });
      this.comments = (this.ast.comments || []).slice().sort((a, b) => a.range[0] - b.range[0]);
      this.ci = 0;
      this.lines = [];
      this.imports = new Set();
      this.names = new Set();
      this.idx = [];
      this.pre = null;
      this.ind = 0;
      this.lastSrc = 0;
      this.afterHeader = true;
      this.listLike = new Set();
      this.listBuckets = new Set();
      this.analyze();
    }

    text(n) { return this.src.slice(n.range[0], n.range[1]); }
    out(ind, s) { this.lines.push(s === '' ? '' : '    '.repeat(ind) + s); if (s !== '') this.afterHeader = /:$/.test(s) && /^(\s*)(def|class|if|elif|else|for|while|try|except|finally)\b/.test(this.lines[this.lines.length - 1]); }
    gap(line) {
      const last = this.lines[this.lines.length - 1];
      if (!this.afterHeader && this.lastSrc && line > this.lastSrc + 1 && last !== '' && this.lines.length) this.lines.push('');
    }
    unique(base) {
      let n = base, i = 2;
      while (this.names.has(n)) n = base + i++;
      this.names.add(n);
      return n;
    }

    // ------------------------------------------------------------ analysis: globals / nonlocals, list-like tables
    analyze() {
      const scopes = [{ names: new Set(), fn: 0 }];
      const fns = [{ id: 0, node: null }];
      let fid = 0;
      const self = this;
      const declare = (name, value) => {
        const scope = scopes[scopes.length - 1];
        scope.names.add(name);
        self.names.add(pyName(name)); // Generated callbacks must not hide a parameter or local.
        if (!scope.tables) scope.tables = new Map();
        if (value && value.type === 'TableConstructorExpression' && value.fields.length) {
          scope.tables.set(name, value.fields.every(f => f.type === 'TableValue') ? 'list' : 'dict');
        } else if (value && value.type === 'TableConstructorExpression') {
          scope.tables.set(name, 'empty');
        } else scope.tables.delete(name);
      };
      const resolve = n => { for (let i = scopes.length - 1; i >= 0; i--) if (scopes[i].names.has(n)) return scopes[i].fn; return -1; };
      const cur = () => fns[fns.length - 1];
      const assign = name => {
        const f = cur();
        if (!f.node) return;
        const r = resolve(name);
        if (r === f.id) return;
        if (r <= 0) f.node._globals.add(name); else f.node._nonlocals.add(name);
      };
      const listCall = /^(table\.insert|table\.remove|table\.concat|table\.sort|ipairs|unpack|table\.unpack)$/;
      const block = (body, pre) => {
        scopes.push({ names: new Set(), fn: cur().id });
        if (pre) pre();
        body.forEach(stmt);
        scopes.pop();
      };
      const fn = node => {
        node._globals = new Set(); node._nonlocals = new Set();
        fns.push({ id: ++fid, node });
        scopes.push({ names: new Set(), fn: fid });
        for (const p of node.parameters) if (p.type === 'Identifier') declare(p.name);
        node.body.forEach(stmt);
        scopes.pop();
        fns.pop();
      };
      const expr = n => {
        if (!n || typeof n !== 'object') return;
        if (Array.isArray(n)) { n.forEach(expr); return; }
        if (n.type === 'FunctionDeclaration') { fn(n); return; }
        if (n.type === 'CallExpression' || n.type === 'StringCallExpression' || n.type === 'TableCallExpression') {
          const path = self.path(n.base);
          if (path === 'assert' && resolve(path) === -1) n._luaAssert = true;
          const args = n.arguments ? (Array.isArray(n.arguments) ? n.arguments : [n.arguments]) : [n.argument];
          if (path && listCall.test(path) && args[0]) {
            self.listLike.add(self.text(args[0]));
            // A category map is often initialized with buckets[c] = {} and filled via buckets[item.category].
            if (path === 'table.insert' && args[0].type === 'IndexExpression')
              self.listBuckets.add(self.text(args[0].base));
          }
        }
        if (n.type === 'UnaryExpression' && n.operator === '#') self.listLike.add(self.text(n.argument));
        if (n.type === 'IndexExpression') {
          if (n.index.type === 'Identifier') {
            for (let i = scopes.length - 1; i >= 0; i--) {
              const scope = scopes[i];
              if (!scope.names.has(n.index.name)) continue;
              n._pairKey = scope.pairKey === n.index.name;
              break;
            }
          }
          if (n.base.type === 'Identifier') {
            for (let i = scopes.length - 1; i >= 0; i--) {
              const scope = scopes[i];
              if (!scope.names.has(n.base.name)) continue;
              n._tableKind = scope.tables && scope.tables.get(n.base.name);
              break;
            }
          }
          if (n._tableKind === 'list' || (n._tableKind !== 'dict' && (n.index.type === 'NumericLiteral' || /^#/.test(self.text(n.index))))) {
            self.listLike.add(self.text(n.base));
          }
        }
        for (const k of Object.keys(n)) if (k !== 'loc' && k !== 'range' && n[k] && typeof n[k] === 'object') expr(n[k]);
      };
      const stmt = s => {
        switch (s.type) {
          case 'LocalStatement':
            expr(s.init);
            s.variables.forEach((v, i) => declare(v.name, s.init[i]));
            break;
          case 'AssignmentStatement':
            expr(s.init);
            s.variables.forEach((v, i) => {
              if (v.type !== 'Identifier') { expr(v); return; }
              assign(v.name);
              // Block output declares locals before assigning their table literals.
              const scope = scopes[scopes.length - 1], value = s.init[i];
              if ((scope.names.has(v.name) || scopes.length === 1) && value && value.type === 'TableConstructorExpression')
                declare(v.name, value);
            });
            break;
          case 'FunctionDeclaration':
            if (s.identifier && s.identifier.type === 'Identifier') { if (s.isLocal) declare(s.identifier.name); else assign(s.identifier.name); }
            fn(s);
            break;
          case 'IfStatement': s.clauses.forEach(c => { expr(c.condition); block(c.body); }); break;
          case 'WhileStatement': expr(s.condition); block(s.body); break;
          case 'RepeatStatement': block(s.body); expr(s.condition); break;
          case 'DoStatement': block(s.body); break;
          case 'ForNumericStatement': expr([s.start, s.end, s.step]); block(s.body, () => declare(s.variable.name)); break;
          case 'ForGenericStatement':
            expr(s.iterators);
            block(s.body, () => {
              s.variables.forEach(v => declare(v.name));
              if (s.iterators[0].type === 'CallExpression' && self.path(s.iterators[0].base) === 'pairs')
                scopes[scopes.length - 1].pairKey = s.variables[0].name;
            });
            break;
          default: expr(s);
        }
      };
      this.ast.body.forEach(stmt);
    }

    path(n) {
      if (!n) return null;
      if (n.type === 'Identifier') return n.name;
      if (n.type === 'MemberExpression') { const b = this.path(n.base); return b ? b + '.' + n.identifier.name : null; }
      return null;
    }

    // ------------------------------------------------------------ comments
    flushComments(beforePos, ind) {
      while (this.ci < this.comments.length && this.comments[this.ci].range[0] < beforePos) {
        const c = this.comments[this.ci++];
        this.gap(c.loc.start.line);
        const body = c.raw.startsWith('--[') ? c.value.replace(/^\n/, '').replace(/\s+$/, '') : c.value;
        for (const l of body.split('\n')) this.out(ind, ('# ' + l.replace(/^ /, '')).replace(/\s+$/, ''));
        this.lastSrc = c.loc.end.line;
      }
    }
    inlineComment(st) {
      const c = this.comments[this.ci];
      if (c && c.loc.start.line === st.loc.end.line && !c.raw.startsWith('--[') && c.range[0] >= st.range[1]) {
        this.lines[this.lines.length - 1] += '  # ' + c.value.trim();
        this.ci++;
      }
    }

    // ------------------------------------------------------------ statements
    run() {
      this.block(this.ast.body, 0, this.src.length);
      this.flushComments(Infinity, 0);
      let code = this.lines.join('\n').replace(/\n{3,}/g, '\n\n').trim() + '\n';
      if (this.imports.size) code = [...this.imports].sort().map(m => 'import ' + m).join('\n') + '\n\n' + code;
      return code;
    }

    block(body, ind, endPos) {
      const startLen = this.lines.length;
      for (const st of body) {
        this.flushComments(st.range[0], ind);
        this.gap(st.loc.start.line);
        this.stmt(st, ind);
        this.lastSrc = st.loc.end.line;
      }
      this.flushComments(endPos, ind);
      if (this.lines.length === startLen || this.lines.slice(startLen).every(l => !l.trim() || /^\s*#/.test(l))) this.out(ind, 'pass');
    }

    // run fn(ind) so that functions it hoists land right before the line it writes
    withPre(ind, fn) {
      const saved = this.pre, savedInd = this.ind;
      this.pre = []; this.ind = ind;
      const r = fn();
      const pre = this.pre;
      this.pre = saved; this.ind = savedInd;
      return { pre, r };
    }
    simple(st, ind, make) {
      const { pre, r } = this.withPre(ind, make);
      for (const l of pre) this.lines.push(l);
      if (pre.length && this.lines[this.lines.length - 1] !== '') this.lines.push('');
      for (const l of [].concat(r)) this.out(ind, l);
      this.inlineComment(st);
    }

    stmt(st, ind) {
      switch (st.type) {
        case 'LocalStatement': return this.localStmt(st, ind);
        case 'AssignmentStatement': return this.assignStmt(st, ind);
        case 'CallStatement': {
          const call = st.expression;
          if (call._luaAssert && call.type === 'CallExpression' && call.arguments.length >= 1 && call.arguments.length <= 2) {
            return this.simple(st, ind, () => 'assert ' + call.arguments.map(a => this.expr(a).c).join(', '));
          }
          return this.simple(st, ind, () => this.expr(call).c);
        }
        case 'FunctionDeclaration': return this.funcStmt(st, ind);
        case 'ReturnStatement':
          return this.simple(st, ind, () => 'return' + (st.arguments.length ? ' ' + st.arguments.map(a => this.expr(a).c).join(', ') : ''));
        case 'BreakStatement': return this.simple(st, ind, () => 'break');
        case 'IfStatement': return this.ifClauses(st, 0, ind);
        case 'WhileStatement':
          this.simpleHeader(ind, () => `while ${this.cond(st.condition)}:`);
          this.lastSrc = st.loc.start.line;
          return this.block(st.body, ind + 1, st.range[1]);
        case 'RepeatStatement':
          this.out(ind, 'while True:');
          this.lastSrc = st.loc.start.line;
          this.block(st.body, ind + 1, st.condition.range[0]);
          this.simpleHeader(ind + 1, () => `if ${this.cond(st.condition)}:`);
          this.out(ind + 2, 'break');
          return;
        case 'DoStatement':
          return this.block(st.body, ind, st.range[1]);
        case 'ForNumericStatement': return this.forNum(st, ind);
        case 'ForGenericStatement': return this.forGen(st, ind);
        case 'GotoStatement': return this.out(ind, '# goto ' + st.label.name + ' (Python has no goto)');
        case 'LabelStatement': return this.out(ind, '# ::' + st.label.name + '::');
        default: return this.out(ind, '# (could not translate) ' + this.text(st).split('\n')[0]);
      }
    }
    ifClauses(st, from, ind) {
      for (let i = from; i < st.clauses.length; i++) {
        const c = st.clauses[i];
        const next = st.clauses[i + 1];
        if (c.type === 'ElseClause') this.out(ind, 'else:');
        else {
          const { pre, r } = this.withPre(ind + (c.type === 'ElseifClause' ? 1 : 0), () => this.cond(c.condition));
          if (c.type === 'ElseifClause' && pre.length) {
            // a function made for this condition cannot go before "elif": use else + if instead
            this.out(ind, 'else:');
            for (const l of pre) this.lines.push(l);
            this.out(ind + 1, `if ${r}:`);
            this.lastSrc = c.loc.start.line;
            this.block(c.body, ind + 2, next ? next.range[0] : st.range[1]);
            if (next) this.ifClauses(st, i + 1, ind + 1);
            return;
          }
          for (const l of pre) this.lines.push(l);
          this.out(ind, `${c.type === 'IfClause' ? 'if' : 'elif'} ${r}:`);
        }
        this.lastSrc = c.loc.start.line;
        this.block(c.body, ind + 1, next ? next.range[0] : st.range[1]);
      }
    }
    simpleHeader(ind, make) {
      const { pre, r } = this.withPre(ind, make);
      for (const l of pre) this.lines.push(l);
      this.out(ind, r);
    }
    // Lua rejects only false and nil. A hotbar slot of zero, an empty text
    // field and an empty collection must still enter the same branch in mPy.
    cond(n, min = 0) {
      const wrap = (text, p) => p < min ? '(' + text + ')' : text;
      if (n.type === 'LogicalExpression') {
        const p = n.operator === 'and' ? P.and : P.or;
        return wrap(this.cond(n.left, p) + ' ' + n.operator + ' ' + this.cond(n.right, p + 1), p);
      }
      if (n.type === 'UnaryExpression' && n.operator === 'not')
        return wrap('not ' + this.cond(n.argument, P.not), P.not);
      if (n.type === 'NumericLiteral' || n.type === 'StringLiteral') return 'True';
      if (n.type === 'NilLiteral') return 'False';
      const value = this.expr(n, { soft: true }).c;
      if (n.type === 'BooleanLiteral' || (n.type === 'BinaryExpression' && BIN[n.operator]?.[1] === P.cmp)) return value;
      if (n.type === 'Identifier') return wrap(value + ' is not None and ' + value + ' is not False', P.and);
      // Do not evaluate a property, index or method twice, even if it has side effects.
      return '(lambda v: v is not None and v is not False)(' + value + ')';
    }

    localStmt(st, ind) {
      const vars = st.variables.map(v => pyName(v.name));
      vars.forEach(v => this.names.add(v));
      const init = st.init;
      if (init.length === 1 && vars.length === 1) {
        const f = init[0];
        const req = this.requireOf(f);
        if (req) return this.simple(st, ind, () => (req === vars[0] ? `import ${req}` : `import ${req} as ${vars[0]}`));
        if (f.type === 'FunctionDeclaration' && !this.isLambda(f)) return this.def(vars[0], f, ind, false);
      }
      if (!init.length) return this.simple(st, ind, () => vars.map(v => `${v} = None`));
      return this.simple(st, ind, () => {
        const vals = init.map((v, i) => this.expr(v, { hint: st.variables[i] && st.variables[i].name, target: st.variables[i] ? st.variables[i].name : null }).c);
        while (vals.length < vars.length && !(init.length && /Call/.test(init[init.length - 1].type))) vals.push('None');
        return `${vars.join(', ')} = ${vals.join(', ')}`;
      });
    }
    requireOf(n) {
      if ((n.type === 'CallExpression' || n.type === 'StringCallExpression') && this.path(n.base) === 'require') {
        const a = n.arguments ? n.arguments[0] : n.argument;
        if (a && a.type === 'StringLiteral') return luaStrValue(a.raw).replace(/[^A-Za-z0-9_]/g, '_');
      }
      return null;
    }

    assignStmt(st, ind) {
      const t = st.variables, v = st.init;
      if (t.length === 1 && v.length === 1) {
        const f = v[0];
        const req = t[0].type === 'Identifier' ? this.requireOf(f) : null;
        if (req) return this.simple(st, ind, () => (req === pyName(t[0].name) ? `import ${req}` : `import ${req} as ${pyName(t[0].name)}`));
        if (f.type === 'FunctionDeclaration' && !this.isLambda(f) && t[0].type === 'Identifier') return this.def(pyName(t[0].name), f, ind, false);
        if (f.type === 'FunctionDeclaration' && !this.isLambda(f) && t[0].type === 'MemberExpression') {
          const name = this.unique(pyName(t[0].identifier.name));
          this.def(name, f, ind, false);
          return this.simple(st, ind, () => `${this.expr(t[0]).c} = ${name}`);
        }
        // Python lists cannot be assigned at len(list).
        if (t[0].type === 'IndexExpression' && ['Identifier', 'MemberExpression'].includes(t[0].base.type)
          && norm(this.text(t[0].index)) === '#' + norm(this.text(t[0].base)) + '+1') {
          return this.simple(st, ind, () => `${this.expr(t[0].base).c}.append(${this.expr(f).c})`);
        }
        // x = x + 1 -> x += 1
        if (f.type === 'BinaryExpression' && ['+', '-', '*', '/'].includes(f.operator) && this.text(f.left) === this.text(t[0])
          && t[0].type !== 'IndexExpression') {
          return this.simple(st, ind, () => `${this.expr(t[0]).c} ${f.operator}= ${this.operand(f.right, P.add + 1)}`);
        }
        if (f.type === 'BinaryExpression' && f.operator === '..' && this.text(f.left) === this.text(t[0]) && t[0].type !== 'IndexExpression') {
          return this.simple(st, ind, () => `${this.expr(t[0]).c} += ${this.concatValue(f.right)}`);
        }
      }
      return this.simple(st, ind, () => `${t.map(x => this.expr(x).c).join(', ')} = ${v.map((x, i) => this.expr(x, { hint: t[i] && t[i].type !== 'IndexExpression' ? this.text(t[i]).split(/[.:]/).pop() : null, target: t[i] ? this.text(t[i]) : null, bucket: t[i] && t[i].type === 'IndexExpression' && this.listBuckets.has(this.text(t[i].base)) }).c).join(', ')}`);
    }

    funcStmt(st, ind) {
      const id = st.identifier;
      if (!id) return this.def(this.unique('fn'), st, ind, false);
      if (id.type === 'Identifier') { this.names.add(pyName(id.name)); return this.def(pyName(id.name), st, ind, false); }
      // function M.f() / function Obj:m()
      const method = id.indexer === ':';
      const name = this.unique(pyName(id.identifier.name));
      this.def(name, st, ind, method);
      this.out(ind, `${this.expr(id.base).c}.${id.identifier.name} = ${name}`);
    }

    params(fn, method) {
      const ps = fn.parameters.map(p => (p.type === 'VarargLiteral' ? '*args' : pyName(p.name)));
      return (method ? ['self'] : []).concat(ps).join(', ');
    }
    def(name, fn, ind, method) {
      this.out(ind, `def ${name}(${this.params(fn, method)}):`);
      this.lastSrc = fn.loc.start.line;
      const savedIdx = this.idx;
      this.idx = [];
      if (fn._globals && fn._globals.size) this.out(ind + 1, 'global ' + [...fn._globals].map(pyName).join(', '));
      if (fn._nonlocals && fn._nonlocals.size) this.out(ind + 1, 'nonlocal ' + [...fn._nonlocals].map(pyName).join(', '));
      this.block(fn.body, ind + 1, fn.range[1]);
      this.idx = savedIdx;
      this.lastSrc = fn.loc.end.line;
    }
    isLambda(fn) {
      return fn.body.length === 1 && fn.body[0].type === 'ReturnStatement' && fn.body[0].arguments.length === 1
        && !fn.parameters.some(p => p.type === 'VarargLiteral');
    }

    forNum(st, ind) {
      const v = pyName(st.variable.name);
      this.simpleHeader(ind, () => {
        const a = this.expr(st.start).c;
        const step = st.step;
        const neg = step && ((step.type === 'UnaryExpression' && step.operator === '-') || (step.type === 'NumericLiteral' && step.value < 0));
        const end = this.plus(st.end, neg ? -1 : 1);
        const unit = step && step.type === 'NumericLiteral' && step.value === 1;
        const args = step && !unit ? [a, end, this.expr(step).c] : (a === '0' ? [end] : [a, end]);
        return `for ${v} in range(${args.join(', ')}):`;
      });
      this.lastSrc = st.loc.start.line;
      this.idx.push(st.variable.name);
      this.block(st.body, ind + 1, st.range[1]);
      this.idx.pop();
    }
    forGen(st, ind) {
      const vars = st.variables.map(x => pyName(x.name));
      const it = st.iterators[0];
      let pushed = null;
      this.simpleHeader(ind, () => {
        const p = st.iterators.length === 1 && it.type === 'CallExpression' ? this.path(it.base) : null;
        const arg = p && it.arguments[0] ? this.operand(it.arguments[0], p === 'pairs' ? P.atom : 0) : null;
        if (p === 'ipairs' && arg) {
          if (vars.length === 1 || vars[0] === '_') return vars.length === 1 ? `for ${vars[0]} in range(len(${arg})):` : `for ${vars[1]} in ${arg}:`;
          pushed = st.variables[0].name;
          return `for ${vars[0]}, ${vars[1]} in enumerate(${arg}, 1):`;
        }
        if (p === 'pairs' && arg) {
          if (vars.length === 1) return `for ${vars[0]} in ${arg}:`;
          if (vars[0] === '_') return `for ${vars[1]} in ${arg}.values():`;
          return `for ${vars[0]}, ${vars[1]} in ${arg}.items():`;
        }
        return `for ${vars.join(', ')} in ${st.iterators.map(x => this.expr(x).c).join(', ')}:`;
      });
      this.lastSrc = st.loc.start.line;
      if (pushed) this.idx.push(pushed);
      this.block(st.body, ind + 1, st.range[1]);
      if (pushed) this.idx.pop();
    }

    // ------------------------------------------------------------ expressions -> { c: code, p: precedence }
    operand(n, min, ctx) {
      const e = this.expr(n, ctx);
      return e.p < min ? `(${e.c})` : e.c;
    }
    num(v) { return Number.isInteger(v) ? String(v) : String(v); }
    plus(n, k) {
      if (n.type === 'NumericLiteral') return this.num(n.value + k);
      if (n.type === 'BinaryExpression' && (n.operator === '+' || n.operator === '-') && n.right.type === 'NumericLiteral') {
        const total = (n.operator === '+' ? n.right.value : -n.right.value) + k;
        const left = this.operand(n.left, P.add);
        if (total === 0) return left;
        return `${left} ${total > 0 ? '+' : '-'} ${Math.abs(total)}`;
      }
      return `${this.operand(n, P.add)} ${k > 0 ? '+' : '-'} ${Math.abs(k)}`;
    }
    strLit(value, ctx) { return pyStr(value, ctx && ctx.inF ? "'" : '"'); }

    expr(n, ctx = {}) {
      switch (n.type) {
        case 'NilLiteral': return { c: 'None', p: P.atom };
        case 'BooleanLiteral': return { c: n.value ? 'True' : 'False', p: P.atom };
        case 'NumericLiteral': return { c: n.raw, p: P.atom };
        case 'StringLiteral': return { c: this.strLit(luaStrValue(n.raw), ctx), p: P.atom };
        case 'VarargLiteral': return { c: ctx.spread ? '*args' : 'args', p: P.atom };
        case 'Identifier': return { c: pyName(n.name), p: P.atom };
        case 'MemberExpression': {
          const b = this.operand(n.base, P.atom, ctx);
          return { c: PY_KEYWORDS.has(n.identifier.name) ? `getattr(${b}, "${n.identifier.name}")` : `${b}.${n.identifier.name}`, p: P.atom };
        }
        case 'IndexExpression': {
          // reading a key that may be missing (x[k] or 0, x[k] == nil, if x[k]) is .get() in Python, which gives None instead of an error
          // Reading a missing Lua dictionary key into a local must yield None. Keep assignment targets writable.
          const lookup = ctx.target && (n._tableKind === 'dict' || n._tableKind === 'empty');
          const soft = (ctx.soft || lookup) && n.index.type !== 'NumericLiteral' && !this.listLike.has(this.text(n.base))
            && !(n.index.type === 'Identifier' && this.idx.includes(n.index.name));
          const sub = { ...ctx, soft: false };
          if (soft) return { c: `${this.operand(n.base, P.atom, sub)}.get(${this.expr(n.index, sub).c})`, p: P.atom };
          return { c: `${this.operand(n.base, P.atom, sub)}[${this.index(n.base, n.index, sub, n._pairKey ? 'dict' : n._tableKind)}]`, p: P.atom };
        }
        case 'CallExpression': case 'StringCallExpression': case 'TableCallExpression': return this.call(n, ctx);
        case 'FunctionDeclaration': return this.funcExpr(n, ctx);
        case 'TableConstructorExpression': return this.table(n, ctx);
        case 'UnaryExpression': {
          if (n.operator === '#') return { c: `len(${this.expr(n.argument, ctx).c})`, p: P.atom };
          if (n.operator === 'not') {
            const a = n.argument;
            if (a.type === 'BinaryExpression' && a.operator === '==') return this.expr({ ...a, operator: '~=' }, ctx);
            return { c: 'not ' + this.cond(a, P.not), p: P.not };
          }
          return { c: `-${this.operand(n.argument, P.unary, ctx)}`, p: P.unary };
        }
        case 'LogicalExpression': {
          // Lua keeps zero, an empty string and an empty table in "test and value or fallback".
          // A conditional evaluates only the selected branch. A possibly false or nil value still needs "or".
          if (n.operator === 'or' && n.left.type === 'LogicalExpression' && n.left.operator === 'and') {
            const value = n.left.right;
            if ((value.type === 'NumericLiteral' && value.value === 0)
              || (value.type === 'StringLiteral' && luaStrValue(value.raw) === '')
              || (value.type === 'TableConstructorExpression' && value.fields.length === 0)
              || (value.type === 'UnaryExpression' && value.operator !== 'not')
              || (value.type === 'BinaryExpression' && ['+', '-', '*', '/', '^', '%', '..'].includes(value.operator))) {
              const yes = this.operand(value, P.ifexp + 1, ctx);
              const test = this.cond(n.left.left, P.ifexp + 1);
              return { c: `${yes} if ${test} else ${this.operand(n.right, P.ifexp, ctx)}`, p: P.ifexp };
            }
          }
          // A field read may return 0 or "". Evaluate it once, without
          // mistaking either for a request to use the default.
          if (n.operator === 'or' && /^(Numeric|String|Boolean|Nil)Literal$/.test(n.right.type)) {
            const fallback = this.expr(n.right, ctx).c;
            if (n.left.type === 'Identifier')
              return { c: `${this.expr(n.left, ctx).c} if ${this.cond(n.left)} else ${fallback}`, p: P.ifexp };
            if (['CallExpression', 'MemberExpression', 'IndexExpression'].includes(n.left.type)) {
              const value = this.expr(n.left, { ...ctx, soft: true }).c;
              return { c: `(lambda v: v if v is not None and v is not False else ${fallback})(${value})`, p: P.atom };
            }
          }
          const p = n.operator === 'and' ? P.and : P.or;
          const sc = { ...ctx, soft: true };
          return { c: `${this.operand(n.left, p, sc)} ${n.operator} ${this.operand(n.right, p + 1, n.operator === 'and' ? sc : ctx)}`, p };
        }
        case 'BinaryExpression': {
          if (n.operator === '..') return this.concat(n, ctx);
          if ((n.operator === '==' || n.operator === '~=') && (n.right.type === 'NilLiteral' || n.left.type === 'NilLiteral')) {
            const other = n.right.type === 'NilLiteral' ? n.left : n.right;
            return { c: `${this.operand(other, P.cmp + 1, { ...ctx, soft: true })} ${n.operator === '==' ? 'is' : 'is not'} None`, p: P.cmp };
          }
          const [op, p] = BIN[n.operator];
          if (op === '**') return { c: `${this.operand(n.left, p + 1, ctx)} ** ${this.operand(n.right, p, ctx)}`, p };
          return { c: `${this.operand(n.left, p, ctx)} ${op} ${this.operand(n.right, p + 1, ctx)}`, p };
        }
        default: return { c: `None  # (could not translate) ${this.text(n)}`, p: P.atom };
      }
    }

    index(base, idx, ctx, kind) {
      // Numeric dictionary keys are literal keys. Only sequential tables change index base.
      if (kind === 'dict') return this.expr(idx, ctx).c;
      const b = this.text(base);
      if (idx.type === 'NumericLiteral' && Number.isInteger(idx.value)) return String(idx.value - 1);
      if (idx.type === 'UnaryExpression' && idx.operator === '#' && this.text(idx.argument) === b) return '-1';
      if (idx.type === 'BinaryExpression' && idx.operator === '-' && idx.right.type === 'NumericLiteral'
        && idx.left.type === 'UnaryExpression' && idx.left.operator === '#' && this.text(idx.left.argument) === b) return String(-(idx.right.value + 1));
      if (idx.type === 'BinaryExpression' && idx.operator === '+' && idx.right.type === 'NumericLiteral'
        && idx.left.type === 'UnaryExpression' && idx.left.operator === '#' && this.text(idx.left.argument) === b) return `len(${this.expr(base, ctx).c})${idx.right.value - 1 ? ' + ' + (idx.right.value - 1) : ''}`;
      const usesIdx = idx.type === 'Identifier' ? this.idx.includes(idx.name)
        : idx.type === 'BinaryExpression' && /[+-]/.test(idx.operator) && idx.left.type === 'Identifier' && this.idx.includes(idx.left.name);
      if (usesIdx || ((kind === 'list' || this.listLike.has(b)) && idx.type !== 'StringLiteral')) return this.plus(idx, -1);
      return this.expr(idx, ctx).c;
    }

    concatParts(n, out) {
      if (n.type === 'BinaryExpression' && n.operator === '..') { this.concatParts(n.left, out); this.concatParts(n.right, out); } else out.push(n);
      return out;
    }
    fParts(parts, ctx) {
      let s = '';
      for (let p of parts) {
        if (p.type === 'StringLiteral') { s += pyStr(luaStrValue(p.raw)).slice(1, -1).replace(/\{/g, '{{').replace(/\}/g, '}}'); continue; }
        if (p.type === 'NumericLiteral') { s += p.raw; continue; }
        if ((p.type === 'CallExpression') && this.path(p.base) === 'tostring' && p.arguments.length === 1) p = p.arguments[0];
        s += '{' + this.expr(p, { ...ctx, inF: true }).c + '}';
      }
      return s;
    }
    concat(n, ctx) {
      const parts = this.concatParts(n, []);
      if (!ctx.inF && parts.some(p => p.type === 'StringLiteral')) return { c: 'f"' + this.fParts(parts, ctx) + '"', p: P.atom };
      return { c: parts.map(p => (this.isStringy(p) ? this.operand(p, P.add + 1, ctx) : `str(${this.expr(p, ctx).c})`)).join(' + '), p: P.add };
    }
    concatValue(n) {
      const parts = this.concatParts(n, []);
      if (parts.length === 1 && this.isStringy(parts[0])) return this.expr(parts[0]).c;
      if (parts.some(p => p.type === 'StringLiteral')) return 'f"' + this.fParts(parts, {}) + '"';
      return parts.map(p => (this.isStringy(p) ? this.operand(p, P.add + 1) : `str(${this.expr(p).c})`)).join(' + ');
    }
    isStringy(n) {
      return n.type === 'StringLiteral' || (n.type === 'CallExpression' && /^(tostring|string\.format|string\.rep)$/.test(this.path(n.base) || ''));
    }

    args(n) { return n.arguments ? (Array.isArray(n.arguments) ? n.arguments : [n.arguments]) : [n.argument]; }

    call(n, ctx) {
      // assert used as an expression also returns the checked value in Lua.
      if (n._luaAssert && n.type === 'CallExpression') {
        return { c: `_G["assert"](${n.arguments.map(a => this.expr(a, ctx).c).join(', ')})`, p: P.atom };
      }
      const args = this.args(n);
      const base = n.base;
      const path = this.path(base);
      const A = (i, c = ctx) => (args[i] ? this.expr(args[i], c).c : 'None');
      const all = (from = 0) => args.slice(from).map((a, i) => this.argCode(a, ctx, path, from + i)).join(', ');
      const atom = c => ({ c, p: P.atom });

      // the generated "IIFE" shapes: (function(x) ... end)(y)
      if (base.type === 'FunctionDeclaration') return this.iife(base, args, ctx);

      // method calls a:m(...)
      if (base.type === 'MemberExpression' && base.indexer === ':') {
        const obj = this.operand(base.base, P.atom, ctx);
        const m = base.identifier.name;
        if (STRING_METHODS.has(m)) return this.stringMethod(obj, m, args, ctx);
        return atom(`${obj}.${m}(${all()})`);
      }
      switch (path) {
        case 'tostring': return args[0] && (this.isStringy(args[0]) || args[0].type === 'BinaryExpression' && args[0].operator === '..') ? this.expr(args[0], ctx) : atom(`str(${A(0)})`);
        case 'tonumber': return atom(`float(${A(0)})`);
        case 'print': return atom(`print(${all()})`);
        case 'math.max': return atom(`max(${all()})`);
        case 'math.min': return atom(`min(${all()})`);
        case 'math.abs': return atom(`abs(${A(0)})`);
        case 'math.round': return atom(`round(${A(0)})`);
        case 'math.random':
          this.imports.add('random');
          if (!args.length) return atom('random.random()');
          if (args.length === 1) return atom(`random.randint(1, ${A(0)})`);
          return atom(`random.randint(${A(0)}, ${A(1)})`);
        case 'os.time': case 'os.clock': this.imports.add('time'); return atom('time.time()');
        case 'string.format': {
          const rest = args.slice(1).map(a => this.expr(a, ctx).c);
          const f = this.operand(args[0], P.mul + 1, ctx);
          if (!rest.length) return atom(this.expr(args[0], ctx).c);
          return { c: `${f} % ${rest.length === 1 && args[1].type !== 'TableConstructorExpression' ? this.operand(args[1], P.mul + 1, ctx) : '(' + rest.join(', ') + ')'}`, p: P.mul };
        }
        case 'string.rep': return { c: `${this.operand(args[0], P.mul, ctx)} * ${this.operand(args[1], P.mul + 1, ctx)}`, p: P.mul };
        case 'string.len': return atom(`len(${A(0)})`);
        case 'table.insert':
          if (args.length === 2 || (args.length === 3 && norm(this.text(args[1])) === '#' + norm(this.text(args[0])) + '+1')) return atom(`${this.operand(args[0], P.atom, ctx)}.append(${A(args.length - 1)})`);
          return atom(`${this.operand(args[0], P.atom, ctx)}.insert(${this.plus(args[1], -1)}, ${A(2)})`);
        case 'table.remove':
          if (args.length === 1) return atom(`${this.operand(args[0], P.atom, ctx)}.pop()`);
          return atom(`${this.operand(args[0], P.atom, ctx)}.pop(${this.plus(args[1], -1)})`);
        case 'table.concat':
          // table.concat({a, b, c}) is how the blocks join text
          if (args.length === 1 && args[0].type === 'TableConstructorExpression' && args[0].fields.every(f => f.type === 'TableValue') && !ctx.inF) {
            const parts = args[0].fields.map(f => f.value);
            return { c: 'f"' + this.fParts(parts, ctx) + '"', p: P.atom };
          }
          return atom(`${args[1] ? this.operand(args[1], P.atom, ctx) : '""'}.join(${A(0)})`);
        case 'table.sort': if (args.length === 1) return atom(`${this.operand(args[0], P.atom, ctx)}.sort()`); break;
        case 'unpack': case 'table.unpack': if (ctx.spread) return atom(`*${A(0)}`); break;
        default:
          if (path && /^string\.(upper|lower|split|trim|startswith|endswith|contains|sub|find)$/.test(path) && args.length)
            return this.stringMethod(this.operand(args[0], P.atom, ctx), path.slice(7), args.slice(1), ctx);
      }
      // a single option table for a service call becomes keyword arguments
      const fn = this.operand(base, P.atom, ctx);
      if (args.length === 1 && args[0].type === 'TableConstructorExpression' && args[0].fields.length
        && args[0].fields.every(f => f.type === 'TableKeyString') && /^Services\./.test(path || '')) {
        const kw = args[0].fields.map(f => `${f.key.name}=${this.expr(f.value, { ...ctx, hint: f.key.name }).c}`);
        return atom(`${fn}(${kw.join(', ')})`);
      }
      return atom(`${fn}(${all()})`);
    }
    argCode(a, ctx, path, i) {
      const c = { ...ctx, spread: true };
      if (a.type === 'FunctionDeclaration') {
        const parts = (path || '').split('.');
        const sig = parts[parts.length - 1];
        let hint = 'fn';
        if (/^(Connect|Once)$/.test(sig) && parts.length > 1) hint = 'on_' + snake(parts[parts.length - 2]).replace(/^on_/, '');
        else if (sig === 'Spawn' || sig === 'spawn' || sig === 'delay') hint = 'run';
        else if (sig === 'CreateCommand' && i > 0) hint = 'on_command';
        else if (sig === 'HookPacket') hint = 'on_packet';
        else if (sig) hint = 'on_' + snake(sig);
        c.hint = hint;
      }
      return this.expr(a, c).c;
    }
    stringMethod(obj, m, args, ctx) {
      const A = i => (args[i] ? this.expr(args[i], ctx).c : 'None');
      const atom = c => ({ c, p: P.atom });
      switch (m) {
        case 'upper': case 'lower': return atom(`${obj}.${m}()`);
        case 'trim': return atom(`${obj}.strip()`);
        case 'split': {
          const sep = args.length && args[0].type !== 'NilLiteral' ? A(0) : '","';
          if (sep === '""') return atom(`string.split(${obj}, "")`);
          return atom(`${obj}.split(${sep}${args[1] ? ', ' + A(1) : ''})`);
        }
        case 'startswith': case 'endswith': return atom(`${obj}.${m}(${A(0)})`);
        case 'contains': return { c: `${A(0)} in ${obj}`, p: P.cmp };
        case 'len': return atom(`len(${obj})`);
        case 'rep': return { c: `${obj} * ${args[0] ? this.operand(args[0], P.mul + 1, ctx) : '1'}`, p: P.mul };
        case 'sub': {
          const from = args[0] ? (args[0].type === 'NumericLiteral' && args[0].value < 0 ? String(args[0].value) : this.plus(args[0], -1)) : '';
          const to = args[1] ? (args[1].type === 'UnaryExpression' && args[1].operator === '-' ? (args[1].argument.raw === '1' ? '' : this.expr(args[1]).c + ' + 1')
            : args[1].type === 'NumericLiteral' && args[1].value === -1 ? '' : this.expr(args[1], ctx).c) : '';
          return atom(`${obj}[${from === '0' ? '' : from}:${to}]`);
        }
        case 'format': return { c: `${obj} % (${args.map(a => this.expr(a, ctx).c).join(', ')})`, p: P.mul };
        default: return atom(`string.${m}(${[obj].concat(args.map(a => this.expr(a, ctx).c)).join(', ')})`);
      }
    }

    table(n, ctx) {
      const f = n.fields;
      if (!f.length) return { c: ctx.bucket || (ctx.target && this.listLike.has(ctx.target)) ? '[]' : '{}', p: P.atom };
      if (f.every(x => x.type === 'TableValue')) return { c: '[' + f.map(x => this.expr(x.value, { ...ctx, spread: true }).c).join(', ') + ']', p: P.atom };
      let i = 0;
      const items = f.map(x => {
        if (x.type === 'TableKeyString') return `${this.strLit(x.key.name, ctx)}: ${this.expr(x.value, { ...ctx, hint: x.key.name, bucket: false, target: ctx.target && ctx.target + '.' + x.key.name }).c}`;
        if (x.type === 'TableKey') return `${this.expr(x.key, ctx).c}: ${this.expr(x.value, ctx).c}`;
        return `${++i}: ${this.expr(x.value, ctx).c}`;
      });
      return { c: '{' + items.join(', ') + '}', p: P.atom };
    }

    funcExpr(fn, ctx) {
      if (this.isLambda(fn)) {
        const ps = this.params(fn, false);
        return { c: `lambda${ps ? ' ' + ps : ''}: ${this.expr(fn.body[0].arguments[0], ctx).c}`, p: P.lambda };
      }
      if (!this.pre) return { c: 'None  # (function could not be placed)', p: P.atom };
      const name = this.unique(ctx.hint ? snake(ctx.hint).replace(/^_+/, '') || 'fn' : 'fn');
      const savedLines = this.lines, savedLast = this.lastSrc, savedAfter = this.afterHeader;
      this.lines = [];
      this.afterHeader = true;
      const savedPre = this.pre;
      this.pre = null;
      this.def(name, fn, this.ind, false);
      this.pre = savedPre;
      const body = this.lines;
      this.lines = savedLines; this.lastSrc = savedLast; this.afterHeader = savedAfter;
      this.pre.push(...body, '');
      return { c: name, p: P.atom };
    }

    // (function(p) local a = X return E end)(args) -> (lambda p: (lambda a: E)(X))(args); anything bigger becomes a def
    iife(fn, args, ctx) {
      const body = fn.body;
      const ps = fn.parameters;
      let i = 0, guard = null;
      if (body[0] && body[0].type === 'IfStatement' && body[0].clauses.length === 1 && body[0].clauses[0].body.length === 1
        && body[0].clauses[0].body[0].type === 'ReturnStatement') {
        const c = body[0].clauses[0];
        const r = c.body[0].arguments;
        if (r.length === 1 && r[0].type === 'NilLiteral') { guard = c.condition; i = 1; }
      }
      const locals = [];
      while (body[i] && body[i].type === 'LocalStatement' && body[i].variables.length === 1 && body[i].init.length === 1) locals.push(body[i++]);
      const ret = body[i];
      const simple = ret && i === body.length - 1 && ret.type === 'ReturnStatement' && ret.arguments.length === 1 && !ps.some(p => p.type === 'VarargLiteral');
      if (simple) {
        let e = this.expr(ret.arguments[0], ctx).c;
        if (guard) e = `None if ${this.expr(guard, ctx).c} else ${e}`;
        for (let k = locals.length - 1; k >= 0; k--) e = `(lambda ${pyName(locals[k].variables[0].name)}: ${e})(${this.expr(locals[k].init[0], ctx).c})`;
        if (!ps.length) return { c: e.startsWith('(lambda') ? e : `(${e})`, p: P.atom };
        return { c: `(lambda ${ps.map(p => pyName(p.name)).join(', ')}: ${e})(${args.map(a => this.expr(a, ctx).c).join(', ')})`, p: P.atom };
      }
      const name = this.funcExpr(fn, { ...ctx, hint: 'helper' }).c;
      return { c: `${name}(${args.map(a => this.expr(a, ctx).c).join(', ')})`, p: P.atom };
    }
  }

  // strip what the block editor adds (its header and the saved blocks) before translating
  // the Lua of a block script without its header, and (dropLocals) without the "local a, b" line of the variables
  function cleanBlocksLua(src, dropLocals) {
    const blocks = /^-- .*: made with ScratchCode blocks/.test(src);
    // Only the final metadata comment belongs to the editor. Markers in strings or earlier comments are code.
    const marker = src.lastIndexOf('\n--[==[SCRATCHCODE');
    if (marker >= 0 && /^--\[==\[SCRATCHCODE\s*\{[\s\S]*\}\s*\]==\]\s*$/.test(src.slice(marker + 1))) {
      src = src.slice(0, marker + 1);
    }
    if (!blocks) return src;
    src = src.replace(/^-- .*: made with ScratchCode blocks.*\r?\n-- Edit the blocks there.*\r?\n(?:\r?\n)?/, '')
      .replace(/^-- variables: .*\r?\n/, '');
    if (dropLocals) src = src.replace(/^local [A-Za-z_][\w]*(, [A-Za-z_][\w]*)*\r?\n/, '');
    return src;
  }

  T.luaToPy = function (src, opts) { return new Lua2Py(cleanBlocksLua(src, true), opts).run(); };
  T.cleanBlocksLua = cleanBlocksLua;
  T.luaStrValue = luaStrValue;
  T.pyStr = pyStr;
  T.parseLua = src => luaparse.parse(src, { comments: true, locations: true, ranges: true, luaVersion: '5.1' });
})(typeof window !== 'undefined' ? window : globalThis);
