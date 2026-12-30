'use strict';
// Python (PyCode) -> Lua translation for the editor's language switch. Unlike the game's PyCode runtime (which keeps
// every Python rule), this writes plain, readable Lua the way a person would: `local`, `ipairs`, `..`, `:Connect`,
// 1-based indexes, option tables for keyword arguments. It is a best effort: read the result over.
(function (root) {
  const T = root.CodeTranslate = root.CodeTranslate || {};

  // These calls return a page plus a continuation, even on the last page.
  const pageReads = new Set(['GetEntityIndex', 'GetLoadedChunks', 'GetOnlinePlayers', 'GetRecipeBook', 'GetAdvancements',
    'GetEquipmentIndex', 'GetActiveCooldowns', 'GetAttributeIndex', 'GetAttributeModifierIndex', 'GetEffectIndex', 'GetCommandChildren',
    'GetRegistries', 'GetRegistryEntries', 'GetRegistryTags', 'GetRegistryTagMembers']);
  const multiReturns = new Set([...pageReads, 'Trace', 'RequestCommandSuggestions', 'GetChunkSections', 'GetEntityCollisions', 'GetActionStatus']);
  // A trailing s is also common in the name of a record or scalar.
  const nonLists = new Set(['GetRecipeDetails', 'GetCommandSuggestions', 'GetAddress', 'GetClass', 'GetDetails',
    'GetBounds', 'GetComponents', 'GetSignals', 'GetVariants', 'GetMatrices', 'GetAttributes', 'GetEventStats',
    'GetMovementModes', 'GetStatus', 'GetImageStatus', 'GetTimes']);

  class PyError extends Error { constructor(line, msg) { super(`line ${line}: ${msg}`); this.line = line; } }

  // ------------------------------------------------------------------ tokenizer
  const OPS = ['**=', '//=', '>>=', '<<=', '...', '->', '**', '//', '==', '!=', '<=', '>=', '+=', '-=', '*=', '/=', '%=', '&=', '|=',
    '^=', ':=', '<<', '>>', '+', '-', '*', '/', '%', '@', '<', '>', '=', '(', ')', '[', ']', '{', '}', ',', ':', '.', ';', '|', '&', '^', '~'];

  function tokenize(src) {
    const toks = [], comments = [];
    const lines = src.replace(/\r\n?/g, '\n').split('\n');
    const indents = [0];
    let depth = 0, cont = false;
    let i = 0, ln = 0, line = lines[0] || '';
    const push = (t, v, extra) => toks.push(Object.assign({ t, v, line: ln + 1 }, extra || {}));
    while (ln < lines.length) {
      line = lines[ln];
      let pos = 0;
      if (depth === 0 && !cont) {
        const m = line.match(/^[ \t]*/)[0];
        const rest = line.slice(m.length);
        if (!rest || rest[0] === '#') {
          if (rest) comments.push({ line: ln + 1, text: rest.slice(1).replace(/^ /, ''), inline: false });
          ln++; continue;
        }
        const width = m.replace(/\t/g, '    ').length;
        if (width > indents[indents.length - 1]) { indents.push(width); push('indent', width); }
        while (width < indents[indents.length - 1]) { indents.pop(); push('dedent', width); }
        if (width !== indents[indents.length - 1]) throw new PyError(ln + 1, 'the indentation does not match any outer level');
        pos = m.length;
      }
      cont = false;
      let sawCode = false;
      while (pos < line.length) {
        const c = line[pos];
        if (c === ' ' || c === '\t') { pos++; continue; }
        if (c === '#') { comments.push({ line: ln + 1, text: line.slice(pos + 1).replace(/^ /, ''), inline: sawCode || depth > 0 }); break; }
        if (c === '\\' && pos === line.length - 1) { cont = true; pos++; break; }
        sawCode = true;
        // strings (with prefixes)
        const sm = line.slice(pos).match(/^([rRbBuUfF]{0,2})('''|"""|'|")/);
        if (sm && (sm[1] === '' || /^[rbuf]{1,2}$/i.test(sm[1])) && (sm[1] === '' || !/[A-Za-z0-9_]/.test(line[pos - 1] || ''))) {
          const prefix = sm[1].toLowerCase(), q = sm[2];
          let j = pos + sm[0].length, body = '';
          const startLine = ln + 1;
          if (q.length === 3) {
            let text = line.slice(j);
            let k = text.indexOf(q);
            while (k < 0) {
              body += text + '\n';
              ln++;
              if (ln >= lines.length) throw new PyError(startLine, 'this """ string is never closed');
              line = lines[ln]; text = line; j = 0;
              k = text.indexOf(q);
            }
            body += text.slice(0, k);
            pos = j + k + 3;
          } else {
            let k = j;
            while (k < line.length && line[k] !== q) { if (line[k] === '\\') k++; k++; }
            if (k >= line.length) throw new PyError(ln + 1, 'this string is never closed');
            body = line.slice(j, k);
            pos = k + 1;
          }
          const raw = prefix.includes('r');
          if (prefix.includes('f')) push('fstr', body, { raw, line: startLine });
          else push('str', raw ? body : unescape(body, ln + 1), { line: startLine });
          continue;
        }
        const nm = line.slice(pos).match(/^(0[xX][0-9a-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|(\d[\d_]*)?\.?\d[\d_]*([eE][+-]?\d+)?j?)/);
        if (nm && nm[0] && /[0-9]/.test(c === '.' ? line[pos + 1] || '' : c)) { push('num', nm[0].replace(/_/g, '')); pos += nm[0].length; continue; }
        const id = line.slice(pos).match(/^[A-Za-z_À-￿][A-Za-z0-9_À-￿]*/);
        if (id) { push('name', id[0]); pos += id[0].length; continue; }
        const op = OPS.find(o => line.startsWith(o, pos));
        if (!op) throw new PyError(ln + 1, `unexpected character '${c}'`);
        if ('([{'.includes(op)) depth++;
        if (')]}'.includes(op)) depth = Math.max(0, depth - 1);
        push('op', op);
        pos += op.length;
      }
      if (depth === 0 && !cont && toks.length && toks[toks.length - 1].t !== 'nl' && toks[toks.length - 1].t !== 'indent' && toks[toks.length - 1].t !== 'dedent') push('nl', '');
      ln++;
    }
    ln = lines.length - 1;
    if (toks.length && toks[toks.length - 1].t !== 'nl') push('nl', '');
    while (indents.length > 1) { indents.pop(); push('dedent', 0); }
    push('eof', '');
    return { toks, comments };
  }

  function unescape(s, line) {
    let o = '';
    const map = { n: '\n', t: '\t', r: '\r', '\\': '\\', "'": "'", '"': '"', a: '\x07', b: '\b', f: '\f', v: '\v', '0': '\0', '\n': '' };
    for (let i = 0; i < s.length; i++) {
      if (s[i] !== '\\') { o += s[i]; continue; }
      const d = s[++i];
      if (d === 'x') { o += String.fromCharCode(parseInt(s.substr(i + 1, 2), 16)); i += 2; } else if (d === 'u') { o += String.fromCharCode(parseInt(s.substr(i + 1, 4), 16)); i += 4; } else if (d in map) o += map[d];
      else o += '\\' + d;
    }
    return o;
  }

  // ------------------------------------------------------------------ parser -> python AST
  class Parser {
    constructor(toks) { this.toks = toks; this.i = 0; }
    get tok() { return this.toks[this.i]; }
    peek(k = 1) { return this.toks[this.i + k]; }
    next() { const t = this.toks[this.i++]; if (t.t !== 'nl' && t.t !== 'indent' && t.t !== 'dedent' && t.t !== 'eof') this.lastCode = t.line; return t; }
    is(t, v) { const x = this.tok; return x.t === t && (v === undefined || x.v === v); }
    isOp(v) { return this.is('op', v); }
    isKw(v) { return this.is('name', v); }
    accept(t, v) { if (this.is(t, v)) return this.next(); return null; }
    expect(t, v) {
      if (this.is(t, v)) return this.next();
      const x = this.tok;
      const what = x.t === 'nl' ? 'end of line' : x.t === 'eof' ? 'end of file' : x.t === 'indent' ? 'an indented line' : `'${x.v}'`;
      throw new PyError(x.line, `expected ${v ? "'" + v + "'" : t} but found ${what}`);
    }
    get lastLine() { return this.lastCode || this.toks[Math.max(0, this.i - 1)].line; }

    file() {
      const body = [];
      while (!this.is('eof')) { if (this.accept('nl')) continue; body.push(...this.statement()); }
      return body;
    }
    suite() {
      if (!this.is('nl')) { const s = this.simpleStatements(); return s; }
      this.expect('nl');
      this.expect('indent');
      const body = [];
      while (!this.is('dedent') && !this.is('eof')) { if (this.accept('nl')) continue; body.push(...this.statement()); }
      this.accept('dedent');
      return body;
    }
    statement() {
      const line = this.tok.line;
      const k = this.tok.t === 'name' ? this.tok.v : '';
      const mark = s => { s.line = line; s.end = this.lastLine; return [s]; };
      if (this.isOp('@')) {
        const decos = [];
        while (this.accept('op', '@')) { decos.push(this.test()); this.expect('nl'); }
        const [d] = this.statement();
        if (d.type !== 'FunctionDef' && d.type !== 'ClassDef') throw new PyError(line, 'a decorator must be followed by def or class');
        d.decorators = decos;
        d.line = line;
        return [d];
      }
      switch (k) {
        case 'if': {
          this.next();
          const test = this.namedTest(); this.expect('op', ':');
          const body = this.suite();
          const node = { type: 'If', test, body, orelse: [] };
          let curr = node;
          while (this.isKw('elif')) {
            const l = this.next().line;
            const t = this.namedTest(); this.expect('op', ':');
            const n = { type: 'If', test: t, body: this.suite(), orelse: [], line: l, elif: true };
            curr.orelse = [n]; curr = n;
          }
          if (this.isKw('else')) { this.next(); this.expect('op', ':'); curr.orelse = this.suite(); curr.elseLine = this.lastLine; }
          return mark(node);
        }
        case 'while': {
          this.next();
          const test = this.namedTest(); this.expect('op', ':');
          const body = this.suite();
          let orelse = [];
          if (this.isKw('else')) { this.next(); this.expect('op', ':'); orelse = this.suite(); }
          return mark({ type: 'While', test, body, orelse });
        }
        case 'for': {
          this.next();
          const target = this.targetList();
          this.expect('name', 'in');
          const iter = this.testList();
          this.expect('op', ':');
          const body = this.suite();
          if (this.isKw('else')) { this.next(); this.expect('op', ':'); this.suite(); }
          return mark({ type: 'For', target, iter, body });
        }
        case 'def': return mark(this.funcDef());
        case 'class': {
          this.next();
          const name = this.expect('name').v;
          let bases = [];
          if (this.accept('op', '(')) { if (!this.isOp(')')) bases = this.callArgs().args; this.expect('op', ')'); }
          this.expect('op', ':');
          return mark({ type: 'ClassDef', name, bases, body: this.suite(), decorators: [] });
        }
        case 'try': {
          this.next(); this.expect('op', ':');
          const body = this.suite();
          const handlers = [];
          let orelse = [], finalbody = [];
          while (this.isKw('except')) {
            const l = this.next().line;
            let type = null, name = null;
            if (!this.isOp(':')) { type = this.test(); if (this.accept('name', 'as')) name = this.expect('name').v; }
            this.expect('op', ':');
            handlers.push({ type, name, body: this.suite(), line: l });
          }
          if (this.isKw('else')) { this.next(); this.expect('op', ':'); orelse = this.suite(); }
          if (this.isKw('finally')) { this.next(); this.expect('op', ':'); finalbody = this.suite(); }
          if (!handlers.length && !finalbody.length) throw new PyError(line, "try needs an 'except' or 'finally'");
          return mark({ type: 'Try', body, handlers, orelse, finalbody });
        }
        case 'with': throw new PyError(line, "'with' is not supported");
        case 'async': throw new PyError(line, "'async' is not supported");
      }
      return this.simpleStatements();
    }
    funcDef() {
      this.expect('name', 'def');
      const name = this.expect('name').v;
      this.expect('op', '(');
      const args = this.paramList(')');
      this.expect('op', ')');
      if (this.accept('op', '->')) this.test();
      this.expect('op', ':');
      return { type: 'FunctionDef', name, args, body: this.suite(), decorators: [] };
    }
    paramList(close) {
      const a = { names: [], defaults: [], vararg: null, kwarg: null };
      while (!this.isOp(close)) {
        if (this.accept('op', '*')) { if (this.is('name')) a.vararg = this.next().v; }
        else if (this.accept('op', '**')) a.kwarg = this.expect('name').v;
        else if (this.accept('op', '/')) { /* positional-only marker */ } else {
          const n = this.expect('name').v;
          if (close === ')' && this.accept('op', ':')) this.test();
          a.names.push(n);
          a.defaults.push(this.accept('op', '=') ? this.test() : null);
        }
        if (!this.accept('op', ',')) break;
      }
      return a;
    }
    simpleStatements() {
      const out = [];
      do {
        if (this.is('nl')) break;
        const line = this.tok.line;
        const s = this.smallStatement();
        s.line = line; s.end = this.lastLine;
        out.push(s);
      } while (this.accept('op', ';'));
      if (!this.is('eof')) this.expect('nl');
      return out;
    }
    smallStatement() {
      const k = this.tok.t === 'name' ? this.tok.v : '';
      switch (k) {
        case 'pass': this.next(); return { type: 'Pass' };
        case 'break': this.next(); return { type: 'Break' };
        case 'continue': this.next(); return { type: 'Continue' };
        case 'return': this.next(); return { type: 'Return', value: this.is('nl') || this.isOp(';') ? null : this.testList() };
        case 'global': case 'nonlocal': {
          this.next();
          const names = [this.expect('name').v];
          while (this.accept('op', ',')) names.push(this.expect('name').v);
          return { type: k === 'global' ? 'Global' : 'Nonlocal', names };
        }
        case 'import': {
          this.next();
          const names = [];
          do {
            let n = this.expect('name').v;
            while (this.accept('op', '.')) n += '.' + this.expect('name').v;
            names.push({ name: n, asname: this.accept('name', 'as') ? this.expect('name').v : null });
          } while (this.accept('op', ','));
          return { type: 'Import', names };
        }
        case 'from': {
          this.next();
          let mod = '';
          while (this.isOp('.')) mod += this.next().v;
          if (this.is('name') && !this.isKw('import')) { mod += this.next().v; while (this.accept('op', '.')) mod += '.' + this.expect('name').v; }
          this.expect('name', 'import');
          const names = [];
          if (this.accept('op', '*')) names.push({ name: '*' });
          else {
            const paren = this.accept('op', '(');
            do {
              if (paren && this.isOp(')')) break;
              const n = this.expect('name').v;
              names.push({ name: n, asname: this.accept('name', 'as') ? this.expect('name').v : null });
            } while (this.accept('op', ','));
            if (paren) this.expect('op', ')');
          }
          return { type: 'ImportFrom', module: mod, names };
        }
        case 'raise': {
          this.next();
          if (this.is('nl') || this.isOp(';')) return { type: 'Raise', exc: null };
          const exc = this.test();
          if (this.accept('name', 'from')) this.test();
          return { type: 'Raise', exc };
        }
        case 'assert': {
          this.next();
          const test = this.test();
          return { type: 'Assert', test, msg: this.accept('op', ',') ? this.test() : null };
        }
        case 'del': { this.next(); return { type: 'Delete', targets: this.exprListItems() }; }
      }
      const first = this.testListStar();
      if (this.isOp('=')) {
        const targets = [first];
        let value;
        while (this.accept('op', '=')) { value = this.testListStar(); targets.push(value); }
        targets.pop();
        return { type: 'Assign', targets, value };
      }
      const aug = this.tok.t === 'op' && /^(\+|-|\*|\/|\/\/|%|\*\*|&|\||\^|<<|>>)=$/.test(this.tok.v) ? this.next().v : null;
      if (aug) return { type: 'AugAssign', target: first, op: aug.slice(0, -1), value: this.testList() };
      if (this.accept('op', ':')) {
        this.test();
        if (this.accept('op', '=')) return { type: 'Assign', targets: [first], value: this.testList() };
        return { type: 'Pass' };
      }
      return { type: 'Expr', value: first };
    }

    // ---- expressions
    exprListItems() {
      const items = [this.bitOr()];
      while (this.accept('op', ',')) { if (this.is('nl')) break; items.push(this.bitOr()); }
      return items;
    }
    targetList() {
      const items = [this.targetItem()];
      let tuple = false;
      while (this.accept('op', ',')) { tuple = true; if (this.isKw('in') || this.isOp('=')) break; items.push(this.targetItem()); }
      return tuple ? { type: 'Tuple', elts: items } : items[0];
    }
    targetItem() { if (this.accept('op', '*')) return { type: 'Starred', value: this.bitOr() }; return this.bitOr(); }
    testList() {
      const first = this.test();
      if (!this.isOp(',')) return first;
      const elts = [first];
      while (this.accept('op', ',')) { if (this.endOfList()) break; elts.push(this.test()); }
      return { type: 'Tuple', elts };
    }
    testListStar() {
      const one = () => (this.accept('op', '*') ? { type: 'Starred', value: this.bitOr() } : this.test());
      const first = one();
      if (!this.isOp(',')) return first;
      const elts = [first];
      while (this.accept('op', ',')) { if (this.endOfList() || this.isOp('=')) break; elts.push(one()); }
      return { type: 'Tuple', elts };
    }
    endOfList() { return this.is('nl') || this.is('eof') || this.isOp(')') || this.isOp(']') || this.isOp('}') || this.isOp(':') || this.isOp(';'); }
    namedTest() {
      if (this.is('name') && this.peek().t === 'op' && this.peek().v === ':=') throw new PyError(this.tok.line, "the walrus operator ':=' is not supported");
      return this.test();
    }
    test() {
      if (this.isKw('lambda')) {
        this.next();
        const args = this.paramList(':');
        this.expect('op', ':');
        return { type: 'Lambda', args, body: this.test() };
      }
      const e = this.orTest();
      if (this.isKw('if')) {
        this.next();
        const cond = this.orTest();
        this.expect('name', 'else');
        return { type: 'IfExp', test: cond, body: e, orelse: this.test() };
      }
      return e;
    }
    orTest() {
      let e = this.andTest();
      while (this.isKw('or')) { this.next(); e = { type: 'BoolOp', op: 'or', values: [e, this.andTest()] }; }
      return e;
    }
    andTest() {
      let e = this.notTest();
      while (this.isKw('and')) { this.next(); e = { type: 'BoolOp', op: 'and', values: [e, this.notTest()] }; }
      return e;
    }
    notTest() {
      if (this.isKw('not')) { this.next(); return { type: 'UnaryOp', op: 'not', operand: this.notTest() }; }
      return this.comparison();
    }
    comparison() {
      const left = this.bitOr();
      const ops = [], comps = [];
      for (;;) {
        let op = null;
        if (this.tok.t === 'op' && ['<', '>', '==', '>=', '<=', '!='].includes(this.tok.v)) op = this.next().v;
        else if (this.isKw('in')) { this.next(); op = 'in'; } else if (this.isKw('not') && this.peek().t === 'name' && this.peek().v === 'in') { this.next(); this.next(); op = 'not in'; } else if (this.isKw('is')) { this.next(); op = this.accept('name', 'not') ? 'is not' : 'is'; }
        if (!op) break;
        ops.push(op); comps.push(this.bitOr());
      }
      return ops.length ? { type: 'Compare', left, ops, comparators: comps } : left;
    }
    bitOr() {
      let e = this.arith();
      while (this.tok.t === 'op' && ['|', '&', '^', '<<', '>>'].includes(this.tok.v)) {
        const op = this.next().v;
        e = { type: 'BinOp', op, left: e, right: this.arith() };
      }
      return e;
    }
    arith() {
      let e = this.term();
      while (this.isOp('+') || this.isOp('-')) { const op = this.next().v; e = { type: 'BinOp', op, left: e, right: this.term() }; }
      return e;
    }
    term() {
      let e = this.factor();
      while (this.tok.t === 'op' && ['*', '/', '//', '%', '@'].includes(this.tok.v)) { const op = this.next().v; e = { type: 'BinOp', op, left: e, right: this.factor() }; }
      return e;
    }
    factor() {
      if (this.isOp('-') || this.isOp('+') || this.isOp('~')) { const op = this.next().v; return { type: 'UnaryOp', op, operand: this.factor() }; }
      return this.power();
    }
    power() {
      const e = this.atomExpr();
      if (this.accept('op', '**')) return { type: 'BinOp', op: '**', left: e, right: this.factor() };
      return e;
    }
    atomExpr() {
      let e = this.atom();
      for (;;) {
        if (this.accept('op', '(')) { const a = this.callArgs(); this.expect('op', ')'); e = { type: 'Call', func: e, args: a.args, keywords: a.keywords }; } else if (this.accept('op', '[')) { const s = this.subscript(); this.expect('op', ']'); e = { type: 'Subscript', value: e, slice: s }; } else if (this.accept('op', '.')) { e = { type: 'Attribute', value: e, attr: this.expect('name').v }; } else break;
      }
      return e;
    }
    subscript() {
      const one = () => {
        let lower = null, upper = null, step = null;
        if (!this.isOp(':')) { lower = this.test(); if (!this.isOp(':')) return lower; }
        this.expect('op', ':');
        if (!this.isOp(']') && !this.isOp(':') && !this.isOp(',')) upper = this.test();
        if (this.accept('op', ':')) { if (!this.isOp(']') && !this.isOp(',')) step = this.test(); }
        return { type: 'Slice', lower, upper, step };
      };
      const first = one();
      if (!this.isOp(',')) return first;
      const elts = [first];
      while (this.accept('op', ',')) { if (this.isOp(']')) break; elts.push(one()); }
      return { type: 'Tuple', elts };
    }
    callArgs() {
      const args = [], keywords = [];
      while (!this.isOp(')')) {
        if (this.accept('op', '*')) args.push({ type: 'Starred', value: this.test() });
        else if (this.accept('op', '**')) keywords.push({ arg: null, value: this.test() });
        else if (this.is('name') && this.peek().t === 'op' && this.peek().v === '=') { const k = this.next().v; this.next(); keywords.push({ arg: k, value: this.test() }); } else {
          let a = this.test();
          if (this.isKw('for')) a = this.compFor('GeneratorExp', a);
          args.push(a);
        }
        if (!this.accept('op', ',')) break;
      }
      return { args, keywords };
    }
    compFor(type, elt, value) {
      const generators = [];
      while (this.isKw('for')) {
        this.next();
        const target = this.targetList();
        this.expect('name', 'in');
        const iter = this.orTest();
        const ifs = [];
        while (this.isKw('if')) { this.next(); ifs.push(this.orTestNoCond()); }
        generators.push({ target, iter, ifs });
      }
      return value ? { type, key: elt, value, generators } : { type, elt, generators };
    }
    orTestNoCond() { return this.orTest(); }
    atom() {
      const t = this.tok;
      if (t.t === 'op') {
        if (t.v === '(') {
          this.next();
          if (this.accept('op', ')')) return { type: 'Tuple', elts: [] };
          const first = this.isOp('*') ? (this.next(), { type: 'Starred', value: this.bitOr() }) : this.namedTest();
          if (this.isKw('for')) { const g = this.compFor('GeneratorExp', first); this.expect('op', ')'); return g; }
          if (this.accept('op', ')')) return { type: 'Paren', value: first };
          const elts = [first];
          while (this.accept('op', ',')) { if (this.isOp(')')) break; elts.push(this.test()); }
          this.expect('op', ')');
          return { type: 'Tuple', elts };
        }
        if (t.v === '[') {
          this.next();
          if (this.accept('op', ']')) return { type: 'List', elts: [] };
          const first = this.isOp('*') ? (this.next(), { type: 'Starred', value: this.bitOr() }) : this.test();
          if (this.isKw('for')) { const g = this.compFor('ListComp', first); this.expect('op', ']'); return g; }
          const elts = [first];
          while (this.accept('op', ',')) { if (this.isOp(']')) break; elts.push(this.isOp('*') ? (this.next(), { type: 'Starred', value: this.bitOr() }) : this.test()); }
          this.expect('op', ']');
          return { type: 'List', elts };
        }
        if (t.v === '{') {
          this.next();
          if (this.accept('op', '}')) return { type: 'Dict', keys: [], values: [] };
          if (this.accept('op', '**')) throw new PyError(t.line, "'**' in a dict is not supported");
          const k = this.test();
          if (this.accept('op', ':')) {
            const v = this.test();
            if (this.isKw('for')) { const g = this.compFor('DictComp', k, v); this.expect('op', '}'); return g; }
            const keys = [k], values = [v];
            while (this.accept('op', ',')) { if (this.isOp('}')) break; keys.push(this.test()); this.expect('op', ':'); values.push(this.test()); }
            this.expect('op', '}');
            return { type: 'Dict', keys, values };
          }
          if (this.isKw('for')) { const g = this.compFor('ListComp', k); this.expect('op', '}'); return g; }
          const elts = [k];
          while (this.accept('op', ',')) { if (this.isOp('}')) break; elts.push(this.test()); }
          this.expect('op', '}');
          return { type: 'List', elts, set: true };
        }
        if (t.v === '...') { this.next(); return { type: 'Const', value: 'nil' }; }
        throw new PyError(t.line, `unexpected '${t.v}'`);
      }
      if (t.t === 'num') { this.next(); return { type: 'Num', raw: t.v }; }
      if (t.t === 'str' || t.t === 'fstr') {
        const parts = [];
        while (this.is('str') || this.is('fstr')) parts.push(this.next());
        if (parts.every(p => p.t === 'str')) return { type: 'Str', value: parts.map(p => p.v).join('') };
        return { type: 'FStr', parts: [].concat(...parts.map(p => (p.t === 'str' ? [p.v] : fstringParts(p.v, p.raw, p.line)))) };
      }
      if (t.t === 'name') {
        if (['None', 'True', 'False'].includes(t.v)) { this.next(); return { type: 'Const', value: t.v === 'None' ? 'nil' : t.v.toLowerCase() }; }
        if (['def', 'class', 'if', 'else', 'elif', 'for', 'while', 'return', 'import', 'from', 'in', 'is', 'and', 'or', 'not', 'try', 'except', 'finally', 'pass', 'break', 'continue', 'global', 'nonlocal', 'del', 'raise', 'assert', 'with', 'yield', 'lambda', 'as'].includes(t.v)) {
          throw new PyError(t.line, t.v === 'yield' ? "'yield' (generators) is not supported" : `unexpected '${t.v}'`);
        }
        this.next();
        return { type: 'Name', id: t.v };
      }
      if (t.t === 'nl') throw new PyError(t.line, 'the line ends too early');
      if (t.t === 'indent') throw new PyError(t.line, 'unexpected indentation');
      throw new PyError(t.line, 'unexpected end of the file');
    }
  }

  // "a {x:.2f} b" -> ['a ', {expr, spec, conv}, ' b']
  function fstringParts(body, raw, line) {
    const out = [];
    let lit = '', i = 0;
    const flush = () => { if (lit) out.push(raw ? lit : unescape(lit, line)); lit = ''; };
    while (i < body.length) {
      const c = body[i];
      if (c === '{' && body[i + 1] === '{') { lit += '{'; i += 2; continue; }
      if (c === '}' && body[i + 1] === '}') { lit += '}'; i += 2; continue; }
      if (c !== '{') { lit += c; i++; continue; }
      flush();
      let depth = 0, j = i + 1, q = null, exprEnd = -1, specStart = -1, conv = null;
      for (; j < body.length; j++) {
        const d = body[j];
        if (q) { if (d === q) q = null; continue; }
        if (d === '"' || d === "'") { q = d; continue; }
        if ('([{'.includes(d)) depth++;
        else if (')]'.includes(d)) depth--;
        else if (d === '}') { if (depth === 0) break; depth--; } else if (depth === 0 && d === '!' && body[j + 1] !== '=' && exprEnd < 0) { exprEnd = j; conv = body[j + 1]; j++; } else if (depth === 0 && d === ':' && specStart < 0) { if (exprEnd < 0) exprEnd = j; specStart = j + 1; break; }
      }
      if (specStart >= 0) { j = body.indexOf('}', specStart); if (j < 0) j = body.length; }
      if (exprEnd < 0) exprEnd = j;
      let code = body.slice(i + 1, exprEnd).trim();
      const selfDoc = code.endsWith('=') && !/[=!<>]=$/.test(code);
      if (selfDoc) code = code.slice(0, -1);
      const spec = specStart >= 0 ? body.slice(specStart, j) : '';
      const { toks } = tokenize(code);
      const p = new Parser(toks);
      const expr = p.testList();
      if (selfDoc) out.push(code + '=');
      out.push({ expr, spec, conv: conv || (selfDoc && !spec ? 'r' : null) });
      i = j + 1;
    }
    flush();
    return out;
  }

  // ------------------------------------------------------------------ Lua writer
  const LUA_KW = new Set(['and', 'break', 'do', 'else', 'elseif', 'end', 'false', 'for', 'function', 'if', 'in', 'local', 'nil', 'not', 'or',
    'repeat', 'return', 'then', 'true', 'until', 'while']);
  const luaName = n => (LUA_KW.has(n) ? n + '_' : n);
  const isIdent = s => /^[A-Za-z_][A-Za-z0-9_]*$/.test(s) && !LUA_KW.has(s);
  function luaStr(s) {
    let o = '"';
    for (const c of s) {
      if (c === '\\') o += '\\\\';
      else if (c === '"') o += '\\"';
      else if (c === '\n') o += '\\n';
      else if (c === '\t') o += '\\t';
      else if (c === '\r') o += '\\r';
      else if (c < ' ') o += '\\' + c.charCodeAt(0);
      else o += c;
    }
    return o + '"';
  }
  const L = { or: 1, and: 2, cmp: 3, concat: 4, add: 5, mul: 6, unary: 7, pow: 8, atom: 10 };
  const LUA_LIBS = new Set(['math', 'string', 'table', 'os', 'coroutine', 'Enum', 'Vector3', 'Vector2', 'Color3', 'UDim', 'UDim2', 'Signal', 'bit32', 'utf8']);
  const SIGNAL_METHODS = new Set(['Connect', 'Once', 'Wait', 'ConnectParallel']);
  const LIST_METHODS = new Set(['append', 'extend', 'insert', 'remove', 'pop', 'sort', 'reverse', 'index', 'copy', 'clear', 'count']);
  const STR_METHODS = new Set(['upper', 'lower', 'strip', 'lstrip', 'rstrip', 'split', 'join', 'startswith', 'endswith', 'replace', 'find',
    'format', 'count', 'isdigit', 'isalpha', 'title', 'capitalize', 'zfill', 'center', 'ljust', 'rjust']);
  const DICT_METHODS = new Set(['get', 'keys', 'values', 'items', 'setdefault', 'update']);

  class Scope {
    constructor(parent, kind, node) {
      this.parent = parent; this.kind = kind; this.node = node;
      this.declared = new Set(); this.locals = new Set(); this.predeclare = new Set(); this.globals = new Set();
      this.types = new Map(); this.funcs = new Map(); this.idx = []; this.shifted = [];
    }
  }

  class Py2Lua {
    constructor(src) {
      const { toks, comments } = tokenize(src);
      this.comments = comments;
      this.ci = 0;
      this.ast = new Parser(toks).file();
      this.lines = [];
      this.classes = new Map();
      this.methods = new Set();
      this.methodParams = new Map();
      this.modules = new Set();
      this.tmp = 0;
      this.lastSrc = 0;
      this.afterHeader = true;
      this.loop = null;
      this.cls = null;
    }

    out(ind, s) {
      if (s === '') { this.lines.push(''); return; }
      this.lines.push('  '.repeat(ind) + s);
      this.afterHeader = /(\bthen|\bdo|\belse|\brepeat|function\b.*\))$/.test(s) || /^function|^local function/.test(s) && !/\bend$/.test(s);
    }
    gap(line) {
      const last = this.lines[this.lines.length - 1];
      if (!this.afterHeader && this.lastSrc && line > this.lastSrc + 1 && last !== '' && this.lines.length) this.lines.push('');
    }
    flushComments(beforeLine, ind) {
      while (this.ci < this.comments.length && this.comments[this.ci].line < beforeLine) {
        const c = this.comments[this.ci++];
        this.gap(c.line);
        this.out(ind, ('-- ' + c.text).replace(/\s+$/, ''));
        this.lastSrc = c.line;
      }
    }
    inlineComment(line) {
      const c = this.comments[this.ci];
      if (c && c.line === line && c.inline) { this.lines[this.lines.length - 1] += '  -- ' + c.text.trim(); this.ci++; }
    }
    temp(base) { return `${base}${++this.tmp > 1 ? this.tmp : ''}`; }

    // ---------------------------------------------------------------- scope analysis
    analyzeScope(scope, body, params) {
      const first = new Map(); // name -> { line, top }
      const loadsBefore = new Set();
      const globals = new Set();
      const walkTargets = (t, line, top) => {
        if (!t) return;
        if (t.type === 'Name') { if (!first.has(t.id)) first.set(t.id, { line, top }); } else if (t.type === 'Tuple' || t.type === 'List') t.elts.forEach(e => walkTargets(e, line, top)); else if (t.type === 'Starred') walkTargets(t.value, line, top);
      };
      const loads = []; // [name, line]
      const collectLoads = (n, line) => {
        if (!n || typeof n !== 'object') return;
        if (Array.isArray(n)) { n.forEach(x => collectLoads(x, line)); return; }
        if (n.type === 'Name') loads.push([n.id, line]);
        for (const k of Object.keys(n)) if (k !== 'type' && n[k] && typeof n[k] === 'object') collectLoads(n[k], n.line || line);
      };
      const walk = (stmts, top) => {
        for (const s of stmts) {
          switch (s.type) {
            case 'Assign': s.targets.forEach(t => walkTargets(t, s.line, top)); collectLoads(s.value, s.line); s.targets.forEach(t => { if (t.type !== 'Name') collectLoads(t, s.line); }); break;
            case 'AugAssign': collectLoads(s.target, s.line); walkTargets(s.target, s.line, top); collectLoads(s.value, s.line); break;
            case 'FunctionDef': case 'ClassDef':
              if (!first.has(s.name)) first.set(s.name, { line: s.line, top, def: true });
              collectLoads(s.decorators, s.line);
              collectLoads(s.type === 'ClassDef' ? s.bases : s.args.defaults, s.line);
              collectLoads(s.body, s.line);
              break;
            case 'Import': s.names.forEach(n => { const nm = n.asname || n.name.split('.')[0]; if (!first.has(nm)) first.set(nm, { line: s.line, top }); }); break;
            case 'ImportFrom': s.names.forEach(n => { if (n.name !== '*') { const nm = n.asname || n.name; if (!first.has(nm)) first.set(nm, { line: s.line, top }); } }); break;
            case 'Global': case 'Nonlocal': s.names.forEach(n => globals.add(n)); break;
            case 'If': collectLoads(s.test, s.line); walk(s.body, false); walk(s.orelse, false); break;
            case 'While': collectLoads(s.test, s.line); walk(s.body, false); walk(s.orelse || [], false); break;
            case 'For': collectLoads(s.iter, s.line); walk(s.body, false); break;
            case 'Try': walk(s.body, false); s.handlers.forEach(h => walk(h.body, false)); walk(s.orelse, false); walk(s.finalbody, false); break;
            default: collectLoads(s, s.line);
          }
        }
      };
      walk(body, true);
      for (const p of params || []) { scope.declared.add(p); scope.locals.add(p); }
      for (const [name, info] of first) {
        if (globals.has(name)) continue;
        if (params && params.includes(name)) continue;
        scope.locals.add(name);
        const usedEarly = loads.some(([n, l]) => n === name && l < info.line);
        if (!info.top || usedEarly) scope.predeclare.add(name);
      }
      globals.forEach(g => scope.globals.add(g));
    }

    lookup(scope, name) {
      for (let s = scope; s; s = s.parent) if (s.kind !== 'class' && (s.locals.has(name) || s.types.has(name))) return s;
      return null;
    }
    typeOfName(scope, name) {
      for (let s = scope; s; s = s.parent) if (s.types.has(name)) return s.types.get(name);
      return null;
    }
    typeOf(n, scope) {
      if (!n) return null;
      switch (n.type) {
        case 'Str': case 'FStr': return 'str';
        case 'Num': return 'num';
        case 'List': case 'ListComp': return 'list';
        case 'Dict': case 'DictComp': return 'dict';
        case 'Paren': return this.typeOf(n.value, scope);
        case 'Name': return n.id === 'Services' ? 'services' : this.typeOfName(scope, n.id);
        case 'Attribute': return this.typeOf(n.value, scope) === 'services' ? 'service' : null;
        case 'BinOp':
          if (n.op === '+') return this.typeOf(n.left, scope) === 'str' || this.typeOf(n.right, scope) === 'str' ? 'str' : this.typeOf(n.left, scope) === 'list' ? 'list' : null;
          if (n.op === '%' && this.typeOf(n.left, scope) === 'str') return 'str';
          if (n.op === '*' && this.typeOf(n.left, scope) === 'str') return 'str';
          return 'num';
        case 'Call':
          if (n.func.type === 'Name') {
            if (['str', 'repr', 'chr', 'input', 'hex'].includes(n.func.id)) return 'str';
            if (['len', 'int', 'float', 'abs', 'round', 'sum', 'ord'].includes(n.func.id)) return 'num';
            if (['list', 'sorted', 'range'].includes(n.func.id)) return 'list';
            if (n.func.id === 'dict') return 'dict';
          }
          if (n.func.type === 'Attribute') {
            const m = n.func.attr;
            const ot = this.typeOf(n.func.value, scope);
            if (['upper', 'lower', 'strip', 'lstrip', 'rstrip', 'replace', 'join', 'format', 'title', 'capitalize', 'zfill'].includes(m) && (ot === 'str' || m === 'join' || m === 'format')) return 'str';
            if (m === 'split' || m === 'GetAnimations' || m === 'GetEnumItems') return 'list';
            if (ot === 'service' && (nonLists.has(m) || pageReads.has(m))) return null;
            if (ot === 'service' && /^Get[A-Za-z]*s$|^GetEntities$|^GetLiving$/.test(m) && !/(Is|Has)$/.test(m)) return 'list';
            if (['keys', 'values'].includes(m)) return 'list';
          }
          return null;
        case 'Subscript': return this.typeOf(n.value, scope) === 'str' ? 'str' : null;
        default: return null;
      }
    }

    // ---------------------------------------------------------------- run
    run() {
      const scope = new Scope(null, 'module');
      this.prescan(this.ast);
      this.analyzeScope(scope, this.ast, null);
      this.block(this.ast, 0, scope, Infinity);
      this.flushComments(Infinity, 0);
      return this.lines.join('\n').replace(/\n{3,}/g, '\n\n').trim() + '\n';
    }
    prescan(body) {
      for (const s of body) {
        if (s.type === 'ClassDef') {
          const init = s.body.find(x => x.type === 'FunctionDef' && x.name === '__init__');
          this.classes.set(s.name, { params: init ? init.args.names.slice(1) : [], base: s.bases[0] && s.bases[0].type === 'Name' ? s.bases[0].id : null });
          s.body.forEach(x => {
            if (x.type !== 'FunctionDef') return;
            this.methods.add(x.name);
            const ps = x.args.names[0] === 'self' ? x.args.names.slice(1) : x.args.names;
            const old = this.methodParams.get(x.name);
            this.methodParams.set(x.name, old && old.join() !== ps.join() ? null : ps);
          });
        }
        if (s.type === 'Import') s.names.forEach(n => this.modules.add(n.asname || n.name.split('.')[0]));
        for (const k of ['body', 'orelse', 'finalbody']) if (Array.isArray(s[k])) this.prescan(s[k]);
        if (s.handlers) s.handlers.forEach(h => this.prescan(h.body));
      }
    }

    // A large Lua file can turn into hundreds of Python callback definitions. Scope private
    // callbacks with their registration so Lua 5.1 can reuse those locals after each call.
    callbackGroups(body, scope) {
      const first = new Map(), last = new Map(), groups = new Map();
      const visit = (n, index) => {
        if (!n || typeof n !== 'object') return;
        const names = n.type === 'Name' ? [n.id] : n.type === 'FunctionDef' || n.type === 'ClassDef' ? [n.name]
          : n.type === 'Global' || n.type === 'Nonlocal' ? n.names : [];
        for (const name of names) {
          if (!first.has(name)) first.set(name, index);
          last.set(name, index);
        }
        for (const key of Object.keys(n)) visit(n[key], index);
      };
      body.forEach(visit);
      for (let i = 0; i < body.length; i++) {
        if (body[i].type !== 'FunctionDef') continue;
        const start = i;
        while (i + 1 < body.length && body[i + 1].type === 'FunctionDef') i++;
        const end = i + 1;
        if (!body[end] || body[end].type !== 'Expr' || body[end].value.type !== 'Call') continue;
        const defs = body.slice(start, end);
        if (defs.every(f => !f.decorators.length && !scope.predeclare.has(f.name) && scope.locals.has(f.name)
          && first.get(f.name) >= start && last.get(f.name) === end)) groups.set(start, end);
      }
      return groups;
    }

    block(body, ind, scope, endLine) {
      if (scope.predeclare.size && !scope.predeclaredOut) {
        scope.predeclaredOut = true;
        const names = [...scope.predeclare].filter(n => !scope.declared.has(n));
        names.forEach(n => scope.declared.add(n));
        if (names.length) this.out(ind, 'local ' + names.map(luaName).join(', '));
      }
      const groups = ind === 0 && scope.locals.size > 170 ? this.callbackGroups(body, scope) : null;
      for (let i = 0; i < body.length; i++) {
        const s = body[i];
        this.flushComments(s.line, ind);
        this.gap(s.line);
        if (groups && groups.has(i)) {
          const end = groups.get(i);
          this.out(ind, 'do');
          this.block(body.slice(i, end + 1), ind + 1, scope, body[end].line + 1);
          this.out(ind, 'end');
          i = end;
          continue;
        }
        this.stmt(s, ind, scope);
        this.lastSrc = s.end || s.line;
      }
      this.flushComments(endLine, ind);
    }
    bodyOf(stmts, ind, scope, endLine) {
      const saved = this.afterHeader;
      this.afterHeader = true;
      this.block(stmts, ind, scope, endLine);
      this.afterHeader = saved && false;
    }
    endOf(stmts, fallback) {
      let e = fallback;
      const visit = list => { for (const s of list) { e = Math.max(e, s.end || s.line || 0); ['body', 'orelse', 'finalbody'].forEach(k => Array.isArray(s[k]) && visit(s[k])); if (s.handlers) s.handlers.forEach(h => visit(h.body)); } };
      visit(stmts);
      return e;
    }

    emitLines(ind, text, line) {
      const parts = [].concat(text);
      parts.forEach(p => this.out(ind, p));
      if (line) this.inlineComment(line);
    }

    assignName(name, scope, valueCode, ind, valueNode) {
      const n = luaName(name);
      if (valueNode) { const t = this.typeOf(valueNode, scope); if (t && !scope.types.has(name)) scope.types.set(name, t); }
      if (scope.kind !== 'class' && scope.locals.has(name) && !scope.declared.has(name)) {
        scope.declared.add(name);
        return `local ${n} = ${valueCode}`;
      }
      return `${n} = ${valueCode}`;
    }

    stmt(s, ind, scope) {
      const E = (n, min = 0) => this.ex(n, scope, min);
      switch (s.type) {
        case 'Pass': return;
        case 'Expr': {
          const v = s.value;
          if (v.type === 'Str') { v.value.split('\n').forEach(l => this.out(ind, ('-- ' + l).replace(/\s+$/, ''))); return; }
          const c = E(v);
          return this.emitLines(ind, /^[A-Za-z_][\w.:]*\s*\(|^\(.*\)\s*\(/.test(c) && /\)$/.test(c) ? c : `local _ = ${c}`, s.line);
        }
        case 'Assign': return this.assignStmt(s, ind, scope);
        case 'AugAssign': return this.augAssign(s, ind, scope);
        case 'Return': {
          if (!s.value) return this.emitLines(ind, 'return', s.line);
          const v = s.value.type === 'Tuple' ? s.value.elts.map(e => E(e)).join(', ') : E(s.value);
          return this.emitLines(ind, 'return ' + v, s.line);
        }
        case 'Break':
          if (this.loop && this.loop.continueWrap) { this.loop.usesBreak = true; return this.emitLines(ind, [`${this.loop.breakVar} = true`, 'break'], s.line); }
          return this.emitLines(ind, 'break', s.line);
        case 'Continue':
          if (!this.loop) throw new PyError(s.line, "'continue' outside a loop");
          return this.emitLines(ind, 'break  -- continue', s.line);
        case 'Global': case 'Nonlocal': return;
        case 'Import': {
          for (const n of s.names) {
            const mod = n.name;
            if (['math', 'random', 'time', 'sys', 'os', 'string'].includes(mod) && !n.asname) continue;
            const nm = luaName(n.asname || mod.split('.')[0]);
            scope.declared.add(n.asname || mod.split('.')[0]);
            this.out(ind, `local ${nm} = require(${luaStr(mod.replace(/\./g, '/'))})`);
          }
          return this.inlineComment(s.line);
        }
        case 'ImportFrom': {
          for (const n of s.names) {
            if (n.name === '*') { this.out(ind, `-- from ${s.module} import * (name the functions you use instead)`); continue; }
            if (['math', 'random', 'time'].includes(s.module)) { this.out(ind, `local ${luaName(n.asname || n.name)} = ${this.moduleAttr(s.module, n.name)}`); continue; }
            scope.declared.add(n.asname || n.name);
            this.out(ind, `local ${luaName(n.asname || n.name)} = require(${luaStr(s.module.replace(/\./g, '/'))}).${n.name}`);
          }
          return this.inlineComment(s.line);
        }
        case 'If': return this.ifStmt(s, ind, scope, 'if');
        case 'While': {
          const loop = this.loopCtx(s.body);
          this.out(ind, `while ${this.cond(s.test, scope)} do`);
          this.inlineComment(s.line);
          this.loopBody(s, ind, scope, loop);
          return this.out(ind, 'end');
        }
        case 'For': return this.forStmt(s, ind, scope);
        case 'FunctionDef': return this.funcDef(s, ind, scope);
        case 'ClassDef': return this.classDef(s, ind, scope);
        case 'Try': return this.tryStmt(s, ind, scope);
        case 'Raise': {
          if (!s.exc) return this.emitLines(ind, 'error(err, 0)', s.line);
          const e = s.exc;
          if (e.type === 'Call' && e.func.type === 'Name' && /(Error|Exception|Exit|Interrupt|Warning)$/.test(e.func.id) && !this.classes.has(e.func.id)) {
            return this.emitLines(ind, `error(${e.args.length ? E(e.args[0]) : luaStr(e.func.id)}, 0)`, s.line);
          }
          return this.emitLines(ind, `error(${E(e)}, 0)`, s.line);
        }
        case 'Assert': return this.emitLines(ind, `assert(${E(s.test)}${s.msg ? ', ' + E(s.msg) : ''})`, s.line);
        case 'Delete': {
          for (const t of s.targets) {
            if (t.type === 'Subscript' && this.typeOf(t.value, scope) === 'list') this.out(ind, `table.remove(${E(t.value, L.atom)}, ${this.plusCode(t.slice, 1, scope)})`);
            else this.out(ind, `${this.target(t, scope)} = nil`);
          }
          return this.inlineComment(s.line);
        }
        default: throw new PyError(s.line, `${s.type} is not supported`);
      }
    }

    ifStmt(s, ind, scope, kw) {
      this.out(ind, `${kw} ${this.cond(s.test, scope)} then`);
      this.inlineComment(s.line);
      const next = s.orelse.length ? s.orelse[0].line : this.endOf(s.body, s.line) + 1;
      this.bodyOf(s.body, ind + 1, scope, s.orelse.length && s.orelse[0].elif ? s.orelse[0].line : (s.elseLine || next));
      if (s.orelse.length === 1 && s.orelse[0].elif) return this.ifStmt(s.orelse[0], ind, scope, 'elseif');
      if (s.orelse.length) {
        this.out(ind, 'else');
        this.bodyOf(s.orelse, ind + 1, scope, this.endOf(s.orelse, s.line) + 1);
      }
      this.out(ind, 'end');
    }

    loopCtx(body) {
      const hasContinue = list => list.some(s => s.type === 'Continue' || (s.type === 'If' && (hasContinue(s.body) || hasContinue(s.orelse))) || (s.type === 'Try' && (hasContinue(s.body) || s.handlers.some(h => hasContinue(h.body)))));
      const hasBreak = list => list.some(s => s.type === 'Break' || (s.type === 'If' && (hasBreak(s.body) || hasBreak(s.orelse))));
      const wrap = hasContinue(body);
      return { continueWrap: wrap, breakVar: wrap && hasBreak(body) ? this.temp('stop') : null };
    }
    loopBody(s, ind, scope, loop, pre) {
      const saved = this.loop;
      this.loop = loop;
      if (pre) pre.forEach(l => this.out(ind + 1, l));
      const end = this.endOf(s.body, s.line) + 1;
      if (loop.continueWrap) {
        if (loop.breakVar) this.out(ind + 1, `local ${loop.breakVar} = false`);
        this.out(ind + 1, 'repeat');
        this.bodyOf(s.body, ind + 2, scope, end);
        this.out(ind + 1, 'until true');
        if (loop.breakVar) this.out(ind + 1, `if ${loop.breakVar} then break end`);
      } else this.bodyOf(s.body, ind + 1, scope, end);
      this.loop = saved;
    }

    forStmt(s, ind, scope) {
      const loop = this.loopCtx(s.body);
      const it = s.iter;
      const tgt = s.target;
      const names = tgt.type === 'Tuple' ? tgt.elts.map(e => (e.type === 'Name' ? e.id : null)) : [tgt.type === 'Name' ? tgt.id : null];
      const simple = names.every(Boolean);
      const E = (n, m) => this.ex(n, scope, m);
      let head = null, pre = null, idxVar = null, shifted = null;
      const call = it.type === 'Call' && it.func.type === 'Name' ? it.func.id : null;
      const meth = it.type === 'Call' && it.func.type === 'Attribute' ? it.func.attr : null;
      if (call === 'range' && simple && names.length === 1 && !it.keywords.length) {
        head = this.rangeHead(luaName(names[0]), it.args, scope);
        idxVar = names[0];
      } else if (call === 'enumerate' && simple && names.length === 2) {
        const start = it.args[1] ? it.args[1] : it.keywords.find(k => k.arg === 'start') ? it.keywords.find(k => k.arg === 'start').value : null;
        head = `for ${luaName(names[0])}, ${luaName(names[1])} in ipairs(${E(it.args[0])}) do`;
        if (!start || (start.type === 'Num' && start.raw === '0')) shifted = names[0];
        else if (start.type !== 'Num' || start.raw !== '1') {
          const offset = this.temp('start');
          this.out(ind, `local ${offset} = ${E(start)}`);
          pre = [`${luaName(names[0])} = ${luaName(names[0])} + ${offset} - 1`];
          idxVar = names[0];
        } else idxVar = names[0];
      } else if (meth === 'items' && simple && names.length === 2) {
        head = `for ${luaName(names[0])}, ${luaName(names[1])} in pairs(${E(it.func.value)}) do`;
      } else if (meth === 'keys' && simple && names.length === 1) {
        head = `for ${luaName(names[0])} in pairs(${E(it.func.value)}) do`;
      } else if (meth === 'values' && simple && names.length === 1) {
        head = `for _, ${luaName(names[0])} in pairs(${E(it.func.value)}) do`;
      } else if (call === 'zip' && simple && names.length === it.args.length) {
        const lists = it.args.map(a => E(a));
        const i = this.temp('i');
        head = `for ${i} = 1, math.min(${lists.map(l => '#' + l).join(', ')}) do`;
        pre = [`local ${names.map(luaName).join(', ')} = ${lists.map(l => `${l}[${i}]`).join(', ')}`];
      } else if (call === 'reversed' && simple && names.length === 1) {
        const l = E(it.args[0]);
        const i = this.temp('i');
        head = `for ${i} = #${l}, 1, -1 do`;
        pre = [`local ${luaName(names[0])} = ${l}[${i}]`];
      } else if (simple && names.length === 1 && this.typeOf(it, scope) === 'dict') {
        head = `for ${luaName(names[0])} in pairs(${E(it)}) do`;
      } else if (simple && names.length === 1 && this.typeOf(it, scope) === 'str') {
        head = `for ${luaName(names[0])} in ${E(it, L.atom)}:gmatch(".") do`;
      } else if (simple && names.length === 1) {
        head = `for _, ${luaName(names[0])} in ipairs(${E(it)}) do`;
      } else {
        const v = this.temp('item');
        head = `for _, ${v} in ipairs(${E(it)}) do`;
        const flat = tgt.type === 'Tuple' ? tgt.elts : [tgt];
        pre = [`local ${flat.map(e => this.target(e, scope)).join(', ')} = ${flat.map((_, k) => `${v}[${k + 1}]`).join(', ')}`];
      }
      this.out(ind, head);
      this.inlineComment(s.line);
      if (idxVar) scope.idx.push(idxVar);
      if (shifted) scope.shifted.push(shifted);
      this.loopBody(s, ind, scope, loop, pre);
      if (idxVar) scope.idx.pop();
      if (shifted) scope.shifted.pop();
      this.out(ind, 'end');
    }

    funcParams(args, method) {
      const names = (method ? args.names.slice(1) : args.names).map(luaName);
      if (args.vararg) names.push('...');
      return names;
    }
    funcBody(def, ind, scope, method, kind = 'function') {
      const fs = new Scope(scope, kind, def);
      const params = def.args.names.slice();
      if (def.args.vararg) params.push(def.args.vararg);
      if (def.args.kwarg) params.push(def.args.kwarg);
      this.analyzeScope(fs, def.body, params);
      const defaults = [];
      def.args.names.forEach((n, i) => {
        const d = def.args.defaults[i];
        if (d) defaults.push(`if ${luaName(n)} == nil then ${luaName(n)} = ${this.ex(d, scope)} end`);
      });
      defaults.forEach(l => this.out(ind, l));
      if (def.args.vararg) this.out(ind, `local ${luaName(def.args.vararg)} = {...}`);
      if (def.args.kwarg) this.out(ind, `local ${luaName(def.args.kwarg)} = {}  -- **${def.args.kwarg} is not supported in Lua`);
      const savedLoop = this.loop;
      this.loop = null;
      this.bodyOf(def.body, ind, fs, this.endOf(def.body, def.line) + 1);
      this.loop = savedLoop;
    }
    funcDef(s, ind, scope) {
      const name = luaName(s.name);
      const decl = scope.kind !== 'class' && scope.locals.has(s.name) && !scope.declared.has(s.name);
      if (decl) scope.declared.add(s.name);
      scope.funcs.set(s.name, s.args.names);
      this.out(ind, `${decl ? 'local ' : ''}function ${name}(${this.funcParams(s.args).join(', ')})`);
      this.inlineComment(s.line);
      this.funcBody(s, ind + 1, scope);
      this.out(ind, 'end');
      for (const d of (s.decorators || []).slice().reverse()) {
        this.out(ind, this.ex({ type: 'Call', func: d, args: [{ type: 'Name', id: s.name }], keywords: [] }, scope));
      }
    }

    classDef(s, ind, scope) {
      const name = luaName(s.name);
      const info = this.classes.get(s.name);
      const base = info.base && this.classes.has(info.base) ? luaName(info.base) : null;
      const decl = scope.locals.has(s.name) && !scope.declared.has(s.name);
      if (decl) scope.declared.add(s.name);
      this.out(ind, `${decl ? 'local ' : ''}${name} = {}`);
      this.inlineComment(s.line);
      this.out(ind, `${name}.__index = ${name}`);
      if (base) this.out(ind, `setmetatable(${name}, { __index = ${base} })`);
      const cs = new Scope(scope, 'class', s);
      const savedCls = this.cls;
      this.cls = { name, base, methods: new Set(s.body.filter(x => x.type === 'FunctionDef').map(x => x.name)) };
      const ops = { __str__: '__tostring', __eq__: '__eq', __add__: '__add', __sub__: '__sub', __mul__: '__mul', __truediv__: '__div', __lt__: '__lt', __le__: '__le', __len__: '__len', __call__: '__call', __neg__: '__unm', __mod__: '__mod' };
      let hasInit = false;
      for (const m of s.body) {
        this.flushComments(m.line, ind);
        this.gap(m.line);
        if (m.type === 'FunctionDef') {
          if (m.name === '__init__') {
            hasInit = true;
            const ps = this.funcParams(m.args, true);
            this.out(ind, `function ${name}.new(${ps.join(', ')})`);
            const first = m.body[0];
            const superInit = first && first.type === 'Expr' && first.value.type === 'Call' && first.value.func.type === 'Attribute'
              && first.value.func.attr === '__init__' && first.value.func.value.type === 'Call' && first.value.func.value.func.type === 'Name' && first.value.func.value.func.id === 'super';
            if (superInit && base) {
              this.out(ind + 1, `local self = setmetatable(${base}.new(${first.value.args.map(a => this.ex(a, scope)).join(', ')}), ${name})`);
              this.funcBody({ ...m, body: m.body.slice(1) }, ind + 1, scope, true, 'method');
            } else {
              this.out(ind + 1, `local self = setmetatable({}, ${name})`);
              this.funcBody(m, ind + 1, scope, true, 'method');
            }
            this.out(ind + 1, 'return self');
            this.out(ind, 'end');
          } else {
            const isMethod = m.args.names[0] === 'self';
            const meta = ops[m.name];
            if (meta) this.out(ind, `function ${name}.${meta}(${['self'].concat(this.funcParams(m.args, true)).join(', ')})`);
            else this.out(ind, `function ${name}${isMethod ? ':' : '.'}${luaName(m.name)}(${this.funcParams(m.args, isMethod).join(', ')})`);
            this.funcBody(m, ind + 1, scope, isMethod, 'method');
            this.out(ind, 'end');
          }
        } else if (m.type === 'Assign' && m.targets.length === 1 && m.targets[0].type === 'Name') {
          this.out(ind, `${name}.${luaName(m.targets[0].id)} = ${this.ex(m.value, scope)}`);
        } else if (m.type === 'Expr' && m.value.type === 'Str') {
          m.value.value.split('\n').forEach(l => this.out(ind, ('-- ' + l).replace(/\s+$/, '')));
        } else if (m.type !== 'Pass') this.stmt(m, ind, cs);
        this.lastSrc = m.end || m.line;
      }
      if (!hasInit) {
        if (base) this.out(ind, `function ${name}.new(...) return setmetatable(${base}.new(...), ${name}) end`);
        else this.out(ind, `function ${name}.new() return setmetatable({}, ${name}) end`);
      }
      this.cls = savedCls;
      for (const d of (s.decorators || []).slice().reverse()) this.out(ind, `${name} = ${this.ex({ type: 'Call', func: d, args: [{ type: 'Name', id: s.name }], keywords: [] }, scope)}`);
    }

    tryStmt(s, ind, scope) {
      const ok = this.temp('ok'), err = ok === 'ok' ? 'err' : 'err' + ok.slice(2);
      this.out(ind, `local ${ok}, ${err} = pcall(function()`);
      this.inlineComment(s.line);
      const savedLoop = this.loop;
      this.loop = null;
      this.bodyOf(s.body, ind + 1, scope, s.handlers.length ? s.handlers[0].line : this.endOf(s.body, s.line) + 1);
      this.loop = savedLoop;
      this.out(ind, 'end)');
      if (s.handlers.length) {
        this.out(ind, `if not ${ok} then`);
        const h = s.handlers[0];
        if (h.name) this.out(ind + 1, `local ${luaName(h.name)} = ${err}`);
        this.bodyOf(h.body, ind + 1, scope, this.endOf(h.body, h.line) + 1);
        if (s.orelse.length) { this.out(ind, 'else'); this.bodyOf(s.orelse, ind + 1, scope, this.endOf(s.orelse, h.line) + 1); }
        this.out(ind, 'end');
      } else if (s.orelse.length) {
        this.out(ind, `if ${ok} then`);
        this.bodyOf(s.orelse, ind + 1, scope, this.endOf(s.orelse, s.line) + 1);
        this.out(ind, 'end');
      }
      if (s.finalbody.length) this.bodyOf(s.finalbody, ind, scope, this.endOf(s.finalbody, s.line) + 1);
      if (!s.handlers.length) this.out(ind, `if not ${ok} then error(${err}, 0) end`);
    }

    target(t, scope) {
      switch (t.type) {
        case 'Name': return luaName(t.id);
        case 'Attribute': return `${this.ex(t.value, scope, L.atom)}.${t.attr}`;
        case 'Subscript': return this.subscript(t, scope);
        case 'Starred': return this.target(t.value, scope);
        default: throw new PyError(0, 'cannot assign to this');
      }
    }
    assignStmt(s, ind, scope) {
      for (const t of s.targets) {
        const v = s.value;
        if (t.type === 'Name') {
          // x = lambda ... reads better as a function
          this.emitLines(ind, this.assignName(t.id, scope, this.ex(v, scope), ind, v), s.line);
        } else if (t.type === 'Tuple' || t.type === 'List') {
          const protectedCall = v.type === 'Call' && v.func.type === 'Name'
            && ['pcall', 'xpcall'].includes(v.func.id) && !this.lookup(scope, v.func.id);
          const serviceTuple = v.type === 'Call' && v.func.type === 'Attribute' && multiReturns.has(v.func.attr)
            && this.typeOf(v.func.value, scope) === 'service';
          const vals = v.type === 'Tuple' && v.elts.length === t.elts.length ? v.elts.map(e => this.ex(e, scope)).join(', ')
            : protectedCall || serviceTuple ? this.ex(v, scope) : `unpack(${this.ex(v, scope)})`;
          const names = t.elts.map(e => this.target(e, scope));
          // A block procedure may have captured just one of these locals before
          // the assignment. Keep that binding and declare the remaining names.
          const fresh = new Set(t.elts.filter(e => e.type === 'Name' && scope.locals.has(e.id) &&
            !scope.declared.has(e.id)).map(e => e.id));
          const allNew = fresh.size === t.elts.length;
          if (!allNew && fresh.size) this.out(ind, 'local ' + [...fresh].map(luaName).join(', '));
          fresh.forEach(id => scope.declared.add(id));
          if (protectedCall && v.func.id === 'pcall' && v.args[0]?.type === 'Name' && v.args[0].id === 'require'
              && !this.lookup(scope, 'require') && t.elts[1]?.type === 'Name')
            scope.types.set(t.elts[1].id, 'library');
          if (v.type === 'Tuple') {
            const types = v.elts.map(e => this.typeOf(e, scope));
            t.elts.forEach((e, i) => {
              if (e.type === 'Name' && types[i] && !scope.types.has(e.id)) scope.types.set(e.id, types[i]);
            });
          }
          this.emitLines(ind, `${allNew ? 'local ' : ''}${names.join(', ')} = ${vals}`, s.line);
        } else this.emitLines(ind, `${this.target(t, scope)} = ${this.ex(v, scope)}`, s.line);
      }
    }
    augAssign(s, ind, scope) {
      const t = this.target(s.target, scope);
      const tt = this.typeOf(s.target, scope), vt = this.typeOf(s.value, scope);
      const v = s.value;
      let code;
      if (s.op === '+' && (tt === 'str' || vt === 'str')) code = `${t} = ${t} .. ${this.ex(v, scope, L.concat)}`;
      else if (s.op === '+' && (tt === 'list' || v.type === 'List')) {
        if (v.type === 'List') code = v.elts.map(e => `table.insert(${t}, ${this.ex(e, scope)})`);
        else code = `for _, v in ipairs(${this.ex(v, scope)}) do table.insert(${t}, v) end`;
      } else if (s.op === '//') code = `${t} = math.floor(${t} / ${this.ex(v, scope, L.mul + 1)})`;
      else if (s.op === '**') code = `${t} = ${t} ^ ${this.ex(v, scope, L.pow)}`;
      else if (['+', '-', '*', '/', '%'].includes(s.op)) code = `${t} = ${t} ${s.op} ${this.ex(v, scope, (s.op === '+' || s.op === '-' ? L.add : L.mul) + 1)}`;
      else throw new PyError(s.line, `'${s.op}=' is not supported (Lua 5.1 has no bit operators)`);
      this.emitLines(ind, code, s.line);
    }

    cond(n, scope) { return this.truth(n, scope); }
    // python truthiness for conditions: an empty list or "" is false in Python but true in Lua
    truth(n, scope, negate = false, min = 0) {
      const t = this.typeOf(n, scope);
      const wrap = (c, p) => (p < min ? `(${c})` : c);
      if (n.type === 'Paren') return this.truth(n.value, scope, negate, min);
      if (n.type === 'UnaryOp' && n.op === 'not') return this.truth(n.operand, scope, !negate, min);
      // Undo the explicit Lua truth check only in a condition, where a value
      // and its boolean equivalent have the same meaning.
      const fn = n.type === 'Call' && n.func.type === 'Paren' && n.func.value;
      const single = fn && fn.type === 'Lambda' && fn.args.names.length === 1 && !fn.args.defaults[0] &&
        !fn.args.vararg && !fn.args.kwarg && n.args.length === 1 && !n.keywords.length;
      const body = single ? fn.body : n;
      if (body.type === 'BoolOp' && body.op === 'and') {
        const [a, b] = body.values;
        const test = (e, k) => e.type === 'Compare' && e.ops.length === 1 && e.ops[0] === 'is not' &&
          e.left.type === 'Name' && e.comparators[0].type === 'Const' && e.comparators[0].value === k;
        if (test(a, 'nil') && test(b, 'false') && a.left.id === b.left.id && (!single || a.left.id === fn.args.names[0])) {
          const value = single ? n.args[0] : a.left;
          return negate ? wrap('not ' + this.ex(value, scope, L.unary), L.unary) : this.ex(value, scope, min);
        }
      }
      // A list-returning world read can be nil in menus. Evaluate the expression exactly once.
      if (t === 'list') return wrap(`#(${this.ex(n, scope, L.or)} or {}) ${negate ? '==' : '>'} 0`, L.cmp);
      if (t === 'dict' && n.type === 'Name') return wrap(`next(${this.ex(n, scope)} or {}) ${negate ? '==' : '~='} nil`, L.cmp);
      if (t === 'num') return wrap(`${this.ex(n, scope, L.cmp + 1)} ${negate ? '==' : '~='} 0`, L.cmp);
      if (t === 'str') return wrap(`${this.ex(n, scope)} ${negate ? '==' : '~='} ""`, L.cmp);
      if (n.type === 'BoolOp' && !negate) {
        const p = n.op === 'and' ? L.and : L.or;
        return wrap(`${this.truth(n.values[0], scope, false, p)} ${n.op} ${this.truth(n.values[1], scope, false, p + 1)}`, p);
      }
      if (negate) {
        if (n.type === 'Compare' && n.ops.length === 1 && ['==', 'is', '!=', 'is not'].includes(n.ops[0])) {
          const flip = { '==': '!=', is: 'is not', '!=': '==', 'is not': 'is' }[n.ops[0]];
          return wrap(this.ex({ ...n, ops: [flip] }, scope), L.cmp);
        }
        return wrap(`not ${this.ex(n, scope, L.unary)}`, L.unary);
      }
      return this.ex(n, scope, min);
    }

    // ---------------------------------------------------------------- expressions
    ex(n, scope, min = 0) {
      const r = this.e(n, scope);
      return r.p < min ? `(${r.c})` : r.c;
    }
    // range() always excludes the stop value. Evaluate a non-literal step once and reject zero.
    rangeHead(name, args, scope) {
      if (!args.length || args.length > 3) throw new Error('range() needs one to three arguments');
      const from = args.length === 1 ? '0' : this.ex(args[0], scope);
      const stop = args.length === 1 ? args[0] : args[1];
      const step = args[2] && this.ex(args[2], scope);
      if (!step || (/^-?\d+$/.test(step) && Number(step) !== 0)) {
        const to = this.plusCode(stop, Number(step) < 0 ? 1 : -1, scope);
        return `for ${name} = ${from}, ${to}${step ? ', ' + step : ''} do`;
      }
      return `for ${name} in (function(i, stop, step) assert(step ~= 0, "range() step cannot be zero") assert(type(step) == "number" and step % 1 == 0, "range() step must be an integer") return function() if (step > 0 and i < stop) or (step < 0 and i > stop) then local v = i i = i + step return v end end end)(${from}, ${this.ex(stop, scope)}, ${step}) do`;
    }
    plusCode(n, k, scope) {
      if (n.type === 'Num' && /^\d+$/.test(n.raw)) return String(+n.raw + k);
      if (n.type === 'BinOp' && (n.op === '+' || n.op === '-') && n.right.type === 'Num' && /^\d+$/.test(n.right.raw)) {
        const total = (n.op === '+' ? +n.right.raw : -n.right.raw) + k;
        const left = this.ex(n.left, scope, L.add);
        return total === 0 ? left : `${left} ${total > 0 ? '+' : '-'} ${Math.abs(total)}`;
      }
      if (n.type === 'Call' && n.func.type === 'Name' && n.func.id === 'len' && k === -1) return `#${this.ex(n.args[0], scope, L.unary)} - 1`;
      return `${this.ex(n, scope, L.add)} ${k > 0 ? '+' : '-'} ${Math.abs(k)}`;
    }
    isIdxExpr(n, scope) {
      const has = id => scope && this.chainHas(scope, 'idx', id);
      if (n.type === 'Name') return has(n.id);
      if (n.type === 'BinOp' && (n.op === '+' || n.op === '-')) return this.isIdxExpr(n.left, scope) || this.isIdxExpr(n.right, scope);
      return false;
    }
    chainHas(scope, key, id) { for (let s = scope; s; s = s.parent) if (s[key].includes(id)) return true; return false; }

    subscript(n, scope) {
      const raw = this.ex(n.value, scope, L.atom);
      const base = ['List', 'Tuple', 'Str', 'Dict'].includes(n.value.type) ? `(${raw})` : raw;
      const kind = this.typeOf(n.value, scope);
      const sl = n.slice;
      if (sl.type === 'Slice') {
        const isStr = this.typeOf(n.value, scope) !== 'list';
        const step = sl.step ? this.ex(sl.step, scope) : null;
        if (step === '-1' || (sl.step && sl.step.type === 'UnaryOp' && sl.step.op === '-' && sl.step.operand.raw === '1')) {
          if (!sl.lower && !sl.upper) return isStr ? `${base}:reverse()` : `table.reverse(${base})`;
        }
        const neg = x => x && x.type === 'UnaryOp' && x.op === '-' && x.operand.type === 'Num';
        const lo = sl.lower ? (neg(sl.lower) ? (isStr ? `-${sl.lower.operand.raw}` : `#${base} - ${sl.lower.operand.raw} + 1`) : this.plusCode(sl.lower, 1, scope)) : '1';
        let hi = null;
        if (sl.upper) hi = neg(sl.upper) ? (isStr ? `-${+sl.upper.operand.raw + 1}` : `#${base} - ${sl.upper.operand.raw}`) : this.ex(sl.upper, scope);
        if (isStr) return `${base}:sub(${lo}${hi ? ', ' + hi : ''})`;
        return `{unpack(${base}, ${lo}${hi ? ', ' + hi : ''})}`;
      }
      if (sl.type === 'Str') return isIdent(sl.value) ? `${base}.${sl.value}` : `${base}[${luaStr(sl.value)}]`;
      if (kind === 'dict') return `${base}[${this.ex(sl, scope)}]`;
      if (kind === 'str') {
        const i = this.ex(sl, scope);
        if (/^-?\d+$/.test(i)) {
          const pos = Number(i) < 0 ? i : String(Number(i) + 1);
          return `${base}:sub(${pos}, ${pos})`;
        }
        return `(function(s, i) if i >= 0 then i = i + 1 end return s:sub(i, i) end)(${base}, ${i})`;
      }
      if (sl.type === 'Num' && /^\d+$/.test(sl.raw)) return `${base}[${+sl.raw + 1}]`;
      if (sl.type === 'UnaryOp' && sl.op === '-' && sl.operand.type === 'Num') {
        const k = +sl.operand.raw - 1;
        return `${base}[#${base}${k ? ' - ' + k : ''}]`;
      }
      if (sl.type === 'Name' && this.chainHas(scope, 'shifted', sl.id)) return `${base}[${luaName(sl.id)}]`;
      if (this.isIdxExpr(sl, scope) || (sl.type === 'Call' && sl.func.type === 'Name' && sl.func.id === 'len')) return `${base}[${this.plusCode(sl, 1, scope)}]`;
      if (kind === 'list' && sl.type === 'Name') {
        const i = this.ex(sl, scope);
        return `${base}[(${i} < 0 and #${base} or 0) + ${i} + 1]`;
      }
      if (kind === 'list') return `${base}[${this.plusCode(sl, 1, scope)}]`;
      return `${base}[${this.ex(sl, scope)}]`;
    }

    e(n, scope) {
      const atom = c => ({ c, p: L.atom });
      const E = (x, m = 0) => this.ex(x, scope, m);
      switch (n.type) {
        case 'Const': return atom(n.value);
        case 'Num': {
          let raw = n.raw;
          if (/^0[oO]/.test(raw)) raw = String(parseInt(raw.slice(2), 8));
          if (/^0[bB]/.test(raw)) raw = String(parseInt(raw.slice(2), 2));
          return atom(raw.replace(/j$/, ''));
        }
        case 'Str': return atom(luaStr(n.value));
        case 'FStr': return this.fstring(n, scope);
        case 'Paren': return atom(`(${E(n.value)})`);
        case 'Name': {
          if (this.chainHas(scope, 'shifted', n.id)) return { c: `${luaName(n.id)} - 1`, p: L.add };
          return atom(luaName(n.id));
        }
        case 'Attribute': {
          if (n.value.type === 'Name' && ['math', 'random', 'time'].includes(n.value.id) && !this.lookup(scope, n.value.id)) return atom(this.moduleAttr(n.value.id, n.attr));
          return atom(`${E(n.value, L.atom)}.${n.attr}`);
        }
        case 'Subscript': return atom(this.subscript(n, scope));
        case 'Call': return this.call(n, scope);
        case 'List': return atom(`{${n.elts.map(x => (x.type === 'Starred' ? `unpack(${E(x.value)})` : E(x))).join(', ')}}`);
        case 'Tuple': return atom(`{${n.elts.map(x => E(x)).join(', ')}}`);
        case 'Dict': {
          const items = n.keys.map((k, i) => {
            const v = E(n.values[i]);
            if (k.type === 'Str' && isIdent(k.value)) return `${k.value} = ${v}`;
            return `[${E(k)}] = ${v}`;
          });
          return atom(items.length ? `{ ${items.join(', ')} }` : '{}');
        }
        case 'Lambda': {
          const fs = new Scope(scope, 'function', n);
          n.args.names.forEach(a => { fs.locals.add(a); fs.declared.add(a); });
          return { c: `function(${this.funcParams(n.args).join(', ')}) return ${this.ex(n.body, fs)} end`, p: L.atom - 1 };
        }
        case 'IfExp': {
          const body = n.body;
          // 'and a or b' loses a false or nil result, e.g. a model's HideInFirstPerson setting.
          if (!['Num', 'Str', 'List', 'Dict', 'Tuple'].includes(body.type) && !(body.type === 'Const' && body.value === 'true')) {
            return atom(`(function() if ${this.truth(n.test, scope)} then return (${E(body)}) end return (${E(n.orelse)}) end)()`);
          }
          return { c: `${this.truth(n.test, scope, false, L.and + 1)} and ${E(body, L.and + 1)} or ${E(n.orelse, L.or + 1)}`, p: L.or };
        }
        case 'BoolOp': {
          const p = n.op === 'and' ? L.and : L.or;
          return { c: `${E(n.values[0], p)} ${n.op} ${E(n.values[1], p + 1)}`, p };
        }
        case 'UnaryOp':
          if (n.op === 'not') { const c = this.truth(n.operand, scope, true, 0); return { c, p: /^not /.test(c) ? L.unary : L.cmp }; }
          // Parenthesize nested signs. Two adjacent minus signs would start a Lua comment.
          if (n.op === '-') return { c: `-${E(n.operand, L.unary + 1)}`, p: L.unary };
          if (n.op === '+') return this.e(n.operand, scope);
          throw new PyError(0, "the '~' operator is not supported");
        case 'BinOp': return this.binop(n, scope);
        case 'Compare': return this.compare(n, scope);
        case 'ListComp': case 'GeneratorExp': return atom(this.comprehension(n, scope));
        case 'DictComp': return atom(this.comprehension(n, scope));
        case 'Starred': return atom(`unpack(${E(n.value)})`);
        case 'Slice': return atom('nil');
        default: throw new PyError(0, `${n.type} is not supported`);
      }
    }

    moduleAttr(mod, attr) {
      if (mod === 'math') return { inf: 'math.huge', e: 'math.exp(1)', tau: '(2 * math.pi)' }[attr] || `math.${attr}`;
      if (mod === 'random') return { random: 'math.random', randint: 'math.random' }[attr] || `math.${attr}`;
      if (mod === 'time') return { time: 'os.time', sleep: 'wait', perf_counter: 'os.clock', monotonic: 'os.clock' }[attr] || `os.${attr}`;
      return `${mod}.${attr}`;
    }

    binop(n, scope) {
      const E = (x, m) => this.ex(x, scope, m);
      const lt = this.typeOf(n.left, scope), rt = this.typeOf(n.right, scope);
      switch (n.op) {
        case '+':
          if (lt === 'str' || rt === 'str') {
            const parts = [];
            const flat = x => { if (x.type === 'BinOp' && x.op === '+' && (this.typeOf(x, scope) === 'str')) { flat(x.left); flat(x.right); } else parts.push(x); };
            flat(n);
            return { c: parts.map(p => this.ex(p, scope, L.concat + 1)).join(' .. '), p: L.concat };
          }
          return { c: `${E(n.left, L.add)} + ${E(n.right, L.add + 1)}`, p: L.add };
        case '-': return { c: `${E(n.left, L.add)} - ${E(n.right, L.add + 1)}`, p: L.add };
        case '*':
          if (lt === 'str') return { c: `string.rep(${E(n.left)}, ${E(n.right)})`, p: L.atom };
          if (lt === 'list' && n.left.type === 'List' && n.left.elts.length === 1) return { c: `table.create(${E(n.right)}, ${E(n.left.elts[0])})`, p: L.atom };
          return { c: `${E(n.left, L.mul)} * ${E(n.right, L.mul + 1)}`, p: L.mul };
        case '/': return { c: `${E(n.left, L.mul)} / ${E(n.right, L.mul + 1)}`, p: L.mul };
        case '//': return { c: `math.floor(${E(n.left, L.mul)} / ${E(n.right, L.mul + 1)})`, p: L.atom };
        case '%':
          if (lt === 'str') {
            const args = n.right.type === 'Tuple' ? n.right.elts.map(x => this.fmtArg(x, scope)) : [this.fmtArg(n.right, scope)];
            return { c: `string.format(${E(n.left)}, ${args.join(', ')})`, p: L.atom };
          }
          return { c: `${E(n.left, L.mul)} % ${E(n.right, L.mul + 1)}`, p: L.mul };
        case '**': return { c: `${E(n.left, L.pow + 1)} ^ ${E(n.right, L.pow)}`, p: L.pow };
        default: throw new PyError(0, `the '${n.op}' operator is not supported (Lua 5.1 has no bit operators)`);
      }
    }
    fmtArg(x, scope) { return this.typeOf(x, scope) === 'num' || this.typeOf(x, scope) === 'str' ? this.ex(x, scope) : this.ex(x, scope); }

    compare(n, scope) {
      const parts = [];
      let left = n.left;
      n.ops.forEach((op, i) => {
        const right = n.comparators[i];
        parts.push(this.cmpOne(left, op, right, scope));
        left = right;
      });
      if (parts.length === 1) return parts[0];
      return { c: parts.map(p => (p.p <= L.and ? `(${p.c})` : p.c)).join(' and '), p: L.and };
    }
    cmpOne(a, op, b, scope) {
      const E = (x, m = L.cmp + 1) => this.ex(x, scope, m);
      const map = { '==': '==', '!=': '~=', '<': '<', '>': '>', '<=': '<=', '>=': '>=', is: '==', 'is not': '~=' };
      if (map[op]) return { c: `${E(a)} ${map[op]} ${E(b)}`, p: L.cmp };
      const neg = op === 'not in';
      const bt = this.typeOf(b, scope);
      let c;
      if (bt === 'str') c = `${E(b, L.atom)}:find(${this.ex(a, scope)}, 1, true) ${neg ? '==' : '~='} nil`;
      else if (bt === 'dict') c = `${E(b, L.atom)}[${this.ex(a, scope)}] ${neg ? '==' : '~='} nil`;
      else c = `table.find(${this.ex(b, scope)}, ${this.ex(a, scope)}) ${neg ? '==' : '~='} nil`;
      return { c, p: L.cmp };
    }

    fstring(n, scope) {
      const hasSpec = n.parts.some(p => typeof p !== 'string' && p.spec);
      if (hasSpec) {
        let fmt = '';
        const args = [];
        for (const p of n.parts) {
          if (typeof p === 'string') { fmt += p.replace(/%/g, '%%'); continue; }
          const spec = this.luaSpec(p.spec);
          fmt += spec || '%s';
          args.push(spec && spec !== '%s' ? this.ex(p.expr, scope) : this.strOf(p, scope));
        }
        return { c: `string.format(${luaStr(fmt)}, ${args.join(', ')})`, p: L.atom };
      }
      const parts = n.parts.filter(p => p !== '').map(p => (typeof p === 'string' ? luaStr(p) : this.strOf(p, scope)));
      if (!parts.length) return { c: '""', p: L.atom };
      if (parts.length === 1) return { c: typeof n.parts[0] === 'string' ? parts[0] : parts[0], p: L.atom };
      return { c: parts.join(' .. '), p: L.concat };
    }
    strOf(p, scope) {
      if (p.conv === 'r' && this.typeOf(p.expr, scope) === 'str') return `string.format("%q", ${this.ex(p.expr, scope)})`;
      if (this.typeOf(p.expr, scope) === 'str') return this.ex(p.expr, scope, L.concat + 1);
      return `tostring(${this.ex(p.expr, scope)})`;
    }
    luaSpec(spec) {
      if (!spec) return null;
      const m = spec.match(/^([<>^]?)(\d*)(,?)(?:\.(\d+))?([fdeEgsx%]?)$/);
      if (!m) return '%s';
      const [, align, width, , prec, type] = m;
      const flag = align === '<' ? '-' : '';
      if (type === 'f' || (prec && !type)) return `%${flag}${width}.${prec || 6}f`;
      if (type === 'd') return `%${flag}${width}d`;
      if (type === 'x') return `%${flag}${width}x`;
      if (type === 'e' || type === 'E' || type === 'g') return `%${flag}${width}${prec ? '.' + prec : ''}${type}`;
      if (width) return `%${flag}${width}s`;
      return '%s';
    }

    comprehension(n, scope) {
      const cs = new Scope(scope, 'function', n);
      let inner;
      if (n.type === 'DictComp') inner = `r[${this.ex(n.key, cs)}] = ${this.ex(n.value, cs)}`;
      else inner = `r[#r + 1] = ${this.ex(n.elt, cs)}`;
      // build from the innermost loop outwards
      let code = inner;
      for (let i = n.generators.length - 1; i >= 0; i--) {
        const g = n.generators[i];
        if (g.ifs.length) code = `if ${g.ifs.map(c => this.ex(c, cs, L.and + 1)).join(' and ')} then ${code} end`;
        code = `${this.loopHead(g, cs)} ${code} end`;
      }
      return `(function() local r = {} ${code} return r end)()`;
    }
    loopHead(g, scope) {
      const t = g.target, it = g.iter;
      const names = t.type === 'Tuple' ? t.elts.map(e => luaName(e.id)) : [luaName(t.id)];
      const call = it.type === 'Call' && it.func.type === 'Name' ? it.func.id : null;
      const meth = it.type === 'Call' && it.func.type === 'Attribute' ? it.func.attr : null;
      if (call === 'range' && names.length === 1) {
        return this.rangeHead(names[0], it.args, scope);
      }
      if (meth === 'items' && names.length === 2) return `for ${names[0]}, ${names[1]} in pairs(${this.ex(it.func.value, scope)}) do`;
      if (call === 'enumerate' && names.length === 2) return `for ${names[0]}, ${names[1]} in ipairs(${this.ex(it.args[0], scope)}) do`;
      if (this.typeOf(it, scope) === 'dict' && names.length === 1) return `for ${names[0]} in pairs(${this.ex(it, scope)}) do`;
      if (this.typeOf(it, scope) === 'str' && names.length === 1) return `for ${names[0]} in ${this.ex(it, scope, L.atom)}:gmatch(".") do`;
      return `for _, ${names.join(', ')} in ipairs(${this.ex(it, scope)}) do`;
    }

    kwTable(keywords, scope) {
      const items = keywords.filter(k => k.arg).map(k => `${isIdent(k.arg) ? k.arg : `[${luaStr(k.arg)}]`} = ${this.ex(k.value, scope)}`);
      return `{ ${items.join(', ')} }`;
    }
    callArgs(n, scope, paramNames) {
      const args = n.args.map(a => (a.type === 'Starred' ? `unpack(${this.ex(a.value, scope)})` : this.ex(a, scope)));
      if (!n.keywords.length) return args;
      if (paramNames) {
        const slots = args.slice();
        for (const k of n.keywords) {
          const i = paramNames.indexOf(k.arg);
          if (i < 0) { slots.push(this.kwTable([k], scope)); continue; }
          while (slots.length <= i) slots.push('nil');
          slots[i] = this.ex(k.value, scope);
        }
        return slots;
      }
      return args.concat([this.kwTable(n.keywords, scope)]);
    }

    call(n, scope) {
      const atom = c => ({ c, p: L.atom });
      const f = n.func;
      const A = i => (n.args[i] ? this.ex(n.args[i], scope) : 'nil');
      const kw = name => { const k = n.keywords.find(x => x.arg === name); return k ? k.value : null; };
      if (f.type === 'Name' && this.classes.has(f.id)) {
        const owner = this.lookup(scope, f.id);
        if (!owner || owner.kind === 'module') return atom(`${luaName(f.id)}.new(${this.callArgs(n, scope, this.classes.get(f.id).params).join(', ')})`);
      }
      if (f.type === 'Name' && !this.lookup(scope, f.id)) {
        const id = f.id;
        switch (id) {
          case 'print': return atom(`print(${n.args.map(a => this.ex(a, scope)).join(', ')})`);
          case 'len': return { c: `#${this.ex(n.args[0], scope, L.unary)}`, p: L.unary };
          case 'str': return n.args.length ? (this.typeOf(n.args[0], scope) === 'str' ? atom(A(0)) : atom(`tostring(${A(0)})`)) : atom('""');
          case 'repr': return atom(this.typeOf(n.args[0], scope) === 'str' ? `string.format("%q", ${A(0)})` : `tostring(${A(0)})`);
          case 'int': return atom(this.typeOf(n.args[0], scope) === 'str' ? `math.floor(tonumber(${A(0)}))` : `math.floor(${A(0)})`);
          case 'float': return atom(`tonumber(${A(0)})`);
          case 'bool': return n.args.length ? { c: `${this.truth(n.args[0], scope, false, L.and + 1)} and true or false`, p: L.or } : atom('false');
          case 'abs': return atom(`math.abs(${A(0)})`);
          case 'round':
            if (n.args.length < 2) return atom(`math.round(${A(0)})`);
            if (n.args[1].type === 'Num') { const m = 10 ** +n.args[1].raw; return atom(`math.floor(${this.ex(n.args[0], scope, L.mul)} * ${m} + 0.5) / ${m}`); }
            return atom(`math.floor(${this.ex(n.args[0], scope, L.mul)} * 10 ^ ${this.ex(n.args[1], scope, L.pow)} + 0.5) / 10 ^ ${this.ex(n.args[1], scope, L.pow)}`);
          case 'min': case 'max': {
            const key = kw('key');
            const fn = id === 'min' ? 'math.min' : 'math.max';
            if (n.args.length > 1 && !key) return atom(`${fn}(${n.args.map(a => this.ex(a, scope)).join(', ')})`);
            const list = A(0);
            if (!key) return atom(`${fn}(unpack(${list}))`);
            const cmp = id === 'min' ? '<' : '>';
            const k = this.ex(key, scope, L.atom);
            const dflt = kw('default');
            return atom(`(function() local best for _, v in ipairs(${list}) do if best == nil or ${k}(v) ${cmp} ${k}(best) then best = v end end return best${dflt ? ' or ' + this.ex(dflt, scope) : ''} end)()`);
          }
          case 'sum': return atom(`(function() local s = ${n.args[1] ? A(1) : '0'} for _, v in ipairs(${A(0)}) do s = s + v end return s end)()`);
          case 'any': case 'all': {
            const list = A(0);
            return atom(id === 'any' ? `(function() for _, v in ipairs(${list}) do if v then return true end end return false end)()`
              : `(function() for _, v in ipairs(${list}) do if not v then return false end end return true end)()`);
          }
          case 'sorted': {
            const key = kw('key'), rev = kw('reverse');
            const desc = rev && rev.type === 'Const' && rev.value === 'true';
            const keyDef = key ? (key.type === 'Name' ? null : `local key = ${this.ex(key, scope)} `) : '';
            const k = key ? (key.type === 'Name' ? luaName(key.id) : 'key') : null;
            const cmp = key ? `function(a, b) return ${k}(a) ${desc ? '>' : '<'} ${k}(b) end` : desc ? 'function(a, b) return a > b end' : null;
            return atom(`(function() local t = table.clone(${A(0)}) ${keyDef || ''}table.sort(t${cmp ? ', ' + cmp : ''}) return t end)()`);
          }
          case 'reversed': return atom(`table.reverse(${A(0)})`);
          case 'list': return atom(n.args.length ? `table.clone(${A(0)})` : '{}');
          case 'tuple': return atom(n.args.length ? `table.clone(${A(0)})` : '{}');
          case 'dict': return atom(n.keywords.length ? this.kwTable(n.keywords, scope) : n.args.length ? `table.clone(${A(0)})` : '{}');
          case 'set': return atom(n.args.length ? `(function() local r, seen = {}, {} for _, v in ipairs(${A(0)}) do if not seen[v] then seen[v] = true r[#r + 1] = v end end return r end)()` : '{}');
          case 'range': {
            const loop = this.rangeHead('i', n.args, scope);
            return atom(`(function() local r = {} ${loop} r[#r + 1] = i end return r end)()`);
          }
          case 'isinstance': return { c: `getmetatable(${A(0)}) == ${A(1)}`, p: L.cmp };
          case 'hasattr': return { c: `${this.ex(n.args[0], scope, L.atom)}[${A(1)}] ~= nil`, p: L.cmp };
          case 'getattr': {
            const key = `(${A(0)})[${A(1)}]`;
            return n.args[2] ? atom(`(function(v, default) if v == nil then return default end return v end)(${key}, ${A(2)})`) : atom(key);
          }
          case 'setattr': return atom(`rawset(${A(0)}, ${A(1)}, ${A(2)})`);
          case 'callable': return { c: `type(${A(0)}) == "function"`, p: L.cmp };
          case 'chr': return atom(`string.char(${A(0)})`);
          case 'ord': return atom(`string.byte(${A(0)})`);
          case 'divmod': return atom(`{math.floor(${A(0)} / ${A(1)}), ${A(0)} % ${A(1)}}`);
          case 'super': return atom(this.cls && this.cls.base ? this.cls.base : 'nil');
        }
        if (this.classes.has(id)) return atom(`${luaName(id)}.new(${this.callArgs(n, scope, this.classes.get(id).params).join(', ')})`);
      }
      if (f.type === 'Name') {
        const params = this.funcParamsOf(scope, f.id);
        return atom(`${luaName(f.id)}(${this.callArgs(n, scope, params).join(', ')})`);
      }
      if (f.type === 'Attribute') return this.methodCall(n, scope);
      return atom(`${this.ex(f, scope, L.atom)}(${this.callArgs(n, scope).join(', ')})`);
    }
    funcParamsOf(scope, name) { for (let s = scope; s; s = s.parent) if (s.funcs.has(name)) return s.funcs.get(name); return null; }

    rootOf(n) { while (n.type === 'Attribute') n = n.value; return n; }
    depth(n) { let d = 0; while (n.type === 'Attribute') { n = n.value; d++; } return d; }

    methodCall(n, scope) {
      const atom = c => ({ c, p: L.atom });
      const f = n.func;
      const m = f.attr;
      const obj = f.value;
      const o = () => (obj.type === 'Str' ? `(${this.ex(obj, scope)})` : this.ex(obj, scope, L.atom));
      const A = i => (n.args[i] ? this.ex(n.args[i], scope) : 'nil');
      const args = () => this.callArgs(n, scope).join(', ');
      const root = this.rootOf(obj);
      const rootName = root.type === 'Name' ? root.id : null;
      const rootIsLocal = rootName && this.lookup(scope, rootName);

      // super().method(...)
      if (obj.type === 'Call' && obj.func.type === 'Name' && obj.func.id === 'super') {
        const base = this.cls && this.cls.base ? this.cls.base : 'nil';
        return atom(`${base}.${m === '__init__' ? 'new' : m}(self${n.args.length ? ', ' + args() : ''})`);
      }
      // python modules
      if (rootName && !rootIsLocal && obj.type === 'Name' && ['math', 'random', 'time'].includes(rootName)) {
        if (rootName === 'random') {
          if (m === 'randint') return atom(`math.random(${A(0)}, ${A(1)})`);
          if (m === 'random') return atom('math.random()');
          if (m === 'uniform') return { c: `${this.ex(n.args[0], scope, L.add)} + math.random() * (${A(1)} - ${this.ex(n.args[0], scope, L.add)})`, p: L.add };
          if (m === 'choice') { const l = this.ex(n.args[0], scope, L.atom); return atom(`${l}[math.random(#${l})]`); }
        }
        return atom(`${this.moduleAttr(rootName, m)}(${args()})`);
      }
      // Services / Lua libraries / imported modules: dot calls, except signal methods
      const rootType = rootName ? this.typeOfName(scope, rootName) : null;
      if (rootType === 'service' || (rootType === 'library' && obj.type === 'Name')) {
        const colon = SIGNAL_METHODS.has(m) && obj.type === 'Attribute';
        return atom(`${o()}${colon ? ':' : '.'}${m}(${args()})`);
      }
      if (rootName && !rootIsLocal && (rootName === 'Services' || LUA_LIBS.has(rootName) || this.modules.has(rootName) || rootName === 'game')) {
        const colon = SIGNAL_METHODS.has(m) && rootName === 'Services' && this.depth(obj) >= 2;
        return atom(`${o()}${colon ? ':' : '.'}${m}(${args()})`);
      }
      const ot = this.typeOf(obj, scope);
      const kind = ot === 'str' ? 'str' : ot === 'list' ? 'list' : ot === 'dict' ? 'dict'
        : STR_METHODS.has(m) && !LIST_METHODS.has(m) ? 'str' : LIST_METHODS.has(m) ? 'list' : DICT_METHODS.has(m) ? 'dict' : null;
      if (kind === 'str' && STR_METHODS.has(m)) {
        switch (m) {
          case 'upper': case 'lower': return atom(`${o()}:${m}()`);
          case 'strip': return atom(`${o()}:trim()`);
          case 'lstrip': return atom(`${o()}:gsub("^%s+", "")`);
          case 'rstrip': return atom(`${o()}:gsub("%s+$", "")`);
          case 'split':
            if (!n.args.length) return atom(`(function(s) local t = {} for w in s:gmatch("%S+") do t[#t + 1] = w end return t end)(${o()})`);
            if (n.args[0].type === 'Str' && n.args[0].value) return atom(`${o()}:split(${args()})`);
            // A nil separator means whitespace in Python. Keep trailing spaces after the last split.
            return atom(`(function(s, sep, n) if sep ~= nil then assert(sep ~= "", "empty separator") return s:split(sep, n) end `
              + `local t = {} for i, w in s:gmatch("()(%S+)") do if n and n >= 0 and #t >= n then t[#t + 1] = s:sub(i) break end `
              + `t[#t + 1] = w end return t end)(${o()}, ${args()})`);
          case 'join': return atom(`table.concat(${A(0)}, ${this.ex(obj, scope)})`);
          case 'startswith': case 'endswith': return atom(`${o()}:${m}(${A(0)})`);
          case 'replace': {
            // Python searches literal text. Lua patterns and replacement strings both interpret '%'.
            const limit = n.args[2] ? `, (function(n) if n >= 0 then return n end end)(${A(2)})` : '';
            return atom(`(${o()}:gsub(((${A(0)}):gsub("(%W)", "%%%1")), ((${A(1)}):gsub("%%", "%%%%"))${limit}))`);
          }
          case 'count':
            return atom(`(function(s, p) if p == "" then return #s + 1 end local _, n = s:gsub((p:gsub("(%W)", "%%%1")), "") return n end)(${o()}, ${A(0)})`);
          case 'find': return { c: `(${o()}:find(${A(0)}, 1, true) or 0) - 1`, p: L.add };
          case 'isdigit': return { c: `${o()}:match("^%d+$") ~= nil`, p: L.cmp };
          case 'isalpha': return { c: `${o()}:match("^%a+$") ~= nil`, p: L.cmp };
          case 'zfill': return atom(`string.format("%0${n.args[0] && n.args[0].type === 'Num' ? n.args[0].raw : '1'}d", ${o()})`);
          case 'format': {
            if (obj.type === 'Str') {
              let i = 0;
              const pieces = obj.value.split(/(\{[^{}]*\})/);
              const parts = pieces.filter(Boolean).map(p => {
                const mm = p.match(/^\{(\w*)\}$/);
                if (!mm) return luaStr(p);
                const a = mm[1] === '' ? n.args[i++] : /^\d+$/.test(mm[1]) ? n.args[+mm[1]] : (n.keywords.find(k => k.arg === mm[1]) || {}).value;
                return a ? this.strOf({ expr: a }, scope) : '""';
              });
              return { c: parts.join(' .. '), p: L.concat };
            }
            return atom(`${o()}:format(${args()})`);
          }
          default: return atom(`${o()}:${m}(${args()})`);
        }
      }
      if (kind === 'list' && LIST_METHODS.has(m)) {
        switch (m) {
          case 'append': return atom(`table.insert(${o()}, ${A(0)})`);
          case 'insert': return atom(`table.insert(${o()}, ${this.plusCode(n.args[0], 1, scope)}, ${A(1)})`);
          case 'pop': return atom(n.args.length ? `table.remove(${o()}, ${this.plusCode(n.args[0], 1, scope)})` : `table.remove(${o()})`);
          case 'remove': return atom(`table.remove(${o()}, table.find(${o()}, ${A(0)}))`);
          case 'index': return { c: `table.find(${o()}, ${A(0)}) - 1`, p: L.add };
          case 'copy': return atom(`table.clone(${o()})`);
          case 'clear': return atom(`table.clear(${o()})`);
          case 'reverse': return atom(`${o()} = table.reverse(${o()})`);
          case 'count': return atom(`#table.filter(${o()}, function(v) return v == ${A(0)} end)`);
          case 'extend': return atom(`for _, v in ipairs(${A(0)}) do table.insert(${o()}, v) end`);
          case 'sort': {
            const key = n.keywords.find(k => k.arg === 'key'), rev = n.keywords.find(k => k.arg === 'reverse');
            const desc = rev && rev.value.type === 'Const' && rev.value.value === 'true';
            if (!key && !desc) return atom(`table.sort(${o()})`);
            const k = key ? this.ex(key.value, scope, L.atom) : null;
            return atom(`table.sort(${o()}, function(a, b) return ${k ? `${k}(a)` : 'a'} ${desc ? '>' : '<'} ${k ? `${k}(b)` : 'b'} end)`);
          }
        }
      }
      if (kind === 'dict' && DICT_METHODS.has(m)) {
        switch (m) {
          case 'get': {
            const key = this.subscript({ type: 'Subscript', value: obj, slice: n.args[0] }, scope);
            return n.args.length > 1 ? atom(`(function(v, default) if v == nil then return default end return v end)(${key}, ${A(1)})`) : atom(key);
          }
          case 'keys': return atom(`table.keys(${o()})`);
          case 'values': return atom(`table.values(${o()})`);
          case 'items': return atom(`pairs(${o()})`);
          case 'setdefault': return atom(`(function() if ${o()}[${A(0)}] == nil then ${o()}[${A(0)}] = ${A(1)} end return ${o()}[${A(0)}] end)()`);
          case 'update': return atom(`for k, v in pairs(${A(0)}) do ${o()}[k] = v end`);
        }
      }
      // methods of objects: entities, blocks, connections, class instances
      const isClassMethod = this.methods.has(m) || (this.cls && this.cls.methods.has(m) && rootName === 'self');
      const colon = isClassMethod || /^[A-Z]/.test(m);
      const params = isClassMethod ? this.methodParams.get(m) : null;
      return atom(`${o()}${colon ? ':' : '.'}${m}(${this.callArgs(n, scope, params || null).join(', ')})`);
    }
  }

  T.pyToLua = function (src) {
    try { return new Py2Lua(src).run(); } catch (err) {
      if (err instanceof PyError) throw new Error('Python ' + err.message);
      throw err;
    }
  };
  T.PyError = PyError;
})(typeof window !== 'undefined' ? window : globalThis);
