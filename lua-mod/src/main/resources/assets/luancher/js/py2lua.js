'use strict';
var __extends = (this && this.__extends) || (function () {
    var extendStatics = function (d, b) {
        extendStatics = Object.setPrototypeOf ||
            ({ __proto__: [] } instanceof Array && function (d, b) { d.__proto__ = b; }) ||
            function (d, b) { for (var p in b) if (Object.prototype.hasOwnProperty.call(b, p)) d[p] = b[p]; };
        return extendStatics(d, b);
    };
    return function (d, b) {
        if (typeof b !== "function" && b !== null)
            throw new TypeError("Class extends value " + String(b) + " is not a constructor or null");
        extendStatics(d, b);
        function __() { this.constructor = d; }
        d.prototype = b === null ? Object.create(b) : (__.prototype = b.prototype, new __());
    };
})();
var __assign = (this && this.__assign) || function () {
    __assign = Object.assign || function(t) {
        for (var s, i = 1, n = arguments.length; i < n; i++) {
            s = arguments[i];
            for (var p in s) if (Object.prototype.hasOwnProperty.call(s, p))
                t[p] = s[p];
        }
        return t;
    };
    return __assign.apply(this, arguments);
};
var __read = (this && this.__read) || function (o, n) {
    var m = typeof Symbol === "function" && o[Symbol.iterator];
    if (!m) return o;
    var i = m.call(o), r, ar = [], e;
    try {
        while ((n === void 0 || n-- > 0) && !(r = i.next()).done) ar.push(r.value);
    }
    catch (error) { e = { error: error }; }
    finally {
        try {
            if (r && !r.done && (m = i["return"])) m.call(i);
        }
        finally { if (e) throw e.error; }
    }
    return ar;
};
var __spreadArray = (this && this.__spreadArray) || function (to, from, pack) {
    if (pack || arguments.length === 2) for (var i = 0, l = from.length, ar; i < l; i++) {
        if (ar || !(i in from)) {
            if (!ar) ar = Array.prototype.slice.call(from, 0, i);
            ar[i] = from[i];
        }
    }
    return to.concat(ar || Array.prototype.slice.call(from));
};
var __values = (this && this.__values) || function(o) {
    var s = typeof Symbol === "function" && Symbol.iterator, m = s && o[s], i = 0;
    if (m) return m.call(o);
    if (o && typeof o.length === "number") return {
        next: function () {
            if (o && i >= o.length) o = void 0;
            return { value: o && o[i++], done: !o };
        }
    };
    throw new TypeError(s ? "Object is not iterable." : "Symbol.iterator is not defined.");
};
(function (root) {
    var T = root.CodeTranslate = root.CodeTranslate || {};
    var pageReads = new Set(['GetEntityIndex', 'GetLoadedChunks', 'GetOnlinePlayers', 'GetRecipeBook', 'GetAdvancements',
        'GetEquipmentIndex', 'GetActiveCooldowns', 'GetAttributeIndex', 'GetAttributeModifierIndex', 'GetEffectIndex', 'GetCommandChildren',
        'GetRegistries', 'GetRegistryEntries', 'GetRegistryTags', 'GetRegistryTagMembers']);
    var multiReturns = new Set(__spreadArray(__spreadArray([], __read(pageReads), false), ['Trace', 'RequestCommandSuggestions', 'GetChunkSections', 'GetEntityCollisions', 'GetActionStatus'], false));
    var nonLists = new Set(['GetRecipeDetails', 'GetCommandSuggestions', 'GetAddress', 'GetClass', 'GetDetails',
        'GetBounds', 'GetComponents', 'GetSignals', 'GetVariants', 'GetMatrices', 'GetAttributes', 'GetEventStats',
        'GetMovementModes', 'GetStatus', 'GetImageStatus', 'GetTimes']);
    var PyError = (function (_super) {
        __extends(PyError, _super);
        function PyError(line, msg) {
            var _this = _super.call(this, "line ".concat(line, ": ").concat(msg)) || this;
            _this.line = line;
            return _this;
        }
        return PyError;
    }(Error));
    var OPS = ['**=', '//=', '>>=', '<<=', '...', '->', '**', '//', '==', '!=', '<=', '>=', '+=', '-=', '*=', '/=', '%=', '&=', '|=',
        '^=', ':=', '<<', '>>', '+', '-', '*', '/', '%', '@', '<', '>', '=', '(', ')', '[', ']', '{', '}', ',', ':', '.', ';', '|', '&', '^', '~'];
    function tokenize(src) {
        var toks = [], comments = [];
        var lines = src.replace(/\r\n?/g, '\n').split('\n');
        var indents = [0];
        var depth = 0, cont = false;
        var i = 0, ln = 0, line = lines[0] || '';
        var push = function (t, v, extra) { return toks.push(Object.assign({ t: t, v: v, line: ln + 1 }, extra || {})); };
        var _loop_1 = function () {
            line = lines[ln];
            var pos = 0;
            if (depth === 0 && !cont) {
                var m = line.match(/^[ \t]*/)[0];
                var rest = line.slice(m.length);
                if (!rest || rest[0] === '#') {
                    if (rest)
                        comments.push({ line: ln + 1, text: rest.slice(1).replace(/^ /, ''), inline: false });
                    ln++;
                    return "continue";
                }
                var width = m.replace(/\t/g, '    ').length;
                if (width > indents[indents.length - 1]) {
                    indents.push(width);
                    push('indent', width);
                }
                while (width < indents[indents.length - 1]) {
                    indents.pop();
                    push('dedent', width);
                }
                if (width !== indents[indents.length - 1])
                    throw new PyError(ln + 1, 'the indentation does not match any outer level');
                pos = m.length;
            }
            cont = false;
            var sawCode = false;
            while (pos < line.length) {
                var c = line[pos];
                if (c === ' ' || c === '\t') {
                    pos++;
                    continue;
                }
                if (c === '#') {
                    comments.push({ line: ln + 1, text: line.slice(pos + 1).replace(/^ /, ''), inline: sawCode || depth > 0 });
                    break;
                }
                if (c === '\\' && pos === line.length - 1) {
                    cont = true;
                    pos++;
                    break;
                }
                sawCode = true;
                var sm = line.slice(pos).match(/^([rRbBuUfF]{0,2})('''|"""|'|")/);
                if (sm && (sm[1] === '' || /^[rbuf]{1,2}$/i.test(sm[1])) && (sm[1] === '' || !/[A-Za-z0-9_]/.test(line[pos - 1] || ''))) {
                    var prefix = sm[1].toLowerCase(), q = sm[2];
                    var j = pos + sm[0].length, body = '';
                    var startLine = ln + 1;
                    if (q.length === 3) {
                        var text = line.slice(j);
                        var k = text.indexOf(q);
                        while (k < 0) {
                            body += text + '\n';
                            ln++;
                            if (ln >= lines.length)
                                throw new PyError(startLine, 'this """ string is never closed');
                            line = lines[ln];
                            text = line;
                            j = 0;
                            k = text.indexOf(q);
                        }
                        body += text.slice(0, k);
                        pos = j + k + 3;
                    }
                    else {
                        var k = j;
                        while (k < line.length && line[k] !== q) {
                            if (line[k] === '\\')
                                k++;
                            k++;
                        }
                        if (k >= line.length)
                            throw new PyError(ln + 1, 'this string is never closed');
                        body = line.slice(j, k);
                        pos = k + 1;
                    }
                    var raw = prefix.includes('r');
                    if (prefix.includes('f'))
                        push('fstr', body, { raw: raw, line: startLine });
                    else
                        push('str', raw ? body : unescape(body, ln + 1), { line: startLine });
                    continue;
                }
                var nm = line.slice(pos).match(/^(0[xX][0-9a-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|(\d[\d_]*)?\.?\d[\d_]*([eE][+-]?\d+)?j?)/);
                if (nm && nm[0] && /[0-9]/.test(c === '.' ? line[pos + 1] || '' : c)) {
                    push('num', nm[0].replace(/_/g, ''));
                    pos += nm[0].length;
                    continue;
                }
                var id = line.slice(pos).match(/^[A-Za-z_À-￿][A-Za-z0-9_À-￿]*/);
                if (id) {
                    push('name', id[0]);
                    pos += id[0].length;
                    continue;
                }
                var op = OPS.find(function (o) { return line.startsWith(o, pos); });
                if (!op)
                    throw new PyError(ln + 1, "unexpected character '".concat(c, "'"));
                if ('([{'.includes(op))
                    depth++;
                if (')]}'.includes(op))
                    depth = Math.max(0, depth - 1);
                push('op', op);
                pos += op.length;
            }
            if (depth === 0 && !cont && toks.length && toks[toks.length - 1].t !== 'nl' && toks[toks.length - 1].t !== 'indent' && toks[toks.length - 1].t !== 'dedent')
                push('nl', '');
            ln++;
        };
        while (ln < lines.length) {
            _loop_1();
        }
        ln = lines.length - 1;
        if (toks.length && toks[toks.length - 1].t !== 'nl')
            push('nl', '');
        while (indents.length > 1) {
            indents.pop();
            push('dedent', 0);
        }
        push('eof', '');
        return { toks: toks, comments: comments };
    }
    function unescape(s, line) {
        var o = '';
        var map = { n: '\n', t: '\t', r: '\r', '\\': '\\', "'": "'", '"': '"', a: '\x07', b: '\b', f: '\f', v: '\v', '0': '\0', '\n': '' };
        for (var i = 0; i < s.length; i++) {
            if (s[i] !== '\\') {
                o += s[i];
                continue;
            }
            var d = s[++i];
            if (d === 'x') {
                o += String.fromCharCode(parseInt(s.substr(i + 1, 2), 16));
                i += 2;
            }
            else if (d === 'u') {
                o += String.fromCharCode(parseInt(s.substr(i + 1, 4), 16));
                i += 4;
            }
            else if (d in map)
                o += map[d];
            else
                o += '\\' + d;
        }
        return o;
    }
    var Parser = (function () {
        function Parser(toks) {
            this.toks = toks;
            this.i = 0;
        }
        Object.defineProperty(Parser.prototype, "tok", {
            get: function () { return this.toks[this.i]; },
            enumerable: false,
            configurable: true
        });
        Parser.prototype.peek = function (k) {
            if (k === void 0) { k = 1; }
            return this.toks[this.i + k];
        };
        Parser.prototype.next = function () { var t = this.toks[this.i++]; if (t.t !== 'nl' && t.t !== 'indent' && t.t !== 'dedent' && t.t !== 'eof')
            this.lastCode = t.line; return t; };
        Parser.prototype.is = function (t, v) { var x = this.tok; return x.t === t && (v === undefined || x.v === v); };
        Parser.prototype.isOp = function (v) { return this.is('op', v); };
        Parser.prototype.isKw = function (v) { return this.is('name', v); };
        Parser.prototype.accept = function (t, v) { if (this.is(t, v))
            return this.next(); return null; };
        Parser.prototype.expect = function (t, v) {
            if (this.is(t, v))
                return this.next();
            var x = this.tok;
            var what = x.t === 'nl' ? 'end of line' : x.t === 'eof' ? 'end of file' : x.t === 'indent' ? 'an indented line' : "'".concat(x.v, "'");
            throw new PyError(x.line, "expected ".concat(v ? "'" + v + "'" : t, " but found ").concat(what));
        };
        Object.defineProperty(Parser.prototype, "lastLine", {
            get: function () { return this.lastCode || this.toks[Math.max(0, this.i - 1)].line; },
            enumerable: false,
            configurable: true
        });
        Parser.prototype.file = function () {
            var body = [];
            while (!this.is('eof')) {
                if (this.accept('nl'))
                    continue;
                body.push.apply(body, __spreadArray([], __read(this.statement()), false));
            }
            return body;
        };
        Parser.prototype.suite = function () {
            if (!this.is('nl')) {
                var s = this.simpleStatements();
                return s;
            }
            this.expect('nl');
            this.expect('indent');
            var body = [];
            while (!this.is('dedent') && !this.is('eof')) {
                if (this.accept('nl'))
                    continue;
                body.push.apply(body, __spreadArray([], __read(this.statement()), false));
            }
            this.accept('dedent');
            return body;
        };
        Parser.prototype.statement = function () {
            var _this = this;
            var line = this.tok.line;
            var k = this.tok.t === 'name' ? this.tok.v : '';
            var mark = function (s) { s.line = line; s.end = _this.lastLine; return [s]; };
            if (this.isOp('@')) {
                var decos = [];
                while (this.accept('op', '@')) {
                    decos.push(this.test());
                    this.expect('nl');
                }
                var _a = __read(this.statement(), 1), d = _a[0];
                if (d.type !== 'FunctionDef' && d.type !== 'ClassDef')
                    throw new PyError(line, 'a decorator must be followed by def or class');
                d.decorators = decos;
                d.line = line;
                return [d];
            }
            switch (k) {
                case 'if': {
                    this.next();
                    var test = this.namedTest();
                    this.expect('op', ':');
                    var body = this.suite();
                    var node = { type: 'If', test: test, body: body, orelse: [] };
                    var curr = node;
                    while (this.isKw('elif')) {
                        var l = this.next().line;
                        var t = this.namedTest();
                        this.expect('op', ':');
                        var n = { type: 'If', test: t, body: this.suite(), orelse: [], line: l, elif: true };
                        curr.orelse = [n];
                        curr = n;
                    }
                    if (this.isKw('else')) {
                        this.next();
                        this.expect('op', ':');
                        curr.orelse = this.suite();
                        curr.elseLine = this.lastLine;
                    }
                    return mark(node);
                }
                case 'while': {
                    this.next();
                    var test = this.namedTest();
                    this.expect('op', ':');
                    var body = this.suite();
                    var orelse = [];
                    if (this.isKw('else')) {
                        this.next();
                        this.expect('op', ':');
                        orelse = this.suite();
                    }
                    return mark({ type: 'While', test: test, body: body, orelse: orelse });
                }
                case 'for': {
                    this.next();
                    var target = this.targetList();
                    this.expect('name', 'in');
                    var iter = this.testList();
                    this.expect('op', ':');
                    var body = this.suite();
                    if (this.isKw('else')) {
                        this.next();
                        this.expect('op', ':');
                        this.suite();
                    }
                    return mark({ type: 'For', target: target, iter: iter, body: body });
                }
                case 'def': return mark(this.funcDef());
                case 'class': {
                    this.next();
                    var name_1 = this.expect('name').v;
                    var bases = [];
                    if (this.accept('op', '(')) {
                        if (!this.isOp(')'))
                            bases = this.callArgs().args;
                        this.expect('op', ')');
                    }
                    this.expect('op', ':');
                    return mark({ type: 'ClassDef', name: name_1, bases: bases, body: this.suite(), decorators: [] });
                }
                case 'try': {
                    this.next();
                    this.expect('op', ':');
                    var body = this.suite();
                    var handlers = [];
                    var orelse = [], finalbody = [];
                    while (this.isKw('except')) {
                        var l = this.next().line;
                        var type = null, name_2 = null;
                        if (!this.isOp(':')) {
                            type = this.test();
                            if (this.accept('name', 'as'))
                                name_2 = this.expect('name').v;
                        }
                        this.expect('op', ':');
                        handlers.push({ type: type, name: name_2, body: this.suite(), line: l });
                    }
                    if (this.isKw('else')) {
                        this.next();
                        this.expect('op', ':');
                        orelse = this.suite();
                    }
                    if (this.isKw('finally')) {
                        this.next();
                        this.expect('op', ':');
                        finalbody = this.suite();
                    }
                    if (!handlers.length && !finalbody.length)
                        throw new PyError(line, "try needs an 'except' or 'finally'");
                    return mark({ type: 'Try', body: body, handlers: handlers, orelse: orelse, finalbody: finalbody });
                }
                case 'with': throw new PyError(line, "'with' is not supported");
                case 'async': throw new PyError(line, "'async' is not supported");
            }
            return this.simpleStatements();
        };
        Parser.prototype.funcDef = function () {
            this.expect('name', 'def');
            var name = this.expect('name').v;
            this.expect('op', '(');
            var args = this.paramList(')');
            this.expect('op', ')');
            if (this.accept('op', '->'))
                this.test();
            this.expect('op', ':');
            return { type: 'FunctionDef', name: name, args: args, body: this.suite(), decorators: [] };
        };
        Parser.prototype.paramList = function (close) {
            var a = { names: [], defaults: [], vararg: null, kwarg: null };
            while (!this.isOp(close)) {
                if (this.accept('op', '*')) {
                    if (this.is('name'))
                        a.vararg = this.next().v;
                }
                else if (this.accept('op', '**'))
                    a.kwarg = this.expect('name').v;
                else if (this.accept('op', '/')) { }
                else {
                    var n = this.expect('name').v;
                    if (close === ')' && this.accept('op', ':'))
                        this.test();
                    a.names.push(n);
                    a.defaults.push(this.accept('op', '=') ? this.test() : null);
                }
                if (!this.accept('op', ','))
                    break;
            }
            return a;
        };
        Parser.prototype.simpleStatements = function () {
            var out = [];
            do {
                if (this.is('nl'))
                    break;
                var line = this.tok.line;
                var s = this.smallStatement();
                s.line = line;
                s.end = this.lastLine;
                out.push(s);
            } while (this.accept('op', ';'));
            if (!this.is('eof'))
                this.expect('nl');
            return out;
        };
        Parser.prototype.smallStatement = function () {
            var k = this.tok.t === 'name' ? this.tok.v : '';
            switch (k) {
                case 'pass':
                    this.next();
                    return { type: 'Pass' };
                case 'break':
                    this.next();
                    return { type: 'Break' };
                case 'continue':
                    this.next();
                    return { type: 'Continue' };
                case 'return':
                    this.next();
                    return { type: 'Return', value: this.is('nl') || this.isOp(';') ? null : this.testList() };
                case 'global':
                case 'nonlocal': {
                    this.next();
                    var names = [this.expect('name').v];
                    while (this.accept('op', ','))
                        names.push(this.expect('name').v);
                    return { type: k === 'global' ? 'Global' : 'Nonlocal', names: names };
                }
                case 'import': {
                    this.next();
                    var names = [];
                    do {
                        var n = this.expect('name').v;
                        while (this.accept('op', '.'))
                            n += '.' + this.expect('name').v;
                        names.push({ name: n, asname: this.accept('name', 'as') ? this.expect('name').v : null });
                    } while (this.accept('op', ','));
                    return { type: 'Import', names: names };
                }
                case 'from': {
                    this.next();
                    var mod = '';
                    while (this.isOp('.'))
                        mod += this.next().v;
                    if (this.is('name') && !this.isKw('import')) {
                        mod += this.next().v;
                        while (this.accept('op', '.'))
                            mod += '.' + this.expect('name').v;
                    }
                    this.expect('name', 'import');
                    var names = [];
                    if (this.accept('op', '*'))
                        names.push({ name: '*' });
                    else {
                        var paren = this.accept('op', '(');
                        do {
                            if (paren && this.isOp(')'))
                                break;
                            var n = this.expect('name').v;
                            names.push({ name: n, asname: this.accept('name', 'as') ? this.expect('name').v : null });
                        } while (this.accept('op', ','));
                        if (paren)
                            this.expect('op', ')');
                    }
                    return { type: 'ImportFrom', module: mod, names: names };
                }
                case 'raise': {
                    this.next();
                    if (this.is('nl') || this.isOp(';'))
                        return { type: 'Raise', exc: null };
                    var exc = this.test();
                    if (this.accept('name', 'from'))
                        this.test();
                    return { type: 'Raise', exc: exc };
                }
                case 'assert': {
                    this.next();
                    var test = this.test();
                    return { type: 'Assert', test: test, msg: this.accept('op', ',') ? this.test() : null };
                }
                case 'del': {
                    this.next();
                    return { type: 'Delete', targets: this.exprListItems() };
                }
            }
            var first = this.testListStar();
            if (this.isOp('=')) {
                var targets = [first];
                var value = void 0;
                while (this.accept('op', '=')) {
                    value = this.testListStar();
                    targets.push(value);
                }
                targets.pop();
                return { type: 'Assign', targets: targets, value: value };
            }
            var aug = this.tok.t === 'op' && /^(\+|-|\*|\/|\/\/|%|\*\*|&|\||\^|<<|>>)=$/.test(this.tok.v) ? this.next().v : null;
            if (aug)
                return { type: 'AugAssign', target: first, op: aug.slice(0, -1), value: this.testList() };
            if (this.accept('op', ':')) {
                this.test();
                if (this.accept('op', '='))
                    return { type: 'Assign', targets: [first], value: this.testList() };
                return { type: 'Pass' };
            }
            return { type: 'Expr', value: first };
        };
        Parser.prototype.exprListItems = function () {
            var items = [this.bitOr()];
            while (this.accept('op', ',')) {
                if (this.is('nl'))
                    break;
                items.push(this.bitOr());
            }
            return items;
        };
        Parser.prototype.targetList = function () {
            var items = [this.targetItem()];
            var tuple = false;
            while (this.accept('op', ',')) {
                tuple = true;
                if (this.isKw('in') || this.isOp('='))
                    break;
                items.push(this.targetItem());
            }
            return tuple ? { type: 'Tuple', elts: items } : items[0];
        };
        Parser.prototype.targetItem = function () { if (this.accept('op', '*'))
            return { type: 'Starred', value: this.bitOr() }; return this.bitOr(); };
        Parser.prototype.testList = function () {
            var first = this.test();
            if (!this.isOp(','))
                return first;
            var elts = [first];
            while (this.accept('op', ',')) {
                if (this.endOfList())
                    break;
                elts.push(this.test());
            }
            return { type: 'Tuple', elts: elts };
        };
        Parser.prototype.testListStar = function () {
            var _this = this;
            var one = function () { return (_this.accept('op', '*') ? { type: 'Starred', value: _this.bitOr() } : _this.test()); };
            var first = one();
            if (!this.isOp(','))
                return first;
            var elts = [first];
            while (this.accept('op', ',')) {
                if (this.endOfList() || this.isOp('='))
                    break;
                elts.push(one());
            }
            return { type: 'Tuple', elts: elts };
        };
        Parser.prototype.endOfList = function () { return this.is('nl') || this.is('eof') || this.isOp(')') || this.isOp(']') || this.isOp('}') || this.isOp(':') || this.isOp(';'); };
        Parser.prototype.namedTest = function () {
            if (this.is('name') && this.peek().t === 'op' && this.peek().v === ':=')
                throw new PyError(this.tok.line, "the walrus operator ':=' is not supported");
            return this.test();
        };
        Parser.prototype.test = function () {
            if (this.isKw('lambda')) {
                this.next();
                var args = this.paramList(':');
                this.expect('op', ':');
                return { type: 'Lambda', args: args, body: this.test() };
            }
            var e = this.orTest();
            if (this.isKw('if')) {
                this.next();
                var cond = this.orTest();
                this.expect('name', 'else');
                return { type: 'IfExp', test: cond, body: e, orelse: this.test() };
            }
            return e;
        };
        Parser.prototype.orTest = function () {
            var e = this.andTest();
            while (this.isKw('or')) {
                this.next();
                e = { type: 'BoolOp', op: 'or', values: [e, this.andTest()] };
            }
            return e;
        };
        Parser.prototype.andTest = function () {
            var e = this.notTest();
            while (this.isKw('and')) {
                this.next();
                e = { type: 'BoolOp', op: 'and', values: [e, this.notTest()] };
            }
            return e;
        };
        Parser.prototype.notTest = function () {
            if (this.isKw('not')) {
                this.next();
                return { type: 'UnaryOp', op: 'not', operand: this.notTest() };
            }
            return this.comparison();
        };
        Parser.prototype.comparison = function () {
            var left = this.bitOr();
            var ops = [], comps = [];
            for (;;) {
                var op = null;
                if (this.tok.t === 'op' && ['<', '>', '==', '>=', '<=', '!='].includes(this.tok.v))
                    op = this.next().v;
                else if (this.isKw('in')) {
                    this.next();
                    op = 'in';
                }
                else if (this.isKw('not') && this.peek().t === 'name' && this.peek().v === 'in') {
                    this.next();
                    this.next();
                    op = 'not in';
                }
                else if (this.isKw('is')) {
                    this.next();
                    op = this.accept('name', 'not') ? 'is not' : 'is';
                }
                if (!op)
                    break;
                ops.push(op);
                comps.push(this.bitOr());
            }
            return ops.length ? { type: 'Compare', left: left, ops: ops, comparators: comps } : left;
        };
        Parser.prototype.bitOr = function () {
            var e = this.arith();
            while (this.tok.t === 'op' && ['|', '&', '^', '<<', '>>'].includes(this.tok.v)) {
                var op = this.next().v;
                e = { type: 'BinOp', op: op, left: e, right: this.arith() };
            }
            return e;
        };
        Parser.prototype.arith = function () {
            var e = this.term();
            while (this.isOp('+') || this.isOp('-')) {
                var op = this.next().v;
                e = { type: 'BinOp', op: op, left: e, right: this.term() };
            }
            return e;
        };
        Parser.prototype.term = function () {
            var e = this.factor();
            while (this.tok.t === 'op' && ['*', '/', '//', '%', '@'].includes(this.tok.v)) {
                var op = this.next().v;
                e = { type: 'BinOp', op: op, left: e, right: this.factor() };
            }
            return e;
        };
        Parser.prototype.factor = function () {
            if (this.isOp('-') || this.isOp('+') || this.isOp('~')) {
                var op = this.next().v;
                return { type: 'UnaryOp', op: op, operand: this.factor() };
            }
            return this.power();
        };
        Parser.prototype.power = function () {
            var e = this.atomExpr();
            if (this.accept('op', '**'))
                return { type: 'BinOp', op: '**', left: e, right: this.factor() };
            return e;
        };
        Parser.prototype.atomExpr = function () {
            var e = this.atom();
            for (;;) {
                if (this.accept('op', '(')) {
                    var a = this.callArgs();
                    this.expect('op', ')');
                    e = { type: 'Call', func: e, args: a.args, keywords: a.keywords };
                }
                else if (this.accept('op', '[')) {
                    var s = this.subscript();
                    this.expect('op', ']');
                    e = { type: 'Subscript', value: e, slice: s };
                }
                else if (this.accept('op', '.')) {
                    e = { type: 'Attribute', value: e, attr: this.expect('name').v };
                }
                else
                    break;
            }
            return e;
        };
        Parser.prototype.subscript = function () {
            var _this = this;
            var one = function () {
                var lower = null, upper = null, step = null;
                if (!_this.isOp(':')) {
                    lower = _this.test();
                    if (!_this.isOp(':'))
                        return lower;
                }
                _this.expect('op', ':');
                if (!_this.isOp(']') && !_this.isOp(':') && !_this.isOp(','))
                    upper = _this.test();
                if (_this.accept('op', ':')) {
                    if (!_this.isOp(']') && !_this.isOp(','))
                        step = _this.test();
                }
                return { type: 'Slice', lower: lower, upper: upper, step: step };
            };
            var first = one();
            if (!this.isOp(','))
                return first;
            var elts = [first];
            while (this.accept('op', ',')) {
                if (this.isOp(']'))
                    break;
                elts.push(one());
            }
            return { type: 'Tuple', elts: elts };
        };
        Parser.prototype.callArgs = function () {
            var args = [], keywords = [];
            while (!this.isOp(')')) {
                if (this.accept('op', '*'))
                    args.push({ type: 'Starred', value: this.test() });
                else if (this.accept('op', '**'))
                    keywords.push({ arg: null, value: this.test() });
                else if (this.is('name') && this.peek().t === 'op' && this.peek().v === '=') {
                    var k = this.next().v;
                    this.next();
                    keywords.push({ arg: k, value: this.test() });
                }
                else {
                    var a = this.test();
                    if (this.isKw('for'))
                        a = this.compFor('GeneratorExp', a);
                    args.push(a);
                }
                if (!this.accept('op', ','))
                    break;
            }
            return { args: args, keywords: keywords };
        };
        Parser.prototype.compFor = function (type, elt, value) {
            var generators = [];
            while (this.isKw('for')) {
                this.next();
                var target = this.targetList();
                this.expect('name', 'in');
                var iter = this.orTest();
                var ifs = [];
                while (this.isKw('if')) {
                    this.next();
                    ifs.push(this.orTestNoCond());
                }
                generators.push({ target: target, iter: iter, ifs: ifs });
            }
            return value ? { type: type, key: elt, value: value, generators: generators } : { type: type, elt: elt, generators: generators };
        };
        Parser.prototype.orTestNoCond = function () { return this.orTest(); };
        Parser.prototype.atom = function () {
            var t = this.tok;
            if (t.t === 'op') {
                if (t.v === '(') {
                    this.next();
                    if (this.accept('op', ')'))
                        return { type: 'Tuple', elts: [] };
                    var first = this.isOp('*') ? (this.next(), { type: 'Starred', value: this.bitOr() }) : this.namedTest();
                    if (this.isKw('for')) {
                        var g = this.compFor('GeneratorExp', first);
                        this.expect('op', ')');
                        return g;
                    }
                    if (this.accept('op', ')'))
                        return { type: 'Paren', value: first };
                    var elts = [first];
                    while (this.accept('op', ',')) {
                        if (this.isOp(')'))
                            break;
                        elts.push(this.test());
                    }
                    this.expect('op', ')');
                    return { type: 'Tuple', elts: elts };
                }
                if (t.v === '[') {
                    this.next();
                    if (this.accept('op', ']'))
                        return { type: 'List', elts: [] };
                    var first = this.isOp('*') ? (this.next(), { type: 'Starred', value: this.bitOr() }) : this.test();
                    if (this.isKw('for')) {
                        var g = this.compFor('ListComp', first);
                        this.expect('op', ']');
                        return g;
                    }
                    var elts = [first];
                    while (this.accept('op', ',')) {
                        if (this.isOp(']'))
                            break;
                        elts.push(this.isOp('*') ? (this.next(), { type: 'Starred', value: this.bitOr() }) : this.test());
                    }
                    this.expect('op', ']');
                    return { type: 'List', elts: elts };
                }
                if (t.v === '{') {
                    this.next();
                    if (this.accept('op', '}'))
                        return { type: 'Dict', keys: [], values: [] };
                    if (this.accept('op', '**'))
                        throw new PyError(t.line, "'**' in a dict is not supported");
                    var k = this.test();
                    if (this.accept('op', ':')) {
                        var v = this.test();
                        if (this.isKw('for')) {
                            var g = this.compFor('DictComp', k, v);
                            this.expect('op', '}');
                            return g;
                        }
                        var keys = [k], values = [v];
                        while (this.accept('op', ',')) {
                            if (this.isOp('}'))
                                break;
                            keys.push(this.test());
                            this.expect('op', ':');
                            values.push(this.test());
                        }
                        this.expect('op', '}');
                        return { type: 'Dict', keys: keys, values: values };
                    }
                    if (this.isKw('for')) {
                        var g = this.compFor('ListComp', k);
                        this.expect('op', '}');
                        return g;
                    }
                    var elts = [k];
                    while (this.accept('op', ',')) {
                        if (this.isOp('}'))
                            break;
                        elts.push(this.test());
                    }
                    this.expect('op', '}');
                    return { type: 'List', elts: elts, set: true };
                }
                if (t.v === '...') {
                    this.next();
                    return { type: 'Const', value: 'nil' };
                }
                throw new PyError(t.line, "unexpected '".concat(t.v, "'"));
            }
            if (t.t === 'num') {
                this.next();
                return { type: 'Num', raw: t.v };
            }
            if (t.t === 'str' || t.t === 'fstr') {
                var parts = [];
                while (this.is('str') || this.is('fstr'))
                    parts.push(this.next());
                if (parts.every(function (p) { return p.t === 'str'; }))
                    return { type: 'Str', value: parts.map(function (p) { return p.v; }).join('') };
                return { type: 'FStr', parts: [].concat.apply([], __spreadArray([], __read(parts.map(function (p) { return (p.t === 'str' ? [p.v] : fstringParts(p.v, p.raw, p.line)); })), false)) };
            }
            if (t.t === 'name') {
                if (['None', 'True', 'False'].includes(t.v)) {
                    this.next();
                    return { type: 'Const', value: t.v === 'None' ? 'nil' : t.v.toLowerCase() };
                }
                if (['def', 'class', 'if', 'else', 'elif', 'for', 'while', 'return', 'import', 'from', 'in', 'is', 'and', 'or', 'not', 'try', 'except', 'finally', 'pass', 'break', 'continue', 'global', 'nonlocal', 'del', 'raise', 'assert', 'with', 'yield', 'lambda', 'as'].includes(t.v)) {
                    throw new PyError(t.line, t.v === 'yield' ? "'yield' (generators) is not supported" : "unexpected '".concat(t.v, "'"));
                }
                this.next();
                return { type: 'Name', id: t.v };
            }
            if (t.t === 'nl')
                throw new PyError(t.line, 'the line ends too early');
            if (t.t === 'indent')
                throw new PyError(t.line, 'unexpected indentation');
            throw new PyError(t.line, 'unexpected end of the file');
        };
        return Parser;
    }());
    function fstringParts(body, raw, line) {
        var out = [];
        var lit = '', i = 0;
        var flush = function () { if (lit)
            out.push(raw ? lit : unescape(lit, line)); lit = ''; };
        while (i < body.length) {
            var c = body[i];
            if (c === '{' && body[i + 1] === '{') {
                lit += '{';
                i += 2;
                continue;
            }
            if (c === '}' && body[i + 1] === '}') {
                lit += '}';
                i += 2;
                continue;
            }
            if (c !== '{') {
                lit += c;
                i++;
                continue;
            }
            flush();
            var depth = 0, j = i + 1, q = null, exprEnd = -1, specStart = -1, conv = null;
            for (; j < body.length; j++) {
                var d = body[j];
                if (q) {
                    if (d === q)
                        q = null;
                    continue;
                }
                if (d === '"' || d === "'") {
                    q = d;
                    continue;
                }
                if ('([{'.includes(d))
                    depth++;
                else if (')]'.includes(d))
                    depth--;
                else if (d === '}') {
                    if (depth === 0)
                        break;
                    depth--;
                }
                else if (depth === 0 && d === '!' && body[j + 1] !== '=' && exprEnd < 0) {
                    exprEnd = j;
                    conv = body[j + 1];
                    j++;
                }
                else if (depth === 0 && d === ':' && specStart < 0) {
                    if (exprEnd < 0)
                        exprEnd = j;
                    specStart = j + 1;
                    break;
                }
            }
            if (specStart >= 0) {
                j = body.indexOf('}', specStart);
                if (j < 0)
                    j = body.length;
            }
            if (exprEnd < 0)
                exprEnd = j;
            var code = body.slice(i + 1, exprEnd).trim();
            var selfDoc = code.endsWith('=') && !/[=!<>]=$/.test(code);
            if (selfDoc)
                code = code.slice(0, -1);
            var spec = specStart >= 0 ? body.slice(specStart, j) : '';
            var toks = tokenize(code).toks;
            var p = new Parser(toks);
            var expr = p.testList();
            if (selfDoc)
                out.push(code + '=');
            out.push({ expr: expr, spec: spec, conv: conv || (selfDoc && !spec ? 'r' : null) });
            i = j + 1;
        }
        flush();
        return out;
    }
    var LUA_KW = new Set(['and', 'break', 'do', 'else', 'elseif', 'end', 'false', 'for', 'function', 'if', 'in', 'local', 'nil', 'not', 'or',
        'repeat', 'return', 'then', 'true', 'until', 'while']);
    var luaName = function (n) { return (LUA_KW.has(n) ? n + '_' : n); };
    var isIdent = function (s) { return /^[A-Za-z_][A-Za-z0-9_]*$/.test(s) && !LUA_KW.has(s); };
    function luaStr(s) {
        var e_1, _a;
        var o = '"';
        try {
            for (var s_1 = __values(s), s_1_1 = s_1.next(); !s_1_1.done; s_1_1 = s_1.next()) {
                var c = s_1_1.value;
                if (c === '\\')
                    o += '\\\\';
                else if (c === '"')
                    o += '\\"';
                else if (c === '\n')
                    o += '\\n';
                else if (c === '\t')
                    o += '\\t';
                else if (c === '\r')
                    o += '\\r';
                else if (c < ' ')
                    o += '\\' + c.charCodeAt(0);
                else
                    o += c;
            }
        }
        catch (e_1_1) { e_1 = { error: e_1_1 }; }
        finally {
            try {
                if (s_1_1 && !s_1_1.done && (_a = s_1.return)) _a.call(s_1);
            }
            finally { if (e_1) throw e_1.error; }
        }
        return o + '"';
    }
    var L = { or: 1, and: 2, cmp: 3, concat: 4, add: 5, mul: 6, unary: 7, pow: 8, atom: 10 };
    var LUA_LIBS = new Set(['math', 'string', 'table', 'os', 'coroutine', 'Enum', 'Vector3', 'Vector2', 'Color3', 'UDim', 'UDim2', 'Signal', 'bit32', 'utf8']);
    var SIGNAL_METHODS = new Set(['Connect', 'Once', 'Wait', 'ConnectParallel']);
    var LIST_METHODS = new Set(['append', 'extend', 'insert', 'remove', 'pop', 'sort', 'reverse', 'index', 'copy', 'clear', 'count']);
    var STR_METHODS = new Set(['upper', 'lower', 'strip', 'lstrip', 'rstrip', 'split', 'join', 'startswith', 'endswith', 'replace', 'find',
        'format', 'count', 'isdigit', 'isalpha', 'title', 'capitalize', 'zfill', 'center', 'ljust', 'rjust']);
    var DICT_METHODS = new Set(['get', 'keys', 'values', 'items', 'setdefault', 'update']);
    var Scope = (function () {
        function Scope(parent, kind, node) {
            this.parent = parent;
            this.kind = kind;
            this.node = node;
            this.declared = new Set();
            this.locals = new Set();
            this.predeclare = new Set();
            this.globals = new Set();
            this.types = new Map();
            this.funcs = new Map();
            this.idx = [];
            this.shifted = [];
        }
        return Scope;
    }());
    var Py2Lua = (function () {
        function Py2Lua(src) {
            var _a = tokenize(src), toks = _a.toks, comments = _a.comments;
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
        Py2Lua.prototype.out = function (ind, s) {
            if (s === '') {
                this.lines.push('');
                return;
            }
            this.lines.push('  '.repeat(ind) + s);
            this.afterHeader = /(\bthen|\bdo|\belse|\brepeat|function\b.*\))$/.test(s) || /^function|^local function/.test(s) && !/\bend$/.test(s);
        };
        Py2Lua.prototype.gap = function (line) {
            var last = this.lines[this.lines.length - 1];
            if (!this.afterHeader && this.lastSrc && line > this.lastSrc + 1 && last !== '' && this.lines.length)
                this.lines.push('');
        };
        Py2Lua.prototype.flushComments = function (beforeLine, ind) {
            while (this.ci < this.comments.length && this.comments[this.ci].line < beforeLine) {
                var c = this.comments[this.ci++];
                this.gap(c.line);
                this.out(ind, ('-- ' + c.text).replace(/\s+$/, ''));
                this.lastSrc = c.line;
            }
        };
        Py2Lua.prototype.inlineComment = function (line) {
            var c = this.comments[this.ci];
            if (c && c.line === line && c.inline) {
                this.lines[this.lines.length - 1] += '  -- ' + c.text.trim();
                this.ci++;
            }
        };
        Py2Lua.prototype.temp = function (base) { return "".concat(base).concat(++this.tmp > 1 ? this.tmp : ''); };
        Py2Lua.prototype.analyzeScope = function (scope, body, params) {
            var e_2, _a, e_3, _b;
            var first = new Map();
            var loadsBefore = new Set();
            var globals = new Set();
            var walkTargets = function (t, line, top) {
                if (!t)
                    return;
                if (t.type === 'Name') {
                    if (!first.has(t.id))
                        first.set(t.id, { line: line, top: top });
                }
                else if (t.type === 'Tuple' || t.type === 'List')
                    t.elts.forEach(function (e) { return walkTargets(e, line, top); });
                else if (t.type === 'Starred')
                    walkTargets(t.value, line, top);
            };
            var loads = [];
            var collectLoads = function (n, line) {
                var e_4, _a;
                if (!n || typeof n !== 'object')
                    return;
                if (Array.isArray(n)) {
                    n.forEach(function (x) { return collectLoads(x, line); });
                    return;
                }
                if (n.type === 'Name')
                    loads.push([n.id, line]);
                try {
                    for (var _b = __values(Object.keys(n)), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var k = _c.value;
                        if (k !== 'type' && n[k] && typeof n[k] === 'object')
                            collectLoads(n[k], n.line || line);
                    }
                }
                catch (e_4_1) { e_4 = { error: e_4_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_4) throw e_4.error; }
                }
            };
            var walk = function (stmts, top) {
                var e_5, _a;
                var _loop_3 = function (s) {
                    switch (s.type) {
                        case 'Assign':
                            s.targets.forEach(function (t) { return walkTargets(t, s.line, top); });
                            collectLoads(s.value, s.line);
                            s.targets.forEach(function (t) { if (t.type !== 'Name')
                                collectLoads(t, s.line); });
                            break;
                        case 'AugAssign':
                            collectLoads(s.target, s.line);
                            walkTargets(s.target, s.line, top);
                            collectLoads(s.value, s.line);
                            break;
                        case 'FunctionDef':
                        case 'ClassDef':
                            if (!first.has(s.name))
                                first.set(s.name, { line: s.line, top: top, def: true });
                            collectLoads(s.decorators, s.line);
                            collectLoads(s.type === 'ClassDef' ? s.bases : s.args.defaults, s.line);
                            collectLoads(s.body, s.line);
                            break;
                        case 'Import':
                            s.names.forEach(function (n) { var nm = n.asname || n.name.split('.')[0]; if (!first.has(nm))
                                first.set(nm, { line: s.line, top: top }); });
                            break;
                        case 'ImportFrom':
                            s.names.forEach(function (n) { if (n.name !== '*') {
                                var nm = n.asname || n.name;
                                if (!first.has(nm))
                                    first.set(nm, { line: s.line, top: top });
                            } });
                            break;
                        case 'Global':
                        case 'Nonlocal':
                            s.names.forEach(function (n) { return globals.add(n); });
                            break;
                        case 'If':
                            collectLoads(s.test, s.line);
                            walk(s.body, false);
                            walk(s.orelse, false);
                            break;
                        case 'While':
                            collectLoads(s.test, s.line);
                            walk(s.body, false);
                            walk(s.orelse || [], false);
                            break;
                        case 'For':
                            collectLoads(s.iter, s.line);
                            walk(s.body, false);
                            break;
                        case 'Try':
                            walk(s.body, false);
                            s.handlers.forEach(function (h) { return walk(h.body, false); });
                            walk(s.orelse, false);
                            walk(s.finalbody, false);
                            break;
                        default: collectLoads(s, s.line);
                    }
                };
                try {
                    for (var stmts_1 = __values(stmts), stmts_1_1 = stmts_1.next(); !stmts_1_1.done; stmts_1_1 = stmts_1.next()) {
                        var s = stmts_1_1.value;
                        _loop_3(s);
                    }
                }
                catch (e_5_1) { e_5 = { error: e_5_1 }; }
                finally {
                    try {
                        if (stmts_1_1 && !stmts_1_1.done && (_a = stmts_1.return)) _a.call(stmts_1);
                    }
                    finally { if (e_5) throw e_5.error; }
                }
            };
            walk(body, true);
            try {
                for (var _c = __values(params || []), _d = _c.next(); !_d.done; _d = _c.next()) {
                    var p = _d.value;
                    scope.declared.add(p);
                    scope.locals.add(p);
                }
            }
            catch (e_2_1) { e_2 = { error: e_2_1 }; }
            finally {
                try {
                    if (_d && !_d.done && (_a = _c.return)) _a.call(_c);
                }
                finally { if (e_2) throw e_2.error; }
            }
            var _loop_2 = function (name_3, info) {
                if (globals.has(name_3))
                    return "continue";
                if (params && params.includes(name_3))
                    return "continue";
                scope.locals.add(name_3);
                var usedEarly = loads.some(function (_a) {
                    var _b = __read(_a, 2), n = _b[0], l = _b[1];
                    return n === name_3 && l < info.line;
                });
                if (!info.top || usedEarly)
                    scope.predeclare.add(name_3);
            };
            try {
                for (var first_1 = __values(first), first_1_1 = first_1.next(); !first_1_1.done; first_1_1 = first_1.next()) {
                    var _e = __read(first_1_1.value, 2), name_3 = _e[0], info = _e[1];
                    _loop_2(name_3, info);
                }
            }
            catch (e_3_1) { e_3 = { error: e_3_1 }; }
            finally {
                try {
                    if (first_1_1 && !first_1_1.done && (_b = first_1.return)) _b.call(first_1);
                }
                finally { if (e_3) throw e_3.error; }
            }
            globals.forEach(function (g) { return scope.globals.add(g); });
        };
        Py2Lua.prototype.lookup = function (scope, name) {
            for (var s = scope; s; s = s.parent)
                if (s.kind !== 'class' && (s.locals.has(name) || s.types.has(name)))
                    return s;
            return null;
        };
        Py2Lua.prototype.typeOfName = function (scope, name) {
            for (var s = scope; s; s = s.parent)
                if (s.types.has(name))
                    return s.types.get(name);
            return null;
        };
        Py2Lua.prototype.typeOf = function (n, scope) {
            if (!n)
                return null;
            switch (n.type) {
                case 'Str':
                case 'FStr': return 'str';
                case 'Num': return 'num';
                case 'List':
                case 'ListComp': return 'list';
                case 'Dict':
                case 'DictComp': return 'dict';
                case 'Paren': return this.typeOf(n.value, scope);
                case 'Name': return n.id === 'Services' ? 'services' : this.typeOfName(scope, n.id);
                case 'Attribute': return this.typeOf(n.value, scope) === 'services' ? 'service' : null;
                case 'BinOp':
                    if (n.op === '+')
                        return this.typeOf(n.left, scope) === 'str' || this.typeOf(n.right, scope) === 'str' ? 'str' : this.typeOf(n.left, scope) === 'list' ? 'list' : null;
                    if (n.op === '%' && this.typeOf(n.left, scope) === 'str')
                        return 'str';
                    if (n.op === '*' && this.typeOf(n.left, scope) === 'str')
                        return 'str';
                    return 'num';
                case 'Call':
                    if (n.func.type === 'Name') {
                        if (['str', 'repr', 'chr', 'input', 'hex'].includes(n.func.id))
                            return 'str';
                        if (['len', 'int', 'float', 'abs', 'round', 'sum', 'ord'].includes(n.func.id))
                            return 'num';
                        if (['list', 'sorted', 'range'].includes(n.func.id))
                            return 'list';
                        if (n.func.id === 'dict')
                            return 'dict';
                    }
                    if (n.func.type === 'Attribute') {
                        var m = n.func.attr;
                        var ot = this.typeOf(n.func.value, scope);
                        if (['upper', 'lower', 'strip', 'lstrip', 'rstrip', 'replace', 'join', 'format', 'title', 'capitalize', 'zfill'].includes(m) && (ot === 'str' || m === 'join' || m === 'format'))
                            return 'str';
                        if (m === 'split' || m === 'GetAnimations' || m === 'GetEnumItems')
                            return 'list';
                        if (ot === 'service' && (nonLists.has(m) || pageReads.has(m)))
                            return null;
                        if (ot === 'service' && /^Get[A-Za-z]*s$|^GetEntities$|^GetLiving$/.test(m) && !/(Is|Has)$/.test(m))
                            return 'list';
                        if (['keys', 'values'].includes(m))
                            return 'list';
                    }
                    return null;
                case 'Subscript': return this.typeOf(n.value, scope) === 'str' ? 'str' : null;
                default: return null;
            }
        };
        Py2Lua.prototype.run = function () {
            var scope = new Scope(null, 'module');
            this.prescan(this.ast);
            this.analyzeScope(scope, this.ast, null);
            this.block(this.ast, 0, scope, Infinity);
            this.flushComments(Infinity, 0);
            return this.lines.join('\n').replace(/\n{3,}/g, '\n\n').trim() + '\n';
        };
        Py2Lua.prototype.prescan = function (body) {
            var e_6, _a, e_7, _b;
            var _this = this;
            try {
                for (var body_1 = __values(body), body_1_1 = body_1.next(); !body_1_1.done; body_1_1 = body_1.next()) {
                    var s = body_1_1.value;
                    if (s.type === 'ClassDef') {
                        var init = s.body.find(function (x) { return x.type === 'FunctionDef' && x.name === '__init__'; });
                        this.classes.set(s.name, { params: init ? init.args.names.slice(1) : [], base: s.bases[0] && s.bases[0].type === 'Name' ? s.bases[0].id : null });
                        s.body.forEach(function (x) {
                            if (x.type !== 'FunctionDef')
                                return;
                            _this.methods.add(x.name);
                            var ps = x.args.names[0] === 'self' ? x.args.names.slice(1) : x.args.names;
                            var old = _this.methodParams.get(x.name);
                            _this.methodParams.set(x.name, old && old.join() !== ps.join() ? null : ps);
                        });
                    }
                    if (s.type === 'Import')
                        s.names.forEach(function (n) { return _this.modules.add(n.asname || n.name.split('.')[0]); });
                    try {
                        for (var _c = (e_7 = void 0, __values(['body', 'orelse', 'finalbody'])), _d = _c.next(); !_d.done; _d = _c.next()) {
                            var k = _d.value;
                            if (Array.isArray(s[k]))
                                this.prescan(s[k]);
                        }
                    }
                    catch (e_7_1) { e_7 = { error: e_7_1 }; }
                    finally {
                        try {
                            if (_d && !_d.done && (_b = _c.return)) _b.call(_c);
                        }
                        finally { if (e_7) throw e_7.error; }
                    }
                    if (s.handlers)
                        s.handlers.forEach(function (h) { return _this.prescan(h.body); });
                }
            }
            catch (e_6_1) { e_6 = { error: e_6_1 }; }
            finally {
                try {
                    if (body_1_1 && !body_1_1.done && (_a = body_1.return)) _a.call(body_1);
                }
                finally { if (e_6) throw e_6.error; }
            }
        };
        Py2Lua.prototype.callbackGroups = function (body, scope) {
            var first = new Map(), last = new Map(), groups = new Map();
            var visit = function (n, index) {
                var e_8, _a, e_9, _b;
                if (!n || typeof n !== 'object')
                    return;
                var names = n.type === 'Name' ? [n.id] : n.type === 'FunctionDef' || n.type === 'ClassDef' ? [n.name]
                    : n.type === 'Global' || n.type === 'Nonlocal' ? n.names : [];
                try {
                    for (var names_1 = __values(names), names_1_1 = names_1.next(); !names_1_1.done; names_1_1 = names_1.next()) {
                        var name_4 = names_1_1.value;
                        if (!first.has(name_4))
                            first.set(name_4, index);
                        last.set(name_4, index);
                    }
                }
                catch (e_8_1) { e_8 = { error: e_8_1 }; }
                finally {
                    try {
                        if (names_1_1 && !names_1_1.done && (_a = names_1.return)) _a.call(names_1);
                    }
                    finally { if (e_8) throw e_8.error; }
                }
                try {
                    for (var _c = __values(Object.keys(n)), _d = _c.next(); !_d.done; _d = _c.next()) {
                        var key = _d.value;
                        visit(n[key], index);
                    }
                }
                catch (e_9_1) { e_9 = { error: e_9_1 }; }
                finally {
                    try {
                        if (_d && !_d.done && (_b = _c.return)) _b.call(_c);
                    }
                    finally { if (e_9) throw e_9.error; }
                }
            };
            body.forEach(visit);
            var _loop_4 = function (i) {
                if (body[i].type !== 'FunctionDef')
                    return out_i_1 = i, "continue";
                var start = i;
                while (i + 1 < body.length && body[i + 1].type === 'FunctionDef')
                    i++;
                var end = i + 1;
                if (!body[end] || body[end].type !== 'Expr' || body[end].value.type !== 'Call')
                    return out_i_1 = i, "continue";
                var defs = body.slice(start, end);
                if (defs.every(function (f) { return !f.decorators.length && !scope.predeclare.has(f.name) && scope.locals.has(f.name)
                    && first.get(f.name) >= start && last.get(f.name) === end; }))
                    groups.set(start, end);
                out_i_1 = i;
            };
            var out_i_1;
            for (var i = 0; i < body.length; i++) {
                _loop_4(i);
                i = out_i_1;
            }
            return groups;
        };
        Py2Lua.prototype.block = function (body, ind, scope, endLine) {
            if (scope.predeclare.size && !scope.predeclaredOut) {
                scope.predeclaredOut = true;
                var names = __spreadArray([], __read(scope.predeclare), false).filter(function (n) { return !scope.declared.has(n); });
                names.forEach(function (n) { return scope.declared.add(n); });
                if (names.length)
                    this.out(ind, 'local ' + names.map(luaName).join(', '));
            }
            var groups = ind === 0 && scope.locals.size > 170 ? this.callbackGroups(body, scope) : null;
            for (var i = 0; i < body.length; i++) {
                var s = body[i];
                this.flushComments(s.line, ind);
                this.gap(s.line);
                if (groups && groups.has(i)) {
                    var end = groups.get(i);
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
        };
        Py2Lua.prototype.bodyOf = function (stmts, ind, scope, endLine) {
            var saved = this.afterHeader;
            this.afterHeader = true;
            this.block(stmts, ind, scope, endLine);
            this.afterHeader = saved && false;
        };
        Py2Lua.prototype.endOf = function (stmts, fallback) {
            var e = fallback;
            var visit = function (list) {
                var e_10, _a;
                var _loop_5 = function (s) {
                    e = Math.max(e, s.end || s.line || 0);
                    ['body', 'orelse', 'finalbody'].forEach(function (k) { return Array.isArray(s[k]) && visit(s[k]); });
                    if (s.handlers)
                        s.handlers.forEach(function (h) { return visit(h.body); });
                };
                try {
                    for (var list_1 = __values(list), list_1_1 = list_1.next(); !list_1_1.done; list_1_1 = list_1.next()) {
                        var s = list_1_1.value;
                        _loop_5(s);
                    }
                }
                catch (e_10_1) { e_10 = { error: e_10_1 }; }
                finally {
                    try {
                        if (list_1_1 && !list_1_1.done && (_a = list_1.return)) _a.call(list_1);
                    }
                    finally { if (e_10) throw e_10.error; }
                }
            };
            visit(stmts);
            return e;
        };
        Py2Lua.prototype.emitLines = function (ind, text, line) {
            var _this = this;
            var parts = [].concat(text);
            parts.forEach(function (p) { return _this.out(ind, p); });
            if (line)
                this.inlineComment(line);
        };
        Py2Lua.prototype.assignName = function (name, scope, valueCode, ind, valueNode) {
            var n = luaName(name);
            if (valueNode) {
                var t = this.typeOf(valueNode, scope);
                if (t && !scope.types.has(name))
                    scope.types.set(name, t);
            }
            if (scope.kind !== 'class' && scope.locals.has(name) && !scope.declared.has(name)) {
                scope.declared.add(name);
                return "local ".concat(n, " = ").concat(valueCode);
            }
            return "".concat(n, " = ").concat(valueCode);
        };
        Py2Lua.prototype.stmt = function (s, ind, scope) {
            var e_11, _a, e_12, _b, e_13, _c;
            var _this = this;
            var E = function (n, min) {
                if (min === void 0) { min = 0; }
                return _this.ex(n, scope, min);
            };
            switch (s.type) {
                case 'Pass': return;
                case 'Expr': {
                    var v = s.value;
                    if (v.type === 'Str') {
                        v.value.split('\n').forEach(function (l) { return _this.out(ind, ('-- ' + l).replace(/\s+$/, '')); });
                        return;
                    }
                    var c = E(v);
                    return this.emitLines(ind, /^[A-Za-z_][\w.:]*\s*\(|^\(.*\)\s*\(/.test(c) && /\)$/.test(c) ? c : "local _ = ".concat(c), s.line);
                }
                case 'Assign': return this.assignStmt(s, ind, scope);
                case 'AugAssign': return this.augAssign(s, ind, scope);
                case 'Return': {
                    if (!s.value)
                        return this.emitLines(ind, 'return', s.line);
                    var v = s.value.type === 'Tuple' ? s.value.elts.map(function (e) { return E(e); }).join(', ') : E(s.value);
                    return this.emitLines(ind, 'return ' + v, s.line);
                }
                case 'Break':
                    if (this.loop && this.loop.continueWrap) {
                        this.loop.usesBreak = true;
                        return this.emitLines(ind, ["".concat(this.loop.breakVar, " = true"), 'break'], s.line);
                    }
                    return this.emitLines(ind, 'break', s.line);
                case 'Continue':
                    if (!this.loop)
                        throw new PyError(s.line, "'continue' outside a loop");
                    return this.emitLines(ind, 'break  -- continue', s.line);
                case 'Global':
                case 'Nonlocal': return;
                case 'Import': {
                    try {
                        for (var _d = __values(s.names), _e = _d.next(); !_e.done; _e = _d.next()) {
                            var n = _e.value;
                            var mod = n.name;
                            if (['math', 'random', 'time', 'sys', 'os', 'string'].includes(mod) && !n.asname)
                                continue;
                            var nm = luaName(n.asname || mod.split('.')[0]);
                            scope.declared.add(n.asname || mod.split('.')[0]);
                            this.out(ind, "local ".concat(nm, " = require(").concat(luaStr(mod.replace(/\./g, '/')), ")"));
                        }
                    }
                    catch (e_11_1) { e_11 = { error: e_11_1 }; }
                    finally {
                        try {
                            if (_e && !_e.done && (_a = _d.return)) _a.call(_d);
                        }
                        finally { if (e_11) throw e_11.error; }
                    }
                    return this.inlineComment(s.line);
                }
                case 'ImportFrom': {
                    try {
                        for (var _f = __values(s.names), _g = _f.next(); !_g.done; _g = _f.next()) {
                            var n = _g.value;
                            if (n.name === '*') {
                                this.out(ind, "-- from ".concat(s.module, " import * (name the functions you use instead)"));
                                continue;
                            }
                            if (['math', 'random', 'time'].includes(s.module)) {
                                this.out(ind, "local ".concat(luaName(n.asname || n.name), " = ").concat(this.moduleAttr(s.module, n.name)));
                                continue;
                            }
                            scope.declared.add(n.asname || n.name);
                            this.out(ind, "local ".concat(luaName(n.asname || n.name), " = require(").concat(luaStr(s.module.replace(/\./g, '/')), ").").concat(n.name));
                        }
                    }
                    catch (e_12_1) { e_12 = { error: e_12_1 }; }
                    finally {
                        try {
                            if (_g && !_g.done && (_b = _f.return)) _b.call(_f);
                        }
                        finally { if (e_12) throw e_12.error; }
                    }
                    return this.inlineComment(s.line);
                }
                case 'If': return this.ifStmt(s, ind, scope, 'if');
                case 'While': {
                    var loop = this.loopCtx(s.body);
                    this.out(ind, "while ".concat(this.cond(s.test, scope), " do"));
                    this.inlineComment(s.line);
                    this.loopBody(s, ind, scope, loop);
                    return this.out(ind, 'end');
                }
                case 'For': return this.forStmt(s, ind, scope);
                case 'FunctionDef': return this.funcDef(s, ind, scope);
                case 'ClassDef': return this.classDef(s, ind, scope);
                case 'Try': return this.tryStmt(s, ind, scope);
                case 'Raise': {
                    if (!s.exc)
                        return this.emitLines(ind, 'error(err, 0)', s.line);
                    var e = s.exc;
                    if (e.type === 'Call' && e.func.type === 'Name' && /(Error|Exception|Exit|Interrupt|Warning)$/.test(e.func.id) && !this.classes.has(e.func.id)) {
                        return this.emitLines(ind, "error(".concat(e.args.length ? E(e.args[0]) : luaStr(e.func.id), ", 0)"), s.line);
                    }
                    return this.emitLines(ind, "error(".concat(E(e), ", 0)"), s.line);
                }
                case 'Assert': return this.emitLines(ind, "assert(".concat(E(s.test)).concat(s.msg ? ', ' + E(s.msg) : '', ")"), s.line);
                case 'Delete': {
                    try {
                        for (var _h = __values(s.targets), _j = _h.next(); !_j.done; _j = _h.next()) {
                            var t = _j.value;
                            if (t.type === 'Subscript' && this.typeOf(t.value, scope) === 'list')
                                this.out(ind, "table.remove(".concat(E(t.value, L.atom), ", ").concat(this.plusCode(t.slice, 1, scope), ")"));
                            else
                                this.out(ind, "".concat(this.target(t, scope), " = nil"));
                        }
                    }
                    catch (e_13_1) { e_13 = { error: e_13_1 }; }
                    finally {
                        try {
                            if (_j && !_j.done && (_c = _h.return)) _c.call(_h);
                        }
                        finally { if (e_13) throw e_13.error; }
                    }
                    return this.inlineComment(s.line);
                }
                default: throw new PyError(s.line, "".concat(s.type, " is not supported"));
            }
        };
        Py2Lua.prototype.ifStmt = function (s, ind, scope, kw) {
            this.out(ind, "".concat(kw, " ").concat(this.cond(s.test, scope), " then"));
            this.inlineComment(s.line);
            var next = s.orelse.length ? s.orelse[0].line : this.endOf(s.body, s.line) + 1;
            this.bodyOf(s.body, ind + 1, scope, s.orelse.length && s.orelse[0].elif ? s.orelse[0].line : (s.elseLine || next));
            if (s.orelse.length === 1 && s.orelse[0].elif)
                return this.ifStmt(s.orelse[0], ind, scope, 'elseif');
            if (s.orelse.length) {
                this.out(ind, 'else');
                this.bodyOf(s.orelse, ind + 1, scope, this.endOf(s.orelse, s.line) + 1);
            }
            this.out(ind, 'end');
        };
        Py2Lua.prototype.loopCtx = function (body) {
            var hasContinue = function (list) { return list.some(function (s) { return s.type === 'Continue' || (s.type === 'If' && (hasContinue(s.body) || hasContinue(s.orelse))) || (s.type === 'Try' && (hasContinue(s.body) || s.handlers.some(function (h) { return hasContinue(h.body); }))); }); };
            var hasBreak = function (list) { return list.some(function (s) { return s.type === 'Break' || (s.type === 'If' && (hasBreak(s.body) || hasBreak(s.orelse))); }); };
            var wrap = hasContinue(body);
            return { continueWrap: wrap, breakVar: wrap && hasBreak(body) ? this.temp('stop') : null };
        };
        Py2Lua.prototype.loopBody = function (s, ind, scope, loop, pre) {
            var _this = this;
            var saved = this.loop;
            this.loop = loop;
            if (pre)
                pre.forEach(function (l) { return _this.out(ind + 1, l); });
            var end = this.endOf(s.body, s.line) + 1;
            if (loop.continueWrap) {
                if (loop.breakVar)
                    this.out(ind + 1, "local ".concat(loop.breakVar, " = false"));
                this.out(ind + 1, 'repeat');
                this.bodyOf(s.body, ind + 2, scope, end);
                this.out(ind + 1, 'until true');
                if (loop.breakVar)
                    this.out(ind + 1, "if ".concat(loop.breakVar, " then break end"));
            }
            else
                this.bodyOf(s.body, ind + 1, scope, end);
            this.loop = saved;
        };
        Py2Lua.prototype.forStmt = function (s, ind, scope) {
            var _this = this;
            var loop = this.loopCtx(s.body);
            var it = s.iter;
            var tgt = s.target;
            var names = tgt.type === 'Tuple' ? tgt.elts.map(function (e) { return (e.type === 'Name' ? e.id : null); }) : [tgt.type === 'Name' ? tgt.id : null];
            var simple = names.every(Boolean);
            var E = function (n, m) { return _this.ex(n, scope, m); };
            var head = null, pre = null, idxVar = null, shifted = null;
            var call = it.type === 'Call' && it.func.type === 'Name' ? it.func.id : null;
            var meth = it.type === 'Call' && it.func.type === 'Attribute' ? it.func.attr : null;
            if (call === 'range' && simple && names.length === 1 && !it.keywords.length) {
                head = this.rangeHead(luaName(names[0]), it.args, scope);
                idxVar = names[0];
            }
            else if (call === 'enumerate' && simple && names.length === 2) {
                var start = it.args[1] ? it.args[1] : it.keywords.find(function (k) { return k.arg === 'start'; }) ? it.keywords.find(function (k) { return k.arg === 'start'; }).value : null;
                head = "for ".concat(luaName(names[0]), ", ").concat(luaName(names[1]), " in ipairs(").concat(E(it.args[0]), ") do");
                if (!start || (start.type === 'Num' && start.raw === '0'))
                    shifted = names[0];
                else if (start.type !== 'Num' || start.raw !== '1') {
                    var offset = this.temp('start');
                    this.out(ind, "local ".concat(offset, " = ").concat(E(start)));
                    pre = ["".concat(luaName(names[0]), " = ").concat(luaName(names[0]), " + ").concat(offset, " - 1")];
                    idxVar = names[0];
                }
                else
                    idxVar = names[0];
            }
            else if (meth === 'items' && simple && names.length === 2) {
                head = "for ".concat(luaName(names[0]), ", ").concat(luaName(names[1]), " in pairs(").concat(E(it.func.value), ") do");
            }
            else if (meth === 'keys' && simple && names.length === 1) {
                head = "for ".concat(luaName(names[0]), " in pairs(").concat(E(it.func.value), ") do");
            }
            else if (meth === 'values' && simple && names.length === 1) {
                head = "for _, ".concat(luaName(names[0]), " in pairs(").concat(E(it.func.value), ") do");
            }
            else if (call === 'zip' && simple && names.length === it.args.length) {
                var lists = it.args.map(function (a) { return E(a); });
                var i_1 = this.temp('i');
                head = "for ".concat(i_1, " = 1, math.min(").concat(lists.map(function (l) { return '#' + l; }).join(', '), ") do");
                pre = ["local ".concat(names.map(luaName).join(', '), " = ").concat(lists.map(function (l) { return "".concat(l, "[").concat(i_1, "]"); }).join(', '))];
            }
            else if (call === 'reversed' && simple && names.length === 1) {
                var l = E(it.args[0]);
                var i = this.temp('i');
                head = "for ".concat(i, " = #").concat(l, ", 1, -1 do");
                pre = ["local ".concat(luaName(names[0]), " = ").concat(l, "[").concat(i, "]")];
            }
            else if (simple && names.length === 1 && this.typeOf(it, scope) === 'dict') {
                head = "for ".concat(luaName(names[0]), " in pairs(").concat(E(it), ") do");
            }
            else if (simple && names.length === 1 && this.typeOf(it, scope) === 'str') {
                head = "for ".concat(luaName(names[0]), " in ").concat(E(it, L.atom), ":gmatch(\".\") do");
            }
            else if (simple && names.length === 1) {
                head = "for _, ".concat(luaName(names[0]), " in ipairs(").concat(E(it), ") do");
            }
            else {
                var v_1 = this.temp('item');
                head = "for _, ".concat(v_1, " in ipairs(").concat(E(it), ") do");
                var flat = tgt.type === 'Tuple' ? tgt.elts : [tgt];
                pre = ["local ".concat(flat.map(function (e) { return _this.target(e, scope); }).join(', '), " = ").concat(flat.map(function (_, k) { return "".concat(v_1, "[").concat(k + 1, "]"); }).join(', '))];
            }
            this.out(ind, head);
            this.inlineComment(s.line);
            if (idxVar)
                scope.idx.push(idxVar);
            if (shifted)
                scope.shifted.push(shifted);
            this.loopBody(s, ind, scope, loop, pre);
            if (idxVar)
                scope.idx.pop();
            if (shifted)
                scope.shifted.pop();
            this.out(ind, 'end');
        };
        Py2Lua.prototype.funcParams = function (args, method) {
            var names = (method ? args.names.slice(1) : args.names).map(luaName);
            if (args.vararg)
                names.push('...');
            return names;
        };
        Py2Lua.prototype.funcBody = function (def, ind, scope, method, kind) {
            var _this = this;
            if (kind === void 0) { kind = 'function'; }
            var fs = new Scope(scope, kind, def);
            var params = def.args.names.slice();
            if (def.args.vararg)
                params.push(def.args.vararg);
            if (def.args.kwarg)
                params.push(def.args.kwarg);
            this.analyzeScope(fs, def.body, params);
            var defaults = [];
            def.args.names.forEach(function (n, i) {
                var d = def.args.defaults[i];
                if (d)
                    defaults.push("if ".concat(luaName(n), " == nil then ").concat(luaName(n), " = ").concat(_this.ex(d, scope), " end"));
            });
            defaults.forEach(function (l) { return _this.out(ind, l); });
            if (def.args.vararg)
                this.out(ind, "local ".concat(luaName(def.args.vararg), " = {...}"));
            if (def.args.kwarg)
                this.out(ind, "local ".concat(luaName(def.args.kwarg), " = {}  -- **").concat(def.args.kwarg, " is not supported in Lua"));
            var savedLoop = this.loop;
            this.loop = null;
            this.bodyOf(def.body, ind, fs, this.endOf(def.body, def.line) + 1);
            this.loop = savedLoop;
        };
        Py2Lua.prototype.funcDef = function (s, ind, scope) {
            var e_14, _a;
            var name = luaName(s.name);
            var decl = scope.kind !== 'class' && scope.locals.has(s.name) && !scope.declared.has(s.name);
            if (decl)
                scope.declared.add(s.name);
            scope.funcs.set(s.name, s.args.names);
            this.out(ind, "".concat(decl ? 'local ' : '', "function ").concat(name, "(").concat(this.funcParams(s.args).join(', '), ")"));
            this.inlineComment(s.line);
            this.funcBody(s, ind + 1, scope);
            this.out(ind, 'end');
            try {
                for (var _b = __values((s.decorators || []).slice().reverse()), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var d = _c.value;
                    this.out(ind, this.ex({ type: 'Call', func: d, args: [{ type: 'Name', id: s.name }], keywords: [] }, scope));
                }
            }
            catch (e_14_1) { e_14 = { error: e_14_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_14) throw e_14.error; }
            }
        };
        Py2Lua.prototype.classDef = function (s, ind, scope) {
            var e_15, _a, e_16, _b;
            var _this = this;
            var name = luaName(s.name);
            var info = this.classes.get(s.name);
            var base = info.base && this.classes.has(info.base) ? luaName(info.base) : null;
            var decl = scope.locals.has(s.name) && !scope.declared.has(s.name);
            if (decl)
                scope.declared.add(s.name);
            this.out(ind, "".concat(decl ? 'local ' : '').concat(name, " = {}"));
            this.inlineComment(s.line);
            this.out(ind, "".concat(name, ".__index = ").concat(name));
            if (base)
                this.out(ind, "setmetatable(".concat(name, ", { __index = ").concat(base, " })"));
            var cs = new Scope(scope, 'class', s);
            var savedCls = this.cls;
            this.cls = { name: name, base: base, methods: new Set(s.body.filter(function (x) { return x.type === 'FunctionDef'; }).map(function (x) { return x.name; })) };
            var ops = { __str__: '__tostring', __eq__: '__eq', __add__: '__add', __sub__: '__sub', __mul__: '__mul', __truediv__: '__div', __lt__: '__lt', __le__: '__le', __len__: '__len', __call__: '__call', __neg__: '__unm', __mod__: '__mod' };
            var hasInit = false;
            try {
                for (var _c = __values(s.body), _d = _c.next(); !_d.done; _d = _c.next()) {
                    var m = _d.value;
                    this.flushComments(m.line, ind);
                    this.gap(m.line);
                    if (m.type === 'FunctionDef') {
                        if (m.name === '__init__') {
                            hasInit = true;
                            var ps = this.funcParams(m.args, true);
                            this.out(ind, "function ".concat(name, ".new(").concat(ps.join(', '), ")"));
                            var first = m.body[0];
                            var superInit = first && first.type === 'Expr' && first.value.type === 'Call' && first.value.func.type === 'Attribute'
                                && first.value.func.attr === '__init__' && first.value.func.value.type === 'Call' && first.value.func.value.func.type === 'Name' && first.value.func.value.func.id === 'super';
                            if (superInit && base) {
                                this.out(ind + 1, "local self = setmetatable(".concat(base, ".new(").concat(first.value.args.map(function (a) { return _this.ex(a, scope); }).join(', '), "), ").concat(name, ")"));
                                this.funcBody(__assign(__assign({}, m), { body: m.body.slice(1) }), ind + 1, scope, true, 'method');
                            }
                            else {
                                this.out(ind + 1, "local self = setmetatable({}, ".concat(name, ")"));
                                this.funcBody(m, ind + 1, scope, true, 'method');
                            }
                            this.out(ind + 1, 'return self');
                            this.out(ind, 'end');
                        }
                        else {
                            var isMethod = m.args.names[0] === 'self';
                            var meta = ops[m.name];
                            if (meta)
                                this.out(ind, "function ".concat(name, ".").concat(meta, "(").concat(['self'].concat(this.funcParams(m.args, true)).join(', '), ")"));
                            else
                                this.out(ind, "function ".concat(name).concat(isMethod ? ':' : '.').concat(luaName(m.name), "(").concat(this.funcParams(m.args, isMethod).join(', '), ")"));
                            this.funcBody(m, ind + 1, scope, isMethod, 'method');
                            this.out(ind, 'end');
                        }
                    }
                    else if (m.type === 'Assign' && m.targets.length === 1 && m.targets[0].type === 'Name') {
                        this.out(ind, "".concat(name, ".").concat(luaName(m.targets[0].id), " = ").concat(this.ex(m.value, scope)));
                    }
                    else if (m.type === 'Expr' && m.value.type === 'Str') {
                        m.value.value.split('\n').forEach(function (l) { return _this.out(ind, ('-- ' + l).replace(/\s+$/, '')); });
                    }
                    else if (m.type !== 'Pass')
                        this.stmt(m, ind, cs);
                    this.lastSrc = m.end || m.line;
                }
            }
            catch (e_15_1) { e_15 = { error: e_15_1 }; }
            finally {
                try {
                    if (_d && !_d.done && (_a = _c.return)) _a.call(_c);
                }
                finally { if (e_15) throw e_15.error; }
            }
            if (!hasInit) {
                if (base)
                    this.out(ind, "function ".concat(name, ".new(...) return setmetatable(").concat(base, ".new(...), ").concat(name, ") end"));
                else
                    this.out(ind, "function ".concat(name, ".new() return setmetatable({}, ").concat(name, ") end"));
            }
            this.cls = savedCls;
            try {
                for (var _e = __values((s.decorators || []).slice().reverse()), _f = _e.next(); !_f.done; _f = _e.next()) {
                    var d = _f.value;
                    this.out(ind, "".concat(name, " = ").concat(this.ex({ type: 'Call', func: d, args: [{ type: 'Name', id: s.name }], keywords: [] }, scope)));
                }
            }
            catch (e_16_1) { e_16 = { error: e_16_1 }; }
            finally {
                try {
                    if (_f && !_f.done && (_b = _e.return)) _b.call(_e);
                }
                finally { if (e_16) throw e_16.error; }
            }
        };
        Py2Lua.prototype.tryStmt = function (s, ind, scope) {
            var ok = this.temp('ok'), err = ok === 'ok' ? 'err' : 'err' + ok.slice(2);
            this.out(ind, "local ".concat(ok, ", ").concat(err, " = pcall(function()"));
            this.inlineComment(s.line);
            var savedLoop = this.loop;
            this.loop = null;
            this.bodyOf(s.body, ind + 1, scope, s.handlers.length ? s.handlers[0].line : this.endOf(s.body, s.line) + 1);
            this.loop = savedLoop;
            this.out(ind, 'end)');
            if (s.handlers.length) {
                this.out(ind, "if not ".concat(ok, " then"));
                var h = s.handlers[0];
                if (h.name)
                    this.out(ind + 1, "local ".concat(luaName(h.name), " = ").concat(err));
                this.bodyOf(h.body, ind + 1, scope, this.endOf(h.body, h.line) + 1);
                if (s.orelse.length) {
                    this.out(ind, 'else');
                    this.bodyOf(s.orelse, ind + 1, scope, this.endOf(s.orelse, h.line) + 1);
                }
                this.out(ind, 'end');
            }
            else if (s.orelse.length) {
                this.out(ind, "if ".concat(ok, " then"));
                this.bodyOf(s.orelse, ind + 1, scope, this.endOf(s.orelse, s.line) + 1);
                this.out(ind, 'end');
            }
            if (s.finalbody.length)
                this.bodyOf(s.finalbody, ind, scope, this.endOf(s.finalbody, s.line) + 1);
            if (!s.handlers.length)
                this.out(ind, "if not ".concat(ok, " then error(").concat(err, ", 0) end"));
        };
        Py2Lua.prototype.target = function (t, scope) {
            switch (t.type) {
                case 'Name': return luaName(t.id);
                case 'Attribute': return "".concat(this.ex(t.value, scope, L.atom), ".").concat(t.attr);
                case 'Subscript': return this.subscript(t, scope);
                case 'Starred': return this.target(t.value, scope);
                default: throw new PyError(0, 'cannot assign to this');
            }
        };
        Py2Lua.prototype.assignStmt = function (s, ind, scope) {
            var e_17, _a;
            var _this = this;
            var _b, _c;
            var _loop_6 = function (t) {
                var v = s.value;
                if (t.type === 'Name') {
                    this_1.emitLines(ind, this_1.assignName(t.id, scope, this_1.ex(v, scope), ind, v), s.line);
                }
                else if (t.type === 'Tuple' || t.type === 'List') {
                    var protectedCall = v.type === 'Call' && v.func.type === 'Name'
                        && ['pcall', 'xpcall'].includes(v.func.id) && !this_1.lookup(scope, v.func.id);
                    var serviceTuple = v.type === 'Call' && v.func.type === 'Attribute' && multiReturns.has(v.func.attr)
                        && this_1.typeOf(v.func.value, scope) === 'service';
                    var vals = v.type === 'Tuple' && v.elts.length === t.elts.length ? v.elts.map(function (e) { return _this.ex(e, scope); }).join(', ')
                        : protectedCall || serviceTuple ? this_1.ex(v, scope) : "unpack(".concat(this_1.ex(v, scope), ")");
                    var names = t.elts.map(function (e) { return _this.target(e, scope); });
                    var fresh = new Set(t.elts.filter(function (e) { return e.type === 'Name' && scope.locals.has(e.id) &&
                        !scope.declared.has(e.id); }).map(function (e) { return e.id; }));
                    var allNew = fresh.size === t.elts.length;
                    if (!allNew && fresh.size)
                        this_1.out(ind, 'local ' + __spreadArray([], __read(fresh), false).map(luaName).join(', '));
                    fresh.forEach(function (id) { return scope.declared.add(id); });
                    if (protectedCall && v.func.id === 'pcall' && ((_b = v.args[0]) === null || _b === void 0 ? void 0 : _b.type) === 'Name' && v.args[0].id === 'require'
                        && !this_1.lookup(scope, 'require') && ((_c = t.elts[1]) === null || _c === void 0 ? void 0 : _c.type) === 'Name')
                        scope.types.set(t.elts[1].id, 'library');
                    if (v.type === 'Tuple') {
                        var types_1 = v.elts.map(function (e) { return _this.typeOf(e, scope); });
                        t.elts.forEach(function (e, i) {
                            if (e.type === 'Name' && types_1[i] && !scope.types.has(e.id))
                                scope.types.set(e.id, types_1[i]);
                        });
                    }
                    this_1.emitLines(ind, "".concat(allNew ? 'local ' : '').concat(names.join(', '), " = ").concat(vals), s.line);
                }
                else
                    this_1.emitLines(ind, "".concat(this_1.target(t, scope), " = ").concat(this_1.ex(v, scope)), s.line);
            };
            var this_1 = this;
            try {
                for (var _d = __values(s.targets), _e = _d.next(); !_e.done; _e = _d.next()) {
                    var t = _e.value;
                    _loop_6(t);
                }
            }
            catch (e_17_1) { e_17 = { error: e_17_1 }; }
            finally {
                try {
                    if (_e && !_e.done && (_a = _d.return)) _a.call(_d);
                }
                finally { if (e_17) throw e_17.error; }
            }
        };
        Py2Lua.prototype.augAssign = function (s, ind, scope) {
            var _this = this;
            var t = this.target(s.target, scope);
            var tt = this.typeOf(s.target, scope), vt = this.typeOf(s.value, scope);
            var v = s.value;
            var code;
            if (s.op === '+' && (tt === 'str' || vt === 'str'))
                code = "".concat(t, " = ").concat(t, " .. ").concat(this.ex(v, scope, L.concat));
            else if (s.op === '+' && (tt === 'list' || v.type === 'List')) {
                if (v.type === 'List')
                    code = v.elts.map(function (e) { return "table.insert(".concat(t, ", ").concat(_this.ex(e, scope), ")"); });
                else
                    code = "for _, v in ipairs(".concat(this.ex(v, scope), ") do table.insert(").concat(t, ", v) end");
            }
            else if (s.op === '//')
                code = "".concat(t, " = math.floor(").concat(t, " / ").concat(this.ex(v, scope, L.mul + 1), ")");
            else if (s.op === '**')
                code = "".concat(t, " = ").concat(t, " ^ ").concat(this.ex(v, scope, L.pow));
            else if (['+', '-', '*', '/', '%'].includes(s.op))
                code = "".concat(t, " = ").concat(t, " ").concat(s.op, " ").concat(this.ex(v, scope, (s.op === '+' || s.op === '-' ? L.add : L.mul) + 1));
            else
                throw new PyError(s.line, "'".concat(s.op, "=' is not supported (Lua 5.1 has no bit operators)"));
            this.emitLines(ind, code, s.line);
        };
        Py2Lua.prototype.cond = function (n, scope) { return this.truth(n, scope); };
        Py2Lua.prototype.truth = function (n, scope, negate, min) {
            if (negate === void 0) { negate = false; }
            if (min === void 0) { min = 0; }
            var t = this.typeOf(n, scope);
            var wrap = function (c, p) { return (p < min ? "(".concat(c, ")") : c); };
            if (n.type === 'Paren')
                return this.truth(n.value, scope, negate, min);
            if (n.type === 'UnaryOp' && n.op === 'not')
                return this.truth(n.operand, scope, !negate, min);
            var fn = n.type === 'Call' && n.func.type === 'Paren' && n.func.value;
            var single = fn && fn.type === 'Lambda' && fn.args.names.length === 1 && !fn.args.defaults[0] &&
                !fn.args.vararg && !fn.args.kwarg && n.args.length === 1 && !n.keywords.length;
            var body = single ? fn.body : n;
            if (body.type === 'BoolOp' && body.op === 'and') {
                var _a = __read(body.values, 2), a = _a[0], b = _a[1];
                var test = function (e, k) { return e.type === 'Compare' && e.ops.length === 1 && e.ops[0] === 'is not' &&
                    e.left.type === 'Name' && e.comparators[0].type === 'Const' && e.comparators[0].value === k; };
                if (test(a, 'nil') && test(b, 'false') && a.left.id === b.left.id && (!single || a.left.id === fn.args.names[0])) {
                    var value = single ? n.args[0] : a.left;
                    return negate ? wrap('not ' + this.ex(value, scope, L.unary), L.unary) : this.ex(value, scope, min);
                }
            }
            if (t === 'list')
                return wrap("#(".concat(this.ex(n, scope, L.or), " or {}) ").concat(negate ? '==' : '>', " 0"), L.cmp);
            if (t === 'dict' && n.type === 'Name')
                return wrap("next(".concat(this.ex(n, scope), " or {}) ").concat(negate ? '==' : '~=', " nil"), L.cmp);
            if (t === 'num')
                return wrap("".concat(this.ex(n, scope, L.cmp + 1), " ").concat(negate ? '==' : '~=', " 0"), L.cmp);
            if (t === 'str')
                return wrap("".concat(this.ex(n, scope), " ").concat(negate ? '==' : '~=', " \"\""), L.cmp);
            if (n.type === 'BoolOp' && !negate) {
                var p = n.op === 'and' ? L.and : L.or;
                return wrap("".concat(this.truth(n.values[0], scope, false, p), " ").concat(n.op, " ").concat(this.truth(n.values[1], scope, false, p + 1)), p);
            }
            if (negate) {
                if (n.type === 'Compare' && n.ops.length === 1 && ['==', 'is', '!=', 'is not'].includes(n.ops[0])) {
                    var flip = { '==': '!=', is: 'is not', '!=': '==', 'is not': 'is' }[n.ops[0]];
                    return wrap(this.ex(__assign(__assign({}, n), { ops: [flip] }), scope), L.cmp);
                }
                return wrap("not ".concat(this.ex(n, scope, L.unary)), L.unary);
            }
            return this.ex(n, scope, min);
        };
        Py2Lua.prototype.ex = function (n, scope, min) {
            if (min === void 0) { min = 0; }
            var r = this.e(n, scope);
            return r.p < min ? "(".concat(r.c, ")") : r.c;
        };
        Py2Lua.prototype.rangeHead = function (name, args, scope) {
            if (!args.length || args.length > 3)
                throw new Error('range() needs one to three arguments');
            var from = args.length === 1 ? '0' : this.ex(args[0], scope);
            var stop = args.length === 1 ? args[0] : args[1];
            var step = args[2] && this.ex(args[2], scope);
            if (!step || (/^-?\d+$/.test(step) && Number(step) !== 0)) {
                var to = this.plusCode(stop, Number(step) < 0 ? 1 : -1, scope);
                return "for ".concat(name, " = ").concat(from, ", ").concat(to).concat(step ? ', ' + step : '', " do");
            }
            return "for ".concat(name, " in (function(i, stop, step) assert(step ~= 0, \"range() step cannot be zero\") assert(type(step) == \"number\" and step % 1 == 0, \"range() step must be an integer\") return function() if (step > 0 and i < stop) or (step < 0 and i > stop) then local v = i i = i + step return v end end end)(").concat(from, ", ").concat(this.ex(stop, scope), ", ").concat(step, ") do");
        };
        Py2Lua.prototype.plusCode = function (n, k, scope) {
            if (n.type === 'Num' && /^\d+$/.test(n.raw))
                return String(+n.raw + k);
            if (n.type === 'BinOp' && (n.op === '+' || n.op === '-') && n.right.type === 'Num' && /^\d+$/.test(n.right.raw)) {
                var total = (n.op === '+' ? +n.right.raw : -n.right.raw) + k;
                var left = this.ex(n.left, scope, L.add);
                return total === 0 ? left : "".concat(left, " ").concat(total > 0 ? '+' : '-', " ").concat(Math.abs(total));
            }
            if (n.type === 'Call' && n.func.type === 'Name' && n.func.id === 'len' && k === -1)
                return "#".concat(this.ex(n.args[0], scope, L.unary), " - 1");
            return "".concat(this.ex(n, scope, L.add), " ").concat(k > 0 ? '+' : '-', " ").concat(Math.abs(k));
        };
        Py2Lua.prototype.isIdxExpr = function (n, scope) {
            var _this = this;
            var has = function (id) { return scope && _this.chainHas(scope, 'idx', id); };
            if (n.type === 'Name')
                return has(n.id);
            if (n.type === 'BinOp' && (n.op === '+' || n.op === '-'))
                return this.isIdxExpr(n.left, scope) || this.isIdxExpr(n.right, scope);
            return false;
        };
        Py2Lua.prototype.chainHas = function (scope, key, id) { for (var s = scope; s; s = s.parent)
            if (s[key].includes(id))
                return true; return false; };
        Py2Lua.prototype.subscript = function (n, scope) {
            var raw = this.ex(n.value, scope, L.atom);
            var base = ['List', 'Tuple', 'Str', 'Dict'].includes(n.value.type) ? "(".concat(raw, ")") : raw;
            var kind = this.typeOf(n.value, scope);
            var sl = n.slice;
            if (sl.type === 'Slice') {
                var isStr = this.typeOf(n.value, scope) !== 'list';
                var step = sl.step ? this.ex(sl.step, scope) : null;
                if (step === '-1' || (sl.step && sl.step.type === 'UnaryOp' && sl.step.op === '-' && sl.step.operand.raw === '1')) {
                    if (!sl.lower && !sl.upper)
                        return isStr ? "".concat(base, ":reverse()") : "table.reverse(".concat(base, ")");
                }
                var neg = function (x) { return x && x.type === 'UnaryOp' && x.op === '-' && x.operand.type === 'Num'; };
                var lo = sl.lower ? (neg(sl.lower) ? (isStr ? "-".concat(sl.lower.operand.raw) : "#".concat(base, " - ").concat(sl.lower.operand.raw, " + 1")) : this.plusCode(sl.lower, 1, scope)) : '1';
                var hi = null;
                if (sl.upper)
                    hi = neg(sl.upper) ? (isStr ? "-".concat(+sl.upper.operand.raw + 1) : "#".concat(base, " - ").concat(sl.upper.operand.raw)) : this.ex(sl.upper, scope);
                if (isStr)
                    return "".concat(base, ":sub(").concat(lo).concat(hi ? ', ' + hi : '', ")");
                return "{unpack(".concat(base, ", ").concat(lo).concat(hi ? ', ' + hi : '', ")}");
            }
            if (sl.type === 'Str')
                return isIdent(sl.value) ? "".concat(base, ".").concat(sl.value) : "".concat(base, "[").concat(luaStr(sl.value), "]");
            if (kind === 'dict')
                return "".concat(base, "[").concat(this.ex(sl, scope), "]");
            if (kind === 'str') {
                var i = this.ex(sl, scope);
                if (/^-?\d+$/.test(i)) {
                    var pos = Number(i) < 0 ? i : String(Number(i) + 1);
                    return "".concat(base, ":sub(").concat(pos, ", ").concat(pos, ")");
                }
                return "(function(s, i) if i >= 0 then i = i + 1 end return s:sub(i, i) end)(".concat(base, ", ").concat(i, ")");
            }
            if (sl.type === 'Num' && /^\d+$/.test(sl.raw))
                return "".concat(base, "[").concat(+sl.raw + 1, "]");
            if (sl.type === 'UnaryOp' && sl.op === '-' && sl.operand.type === 'Num') {
                var k = +sl.operand.raw - 1;
                return "".concat(base, "[#").concat(base).concat(k ? ' - ' + k : '', "]");
            }
            if (sl.type === 'Name' && this.chainHas(scope, 'shifted', sl.id))
                return "".concat(base, "[").concat(luaName(sl.id), "]");
            if (this.isIdxExpr(sl, scope) || (sl.type === 'Call' && sl.func.type === 'Name' && sl.func.id === 'len'))
                return "".concat(base, "[").concat(this.plusCode(sl, 1, scope), "]");
            if (kind === 'list' && sl.type === 'Name') {
                var i = this.ex(sl, scope);
                return "".concat(base, "[(").concat(i, " < 0 and #").concat(base, " or 0) + ").concat(i, " + 1]");
            }
            if (kind === 'list')
                return "".concat(base, "[").concat(this.plusCode(sl, 1, scope), "]");
            return "".concat(base, "[").concat(this.ex(sl, scope), "]");
        };
        Py2Lua.prototype.e = function (n, scope) {
            var _this = this;
            var atom = function (c) { return ({ c: c, p: L.atom }); };
            var E = function (x, m) {
                if (m === void 0) { m = 0; }
                return _this.ex(x, scope, m);
            };
            switch (n.type) {
                case 'Const': return atom(n.value);
                case 'Num': {
                    var raw = n.raw;
                    if (/^0[oO]/.test(raw))
                        raw = String(parseInt(raw.slice(2), 8));
                    if (/^0[bB]/.test(raw))
                        raw = String(parseInt(raw.slice(2), 2));
                    return atom(raw.replace(/j$/, ''));
                }
                case 'Str': return atom(luaStr(n.value));
                case 'FStr': return this.fstring(n, scope);
                case 'Paren': return atom("(".concat(E(n.value), ")"));
                case 'Name': {
                    if (this.chainHas(scope, 'shifted', n.id))
                        return { c: "".concat(luaName(n.id), " - 1"), p: L.add };
                    return atom(luaName(n.id));
                }
                case 'Attribute': {
                    if (n.value.type === 'Name' && ['math', 'random', 'time'].includes(n.value.id) && !this.lookup(scope, n.value.id))
                        return atom(this.moduleAttr(n.value.id, n.attr));
                    return atom("".concat(E(n.value, L.atom), ".").concat(n.attr));
                }
                case 'Subscript': return atom(this.subscript(n, scope));
                case 'Call': return this.call(n, scope);
                case 'List': return atom("{".concat(n.elts.map(function (x) { return (x.type === 'Starred' ? "unpack(".concat(E(x.value), ")") : E(x)); }).join(', '), "}"));
                case 'Tuple': return atom("{".concat(n.elts.map(function (x) { return E(x); }).join(', '), "}"));
                case 'Dict': {
                    var items = n.keys.map(function (k, i) {
                        var v = E(n.values[i]);
                        if (k.type === 'Str' && isIdent(k.value))
                            return "".concat(k.value, " = ").concat(v);
                        return "[".concat(E(k), "] = ").concat(v);
                    });
                    return atom(items.length ? "{ ".concat(items.join(', '), " }") : '{}');
                }
                case 'Lambda': {
                    var fs_1 = new Scope(scope, 'function', n);
                    n.args.names.forEach(function (a) { fs_1.locals.add(a); fs_1.declared.add(a); });
                    return { c: "function(".concat(this.funcParams(n.args).join(', '), ") return ").concat(this.ex(n.body, fs_1), " end"), p: L.atom - 1 };
                }
                case 'IfExp': {
                    var body = n.body;
                    if (!['Num', 'Str', 'List', 'Dict', 'Tuple'].includes(body.type) && !(body.type === 'Const' && body.value === 'true')) {
                        return atom("(function() if ".concat(this.truth(n.test, scope), " then return (").concat(E(body), ") end return (").concat(E(n.orelse), ") end)()"));
                    }
                    return { c: "".concat(this.truth(n.test, scope, false, L.and + 1), " and ").concat(E(body, L.and + 1), " or ").concat(E(n.orelse, L.or + 1)), p: L.or };
                }
                case 'BoolOp': {
                    var p = n.op === 'and' ? L.and : L.or;
                    return { c: "".concat(E(n.values[0], p), " ").concat(n.op, " ").concat(E(n.values[1], p + 1)), p: p };
                }
                case 'UnaryOp':
                    if (n.op === 'not') {
                        var c = this.truth(n.operand, scope, true, 0);
                        return { c: c, p: /^not /.test(c) ? L.unary : L.cmp };
                    }
                    if (n.op === '-')
                        return { c: "-".concat(E(n.operand, L.unary + 1)), p: L.unary };
                    if (n.op === '+')
                        return this.e(n.operand, scope);
                    throw new PyError(0, "the '~' operator is not supported");
                case 'BinOp': return this.binop(n, scope);
                case 'Compare': return this.compare(n, scope);
                case 'ListComp':
                case 'GeneratorExp': return atom(this.comprehension(n, scope));
                case 'DictComp': return atom(this.comprehension(n, scope));
                case 'Starred': return atom("unpack(".concat(E(n.value), ")"));
                case 'Slice': return atom('nil');
                default: throw new PyError(0, "".concat(n.type, " is not supported"));
            }
        };
        Py2Lua.prototype.moduleAttr = function (mod, attr) {
            if (mod === 'math')
                return { inf: 'math.huge', e: 'math.exp(1)', tau: '(2 * math.pi)' }[attr] || "math.".concat(attr);
            if (mod === 'random')
                return { random: 'math.random', randint: 'math.random' }[attr] || "math.".concat(attr);
            if (mod === 'time')
                return { time: 'os.time', sleep: 'wait', perf_counter: 'os.clock', monotonic: 'os.clock' }[attr] || "os.".concat(attr);
            return "".concat(mod, ".").concat(attr);
        };
        Py2Lua.prototype.binop = function (n, scope) {
            var _this = this;
            var E = function (x, m) { return _this.ex(x, scope, m); };
            var lt = this.typeOf(n.left, scope), rt = this.typeOf(n.right, scope);
            switch (n.op) {
                case '+':
                    if (lt === 'str' || rt === 'str') {
                        var parts_1 = [];
                        var flat_1 = function (x) { if (x.type === 'BinOp' && x.op === '+' && (_this.typeOf(x, scope) === 'str')) {
                            flat_1(x.left);
                            flat_1(x.right);
                        }
                        else
                            parts_1.push(x); };
                        flat_1(n);
                        return { c: parts_1.map(function (p) { return _this.ex(p, scope, L.concat + 1); }).join(' .. '), p: L.concat };
                    }
                    return { c: "".concat(E(n.left, L.add), " + ").concat(E(n.right, L.add + 1)), p: L.add };
                case '-': return { c: "".concat(E(n.left, L.add), " - ").concat(E(n.right, L.add + 1)), p: L.add };
                case '*':
                    if (lt === 'str')
                        return { c: "string.rep(".concat(E(n.left), ", ").concat(E(n.right), ")"), p: L.atom };
                    if (lt === 'list' && n.left.type === 'List' && n.left.elts.length === 1)
                        return { c: "table.create(".concat(E(n.right), ", ").concat(E(n.left.elts[0]), ")"), p: L.atom };
                    return { c: "".concat(E(n.left, L.mul), " * ").concat(E(n.right, L.mul + 1)), p: L.mul };
                case '/': return { c: "".concat(E(n.left, L.mul), " / ").concat(E(n.right, L.mul + 1)), p: L.mul };
                case '//': return { c: "math.floor(".concat(E(n.left, L.mul), " / ").concat(E(n.right, L.mul + 1), ")"), p: L.atom };
                case '%':
                    if (lt === 'str') {
                        var args = n.right.type === 'Tuple' ? n.right.elts.map(function (x) { return _this.fmtArg(x, scope); }) : [this.fmtArg(n.right, scope)];
                        return { c: "string.format(".concat(E(n.left), ", ").concat(args.join(', '), ")"), p: L.atom };
                    }
                    return { c: "".concat(E(n.left, L.mul), " % ").concat(E(n.right, L.mul + 1)), p: L.mul };
                case '**': return { c: "".concat(E(n.left, L.pow + 1), " ^ ").concat(E(n.right, L.pow)), p: L.pow };
                default: throw new PyError(0, "the '".concat(n.op, "' operator is not supported (Lua 5.1 has no bit operators)"));
            }
        };
        Py2Lua.prototype.fmtArg = function (x, scope) { return this.typeOf(x, scope) === 'num' || this.typeOf(x, scope) === 'str' ? this.ex(x, scope) : this.ex(x, scope); };
        Py2Lua.prototype.compare = function (n, scope) {
            var _this = this;
            var parts = [];
            var left = n.left;
            n.ops.forEach(function (op, i) {
                var right = n.comparators[i];
                parts.push(_this.cmpOne(left, op, right, scope));
                left = right;
            });
            if (parts.length === 1)
                return parts[0];
            return { c: parts.map(function (p) { return (p.p <= L.and ? "(".concat(p.c, ")") : p.c); }).join(' and '), p: L.and };
        };
        Py2Lua.prototype.cmpOne = function (a, op, b, scope) {
            var _this = this;
            var E = function (x, m) {
                if (m === void 0) { m = L.cmp + 1; }
                return _this.ex(x, scope, m);
            };
            var map = { '==': '==', '!=': '~=', '<': '<', '>': '>', '<=': '<=', '>=': '>=', is: '==', 'is not': '~=' };
            if (map[op])
                return { c: "".concat(E(a), " ").concat(map[op], " ").concat(E(b)), p: L.cmp };
            var neg = op === 'not in';
            var bt = this.typeOf(b, scope);
            var c;
            if (bt === 'str')
                c = "".concat(E(b, L.atom), ":find(").concat(this.ex(a, scope), ", 1, true) ").concat(neg ? '==' : '~=', " nil");
            else if (bt === 'dict')
                c = "".concat(E(b, L.atom), "[").concat(this.ex(a, scope), "] ").concat(neg ? '==' : '~=', " nil");
            else
                c = "table.find(".concat(this.ex(b, scope), ", ").concat(this.ex(a, scope), ") ").concat(neg ? '==' : '~=', " nil");
            return { c: c, p: L.cmp };
        };
        Py2Lua.prototype.fstring = function (n, scope) {
            var e_18, _a;
            var _this = this;
            var hasSpec = n.parts.some(function (p) { return typeof p !== 'string' && p.spec; });
            if (hasSpec) {
                var fmt = '';
                var args = [];
                try {
                    for (var _b = __values(n.parts), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var p = _c.value;
                        if (typeof p === 'string') {
                            fmt += p.replace(/%/g, '%%');
                            continue;
                        }
                        var spec = this.luaSpec(p.spec);
                        fmt += spec || '%s';
                        args.push(spec && spec !== '%s' ? this.ex(p.expr, scope) : this.strOf(p, scope));
                    }
                }
                catch (e_18_1) { e_18 = { error: e_18_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_18) throw e_18.error; }
                }
                return { c: "string.format(".concat(luaStr(fmt), ", ").concat(args.join(', '), ")"), p: L.atom };
            }
            var parts = n.parts.filter(function (p) { return p !== ''; }).map(function (p) { return (typeof p === 'string' ? luaStr(p) : _this.strOf(p, scope)); });
            if (!parts.length)
                return { c: '""', p: L.atom };
            if (parts.length === 1)
                return { c: typeof n.parts[0] === 'string' ? parts[0] : parts[0], p: L.atom };
            return { c: parts.join(' .. '), p: L.concat };
        };
        Py2Lua.prototype.strOf = function (p, scope) {
            if (p.conv === 'r' && this.typeOf(p.expr, scope) === 'str')
                return "string.format(\"%q\", ".concat(this.ex(p.expr, scope), ")");
            if (this.typeOf(p.expr, scope) === 'str')
                return this.ex(p.expr, scope, L.concat + 1);
            return "tostring(".concat(this.ex(p.expr, scope), ")");
        };
        Py2Lua.prototype.luaSpec = function (spec) {
            if (!spec)
                return null;
            var m = spec.match(/^([<>^]?)(\d*)(,?)(?:\.(\d+))?([fdeEgsx%]?)$/);
            if (!m)
                return '%s';
            var _a = __read(m, 6), align = _a[1], width = _a[2], prec = _a[4], type = _a[5];
            var flag = align === '<' ? '-' : '';
            if (type === 'f' || (prec && !type))
                return "%".concat(flag).concat(width, ".").concat(prec || 6, "f");
            if (type === 'd')
                return "%".concat(flag).concat(width, "d");
            if (type === 'x')
                return "%".concat(flag).concat(width, "x");
            if (type === 'e' || type === 'E' || type === 'g')
                return "%".concat(flag).concat(width).concat(prec ? '.' + prec : '').concat(type);
            if (width)
                return "%".concat(flag).concat(width, "s");
            return '%s';
        };
        Py2Lua.prototype.comprehension = function (n, scope) {
            var _this = this;
            var cs = new Scope(scope, 'function', n);
            var inner;
            if (n.type === 'DictComp')
                inner = "r[".concat(this.ex(n.key, cs), "] = ").concat(this.ex(n.value, cs));
            else
                inner = "r[#r + 1] = ".concat(this.ex(n.elt, cs));
            var code = inner;
            for (var i = n.generators.length - 1; i >= 0; i--) {
                var g = n.generators[i];
                if (g.ifs.length)
                    code = "if ".concat(g.ifs.map(function (c) { return _this.ex(c, cs, L.and + 1); }).join(' and '), " then ").concat(code, " end");
                code = "".concat(this.loopHead(g, cs), " ").concat(code, " end");
            }
            return "(function() local r = {} ".concat(code, " return r end)()");
        };
        Py2Lua.prototype.loopHead = function (g, scope) {
            var t = g.target, it = g.iter;
            var names = t.type === 'Tuple' ? t.elts.map(function (e) { return luaName(e.id); }) : [luaName(t.id)];
            var call = it.type === 'Call' && it.func.type === 'Name' ? it.func.id : null;
            var meth = it.type === 'Call' && it.func.type === 'Attribute' ? it.func.attr : null;
            if (call === 'range' && names.length === 1) {
                return this.rangeHead(names[0], it.args, scope);
            }
            if (meth === 'items' && names.length === 2)
                return "for ".concat(names[0], ", ").concat(names[1], " in pairs(").concat(this.ex(it.func.value, scope), ") do");
            if (call === 'enumerate' && names.length === 2)
                return "for ".concat(names[0], ", ").concat(names[1], " in ipairs(").concat(this.ex(it.args[0], scope), ") do");
            if (this.typeOf(it, scope) === 'dict' && names.length === 1)
                return "for ".concat(names[0], " in pairs(").concat(this.ex(it, scope), ") do");
            if (this.typeOf(it, scope) === 'str' && names.length === 1)
                return "for ".concat(names[0], " in ").concat(this.ex(it, scope, L.atom), ":gmatch(\".\") do");
            return "for _, ".concat(names.join(', '), " in ipairs(").concat(this.ex(it, scope), ") do");
        };
        Py2Lua.prototype.kwTable = function (keywords, scope) {
            var _this = this;
            var items = keywords.filter(function (k) { return k.arg; }).map(function (k) { return "".concat(isIdent(k.arg) ? k.arg : "[".concat(luaStr(k.arg), "]"), " = ").concat(_this.ex(k.value, scope)); });
            return "{ ".concat(items.join(', '), " }");
        };
        Py2Lua.prototype.callArgs = function (n, scope, paramNames) {
            var e_19, _a;
            var _this = this;
            var args = n.args.map(function (a) { return (a.type === 'Starred' ? "unpack(".concat(_this.ex(a.value, scope), ")") : _this.ex(a, scope)); });
            if (!n.keywords.length)
                return args;
            if (paramNames) {
                var slots = args.slice();
                try {
                    for (var _b = __values(n.keywords), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var k = _c.value;
                        var i = paramNames.indexOf(k.arg);
                        if (i < 0) {
                            slots.push(this.kwTable([k], scope));
                            continue;
                        }
                        while (slots.length <= i)
                            slots.push('nil');
                        slots[i] = this.ex(k.value, scope);
                    }
                }
                catch (e_19_1) { e_19 = { error: e_19_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_19) throw e_19.error; }
                }
                return slots;
            }
            return args.concat([this.kwTable(n.keywords, scope)]);
        };
        Py2Lua.prototype.call = function (n, scope) {
            var _this = this;
            var atom = function (c) { return ({ c: c, p: L.atom }); };
            var f = n.func;
            var A = function (i) { return (n.args[i] ? _this.ex(n.args[i], scope) : 'nil'); };
            var kw = function (name) { var k = n.keywords.find(function (x) { return x.arg === name; }); return k ? k.value : null; };
            if (f.type === 'Name' && this.classes.has(f.id)) {
                var owner = this.lookup(scope, f.id);
                if (!owner || owner.kind === 'module')
                    return atom("".concat(luaName(f.id), ".new(").concat(this.callArgs(n, scope, this.classes.get(f.id).params).join(', '), ")"));
            }
            if (f.type === 'Name' && !this.lookup(scope, f.id)) {
                var id = f.id;
                switch (id) {
                    case 'print': return atom("print(".concat(n.args.map(function (a) { return _this.ex(a, scope); }).join(', '), ")"));
                    case 'len': return { c: "#".concat(this.ex(n.args[0], scope, L.unary)), p: L.unary };
                    case 'str': return n.args.length ? (this.typeOf(n.args[0], scope) === 'str' ? atom(A(0)) : atom("tostring(".concat(A(0), ")"))) : atom('""');
                    case 'repr': return atom(this.typeOf(n.args[0], scope) === 'str' ? "string.format(\"%q\", ".concat(A(0), ")") : "tostring(".concat(A(0), ")"));
                    case 'int': return atom(this.typeOf(n.args[0], scope) === 'str' ? "math.floor(tonumber(".concat(A(0), "))") : "math.floor(".concat(A(0), ")"));
                    case 'float': return atom("tonumber(".concat(A(0), ")"));
                    case 'bool': return n.args.length ? { c: "".concat(this.truth(n.args[0], scope, false, L.and + 1), " and true or false"), p: L.or } : atom('false');
                    case 'abs': return atom("math.abs(".concat(A(0), ")"));
                    case 'round':
                        if (n.args.length < 2)
                            return atom("math.round(".concat(A(0), ")"));
                        if (n.args[1].type === 'Num') {
                            var m = Math.pow(10, +n.args[1].raw);
                            return atom("math.floor(".concat(this.ex(n.args[0], scope, L.mul), " * ").concat(m, " + 0.5) / ").concat(m));
                        }
                        return atom("math.floor(".concat(this.ex(n.args[0], scope, L.mul), " * 10 ^ ").concat(this.ex(n.args[1], scope, L.pow), " + 0.5) / 10 ^ ").concat(this.ex(n.args[1], scope, L.pow)));
                    case 'min':
                    case 'max': {
                        var key = kw('key');
                        var fn = id === 'min' ? 'math.min' : 'math.max';
                        if (n.args.length > 1 && !key)
                            return atom("".concat(fn, "(").concat(n.args.map(function (a) { return _this.ex(a, scope); }).join(', '), ")"));
                        var list = A(0);
                        if (!key)
                            return atom("".concat(fn, "(unpack(").concat(list, "))"));
                        var cmp = id === 'min' ? '<' : '>';
                        var k = this.ex(key, scope, L.atom);
                        var dflt = kw('default');
                        return atom("(function() local best for _, v in ipairs(".concat(list, ") do if best == nil or ").concat(k, "(v) ").concat(cmp, " ").concat(k, "(best) then best = v end end return best").concat(dflt ? ' or ' + this.ex(dflt, scope) : '', " end)()"));
                    }
                    case 'sum': return atom("(function() local s = ".concat(n.args[1] ? A(1) : '0', " for _, v in ipairs(").concat(A(0), ") do s = s + v end return s end)()"));
                    case 'any':
                    case 'all': {
                        var list = A(0);
                        return atom(id === 'any' ? "(function() for _, v in ipairs(".concat(list, ") do if v then return true end end return false end)()")
                            : "(function() for _, v in ipairs(".concat(list, ") do if not v then return false end end return true end)()"));
                    }
                    case 'sorted': {
                        var key = kw('key'), rev = kw('reverse');
                        var desc = rev && rev.type === 'Const' && rev.value === 'true';
                        var keyDef = key ? (key.type === 'Name' ? null : "local key = ".concat(this.ex(key, scope), " ")) : '';
                        var k = key ? (key.type === 'Name' ? luaName(key.id) : 'key') : null;
                        var cmp = key ? "function(a, b) return ".concat(k, "(a) ").concat(desc ? '>' : '<', " ").concat(k, "(b) end") : desc ? 'function(a, b) return a > b end' : null;
                        return atom("(function() local t = table.clone(".concat(A(0), ") ").concat(keyDef || '', "table.sort(t").concat(cmp ? ', ' + cmp : '', ") return t end)()"));
                    }
                    case 'reversed': return atom("table.reverse(".concat(A(0), ")"));
                    case 'list': return atom(n.args.length ? "table.clone(".concat(A(0), ")") : '{}');
                    case 'tuple': return atom(n.args.length ? "table.clone(".concat(A(0), ")") : '{}');
                    case 'dict': return atom(n.keywords.length ? this.kwTable(n.keywords, scope) : n.args.length ? "table.clone(".concat(A(0), ")") : '{}');
                    case 'set': return atom(n.args.length ? "(function() local r, seen = {}, {} for _, v in ipairs(".concat(A(0), ") do if not seen[v] then seen[v] = true r[#r + 1] = v end end return r end)()") : '{}');
                    case 'range': {
                        var loop = this.rangeHead('i', n.args, scope);
                        return atom("(function() local r = {} ".concat(loop, " r[#r + 1] = i end return r end)()"));
                    }
                    case 'isinstance': return { c: "getmetatable(".concat(A(0), ") == ").concat(A(1)), p: L.cmp };
                    case 'hasattr': return { c: "".concat(this.ex(n.args[0], scope, L.atom), "[").concat(A(1), "] ~= nil"), p: L.cmp };
                    case 'getattr': {
                        var key = "(".concat(A(0), ")[").concat(A(1), "]");
                        return n.args[2] ? atom("(function(v, default) if v == nil then return default end return v end)(".concat(key, ", ").concat(A(2), ")")) : atom(key);
                    }
                    case 'setattr': return atom("rawset(".concat(A(0), ", ").concat(A(1), ", ").concat(A(2), ")"));
                    case 'callable': return { c: "type(".concat(A(0), ") == \"function\""), p: L.cmp };
                    case 'chr': return atom("string.char(".concat(A(0), ")"));
                    case 'ord': return atom("string.byte(".concat(A(0), ")"));
                    case 'divmod': return atom("{math.floor(".concat(A(0), " / ").concat(A(1), "), ").concat(A(0), " % ").concat(A(1), "}"));
                    case 'super': return atom(this.cls && this.cls.base ? this.cls.base : 'nil');
                }
                if (this.classes.has(id))
                    return atom("".concat(luaName(id), ".new(").concat(this.callArgs(n, scope, this.classes.get(id).params).join(', '), ")"));
            }
            if (f.type === 'Name') {
                var params = this.funcParamsOf(scope, f.id);
                return atom("".concat(luaName(f.id), "(").concat(this.callArgs(n, scope, params).join(', '), ")"));
            }
            if (f.type === 'Attribute')
                return this.methodCall(n, scope);
            return atom("".concat(this.ex(f, scope, L.atom), "(").concat(this.callArgs(n, scope).join(', '), ")"));
        };
        Py2Lua.prototype.funcParamsOf = function (scope, name) { for (var s = scope; s; s = s.parent)
            if (s.funcs.has(name))
                return s.funcs.get(name); return null; };
        Py2Lua.prototype.rootOf = function (n) { while (n.type === 'Attribute')
            n = n.value; return n; };
        Py2Lua.prototype.depth = function (n) { var d = 0; while (n.type === 'Attribute') {
            n = n.value;
            d++;
        } return d; };
        Py2Lua.prototype.methodCall = function (n, scope) {
            var _this = this;
            var atom = function (c) { return ({ c: c, p: L.atom }); };
            var f = n.func;
            var m = f.attr;
            var obj = f.value;
            var o = function () { return (obj.type === 'Str' ? "(".concat(_this.ex(obj, scope), ")") : _this.ex(obj, scope, L.atom)); };
            var A = function (i) { return (n.args[i] ? _this.ex(n.args[i], scope) : 'nil'); };
            var args = function () { return _this.callArgs(n, scope).join(', '); };
            var root = this.rootOf(obj);
            var rootName = root.type === 'Name' ? root.id : null;
            var rootIsLocal = rootName && this.lookup(scope, rootName);
            if (obj.type === 'Call' && obj.func.type === 'Name' && obj.func.id === 'super') {
                var base = this.cls && this.cls.base ? this.cls.base : 'nil';
                return atom("".concat(base, ".").concat(m === '__init__' ? 'new' : m, "(self").concat(n.args.length ? ', ' + args() : '', ")"));
            }
            if (rootName && !rootIsLocal && obj.type === 'Name' && ['math', 'random', 'time'].includes(rootName)) {
                if (rootName === 'random') {
                    if (m === 'randint')
                        return atom("math.random(".concat(A(0), ", ").concat(A(1), ")"));
                    if (m === 'random')
                        return atom('math.random()');
                    if (m === 'uniform')
                        return { c: "".concat(this.ex(n.args[0], scope, L.add), " + math.random() * (").concat(A(1), " - ").concat(this.ex(n.args[0], scope, L.add), ")"), p: L.add };
                    if (m === 'choice') {
                        var l = this.ex(n.args[0], scope, L.atom);
                        return atom("".concat(l, "[math.random(#").concat(l, ")]"));
                    }
                }
                return atom("".concat(this.moduleAttr(rootName, m), "(").concat(args(), ")"));
            }
            var rootType = rootName ? this.typeOfName(scope, rootName) : null;
            if (rootType === 'service' || (rootType === 'library' && obj.type === 'Name')) {
                var colon_1 = SIGNAL_METHODS.has(m) && obj.type === 'Attribute';
                return atom("".concat(o()).concat(colon_1 ? ':' : '.').concat(m, "(").concat(args(), ")"));
            }
            if (rootName && !rootIsLocal && (rootName === 'Services' || LUA_LIBS.has(rootName) || this.modules.has(rootName) || rootName === 'game')) {
                var colon_2 = SIGNAL_METHODS.has(m) && rootName === 'Services' && this.depth(obj) >= 2;
                return atom("".concat(o()).concat(colon_2 ? ':' : '.').concat(m, "(").concat(args(), ")"));
            }
            var ot = this.typeOf(obj, scope);
            var kind = ot === 'str' ? 'str' : ot === 'list' ? 'list' : ot === 'dict' ? 'dict'
                : STR_METHODS.has(m) && !LIST_METHODS.has(m) ? 'str' : LIST_METHODS.has(m) ? 'list' : DICT_METHODS.has(m) ? 'dict' : null;
            if (kind === 'str' && STR_METHODS.has(m)) {
                switch (m) {
                    case 'upper':
                    case 'lower': return atom("".concat(o(), ":").concat(m, "()"));
                    case 'strip': return atom("".concat(o(), ":trim()"));
                    case 'lstrip': return atom("".concat(o(), ":gsub(\"^%s+\", \"\")"));
                    case 'rstrip': return atom("".concat(o(), ":gsub(\"%s+$\", \"\")"));
                    case 'split':
                        if (!n.args.length)
                            return atom("(function(s) local t = {} for w in s:gmatch(\"%S+\") do t[#t + 1] = w end return t end)(".concat(o(), ")"));
                        if (n.args[0].type === 'Str' && n.args[0].value)
                            return atom("".concat(o(), ":split(").concat(args(), ")"));
                        return atom("(function(s, sep, n) if sep ~= nil then assert(sep ~= \"\", \"empty separator\") return s:split(sep, n) end "
                            + "local t = {} for i, w in s:gmatch(\"()(%S+)\") do if n and n >= 0 and #t >= n then t[#t + 1] = s:sub(i) break end "
                            + "t[#t + 1] = w end return t end)(".concat(o(), ", ").concat(args(), ")"));
                    case 'join': return atom("table.concat(".concat(A(0), ", ").concat(this.ex(obj, scope), ")"));
                    case 'startswith':
                    case 'endswith': return atom("".concat(o(), ":").concat(m, "(").concat(A(0), ")"));
                    case 'replace': {
                        var limit = n.args[2] ? ", (function(n) if n >= 0 then return n end end)(".concat(A(2), ")") : '';
                        return atom("(".concat(o(), ":gsub(((").concat(A(0), "):gsub(\"(%W)\", \"%%%1\")), ((").concat(A(1), "):gsub(\"%%\", \"%%%%\"))").concat(limit, "))"));
                    }
                    case 'count':
                        return atom("(function(s, p) if p == \"\" then return #s + 1 end local _, n = s:gsub((p:gsub(\"(%W)\", \"%%%1\")), \"\") return n end)(".concat(o(), ", ").concat(A(0), ")"));
                    case 'find': return { c: "(".concat(o(), ":find(").concat(A(0), ", 1, true) or 0) - 1"), p: L.add };
                    case 'isdigit': return { c: "".concat(o(), ":match(\"^%d+$\") ~= nil"), p: L.cmp };
                    case 'isalpha': return { c: "".concat(o(), ":match(\"^%a+$\") ~= nil"), p: L.cmp };
                    case 'zfill': return atom("string.format(\"%0".concat(n.args[0] && n.args[0].type === 'Num' ? n.args[0].raw : '1', "d\", ").concat(o(), ")"));
                    case 'format': {
                        if (obj.type === 'Str') {
                            var i_2 = 0;
                            var pieces = obj.value.split(/(\{[^{}]*\})/);
                            var parts = pieces.filter(Boolean).map(function (p) {
                                var mm = p.match(/^\{(\w*)\}$/);
                                if (!mm)
                                    return luaStr(p);
                                var a = mm[1] === '' ? n.args[i_2++] : /^\d+$/.test(mm[1]) ? n.args[+mm[1]] : (n.keywords.find(function (k) { return k.arg === mm[1]; }) || {}).value;
                                return a ? _this.strOf({ expr: a }, scope) : '""';
                            });
                            return { c: parts.join(' .. '), p: L.concat };
                        }
                        return atom("".concat(o(), ":format(").concat(args(), ")"));
                    }
                    default: return atom("".concat(o(), ":").concat(m, "(").concat(args(), ")"));
                }
            }
            if (kind === 'list' && LIST_METHODS.has(m)) {
                switch (m) {
                    case 'append': return atom("table.insert(".concat(o(), ", ").concat(A(0), ")"));
                    case 'insert': return atom("table.insert(".concat(o(), ", ").concat(this.plusCode(n.args[0], 1, scope), ", ").concat(A(1), ")"));
                    case 'pop': return atom(n.args.length ? "table.remove(".concat(o(), ", ").concat(this.plusCode(n.args[0], 1, scope), ")") : "table.remove(".concat(o(), ")"));
                    case 'remove': return atom("table.remove(".concat(o(), ", table.find(").concat(o(), ", ").concat(A(0), "))"));
                    case 'index': return { c: "table.find(".concat(o(), ", ").concat(A(0), ") - 1"), p: L.add };
                    case 'copy': return atom("table.clone(".concat(o(), ")"));
                    case 'clear': return atom("table.clear(".concat(o(), ")"));
                    case 'reverse': return atom("".concat(o(), " = table.reverse(").concat(o(), ")"));
                    case 'count': return atom("#table.filter(".concat(o(), ", function(v) return v == ").concat(A(0), " end)"));
                    case 'extend': return atom("for _, v in ipairs(".concat(A(0), ") do table.insert(").concat(o(), ", v) end"));
                    case 'sort': {
                        var key = n.keywords.find(function (k) { return k.arg === 'key'; }), rev = n.keywords.find(function (k) { return k.arg === 'reverse'; });
                        var desc = rev && rev.value.type === 'Const' && rev.value.value === 'true';
                        if (!key && !desc)
                            return atom("table.sort(".concat(o(), ")"));
                        var k = key ? this.ex(key.value, scope, L.atom) : null;
                        return atom("table.sort(".concat(o(), ", function(a, b) return ").concat(k ? "".concat(k, "(a)") : 'a', " ").concat(desc ? '>' : '<', " ").concat(k ? "".concat(k, "(b)") : 'b', " end)"));
                    }
                }
            }
            if (kind === 'dict' && DICT_METHODS.has(m)) {
                switch (m) {
                    case 'get': {
                        var key = this.subscript({ type: 'Subscript', value: obj, slice: n.args[0] }, scope);
                        return n.args.length > 1 ? atom("(function(v, default) if v == nil then return default end return v end)(".concat(key, ", ").concat(A(1), ")")) : atom(key);
                    }
                    case 'keys': return atom("table.keys(".concat(o(), ")"));
                    case 'values': return atom("table.values(".concat(o(), ")"));
                    case 'items': return atom("pairs(".concat(o(), ")"));
                    case 'setdefault': return atom("(function() if ".concat(o(), "[").concat(A(0), "] == nil then ").concat(o(), "[").concat(A(0), "] = ").concat(A(1), " end return ").concat(o(), "[").concat(A(0), "] end)()"));
                    case 'update': return atom("for k, v in pairs(".concat(A(0), ") do ").concat(o(), "[k] = v end"));
                }
            }
            var isClassMethod = this.methods.has(m) || (this.cls && this.cls.methods.has(m) && rootName === 'self');
            var colon = isClassMethod || /^[A-Z]/.test(m);
            var params = isClassMethod ? this.methodParams.get(m) : null;
            return atom("".concat(o()).concat(colon ? ':' : '.').concat(m, "(").concat(this.callArgs(n, scope, params || null).join(', '), ")"));
        };
        return Py2Lua;
    }());
    T.pyToLua = function (src) {
        try {
            return new Py2Lua(src).run();
        }
        catch (err) {
            if (err instanceof PyError)
                throw new Error('Python ' + err.message);
            throw err;
        }
    };
    T.PyError = PyError;
})(typeof window !== 'undefined' ? window : globalThis);
