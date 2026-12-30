'use strict';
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
(function (root) {
    var luaparse = root.luaparse || (typeof require === 'function' ? require('luaparse') : null);
    var T = root.CodeTranslate = root.CodeTranslate || {};
    var PY_KEYWORDS = new Set(['None', 'True', 'False', 'class', 'def', 'del', 'except', 'finally', 'from', 'global', 'import',
        'is', 'lambda', 'nonlocal', 'pass', 'raise', 'try', 'with', 'yield', 'assert', 'async', 'await', 'as', 'elif', 'continue']);
    var pyName = function (n) { return (PY_KEYWORDS.has(n) ? n + '_' : n); };
    var STRING_METHODS = new Set(['upper', 'lower', 'sub', 'rep', 'len', 'format', 'find', 'gsub', 'match', 'gmatch', 'byte',
        'reverse', 'split', 'trim', 'startswith', 'endswith', 'contains']);
    function luaStrValue(raw) {
        if (raw[0] === '[') {
            var m = raw.match(/^\[(=*)\[\r?\n?/);
            return raw.slice(m[0].length, raw.length - m[1].length - 2);
        }
        var s = raw.slice(1, -1);
        var out = '';
        var map = { n: '\n', t: '\t', r: '\r', a: '\x07', b: '\b', f: '\f', v: '\v', '\\': '\\', '"': '"', "'": "'", '\n': '\n' };
        for (var i = 0; i < s.length; i++) {
            var c = s[i];
            if (c !== '\\') {
                out += c;
                continue;
            }
            var d = s[++i];
            if (d in map)
                out += map[d];
            else if (/[0-9]/.test(d)) {
                var k = d;
                while (k.length < 3 && /[0-9]/.test(s[i + 1] || ''))
                    k += s[++i];
                out += String.fromCharCode(+k);
            }
            else
                out += d;
        }
        return out;
    }
    function pyStr(s, q) {
        var e_1, _a;
        if (q === void 0) { q = '"'; }
        var o = '';
        try {
            for (var s_1 = __values(s), s_1_1 = s_1.next(); !s_1_1.done; s_1_1 = s_1.next()) {
                var c = s_1_1.value;
                if (c === '\\')
                    o += '\\\\';
                else if (c === q)
                    o += '\\' + q;
                else if (c === '\n')
                    o += '\\n';
                else if (c === '\t')
                    o += '\\t';
                else if (c === '\r')
                    o += '\\r';
                else if (c < ' ')
                    o += '\\x' + c.charCodeAt(0).toString(16).padStart(2, '0');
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
        return q + o + q;
    }
    var norm = function (s) { return s.replace(/\s+/g, ''); };
    var snake = function (s) { return s.replace(/([a-z0-9])([A-Z])/g, '$1_$2').replace(/[^A-Za-z0-9_]/g, '_').toLowerCase(); };
    var P = { lambda: 1, ifexp: 2, or: 3, and: 4, not: 5, cmp: 6, add: 11, mul: 12, unary: 13, pow: 14, atom: 16 };
    var BIN = {
        '+': ['+', P.add], '-': ['-', P.add], '*': ['*', P.mul], '/': ['/', P.mul], '%': ['%', P.mul], '^': ['**', P.pow],
        '==': ['==', P.cmp], '~=': ['!=', P.cmp], '<': ['<', P.cmp], '<=': ['<=', P.cmp], '>': ['>', P.cmp], '>=': ['>=', P.cmp],
    };
    var Lua2Py = (function () {
        function Lua2Py(src, opts) {
            if (opts === void 0) { opts = {}; }
            this.src = src;
            this.opts = opts;
            this.ast = luaparse.parse(src, { comments: true, locations: true, ranges: true, luaVersion: '5.1' });
            this.comments = (this.ast.comments || []).slice().sort(function (a, b) { return a.range[0] - b.range[0]; });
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
        Lua2Py.prototype.text = function (n) { return this.src.slice(n.range[0], n.range[1]); };
        Lua2Py.prototype.out = function (ind, s) { this.lines.push(s === '' ? '' : '    '.repeat(ind) + s); if (s !== '')
            this.afterHeader = /:$/.test(s) && /^(\s*)(def|class|if|elif|else|for|while|try|except|finally)\b/.test(this.lines[this.lines.length - 1]); };
        Lua2Py.prototype.gap = function (line) {
            var last = this.lines[this.lines.length - 1];
            if (!this.afterHeader && this.lastSrc && line > this.lastSrc + 1 && last !== '' && this.lines.length)
                this.lines.push('');
        };
        Lua2Py.prototype.unique = function (base) {
            var n = base, i = 2;
            while (this.names.has(n))
                n = base + i++;
            this.names.add(n);
            return n;
        };
        Lua2Py.prototype.analyze = function () {
            var scopes = [{ names: new Set(), fn: 0 }];
            var fns = [{ id: 0, node: null }];
            var fid = 0;
            var self = this;
            var declare = function (name, value) {
                var scope = scopes[scopes.length - 1];
                scope.names.add(name);
                self.names.add(pyName(name));
                if (!scope.tables)
                    scope.tables = new Map();
                if (value && value.type === 'TableConstructorExpression' && value.fields.length) {
                    scope.tables.set(name, value.fields.every(function (f) { return f.type === 'TableValue'; }) ? 'list' : 'dict');
                }
                else if (value && value.type === 'TableConstructorExpression') {
                    scope.tables.set(name, 'empty');
                }
                else
                    scope.tables.delete(name);
            };
            var resolve = function (n) { for (var i = scopes.length - 1; i >= 0; i--)
                if (scopes[i].names.has(n))
                    return scopes[i].fn; return -1; };
            var cur = function () { return fns[fns.length - 1]; };
            var assign = function (name) {
                var f = cur();
                if (!f.node)
                    return;
                var r = resolve(name);
                if (r === f.id)
                    return;
                if (r <= 0)
                    f.node._globals.add(name);
                else
                    f.node._nonlocals.add(name);
            };
            var listCall = /^(table\.insert|table\.remove|table\.concat|table\.sort|ipairs|unpack|table\.unpack)$/;
            var block = function (body, pre) {
                scopes.push({ names: new Set(), fn: cur().id });
                if (pre)
                    pre();
                body.forEach(stmt);
                scopes.pop();
            };
            var fn = function (node) {
                var e_2, _a;
                node._globals = new Set();
                node._nonlocals = new Set();
                fns.push({ id: ++fid, node: node });
                scopes.push({ names: new Set(), fn: fid });
                try {
                    for (var _b = __values(node.parameters), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var p = _c.value;
                        if (p.type === 'Identifier')
                            declare(p.name);
                    }
                }
                catch (e_2_1) { e_2 = { error: e_2_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_2) throw e_2.error; }
                }
                node.body.forEach(stmt);
                scopes.pop();
                fns.pop();
            };
            var expr = function (n) {
                var e_3, _a;
                if (!n || typeof n !== 'object')
                    return;
                if (Array.isArray(n)) {
                    n.forEach(expr);
                    return;
                }
                if (n.type === 'FunctionDeclaration') {
                    fn(n);
                    return;
                }
                if (n.type === 'CallExpression' || n.type === 'StringCallExpression' || n.type === 'TableCallExpression') {
                    var path = self.path(n.base);
                    if (path === 'assert' && resolve(path) === -1)
                        n._luaAssert = true;
                    var args = n.arguments ? (Array.isArray(n.arguments) ? n.arguments : [n.arguments]) : [n.argument];
                    if (path && listCall.test(path) && args[0]) {
                        self.listLike.add(self.text(args[0]));
                        if (path === 'table.insert' && args[0].type === 'IndexExpression')
                            self.listBuckets.add(self.text(args[0].base));
                    }
                }
                if (n.type === 'UnaryExpression' && n.operator === '#')
                    self.listLike.add(self.text(n.argument));
                if (n.type === 'IndexExpression') {
                    if (n.index.type === 'Identifier') {
                        for (var i = scopes.length - 1; i >= 0; i--) {
                            var scope = scopes[i];
                            if (!scope.names.has(n.index.name))
                                continue;
                            n._pairKey = scope.pairKey === n.index.name;
                            break;
                        }
                    }
                    if (n.base.type === 'Identifier') {
                        for (var i = scopes.length - 1; i >= 0; i--) {
                            var scope = scopes[i];
                            if (!scope.names.has(n.base.name))
                                continue;
                            n._tableKind = scope.tables && scope.tables.get(n.base.name);
                            break;
                        }
                    }
                    if (n._tableKind === 'list' || (n._tableKind !== 'dict' && (n.index.type === 'NumericLiteral' || /^#/.test(self.text(n.index))))) {
                        self.listLike.add(self.text(n.base));
                    }
                }
                try {
                    for (var _b = __values(Object.keys(n)), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var k = _c.value;
                        if (k !== 'loc' && k !== 'range' && n[k] && typeof n[k] === 'object')
                            expr(n[k]);
                    }
                }
                catch (e_3_1) { e_3 = { error: e_3_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_3) throw e_3.error; }
                }
            };
            var stmt = function (s) {
                switch (s.type) {
                    case 'LocalStatement':
                        expr(s.init);
                        s.variables.forEach(function (v, i) { return declare(v.name, s.init[i]); });
                        break;
                    case 'AssignmentStatement':
                        expr(s.init);
                        s.variables.forEach(function (v, i) {
                            if (v.type !== 'Identifier') {
                                expr(v);
                                return;
                            }
                            assign(v.name);
                            var scope = scopes[scopes.length - 1], value = s.init[i];
                            if ((scope.names.has(v.name) || scopes.length === 1) && value && value.type === 'TableConstructorExpression')
                                declare(v.name, value);
                        });
                        break;
                    case 'FunctionDeclaration':
                        if (s.identifier && s.identifier.type === 'Identifier') {
                            if (s.isLocal)
                                declare(s.identifier.name);
                            else
                                assign(s.identifier.name);
                        }
                        fn(s);
                        break;
                    case 'IfStatement':
                        s.clauses.forEach(function (c) { expr(c.condition); block(c.body); });
                        break;
                    case 'WhileStatement':
                        expr(s.condition);
                        block(s.body);
                        break;
                    case 'RepeatStatement':
                        block(s.body);
                        expr(s.condition);
                        break;
                    case 'DoStatement':
                        block(s.body);
                        break;
                    case 'ForNumericStatement':
                        expr([s.start, s.end, s.step]);
                        block(s.body, function () { return declare(s.variable.name); });
                        break;
                    case 'ForGenericStatement':
                        expr(s.iterators);
                        block(s.body, function () {
                            s.variables.forEach(function (v) { return declare(v.name); });
                            if (s.iterators[0].type === 'CallExpression' && self.path(s.iterators[0].base) === 'pairs')
                                scopes[scopes.length - 1].pairKey = s.variables[0].name;
                        });
                        break;
                    default: expr(s);
                }
            };
            this.ast.body.forEach(stmt);
        };
        Lua2Py.prototype.path = function (n) {
            if (!n)
                return null;
            if (n.type === 'Identifier')
                return n.name;
            if (n.type === 'MemberExpression') {
                var b = this.path(n.base);
                return b ? b + '.' + n.identifier.name : null;
            }
            return null;
        };
        Lua2Py.prototype.flushComments = function (beforePos, ind) {
            var e_4, _a;
            while (this.ci < this.comments.length && this.comments[this.ci].range[0] < beforePos) {
                var c = this.comments[this.ci++];
                this.gap(c.loc.start.line);
                var body = c.raw.startsWith('--[') ? c.value.replace(/^\n/, '').replace(/\s+$/, '') : c.value;
                try {
                    for (var _b = (e_4 = void 0, __values(body.split('\n'))), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var l = _c.value;
                        this.out(ind, ('# ' + l.replace(/^ /, '')).replace(/\s+$/, ''));
                    }
                }
                catch (e_4_1) { e_4 = { error: e_4_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_4) throw e_4.error; }
                }
                this.lastSrc = c.loc.end.line;
            }
        };
        Lua2Py.prototype.inlineComment = function (st) {
            var c = this.comments[this.ci];
            if (c && c.loc.start.line === st.loc.end.line && !c.raw.startsWith('--[') && c.range[0] >= st.range[1]) {
                this.lines[this.lines.length - 1] += '  # ' + c.value.trim();
                this.ci++;
            }
        };
        Lua2Py.prototype.run = function () {
            this.block(this.ast.body, 0, this.src.length);
            this.flushComments(Infinity, 0);
            var code = this.lines.join('\n').replace(/\n{3,}/g, '\n\n').trim() + '\n';
            if (this.imports.size)
                code = __spreadArray([], __read(this.imports), false).sort().map(function (m) { return 'import ' + m; }).join('\n') + '\n\n' + code;
            return code;
        };
        Lua2Py.prototype.block = function (body, ind, endPos) {
            var e_5, _a;
            var startLen = this.lines.length;
            try {
                for (var body_1 = __values(body), body_1_1 = body_1.next(); !body_1_1.done; body_1_1 = body_1.next()) {
                    var st = body_1_1.value;
                    this.flushComments(st.range[0], ind);
                    this.gap(st.loc.start.line);
                    this.stmt(st, ind);
                    this.lastSrc = st.loc.end.line;
                }
            }
            catch (e_5_1) { e_5 = { error: e_5_1 }; }
            finally {
                try {
                    if (body_1_1 && !body_1_1.done && (_a = body_1.return)) _a.call(body_1);
                }
                finally { if (e_5) throw e_5.error; }
            }
            this.flushComments(endPos, ind);
            if (this.lines.length === startLen || this.lines.slice(startLen).every(function (l) { return !l.trim() || /^\s*#/.test(l); }))
                this.out(ind, 'pass');
        };
        Lua2Py.prototype.withPre = function (ind, fn) {
            var saved = this.pre, savedInd = this.ind;
            this.pre = [];
            this.ind = ind;
            var r = fn();
            var pre = this.pre;
            this.pre = saved;
            this.ind = savedInd;
            return { pre: pre, r: r };
        };
        Lua2Py.prototype.simple = function (st, ind, make) {
            var e_6, _a, e_7, _b;
            var _c = this.withPre(ind, make), pre = _c.pre, r = _c.r;
            try {
                for (var pre_1 = __values(pre), pre_1_1 = pre_1.next(); !pre_1_1.done; pre_1_1 = pre_1.next()) {
                    var l = pre_1_1.value;
                    this.lines.push(l);
                }
            }
            catch (e_6_1) { e_6 = { error: e_6_1 }; }
            finally {
                try {
                    if (pre_1_1 && !pre_1_1.done && (_a = pre_1.return)) _a.call(pre_1);
                }
                finally { if (e_6) throw e_6.error; }
            }
            if (pre.length && this.lines[this.lines.length - 1] !== '')
                this.lines.push('');
            try {
                for (var _d = __values([].concat(r)), _e = _d.next(); !_e.done; _e = _d.next()) {
                    var l = _e.value;
                    this.out(ind, l);
                }
            }
            catch (e_7_1) { e_7 = { error: e_7_1 }; }
            finally {
                try {
                    if (_e && !_e.done && (_b = _d.return)) _b.call(_d);
                }
                finally { if (e_7) throw e_7.error; }
            }
            this.inlineComment(st);
        };
        Lua2Py.prototype.stmt = function (st, ind) {
            var _this = this;
            switch (st.type) {
                case 'LocalStatement': return this.localStmt(st, ind);
                case 'AssignmentStatement': return this.assignStmt(st, ind);
                case 'CallStatement': {
                    var call_1 = st.expression;
                    if (call_1._luaAssert && call_1.type === 'CallExpression' && call_1.arguments.length >= 1 && call_1.arguments.length <= 2) {
                        return this.simple(st, ind, function () { return 'assert ' + call_1.arguments.map(function (a) { return _this.expr(a).c; }).join(', '); });
                    }
                    return this.simple(st, ind, function () { return _this.expr(call_1).c; });
                }
                case 'FunctionDeclaration': return this.funcStmt(st, ind);
                case 'ReturnStatement':
                    return this.simple(st, ind, function () { return 'return' + (st.arguments.length ? ' ' + st.arguments.map(function (a) { return _this.expr(a).c; }).join(', ') : ''); });
                case 'BreakStatement': return this.simple(st, ind, function () { return 'break'; });
                case 'IfStatement': return this.ifClauses(st, 0, ind);
                case 'WhileStatement':
                    this.simpleHeader(ind, function () { return "while ".concat(_this.cond(st.condition), ":"); });
                    this.lastSrc = st.loc.start.line;
                    return this.block(st.body, ind + 1, st.range[1]);
                case 'RepeatStatement':
                    this.out(ind, 'while True:');
                    this.lastSrc = st.loc.start.line;
                    this.block(st.body, ind + 1, st.condition.range[0]);
                    this.simpleHeader(ind + 1, function () { return "if ".concat(_this.cond(st.condition), ":"); });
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
        };
        Lua2Py.prototype.ifClauses = function (st, from, ind) {
            var _this = this;
            var _loop_1 = function (i) {
                var e_8, _a, e_9, _b;
                var c = st.clauses[i];
                var next = st.clauses[i + 1];
                if (c.type === 'ElseClause')
                    this_1.out(ind, 'else:');
                else {
                    var _c = this_1.withPre(ind + (c.type === 'ElseifClause' ? 1 : 0), function () { return _this.cond(c.condition); }), pre = _c.pre, r = _c.r;
                    if (c.type === 'ElseifClause' && pre.length) {
                        this_1.out(ind, 'else:');
                        try {
                            for (var pre_2 = (e_8 = void 0, __values(pre)), pre_2_1 = pre_2.next(); !pre_2_1.done; pre_2_1 = pre_2.next()) {
                                var l = pre_2_1.value;
                                this_1.lines.push(l);
                            }
                        }
                        catch (e_8_1) { e_8 = { error: e_8_1 }; }
                        finally {
                            try {
                                if (pre_2_1 && !pre_2_1.done && (_a = pre_2.return)) _a.call(pre_2);
                            }
                            finally { if (e_8) throw e_8.error; }
                        }
                        this_1.out(ind + 1, "if ".concat(r, ":"));
                        this_1.lastSrc = c.loc.start.line;
                        this_1.block(c.body, ind + 2, next ? next.range[0] : st.range[1]);
                        if (next)
                            this_1.ifClauses(st, i + 1, ind + 1);
                        return { value: void 0 };
                    }
                    try {
                        for (var pre_3 = (e_9 = void 0, __values(pre)), pre_3_1 = pre_3.next(); !pre_3_1.done; pre_3_1 = pre_3.next()) {
                            var l = pre_3_1.value;
                            this_1.lines.push(l);
                        }
                    }
                    catch (e_9_1) { e_9 = { error: e_9_1 }; }
                    finally {
                        try {
                            if (pre_3_1 && !pre_3_1.done && (_b = pre_3.return)) _b.call(pre_3);
                        }
                        finally { if (e_9) throw e_9.error; }
                    }
                    this_1.out(ind, "".concat(c.type === 'IfClause' ? 'if' : 'elif', " ").concat(r, ":"));
                }
                this_1.lastSrc = c.loc.start.line;
                this_1.block(c.body, ind + 1, next ? next.range[0] : st.range[1]);
            };
            var this_1 = this;
            for (var i = from; i < st.clauses.length; i++) {
                var state_1 = _loop_1(i);
                if (typeof state_1 === "object")
                    return state_1.value;
            }
        };
        Lua2Py.prototype.simpleHeader = function (ind, make) {
            var e_10, _a;
            var _b = this.withPre(ind, make), pre = _b.pre, r = _b.r;
            try {
                for (var pre_4 = __values(pre), pre_4_1 = pre_4.next(); !pre_4_1.done; pre_4_1 = pre_4.next()) {
                    var l = pre_4_1.value;
                    this.lines.push(l);
                }
            }
            catch (e_10_1) { e_10 = { error: e_10_1 }; }
            finally {
                try {
                    if (pre_4_1 && !pre_4_1.done && (_a = pre_4.return)) _a.call(pre_4);
                }
                finally { if (e_10) throw e_10.error; }
            }
            this.out(ind, r);
        };
        Lua2Py.prototype.cond = function (n, min) {
            var _a;
            if (min === void 0) { min = 0; }
            var wrap = function (text, p) { return p < min ? '(' + text + ')' : text; };
            if (n.type === 'LogicalExpression') {
                var p = n.operator === 'and' ? P.and : P.or;
                return wrap(this.cond(n.left, p) + ' ' + n.operator + ' ' + this.cond(n.right, p + 1), p);
            }
            if (n.type === 'UnaryExpression' && n.operator === 'not')
                return wrap('not ' + this.cond(n.argument, P.not), P.not);
            if (n.type === 'NumericLiteral' || n.type === 'StringLiteral')
                return 'True';
            if (n.type === 'NilLiteral')
                return 'False';
            var value = this.expr(n, { soft: true }).c;
            if (n.type === 'BooleanLiteral' || (n.type === 'BinaryExpression' && ((_a = BIN[n.operator]) === null || _a === void 0 ? void 0 : _a[1]) === P.cmp))
                return value;
            if (n.type === 'Identifier')
                return wrap(value + ' is not None and ' + value + ' is not False', P.and);
            return '(lambda v: v is not None and v is not False)(' + value + ')';
        };
        Lua2Py.prototype.localStmt = function (st, ind) {
            var _this = this;
            var vars = st.variables.map(function (v) { return pyName(v.name); });
            vars.forEach(function (v) { return _this.names.add(v); });
            var init = st.init;
            if (init.length === 1 && vars.length === 1) {
                var f = init[0];
                var req_1 = this.requireOf(f);
                if (req_1)
                    return this.simple(st, ind, function () { return (req_1 === vars[0] ? "import ".concat(req_1) : "import ".concat(req_1, " as ").concat(vars[0])); });
                if (f.type === 'FunctionDeclaration' && !this.isLambda(f))
                    return this.def(vars[0], f, ind, false);
            }
            if (!init.length)
                return this.simple(st, ind, function () { return vars.map(function (v) { return "".concat(v, " = None"); }); });
            return this.simple(st, ind, function () {
                var vals = init.map(function (v, i) { return _this.expr(v, { hint: st.variables[i] && st.variables[i].name, target: st.variables[i] ? st.variables[i].name : null }).c; });
                while (vals.length < vars.length && !(init.length && /Call/.test(init[init.length - 1].type)))
                    vals.push('None');
                return "".concat(vars.join(', '), " = ").concat(vals.join(', '));
            });
        };
        Lua2Py.prototype.requireOf = function (n) {
            if ((n.type === 'CallExpression' || n.type === 'StringCallExpression') && this.path(n.base) === 'require') {
                var a = n.arguments ? n.arguments[0] : n.argument;
                if (a && a.type === 'StringLiteral')
                    return luaStrValue(a.raw).replace(/[^A-Za-z0-9_]/g, '_');
            }
            return null;
        };
        Lua2Py.prototype.assignStmt = function (st, ind) {
            var _this = this;
            var t = st.variables, v = st.init;
            if (t.length === 1 && v.length === 1) {
                var f_1 = v[0];
                var req_2 = t[0].type === 'Identifier' ? this.requireOf(f_1) : null;
                if (req_2)
                    return this.simple(st, ind, function () { return (req_2 === pyName(t[0].name) ? "import ".concat(req_2) : "import ".concat(req_2, " as ").concat(pyName(t[0].name))); });
                if (f_1.type === 'FunctionDeclaration' && !this.isLambda(f_1) && t[0].type === 'Identifier')
                    return this.def(pyName(t[0].name), f_1, ind, false);
                if (f_1.type === 'FunctionDeclaration' && !this.isLambda(f_1) && t[0].type === 'MemberExpression') {
                    var name_1 = this.unique(pyName(t[0].identifier.name));
                    this.def(name_1, f_1, ind, false);
                    return this.simple(st, ind, function () { return "".concat(_this.expr(t[0]).c, " = ").concat(name_1); });
                }
                if (t[0].type === 'IndexExpression' && ['Identifier', 'MemberExpression'].includes(t[0].base.type)
                    && norm(this.text(t[0].index)) === '#' + norm(this.text(t[0].base)) + '+1') {
                    return this.simple(st, ind, function () { return "".concat(_this.expr(t[0].base).c, ".append(").concat(_this.expr(f_1).c, ")"); });
                }
                if (f_1.type === 'BinaryExpression' && ['+', '-', '*', '/'].includes(f_1.operator) && this.text(f_1.left) === this.text(t[0])
                    && t[0].type !== 'IndexExpression') {
                    return this.simple(st, ind, function () { return "".concat(_this.expr(t[0]).c, " ").concat(f_1.operator, "= ").concat(_this.operand(f_1.right, P.add + 1)); });
                }
                if (f_1.type === 'BinaryExpression' && f_1.operator === '..' && this.text(f_1.left) === this.text(t[0]) && t[0].type !== 'IndexExpression') {
                    return this.simple(st, ind, function () { return "".concat(_this.expr(t[0]).c, " += ").concat(_this.concatValue(f_1.right)); });
                }
            }
            return this.simple(st, ind, function () { return "".concat(t.map(function (x) { return _this.expr(x).c; }).join(', '), " = ").concat(v.map(function (x, i) { return _this.expr(x, { hint: t[i] && t[i].type !== 'IndexExpression' ? _this.text(t[i]).split(/[.:]/).pop() : null, target: t[i] ? _this.text(t[i]) : null, bucket: t[i] && t[i].type === 'IndexExpression' && _this.listBuckets.has(_this.text(t[i].base)) }).c; }).join(', ')); });
        };
        Lua2Py.prototype.funcStmt = function (st, ind) {
            var id = st.identifier;
            if (!id)
                return this.def(this.unique('fn'), st, ind, false);
            if (id.type === 'Identifier') {
                this.names.add(pyName(id.name));
                return this.def(pyName(id.name), st, ind, false);
            }
            var method = id.indexer === ':';
            var name = this.unique(pyName(id.identifier.name));
            this.def(name, st, ind, method);
            this.out(ind, "".concat(this.expr(id.base).c, ".").concat(id.identifier.name, " = ").concat(name));
        };
        Lua2Py.prototype.params = function (fn, method) {
            var ps = fn.parameters.map(function (p) { return (p.type === 'VarargLiteral' ? '*args' : pyName(p.name)); });
            return (method ? ['self'] : []).concat(ps).join(', ');
        };
        Lua2Py.prototype.def = function (name, fn, ind, method) {
            this.out(ind, "def ".concat(name, "(").concat(this.params(fn, method), "):"));
            this.lastSrc = fn.loc.start.line;
            var savedIdx = this.idx;
            this.idx = [];
            if (fn._globals && fn._globals.size)
                this.out(ind + 1, 'global ' + __spreadArray([], __read(fn._globals), false).map(pyName).join(', '));
            if (fn._nonlocals && fn._nonlocals.size)
                this.out(ind + 1, 'nonlocal ' + __spreadArray([], __read(fn._nonlocals), false).map(pyName).join(', '));
            this.block(fn.body, ind + 1, fn.range[1]);
            this.idx = savedIdx;
            this.lastSrc = fn.loc.end.line;
        };
        Lua2Py.prototype.isLambda = function (fn) {
            return fn.body.length === 1 && fn.body[0].type === 'ReturnStatement' && fn.body[0].arguments.length === 1
                && !fn.parameters.some(function (p) { return p.type === 'VarargLiteral'; });
        };
        Lua2Py.prototype.forNum = function (st, ind) {
            var _this = this;
            var v = pyName(st.variable.name);
            this.simpleHeader(ind, function () {
                var a = _this.expr(st.start).c;
                var step = st.step;
                var neg = step && ((step.type === 'UnaryExpression' && step.operator === '-') || (step.type === 'NumericLiteral' && step.value < 0));
                var end = _this.plus(st.end, neg ? -1 : 1);
                var unit = step && step.type === 'NumericLiteral' && step.value === 1;
                var args = step && !unit ? [a, end, _this.expr(step).c] : (a === '0' ? [end] : [a, end]);
                return "for ".concat(v, " in range(").concat(args.join(', '), "):");
            });
            this.lastSrc = st.loc.start.line;
            this.idx.push(st.variable.name);
            this.block(st.body, ind + 1, st.range[1]);
            this.idx.pop();
        };
        Lua2Py.prototype.forGen = function (st, ind) {
            var _this = this;
            var vars = st.variables.map(function (x) { return pyName(x.name); });
            var it = st.iterators[0];
            var pushed = null;
            this.simpleHeader(ind, function () {
                var p = st.iterators.length === 1 && it.type === 'CallExpression' ? _this.path(it.base) : null;
                var arg = p && it.arguments[0] ? _this.operand(it.arguments[0], p === 'pairs' ? P.atom : 0) : null;
                if (p === 'ipairs' && arg) {
                    if (vars.length === 1 || vars[0] === '_')
                        return vars.length === 1 ? "for ".concat(vars[0], " in range(len(").concat(arg, ")):") : "for ".concat(vars[1], " in ").concat(arg, ":");
                    pushed = st.variables[0].name;
                    return "for ".concat(vars[0], ", ").concat(vars[1], " in enumerate(").concat(arg, ", 1):");
                }
                if (p === 'pairs' && arg) {
                    if (vars.length === 1)
                        return "for ".concat(vars[0], " in ").concat(arg, ":");
                    if (vars[0] === '_')
                        return "for ".concat(vars[1], " in ").concat(arg, ".values():");
                    return "for ".concat(vars[0], ", ").concat(vars[1], " in ").concat(arg, ".items():");
                }
                return "for ".concat(vars.join(', '), " in ").concat(st.iterators.map(function (x) { return _this.expr(x).c; }).join(', '), ":");
            });
            this.lastSrc = st.loc.start.line;
            if (pushed)
                this.idx.push(pushed);
            this.block(st.body, ind + 1, st.range[1]);
            if (pushed)
                this.idx.pop();
        };
        Lua2Py.prototype.operand = function (n, min, ctx) {
            var e = this.expr(n, ctx);
            return e.p < min ? "(".concat(e.c, ")") : e.c;
        };
        Lua2Py.prototype.num = function (v) { return Number.isInteger(v) ? String(v) : String(v); };
        Lua2Py.prototype.plus = function (n, k) {
            if (n.type === 'NumericLiteral')
                return this.num(n.value + k);
            if (n.type === 'BinaryExpression' && (n.operator === '+' || n.operator === '-') && n.right.type === 'NumericLiteral') {
                var total = (n.operator === '+' ? n.right.value : -n.right.value) + k;
                var left = this.operand(n.left, P.add);
                if (total === 0)
                    return left;
                return "".concat(left, " ").concat(total > 0 ? '+' : '-', " ").concat(Math.abs(total));
            }
            return "".concat(this.operand(n, P.add), " ").concat(k > 0 ? '+' : '-', " ").concat(Math.abs(k));
        };
        Lua2Py.prototype.strLit = function (value, ctx) { return pyStr(value, ctx && ctx.inF ? "'" : '"'); };
        Lua2Py.prototype.expr = function (n, ctx) {
            if (ctx === void 0) { ctx = {}; }
            switch (n.type) {
                case 'NilLiteral': return { c: 'None', p: P.atom };
                case 'BooleanLiteral': return { c: n.value ? 'True' : 'False', p: P.atom };
                case 'NumericLiteral': return { c: n.raw, p: P.atom };
                case 'StringLiteral': return { c: this.strLit(luaStrValue(n.raw), ctx), p: P.atom };
                case 'VarargLiteral': return { c: ctx.spread ? '*args' : 'args', p: P.atom };
                case 'Identifier': return { c: pyName(n.name), p: P.atom };
                case 'MemberExpression': {
                    var b = this.operand(n.base, P.atom, ctx);
                    return { c: PY_KEYWORDS.has(n.identifier.name) ? "getattr(".concat(b, ", \"").concat(n.identifier.name, "\")") : "".concat(b, ".").concat(n.identifier.name), p: P.atom };
                }
                case 'IndexExpression': {
                    var lookup = ctx.target && (n._tableKind === 'dict' || n._tableKind === 'empty');
                    var soft = (ctx.soft || lookup) && n.index.type !== 'NumericLiteral' && !this.listLike.has(this.text(n.base))
                        && !(n.index.type === 'Identifier' && this.idx.includes(n.index.name));
                    var sub = __assign(__assign({}, ctx), { soft: false });
                    if (soft)
                        return { c: "".concat(this.operand(n.base, P.atom, sub), ".get(").concat(this.expr(n.index, sub).c, ")"), p: P.atom };
                    return { c: "".concat(this.operand(n.base, P.atom, sub), "[").concat(this.index(n.base, n.index, sub, n._pairKey ? 'dict' : n._tableKind), "]"), p: P.atom };
                }
                case 'CallExpression':
                case 'StringCallExpression':
                case 'TableCallExpression': return this.call(n, ctx);
                case 'FunctionDeclaration': return this.funcExpr(n, ctx);
                case 'TableConstructorExpression': return this.table(n, ctx);
                case 'UnaryExpression': {
                    if (n.operator === '#')
                        return { c: "len(".concat(this.expr(n.argument, ctx).c, ")"), p: P.atom };
                    if (n.operator === 'not') {
                        var a = n.argument;
                        if (a.type === 'BinaryExpression' && a.operator === '==')
                            return this.expr(__assign(__assign({}, a), { operator: '~=' }), ctx);
                        return { c: 'not ' + this.cond(a, P.not), p: P.not };
                    }
                    return { c: "-".concat(this.operand(n.argument, P.unary, ctx)), p: P.unary };
                }
                case 'LogicalExpression': {
                    if (n.operator === 'or' && n.left.type === 'LogicalExpression' && n.left.operator === 'and') {
                        var value = n.left.right;
                        if ((value.type === 'NumericLiteral' && value.value === 0)
                            || (value.type === 'StringLiteral' && luaStrValue(value.raw) === '')
                            || (value.type === 'TableConstructorExpression' && value.fields.length === 0)
                            || (value.type === 'UnaryExpression' && value.operator !== 'not')
                            || (value.type === 'BinaryExpression' && ['+', '-', '*', '/', '^', '%', '..'].includes(value.operator))) {
                            var yes = this.operand(value, P.ifexp + 1, ctx);
                            var test = this.cond(n.left.left, P.ifexp + 1);
                            return { c: "".concat(yes, " if ").concat(test, " else ").concat(this.operand(n.right, P.ifexp, ctx)), p: P.ifexp };
                        }
                    }
                    if (n.operator === 'or' && /^(Numeric|String|Boolean|Nil)Literal$/.test(n.right.type)) {
                        var fallback = this.expr(n.right, ctx).c;
                        if (n.left.type === 'Identifier')
                            return { c: "".concat(this.expr(n.left, ctx).c, " if ").concat(this.cond(n.left), " else ").concat(fallback), p: P.ifexp };
                        if (['CallExpression', 'MemberExpression', 'IndexExpression'].includes(n.left.type)) {
                            var value = this.expr(n.left, __assign(__assign({}, ctx), { soft: true })).c;
                            return { c: "(lambda v: v if v is not None and v is not False else ".concat(fallback, ")(").concat(value, ")"), p: P.atom };
                        }
                    }
                    var p = n.operator === 'and' ? P.and : P.or;
                    var sc = __assign(__assign({}, ctx), { soft: true });
                    return { c: "".concat(this.operand(n.left, p, sc), " ").concat(n.operator, " ").concat(this.operand(n.right, p + 1, n.operator === 'and' ? sc : ctx)), p: p };
                }
                case 'BinaryExpression': {
                    if (n.operator === '..')
                        return this.concat(n, ctx);
                    if ((n.operator === '==' || n.operator === '~=') && (n.right.type === 'NilLiteral' || n.left.type === 'NilLiteral')) {
                        var other = n.right.type === 'NilLiteral' ? n.left : n.right;
                        return { c: "".concat(this.operand(other, P.cmp + 1, __assign(__assign({}, ctx), { soft: true })), " ").concat(n.operator === '==' ? 'is' : 'is not', " None"), p: P.cmp };
                    }
                    var _a = __read(BIN[n.operator], 2), op = _a[0], p = _a[1];
                    if (op === '**')
                        return { c: "".concat(this.operand(n.left, p + 1, ctx), " ** ").concat(this.operand(n.right, p, ctx)), p: p };
                    return { c: "".concat(this.operand(n.left, p, ctx), " ").concat(op, " ").concat(this.operand(n.right, p + 1, ctx)), p: p };
                }
                default: return { c: "None  # (could not translate) ".concat(this.text(n)), p: P.atom };
            }
        };
        Lua2Py.prototype.index = function (base, idx, ctx, kind) {
            if (kind === 'dict')
                return this.expr(idx, ctx).c;
            var b = this.text(base);
            if (idx.type === 'NumericLiteral' && Number.isInteger(idx.value))
                return String(idx.value - 1);
            if (idx.type === 'UnaryExpression' && idx.operator === '#' && this.text(idx.argument) === b)
                return '-1';
            if (idx.type === 'BinaryExpression' && idx.operator === '-' && idx.right.type === 'NumericLiteral'
                && idx.left.type === 'UnaryExpression' && idx.left.operator === '#' && this.text(idx.left.argument) === b)
                return String(-(idx.right.value + 1));
            if (idx.type === 'BinaryExpression' && idx.operator === '+' && idx.right.type === 'NumericLiteral'
                && idx.left.type === 'UnaryExpression' && idx.left.operator === '#' && this.text(idx.left.argument) === b)
                return "len(".concat(this.expr(base, ctx).c, ")").concat(idx.right.value - 1 ? ' + ' + (idx.right.value - 1) : '');
            var usesIdx = idx.type === 'Identifier' ? this.idx.includes(idx.name)
                : idx.type === 'BinaryExpression' && /[+-]/.test(idx.operator) && idx.left.type === 'Identifier' && this.idx.includes(idx.left.name);
            if (usesIdx || ((kind === 'list' || this.listLike.has(b)) && idx.type !== 'StringLiteral'))
                return this.plus(idx, -1);
            return this.expr(idx, ctx).c;
        };
        Lua2Py.prototype.concatParts = function (n, out) {
            if (n.type === 'BinaryExpression' && n.operator === '..') {
                this.concatParts(n.left, out);
                this.concatParts(n.right, out);
            }
            else
                out.push(n);
            return out;
        };
        Lua2Py.prototype.fParts = function (parts, ctx) {
            var e_11, _a;
            var s = '';
            try {
                for (var parts_1 = __values(parts), parts_1_1 = parts_1.next(); !parts_1_1.done; parts_1_1 = parts_1.next()) {
                    var p = parts_1_1.value;
                    if (p.type === 'StringLiteral') {
                        s += pyStr(luaStrValue(p.raw)).slice(1, -1).replace(/\{/g, '{{').replace(/\}/g, '}}');
                        continue;
                    }
                    if (p.type === 'NumericLiteral') {
                        s += p.raw;
                        continue;
                    }
                    if ((p.type === 'CallExpression') && this.path(p.base) === 'tostring' && p.arguments.length === 1)
                        p = p.arguments[0];
                    s += '{' + this.expr(p, __assign(__assign({}, ctx), { inF: true })).c + '}';
                }
            }
            catch (e_11_1) { e_11 = { error: e_11_1 }; }
            finally {
                try {
                    if (parts_1_1 && !parts_1_1.done && (_a = parts_1.return)) _a.call(parts_1);
                }
                finally { if (e_11) throw e_11.error; }
            }
            return s;
        };
        Lua2Py.prototype.concat = function (n, ctx) {
            var _this = this;
            var parts = this.concatParts(n, []);
            if (!ctx.inF && parts.some(function (p) { return p.type === 'StringLiteral'; }))
                return { c: 'f"' + this.fParts(parts, ctx) + '"', p: P.atom };
            return { c: parts.map(function (p) { return (_this.isStringy(p) ? _this.operand(p, P.add + 1, ctx) : "str(".concat(_this.expr(p, ctx).c, ")")); }).join(' + '), p: P.add };
        };
        Lua2Py.prototype.concatValue = function (n) {
            var _this = this;
            var parts = this.concatParts(n, []);
            if (parts.length === 1 && this.isStringy(parts[0]))
                return this.expr(parts[0]).c;
            if (parts.some(function (p) { return p.type === 'StringLiteral'; }))
                return 'f"' + this.fParts(parts, {}) + '"';
            return parts.map(function (p) { return (_this.isStringy(p) ? _this.operand(p, P.add + 1) : "str(".concat(_this.expr(p).c, ")")); }).join(' + ');
        };
        Lua2Py.prototype.isStringy = function (n) {
            return n.type === 'StringLiteral' || (n.type === 'CallExpression' && /^(tostring|string\.format|string\.rep)$/.test(this.path(n.base) || ''));
        };
        Lua2Py.prototype.args = function (n) { return n.arguments ? (Array.isArray(n.arguments) ? n.arguments : [n.arguments]) : [n.argument]; };
        Lua2Py.prototype.call = function (n, ctx) {
            var _this = this;
            if (n._luaAssert && n.type === 'CallExpression') {
                return { c: "_G[\"assert\"](".concat(n.arguments.map(function (a) { return _this.expr(a, ctx).c; }).join(', '), ")"), p: P.atom };
            }
            var args = this.args(n);
            var base = n.base;
            var path = this.path(base);
            var A = function (i, c) {
                if (c === void 0) { c = ctx; }
                return (args[i] ? _this.expr(args[i], c).c : 'None');
            };
            var all = function (from) {
                if (from === void 0) { from = 0; }
                return args.slice(from).map(function (a, i) { return _this.argCode(a, ctx, path, from + i); }).join(', ');
            };
            var atom = function (c) { return ({ c: c, p: P.atom }); };
            if (base.type === 'FunctionDeclaration')
                return this.iife(base, args, ctx);
            if (base.type === 'MemberExpression' && base.indexer === ':') {
                var obj = this.operand(base.base, P.atom, ctx);
                var m = base.identifier.name;
                if (STRING_METHODS.has(m))
                    return this.stringMethod(obj, m, args, ctx);
                return atom("".concat(obj, ".").concat(m, "(").concat(all(), ")"));
            }
            switch (path) {
                case 'tostring': return args[0] && (this.isStringy(args[0]) || args[0].type === 'BinaryExpression' && args[0].operator === '..') ? this.expr(args[0], ctx) : atom("str(".concat(A(0), ")"));
                case 'tonumber': return atom("float(".concat(A(0), ")"));
                case 'print': return atom("print(".concat(all(), ")"));
                case 'math.max': return atom("max(".concat(all(), ")"));
                case 'math.min': return atom("min(".concat(all(), ")"));
                case 'math.abs': return atom("abs(".concat(A(0), ")"));
                case 'math.round': return atom("round(".concat(A(0), ")"));
                case 'math.random':
                    this.imports.add('random');
                    if (!args.length)
                        return atom('random.random()');
                    if (args.length === 1)
                        return atom("random.randint(1, ".concat(A(0), ")"));
                    return atom("random.randint(".concat(A(0), ", ").concat(A(1), ")"));
                case 'os.time':
                case 'os.clock':
                    this.imports.add('time');
                    return atom('time.time()');
                case 'string.format': {
                    var rest = args.slice(1).map(function (a) { return _this.expr(a, ctx).c; });
                    var f = this.operand(args[0], P.mul + 1, ctx);
                    if (!rest.length)
                        return atom(this.expr(args[0], ctx).c);
                    return { c: "".concat(f, " % ").concat(rest.length === 1 && args[1].type !== 'TableConstructorExpression' ? this.operand(args[1], P.mul + 1, ctx) : '(' + rest.join(', ') + ')'), p: P.mul };
                }
                case 'string.rep': return { c: "".concat(this.operand(args[0], P.mul, ctx), " * ").concat(this.operand(args[1], P.mul + 1, ctx)), p: P.mul };
                case 'string.len': return atom("len(".concat(A(0), ")"));
                case 'table.insert':
                    if (args.length === 2 || (args.length === 3 && norm(this.text(args[1])) === '#' + norm(this.text(args[0])) + '+1'))
                        return atom("".concat(this.operand(args[0], P.atom, ctx), ".append(").concat(A(args.length - 1), ")"));
                    return atom("".concat(this.operand(args[0], P.atom, ctx), ".insert(").concat(this.plus(args[1], -1), ", ").concat(A(2), ")"));
                case 'table.remove':
                    if (args.length === 1)
                        return atom("".concat(this.operand(args[0], P.atom, ctx), ".pop()"));
                    return atom("".concat(this.operand(args[0], P.atom, ctx), ".pop(").concat(this.plus(args[1], -1), ")"));
                case 'table.concat':
                    if (args.length === 1 && args[0].type === 'TableConstructorExpression' && args[0].fields.every(function (f) { return f.type === 'TableValue'; }) && !ctx.inF) {
                        var parts = args[0].fields.map(function (f) { return f.value; });
                        return { c: 'f"' + this.fParts(parts, ctx) + '"', p: P.atom };
                    }
                    return atom("".concat(args[1] ? this.operand(args[1], P.atom, ctx) : '""', ".join(").concat(A(0), ")"));
                case 'table.sort':
                    if (args.length === 1)
                        return atom("".concat(this.operand(args[0], P.atom, ctx), ".sort()"));
                    break;
                case 'unpack':
                case 'table.unpack':
                    if (ctx.spread)
                        return atom("*".concat(A(0)));
                    break;
                default:
                    if (path && /^string\.(upper|lower|split|trim|startswith|endswith|contains|sub|find)$/.test(path) && args.length)
                        return this.stringMethod(this.operand(args[0], P.atom, ctx), path.slice(7), args.slice(1), ctx);
            }
            var fn = this.operand(base, P.atom, ctx);
            if (args.length === 1 && args[0].type === 'TableConstructorExpression' && args[0].fields.length
                && args[0].fields.every(function (f) { return f.type === 'TableKeyString'; }) && /^Services\./.test(path || '')) {
                var kw = args[0].fields.map(function (f) { return "".concat(f.key.name, "=").concat(_this.expr(f.value, __assign(__assign({}, ctx), { hint: f.key.name })).c); });
                return atom("".concat(fn, "(").concat(kw.join(', '), ")"));
            }
            return atom("".concat(fn, "(").concat(all(), ")"));
        };
        Lua2Py.prototype.argCode = function (a, ctx, path, i) {
            var c = __assign(__assign({}, ctx), { spread: true });
            if (a.type === 'FunctionDeclaration') {
                var parts = (path || '').split('.');
                var sig = parts[parts.length - 1];
                var hint = 'fn';
                if (/^(Connect|Once)$/.test(sig) && parts.length > 1)
                    hint = 'on_' + snake(parts[parts.length - 2]).replace(/^on_/, '');
                else if (sig === 'Spawn' || sig === 'spawn' || sig === 'delay')
                    hint = 'run';
                else if (sig === 'CreateCommand' && i > 0)
                    hint = 'on_command';
                else if (sig === 'HookPacket')
                    hint = 'on_packet';
                else if (sig)
                    hint = 'on_' + snake(sig);
                c.hint = hint;
            }
            return this.expr(a, c).c;
        };
        Lua2Py.prototype.stringMethod = function (obj, m, args, ctx) {
            var _this = this;
            var A = function (i) { return (args[i] ? _this.expr(args[i], ctx).c : 'None'); };
            var atom = function (c) { return ({ c: c, p: P.atom }); };
            switch (m) {
                case 'upper':
                case 'lower': return atom("".concat(obj, ".").concat(m, "()"));
                case 'trim': return atom("".concat(obj, ".strip()"));
                case 'split': {
                    var sep = args.length && args[0].type !== 'NilLiteral' ? A(0) : '","';
                    if (sep === '""')
                        return atom("string.split(".concat(obj, ", \"\")"));
                    return atom("".concat(obj, ".split(").concat(sep).concat(args[1] ? ', ' + A(1) : '', ")"));
                }
                case 'startswith':
                case 'endswith': return atom("".concat(obj, ".").concat(m, "(").concat(A(0), ")"));
                case 'contains': return { c: "".concat(A(0), " in ").concat(obj), p: P.cmp };
                case 'len': return atom("len(".concat(obj, ")"));
                case 'rep': return { c: "".concat(obj, " * ").concat(args[0] ? this.operand(args[0], P.mul + 1, ctx) : '1'), p: P.mul };
                case 'sub': {
                    var from = args[0] ? (args[0].type === 'NumericLiteral' && args[0].value < 0 ? String(args[0].value) : this.plus(args[0], -1)) : '';
                    var to = args[1] ? (args[1].type === 'UnaryExpression' && args[1].operator === '-' ? (args[1].argument.raw === '1' ? '' : this.expr(args[1]).c + ' + 1')
                        : args[1].type === 'NumericLiteral' && args[1].value === -1 ? '' : this.expr(args[1], ctx).c) : '';
                    return atom("".concat(obj, "[").concat(from === '0' ? '' : from, ":").concat(to, "]"));
                }
                case 'format': return { c: "".concat(obj, " % (").concat(args.map(function (a) { return _this.expr(a, ctx).c; }).join(', '), ")"), p: P.mul };
                default: return atom("string.".concat(m, "(").concat([obj].concat(args.map(function (a) { return _this.expr(a, ctx).c; })).join(', '), ")"));
            }
        };
        Lua2Py.prototype.table = function (n, ctx) {
            var _this = this;
            var f = n.fields;
            if (!f.length)
                return { c: ctx.bucket || (ctx.target && this.listLike.has(ctx.target)) ? '[]' : '{}', p: P.atom };
            if (f.every(function (x) { return x.type === 'TableValue'; }))
                return { c: '[' + f.map(function (x) { return _this.expr(x.value, __assign(__assign({}, ctx), { spread: true })).c; }).join(', ') + ']', p: P.atom };
            var i = 0;
            var items = f.map(function (x) {
                if (x.type === 'TableKeyString')
                    return "".concat(_this.strLit(x.key.name, ctx), ": ").concat(_this.expr(x.value, __assign(__assign({}, ctx), { hint: x.key.name, bucket: false, target: ctx.target && ctx.target + '.' + x.key.name })).c);
                if (x.type === 'TableKey')
                    return "".concat(_this.expr(x.key, ctx).c, ": ").concat(_this.expr(x.value, ctx).c);
                return "".concat(++i, ": ").concat(_this.expr(x.value, ctx).c);
            });
            return { c: '{' + items.join(', ') + '}', p: P.atom };
        };
        Lua2Py.prototype.funcExpr = function (fn, ctx) {
            var _a;
            if (this.isLambda(fn)) {
                var ps = this.params(fn, false);
                return { c: "lambda".concat(ps ? ' ' + ps : '', ": ").concat(this.expr(fn.body[0].arguments[0], ctx).c), p: P.lambda };
            }
            if (!this.pre)
                return { c: 'None  # (function could not be placed)', p: P.atom };
            var name = this.unique(ctx.hint ? snake(ctx.hint).replace(/^_+/, '') || 'fn' : 'fn');
            var savedLines = this.lines, savedLast = this.lastSrc, savedAfter = this.afterHeader;
            this.lines = [];
            this.afterHeader = true;
            var savedPre = this.pre;
            this.pre = null;
            this.def(name, fn, this.ind, false);
            this.pre = savedPre;
            var body = this.lines;
            this.lines = savedLines;
            this.lastSrc = savedLast;
            this.afterHeader = savedAfter;
            (_a = this.pre).push.apply(_a, __spreadArray(__spreadArray([], __read(body), false), [''], false));
            return { c: name, p: P.atom };
        };
        Lua2Py.prototype.iife = function (fn, args, ctx) {
            var _this = this;
            var body = fn.body;
            var ps = fn.parameters;
            var i = 0, guard = null;
            if (body[0] && body[0].type === 'IfStatement' && body[0].clauses.length === 1 && body[0].clauses[0].body.length === 1
                && body[0].clauses[0].body[0].type === 'ReturnStatement') {
                var c = body[0].clauses[0];
                var r = c.body[0].arguments;
                if (r.length === 1 && r[0].type === 'NilLiteral') {
                    guard = c.condition;
                    i = 1;
                }
            }
            var locals = [];
            while (body[i] && body[i].type === 'LocalStatement' && body[i].variables.length === 1 && body[i].init.length === 1)
                locals.push(body[i++]);
            var ret = body[i];
            var simple = ret && i === body.length - 1 && ret.type === 'ReturnStatement' && ret.arguments.length === 1 && !ps.some(function (p) { return p.type === 'VarargLiteral'; });
            if (simple) {
                var e = this.expr(ret.arguments[0], ctx).c;
                if (guard)
                    e = "None if ".concat(this.expr(guard, ctx).c, " else ").concat(e);
                for (var k = locals.length - 1; k >= 0; k--)
                    e = "(lambda ".concat(pyName(locals[k].variables[0].name), ": ").concat(e, ")(").concat(this.expr(locals[k].init[0], ctx).c, ")");
                if (!ps.length)
                    return { c: e.startsWith('(lambda') ? e : "(".concat(e, ")"), p: P.atom };
                return { c: "(lambda ".concat(ps.map(function (p) { return pyName(p.name); }).join(', '), ": ").concat(e, ")(").concat(args.map(function (a) { return _this.expr(a, ctx).c; }).join(', '), ")"), p: P.atom };
            }
            var name = this.funcExpr(fn, __assign(__assign({}, ctx), { hint: 'helper' })).c;
            return { c: "".concat(name, "(").concat(args.map(function (a) { return _this.expr(a, ctx).c; }).join(', '), ")"), p: P.atom };
        };
        return Lua2Py;
    }());
    function cleanBlocksLua(src, dropLocals) {
        var blocks = /^-- .*: made with ScratchCode blocks/.test(src);
        var marker = src.lastIndexOf('\n--[==[SCRATCHCODE');
        if (marker >= 0 && /^--\[==\[SCRATCHCODE\s*\{[\s\S]*\}\s*\]==\]\s*$/.test(src.slice(marker + 1))) {
            src = src.slice(0, marker + 1);
        }
        if (!blocks)
            return src;
        src = src.replace(/^-- .*: made with ScratchCode blocks.*\r?\n-- Edit the blocks there.*\r?\n(?:\r?\n)?/, '')
            .replace(/^-- variables: .*\r?\n/, '');
        if (dropLocals)
            src = src.replace(/^local [A-Za-z_][\w]*(, [A-Za-z_][\w]*)*\r?\n/, '');
        return src;
    }
    T.luaToPy = function (src, opts) { return new Lua2Py(cleanBlocksLua(src, true), opts).run(); };
    T.cleanBlocksLua = cleanBlocksLua;
    T.luaStrValue = luaStrValue;
    T.pyStr = pyStr;
    T.parseLua = function (src) { return luaparse.parse(src, { comments: true, locations: true, ranges: true, luaVersion: '5.1' }); };
})(typeof window !== 'undefined' ? window : globalThis);
