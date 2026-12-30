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
    var e_1, _a;
    var luaparse = root.luaparse || (typeof require === 'function' ? require('luaparse') : null);
    var T = root.CodeTranslate = root.CodeTranslate || {};
    var RESERVED = new Set(('and,break,do,else,elseif,end,false,for,function,goto,if,in,local,nil,not,or,repeat,return,then,true,until,while,'
        + '_,__inext,assert,bit,colors,colours,coroutine,debug,dofile,error,getfenv,getmetatable,ipairs,load,loadfile,loadstring,math,module,'
        + 'next,os,package,pairs,pcall,print,rawequal,rawget,rawset,require,select,setfenv,setmetatable,string,table,tonumber,tostring,type,'
        + 'unpack,xpcall,Services,Enum,game,script,wait,spawn,Vector3,Color3,hookfunction,hookmetamethod,getnamecallmethod').split(','));
    try {
        for (var _b = __values(T.luaReservedWords || []), _c = _b.next(); !_c.done; _c = _b.next()) {
            var name_1 = _c.value;
            RESERVED.add(name_1);
        }
    }
    catch (e_1_1) { e_1 = { error: e_1_1 }; }
    finally {
        try {
            if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
        }
        finally { if (e_1) throw e_1.error; }
    }
    var ME = { OnDamage: 1, OnDeath: 1, OnRespawn: 1, OnJump: 1, OnAttack: 1 };
    var STAT = ['GetHealth', 'GetMaxHealth', 'GetHunger', 'GetArmor', 'GetXP', 'GetFallDistance'];
    var AM_I = ['IsOnGround', 'IsInAir', 'IsInWater', 'IsInLava', 'IsFlying', 'CritPossible'];
    var TOGGLES = ['SetFly', 'Sneak', 'Sprint', 'SetNoFall', 'SetAutoSprint', 'SetCriticals'];
    var PROPS = { Name: 'Name', Health: 'Health', Distance: 'Distance', TypeName: 'TypeName', ArmorValue: 'ArmorValue' };
    var CMP = { '==': 'EQ', '~=': 'NEQ', '<': 'LT', '<=': 'LTE', '>': 'GT', '>=': 'GTE' };
    var ARITH = { '+': 'ADD', '-': 'MINUS', '*': 'MULTIPLY', '/': 'DIVIDE', '^': 'POWER' };
    var OUT = {
        math_number: 'Number', text: 'String', logic_boolean: 'Boolean', logic_compare: 'Boolean', logic_operation: 'Boolean', logic_negate: 'Boolean',
        math_arithmetic: 'Number', math_single: 'Number', math_round: 'Number', math_modulo: 'Number', math_random_int: 'Number', math_random_float: 'Number',
        text_join: 'String', lists_create_with: 'Array', lists_length: 'Number',
        lc_command_words: 'Array', lc_chat_message: 'String', lc_event_player: 'Entity', lc_my_stat: 'Number', lc_my_pos: 'Number', lc_am_i: 'Boolean',
        lc_key_down: 'Boolean', lc_holding: 'Boolean', lc_held_name: 'String', lc_nearest: 'Entity', lc_looked_at: 'Entity', lc_players: 'Array',
        lc_exists: 'Boolean', lc_time: 'Number',
    };
    var fits = function (check, out) { return !check || !out || [].concat(check).includes(out); };
    var norm = function (s) { return s.replace(/\s+/g, ' ').replace(/\( /g, '(').replace(/ \)/g, ')').trim(); };
    var Lua2Blocks = (function () {
        function Lua2Blocks(src) {
            var e_2, _a, e_3, _b;
            this.src = src;
            this.ast = luaparse.parse(src, { comments: true, scope: true, locations: true, ranges: true, luaVersion: '5.1' });
            this.comments = (this.ast.comments || []).slice().sort(function (a, b) { return a.range[0] - b.range[0]; });
            this.ci = 0;
            this.vars = new Map();
            this.procs = new Map();
            this.raw = 0;
            this.real = 0;
            var B = T.BLOCKS;
            this.keys = B ? new Set(B.KEYS.map(function (k) { return k[1]; })) : null;
            this.colors = B ? B.COLORS : [];
            this.api = (B && B.apiIndex) || {};
            this.assigned = new Set();
            this.top = new Set(this.ast.body);
            this.globals = new Set(this.ast.globals.map(function (v) { return v.name; }));
            this.scoped = new Set();
            var names = new Set();
            try {
                for (var _c = __values(this.ast.body), _d = _c.next(); !_d.done; _d = _c.next()) {
                    var st = _d.value;
                    if (st.type !== 'LocalStatement')
                        continue;
                    try {
                        for (var _e = (e_3 = void 0, __values(st.variables)), _f = _e.next(); !_f.done; _f = _e.next()) {
                            var v = _f.value;
                            if (names.has(v.name))
                                this.scoped.add(v.name);
                            names.add(v.name);
                        }
                    }
                    catch (e_3_1) { e_3 = { error: e_3_1 }; }
                    finally {
                        try {
                            if (_f && !_f.done && (_b = _e.return)) _b.call(_e);
                        }
                        finally { if (e_3) throw e_3.error; }
                    }
                }
            }
            catch (e_2_1) { e_2 = { error: e_2_1 }; }
            finally {
                try {
                    if (_d && !_d.done && (_a = _c.return)) _a.call(_c);
                }
                finally { if (e_2) throw e_2.error; }
            }
            this.caseOwner = new Map();
            this.collectAssigned(this.ast.body);
            this.aliases = this.findAliases(this.ast.body);
            this.ctx = [];
        }
        Lua2Blocks.prototype.text = function (n) { return this.src.slice(n.range[0], n.range[1]); };
        Lua2Blocks.prototype.path = function (n) {
            if (!n)
                return null;
            if (n.type === 'Identifier')
                return n.name;
            if (n.type === 'MemberExpression') {
                var b = this.path(n.base);
                return b ? b + (n.indexer === ':' ? ':' : '.') + n.identifier.name : null;
            }
            return null;
        };
        Lua2Blocks.prototype.dot = function (n) { var p = this.path(n); return p ? p.replace(/:/g, '.') : null; };
        Lua2Blocks.prototype.args = function (n) { return n.arguments ? (Array.isArray(n.arguments) ? n.arguments : [n.arguments]) : n.argument ? [n.argument] : []; };
        Lua2Blocks.prototype.isCall = function (n) { return n && (n.type === 'CallExpression' || n.type === 'StringCallExpression' || n.type === 'TableCallExpression'); };
        Lua2Blocks.prototype.collectAssigned = function (body) {
            var _this = this;
            var binding = function (v) { if (_this.globals.has(v.name))
                _this.scoped.add(v.name); };
            var walk = function (n) {
                var e_4, _a;
                if (!n || typeof n !== 'object')
                    return;
                if (Array.isArray(n)) {
                    n.forEach(walk);
                    return;
                }
                if (n.type === 'LocalStatement' || n.type === 'ForGenericStatement')
                    n.variables.forEach(binding);
                if (n.type === 'ForNumericStatement')
                    binding(n.variable);
                if (n.type === 'FunctionDeclaration')
                    n.parameters.forEach(binding);
                if (n.type === 'LocalStatement' || n.type === 'AssignmentStatement')
                    n.variables.forEach(function (v) { return v.type === 'Identifier' && _this.assigned.add(v.name); });
                if (n.type === 'ForNumericStatement')
                    _this.assigned.add(n.variable.name);
                if (n.type === 'ForGenericStatement')
                    n.variables.forEach(function (v) { return _this.assigned.add(v.name); });
                if (n.type === 'FunctionDeclaration')
                    n.parameters.forEach(function (v) { return v.type === 'Identifier' && _this.assigned.add(v.name); });
                try {
                    for (var _b = __values(Object.keys(n)), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var k = _c.value;
                        if (k !== 'loc' && k !== 'range' && n[k] && typeof n[k] === 'object')
                            walk(n[k]);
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
            walk(body);
        };
        Lua2Blocks.prototype.findAliases = function (body) {
            var e_5, _a, e_6, _b;
            var out = new Map();
            try {
                for (var body_1 = __values(body), body_1_1 = body_1.next(); !body_1_1.done; body_1_1 = body_1.next()) {
                    var st = body_1_1.value;
                    if (st.type === 'LocalStatement' && st.variables.length === 1 && st.init.length === 1) {
                        var p = this.path(st.init[0]);
                        if (p && /^Services\.\w+$/.test(p))
                            out.set(st.variables[0].name, p);
                    }
                }
            }
            catch (e_5_1) { e_5 = { error: e_5_1 }; }
            finally {
                try {
                    if (body_1_1 && !body_1_1.done && (_a = body_1.return)) _a.call(body_1);
                }
                finally { if (e_5) throw e_5.error; }
            }
            var sets = new Map();
            var walk = function (n) {
                var e_7, _a;
                if (!n || typeof n !== 'object')
                    return;
                if (Array.isArray(n)) {
                    n.forEach(walk);
                    return;
                }
                if (n.type === 'LocalStatement' || n.type === 'AssignmentStatement') {
                    n.variables.forEach(function (v) { return v.type === 'Identifier' && sets.set(v.name, (sets.get(v.name) || 0) + 1); });
                }
                if (n.type === 'FunctionDeclaration')
                    n.parameters.forEach(function (v) { return v.type === 'Identifier' && sets.set(v.name, (sets.get(v.name) || 0) + 2); });
                if (n.type === 'ForNumericStatement')
                    sets.set(n.variable.name, 2);
                if (n.type === 'ForGenericStatement')
                    n.variables.forEach(function (v) { return sets.set(v.name, 2); });
                try {
                    for (var _b = __values(Object.keys(n)), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var k = _c.value;
                        if (k !== 'loc' && k !== 'range' && n[k] && typeof n[k] === 'object')
                            walk(n[k]);
                    }
                }
                catch (e_7_1) { e_7 = { error: e_7_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_7) throw e_7.error; }
                }
            };
            walk(body);
            try {
                for (var _c = __values(__spreadArray([], __read(out.keys()), false)), _d = _c.next(); !_d.done; _d = _c.next()) {
                    var name_2 = _d.value;
                    if (sets.get(name_2) !== 1)
                        out.delete(name_2);
                }
            }
            catch (e_6_1) { e_6 = { error: e_6_1 }; }
            finally {
                try {
                    if (_d && !_d.done && (_b = _c.return)) _b.call(_c);
                }
                finally { if (e_6) throw e_6.error; }
            }
            return out;
        };
        Lua2Blocks.prototype.apiPath = function (n) {
            var p = this.dot(n);
            if (!p)
                return null;
            var i = p.indexOf('.');
            if (i > 0 && this.aliases.has(p.slice(0, i)))
                return this.aliases.get(p.slice(0, i)) + p.slice(i);
            return p;
        };
        Lua2Blocks.prototype.apiInfo = function (c) {
            var p = this.apiPath(c.base);
            var info = p && this.api[p];
            return info && info.kind !== 'event' ? info : null;
        };
        Lua2Blocks.prototype.svcBlock = function (info, c) {
            var a = this.args(c);
            var rest = info.params.length && info.params[info.params.length - 1].rest;
            if (a.length > info.params.length && !rest)
                return null;
            var inputs = {};
            for (var i = 0; i < info.params.length; i++) {
                var p = info.params[i];
                if (p.rest) {
                    if (a.length > i) {
                        if (a.length - i > 1)
                            return null;
                        inputs[p.name] = { block: this.expr(a[i]) };
                    }
                    break;
                }
                if (a[i])
                    inputs[p.name] = { block: this.expr(a[i]) };
                else if (!p.optional)
                    return null;
            }
            return this.B(info.type, null, inputs);
        };
        Lua2Blocks.prototype.isVar = function (name) {
            if (!this.assigned.has(name) || this.scoped.has(name) || RESERVED.has(name) || this.procs.has(name))
                return false;
            var low = name.toLowerCase();
            if (!this.caseOwner.has(low))
                this.caseOwner.set(low, name);
            return this.caseOwner.get(low) === name;
        };
        Lua2Blocks.prototype.varField = function (name) {
            if (!this.vars.has(name))
                this.vars.set(name, 'v' + (this.vars.size + 1) + '_' + name.replace(/[^A-Za-z0-9_]/g, ''));
            return { id: this.vars.get(name) };
        };
        Lua2Blocks.prototype.B = function (type, fields, inputs, extraState) {
            var b = { type: type };
            if (fields && Object.keys(fields).length)
                b.fields = fields;
            if (inputs && Object.keys(inputs).length)
                b.inputs = inputs;
            if (extraState)
                b.extraState = extraState;
            if (!/^lc_lua/.test(type))
                this.real++;
            return b;
        };
        Lua2Blocks.prototype.in = function (block) { return block ? { block: block } : undefined; };
        Lua2Blocks.prototype.chain = function (blocks) {
            var list = blocks.filter(Boolean);
            for (var i = list.length - 2; i >= 0; i--) {
                var last = list[i];
                while (last.next)
                    last = last.next.block;
                last.next = { block: list[i + 1] };
            }
            return list[0] || null;
        };
        Lua2Blocks.prototype.rawLines = function (text) {
            var lines = text.replace(/\r/g, '').split('\n');
            var indent = Math.min.apply(Math, __spreadArray([], __read(lines.filter(function (l) { return l.trim(); }).map(function (l) { return l.match(/^\s*/)[0].length; })), false));
            this.raw++;
            return lines.filter(function (l) { return l.trim(); }).map(function (l) { return ({ type: 'lc_lua', fields: { CODE: l.slice(Number.isFinite(indent) ? indent : 0).replace(/\t/g, '  ') } }); });
        };
        Lua2Blocks.prototype.rawStmt = function (n) {
            var start = this.src.lastIndexOf('\n', n.range[0] - 1) + 1;
            var firstIndent = this.src.slice(start, n.range[0]);
            var pad = /^\s*$/.test(firstIndent) ? firstIndent : '';
            var text = pad + this.src.slice(n.range[0], n.range[1]);
            while (this.ci < this.comments.length && this.comments[this.ci].range[0] < n.range[1])
                this.ci++;
            var trail = this.comments[this.ci];
            var extra = '';
            if (trail && trail.loc.start.line === n.loc.end.line) {
                extra = ' ' + trail.raw;
                this.ci++;
            }
            var blocks = this.rawLines(text + extra);
            return this.chain(blocks);
        };
        Lua2Blocks.prototype.rawExpr = function (n) {
            var e_8, _a;
            var s = this.src.slice(n.range[0], n.range[1]);
            try {
                for (var _b = __values(this.comments), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var c = _c.value;
                    if (c.range[0] >= n.range[0] && c.range[1] <= n.range[1])
                        s = s.replace(c.raw, ' ');
                }
            }
            catch (e_8_1) { e_8 = { error: e_8_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_8) throw e_8.error; }
            }
            s = s.replace(/\s*\n\s*/g, ' ');
            this.raw++;
            return { type: 'lc_lua_expr', fields: { CODE: s } };
        };
        Lua2Blocks.prototype.num = function (v) { return this.B('math_number', { NUM: v }); };
        Lua2Blocks.prototype.textB = function (v) { return this.B('text', { TEXT: v }); };
        Lua2Blocks.prototype.comments_ = function (beforePos) {
            var out = [];
            while (this.ci < this.comments.length && this.comments[this.ci].range[0] < beforePos) {
                var c = this.comments[this.ci++];
                if (/^--\[==\[SCRATCHCODE/.test(c.raw))
                    continue;
                out.push.apply(out, __spreadArray([], __read(this.rawLines(c.raw)), false));
                this.raw--;
            }
            return out;
        };
        Lua2Blocks.prototype.references = function (n, names) {
            var _this = this;
            if (!n || typeof n !== 'object')
                return false;
            if (n.type === 'Identifier')
                return names.has(n.name);
            if (n.type === 'MemberExpression')
                return this.references(n.base, names);
            if (n.type === 'TableKeyString')
                return this.references(n.value, names);
            return Object.keys(n).some(function (k) { return k !== 'loc' && k !== 'range' && _this.references(n[k], names); });
        };
        Lua2Blocks.prototype.run = function () {
            var e_9, _a, e_10, _b;
            var _this = this;
            var rawLocals = new Set();
            try {
                for (var _c = __values(this.ast.body), _d = _c.next(); !_d.done; _d = _c.next()) {
                    var st = _d.value;
                    if (st.type === 'LocalStatement' && (st.variables.some(function (v) { return !_this.isVar(v.name); })
                        || (st.variables.length === 1 && st.init[0] && st.init[0].type === 'FunctionDeclaration'))) {
                        st.variables.forEach(function (v) { return rawLocals.add(v.name); });
                    }
                    if (st.type !== 'FunctionDeclaration' || !st.identifier || st.identifier.type !== 'Identifier')
                        continue;
                    var name_3 = st.identifier.name;
                    if (RESERVED.has(name_3) || !st.parameters.every(function (p) { return p.type === 'Identifier' && _this.isVar(p.name); })
                        || (rawLocals.size && this.references(st.body, rawLocals))) {
                        if (st.isLocal)
                            rawLocals.add(name_3);
                        continue;
                    }
                    var last = st.body[st.body.length - 1];
                    this.procs.set(name_3, { params: st.parameters.map(function (p) { return p.name; }), returns: !!(last && last.type === 'ReturnStatement' && last.arguments.length === 1) });
                }
            }
            catch (e_9_1) { e_9 = { error: e_9_1 }; }
            finally {
                try {
                    if (_d && !_d.done && (_a = _c.return)) _a.call(_c);
                }
                finally { if (e_9) throw e_9.error; }
            }
            var tops = [];
            var loose = [];
            var flush = function () { if (loose.length) {
                tops.push(_this.chain(loose));
                loose = [];
            } };
            try {
                for (var _e = __values(this.ast.body), _f = _e.next(); !_f.done; _f = _e.next()) {
                    var st = _f.value;
                    var cm = this.comments_(st.range[0]);
                    if (st.type === 'LocalStatement' && (!st.init.length || st.variables.length > 1)
                        && st.variables.every(function (v) { return _this.isVar(v.name); })) {
                        st.variables.forEach(function (v) { return _this.varField(v.name); });
                        loose.push.apply(loose, __spreadArray([], __read(cm), false));
                        if (st.init.length)
                            loose.push(this.rawStmt(__assign(__assign({}, st), { range: [st.variables[0].range[0], st.range[1]] })));
                        continue;
                    }
                    var hat = this.hat(st) || this.procDef(st);
                    if (hat) {
                        loose.push.apply(loose, __spreadArray([], __read(cm), false));
                        flush();
                        tops.push(hat);
                        continue;
                    }
                    loose.push.apply(loose, __spreadArray(__spreadArray([], __read(cm), false), __read([].concat(this.stmt(st, false))), false));
                }
            }
            catch (e_10_1) { e_10 = { error: e_10_1 }; }
            finally {
                try {
                    if (_f && !_f.done && (_b = _e.return)) _b.call(_e);
                }
                finally { if (e_10) throw e_10.error; }
            }
            loose.push.apply(loose, __spreadArray([], __read(this.comments_(Infinity)), false));
            flush();
            var y = 30;
            var blocks = tops.filter(Boolean).map(function (b) {
                b.x = 30;
                b.y = y;
                y += 60 + 34 * _this.count(b);
                return b;
            });
            var state = { blocks: { languageVersion: 0, blocks: blocks } };
            if (this.vars.size)
                state.variables = __spreadArray([], __read(this.vars), false).map(function (_a) {
                    var _b = __read(_a, 2), name = _b[0], id = _b[1];
                    return ({ name: name, id: id });
                });
            return { state: state, raw: this.raw, real: this.real };
        };
        Lua2Blocks.prototype.count = function (b) {
            var e_11, _a;
            var n = 1;
            if (b.inputs)
                try {
                    for (var _b = __values(Object.values(b.inputs)), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var v = _c.value;
                        if (v.block)
                            n += this.count(v.block) - (v.block.inputs || v.block.next ? 0 : 1);
                    }
                }
                catch (e_11_1) { e_11 = { error: e_11_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_11) throw e_11.error; }
                }
            if (b.next)
                n += this.count(b.next.block);
            return n;
        };
        Lua2Blocks.prototype.body = function (stmts, endPos) {
            var _this = this;
            var out = [];
            stmts.forEach(function (st, i) {
                out.push.apply(out, __spreadArray([], __read(_this.comments_(st.range[0])), false));
                out.push.apply(out, __spreadArray([], __read([].concat(_this.stmt(st, i === stmts.length - 1))), false));
            });
            out.push.apply(out, __spreadArray([], __read(this.comments_(endPos)), false));
            return this.chain(out);
        };
        Lua2Blocks.prototype.fnArg = function (call, i) { var a = this.args(call)[i]; return a && a.type === 'FunctionDeclaration' ? a : null; };
        Lua2Blocks.prototype.paramsFix = function (fn, want) {
            var got = fn.parameters.map(function (p) { return (p.type === 'Identifier' ? p.name : '...'); });
            var extra = new Set(want.filter(function (w) { return !got.includes(w); }));
            if (extra.size && this.references(fn.body, extra))
                return null;
            var pairs = got.map(function (g, i) { return [g, want[i]]; }).filter(function (_a) {
                var _b = __read(_a, 2), g = _b[0], w = _b[1];
                return w && g !== w;
            });
            if (got.length > want.length || got.includes('...'))
                return null;
            return pairs.length ? this.rawLines("local ".concat(pairs.map(function (p) { return p[0]; }).join(', '), " = ").concat(pairs.map(function (p) { return p[1]; }).join(', '))) : [];
        };
        Lua2Blocks.prototype.hatBody = function (fn, want, skip) {
            if (skip === void 0) { skip = 0; }
            var fix = this.paramsFix(fn, want);
            if (fix === null)
                return undefined;
            this.ctx.push(want);
            var body = this.body(fn.body.slice(skip), fn.range[1]);
            this.ctx.pop();
            return this.chain(__spreadArray(__spreadArray([], __read(fix), false), [body], false));
        };
        Lua2Blocks.prototype.hat = function (st) {
            var e_12, _a;
            var _this = this;
            if (st.type !== 'CallStatement')
                return null;
            var call = st.expression;
            var p = this.dot(call.base);
            var a = this.args(call);
            var fn0 = this.fnArg(call, 0);
            var done = function (type, fields, inputs, body) { return (body === undefined ? null : _this.B(type, fields, Object.assign({}, inputs, body ? { DO: { block: body } } : {}))); };
            if (p === 'Services.RunService.Spawn' && fn0 && a.length === 1) {
                var b = fn0.body;
                if (b.length === 1 && b[0].type === 'WhileStatement' && b[0].condition.type === 'BooleanLiteral' && b[0].condition.value
                    && b[0].body[0] && b[0].body[0].type === 'CallStatement' && this.dot(b[0].body[0].expression.base) === 'wait' && this.args(b[0].body[0].expression).length === 1) {
                    var secs = this.expr(this.args(b[0].body[0].expression)[0], 'Number');
                    var inner = this.body(b[0].body.slice(1), b[0].range[1]);
                    return this.B('lc_every', null, __assign({ SECONDS: { block: secs } }, (inner ? { DO: { block: inner } } : {})));
                }
                return done('lc_on_start', null, null, this.hatBody(fn0, []));
            }
            if (p === 'Services.RunService.Heartbeat.Connect' && fn0 && a.length === 1) {
                var b = fn0.body;
                var guard = b[0] && b[0].type === 'IfStatement' && norm(this.text(b[0])) === 'if not Services.PlayerService.InGame() then return end' ? 1 : 0;
                if (guard && !fn0.parameters.length)
                    return done('lc_on_tick', null, null, this.hatBody(fn0, [], guard));
            }
            if (p === 'Services.BindService.CreateBind' && a.length === 1 && a[0].type === 'TableConstructorExpression') {
                var f_1 = {};
                try {
                    for (var _b = __values(a[0].fields), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var x = _c.value;
                        if (x.type !== 'TableKeyString')
                            return null;
                        f_1[x.key.name] = x.value;
                    }
                }
                catch (e_12_1) { e_12 = { error: e_12_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_12) throw e_12.error; }
                }
                var keys = Object.keys(f_1).sort().join(',');
                var key = f_1.bind && this.dot(f_1.bind);
                var mode = f_1.bindtype ? this.dot(f_1.bindtype) : 'Enum.BindType.Press';
                if (!key || !/^Enum\.KeyCode\.\w+$/.test(key) || !/^Enum\.BindType\.(Press|Hold|Toggle)$/.test(mode || ''))
                    return null;
                var k = key.split('.').pop(), m = mode.split('.').pop();
                if (this.keys && !this.keys.has(k))
                    return null;
                var field = m === 'Press' ? 'bindstart' : 'whileactive';
                var want = ['bind', 'bindtype', field].filter(function (x) { return f_1[x]; }).sort().join(',');
                if (keys !== want || !f_1[field] || f_1[field].type !== 'FunctionDeclaration')
                    return null;
                return done('lc_on_key', { KEY: k, MODE: m }, null, this.hatBody(f_1[field], []));
            }
            if (p === 'Services.ChatService.CreateCommand' && a.length === 2 && a[0].type === 'StringLiteral' && a[1].type === 'FunctionDeclaration') {
                return done('lc_on_command', { NAME: T.luaStrValue(a[0].raw) }, null, this.hatBody(a[1], ['args', 'raw']));
            }
            if (p === 'Services.ChatService.MessageReceived.Connect' && fn0)
                return done('lc_on_chat', null, null, this.hatBody(fn0, ['message', 'sender']));
            var pm = p && p.match(/^Services\.Players\.(PlayerAdded|PlayerRemoving)\.Connect$/);
            if (pm && fn0)
                return done('lc_on_player', { WHAT: pm[1] }, null, this.hatBody(fn0, ['player']));
            var me = p && p.match(/^Services\.PlayerService\.(On\w+)\.Connect$/);
            if (me && ME[me[1]] && fn0)
                return done('lc_on_me', { WHAT: me[1] }, null, this.hatBody(fn0, ['thing', 'event']));
            var ev = this.apiPath(call.base);
            var info = ev && /\.Connect$/.test(ev) && this.api[ev.replace(/\.Connect$/, '')];
            if (info && info.kind === 'event' && fn0 && a.length === 1)
                return done(info.type, null, null, this.hatBody(fn0, info.params));
            return null;
        };
        Lua2Blocks.prototype.procDef = function (st) {
            var _this = this;
            if (st.type !== 'FunctionDeclaration' || !st.identifier || st.identifier.type !== 'Identifier')
                return null;
            var info = this.procs.get(st.identifier.name);
            if (!info)
                return null;
            var params = info.params.map(function (name) { return ({ name: name, id: _this.varField(name).id }); });
            var stmts = info.returns ? st.body.slice(0, -1) : st.body;
            this.ctx.push(info.params);
            var body = this.body(stmts, info.returns ? st.body[st.body.length - 1].range[0] : st.range[1]);
            var ret = info.returns ? this.expr(st.body[st.body.length - 1].arguments[0]) : null;
            this.ctx.pop();
            var inputs = {};
            if (body)
                inputs.STACK = { block: body };
            if (ret)
                inputs.RETURN = { block: ret };
            return this.B(info.returns ? 'procedures_defreturn' : 'procedures_defnoreturn', { NAME: st.identifier.name }, inputs, { params: params });
        };
        Lua2Blocks.prototype.stmt = function (st, isLast) {
            try {
                var r = this.stmtInner(st, isLast);
                if (r)
                    return r;
            }
            catch (e) { }
            return this.rawStmt(st);
        };
        Lua2Blocks.prototype.stmtInner = function (st, isLast) {
            var _this = this;
            switch (st.type) {
                case 'LocalStatement':
                case 'AssignmentStatement': {
                    if (st.variables.length !== 1 || st.init.length > 1)
                        return null;
                    var t = st.variables[0], v = st.init[0];
                    if (st.type === 'LocalStatement' && !this.top.has(st))
                        return null;
                    if (t.type === 'Identifier' && this.isVar(t.name)) {
                        if (!v)
                            return this.B('variables_set', { VAR: this.varField(t.name) }, { VALUE: { block: this.B('logic_null') } });
                        if (v.type === 'BinaryExpression' && (v.operator === '+' || v.operator === '-') && v.left.type === 'Identifier' && v.left.name === t.name) {
                            var d = v.operator === '+' ? this.expr(v.right, 'Number') : this.B('math_single', { OP: 'NEG' }, { NUM: { block: this.expr(v.right, 'Number') } });
                            return this.B('math_change', { VAR: this.varField(t.name) }, { DELTA: { block: d } });
                        }
                        if (v.type === 'BinaryExpression' && v.operator === '..' && v.left.type === 'Identifier' && v.left.name === t.name) {
                            return this.B('text_append', { VAR: this.varField(t.name) }, { TEXT: { block: this.expr(v.right) } });
                        }
                        if (v.type === 'FunctionDeclaration')
                            return null;
                        return this.B('variables_set', { VAR: this.varField(t.name) }, { VALUE: { block: this.expr(v) } });
                    }
                    if (t.type === 'IndexExpression' && v && st.type === 'AssignmentStatement') {
                        if (t.index.type === 'StringLiteral')
                            return null;
                        return this.B('lists_setIndex', { MODE: 'SET', WHERE: 'FROM_START' }, { LIST: { block: this.expr(t.base, 'Array') }, AT: { block: this.expr(t.index, 'Number') }, TO: { block: this.expr(v) } });
                    }
                    return null;
                }
                case 'CallStatement': return this.callStmt(st.expression);
                case 'IfStatement': {
                    var elseIf_1 = 0, hasElse_1 = false;
                    var inputs_1 = {};
                    st.clauses.forEach(function (c, i) {
                        var end = st.clauses[i + 1] ? st.clauses[i + 1].range[0] : st.range[1];
                        if (c.type === 'ElseClause') {
                            hasElse_1 = true;
                            var b_1 = _this.body(c.body, end);
                            if (b_1)
                                inputs_1.ELSE = { block: b_1 };
                            return;
                        }
                        var k = c.type === 'IfClause' ? 0 : ++elseIf_1;
                        inputs_1['IF' + k] = { block: _this.expr(c.condition, 'Boolean') };
                        var b = _this.body(c.body, end);
                        if (b)
                            inputs_1['DO' + k] = { block: b };
                    });
                    return this.B('controls_if', null, inputs_1, elseIf_1 || hasElse_1 ? Object.assign({}, elseIf_1 ? { elseIfCount: elseIf_1 } : {}, hasElse_1 ? { hasElse: true } : {}) : undefined);
                }
                case 'WhileStatement': {
                    var forever = st.condition.type === 'BooleanLiteral' && st.condition.value;
                    var last = st.body[st.body.length - 1];
                    if (forever && isLast && last && last.type === 'CallStatement' && norm(this.text(last)) === 'wait()') {
                        var b_2 = this.body(st.body.slice(0, -1), last.range[0]);
                        return this.B('lc_forever', null, b_2 ? { DO: { block: b_2 } } : null);
                    }
                    var b = this.body(st.body, st.range[1]);
                    return this.B('controls_whileUntil', { MODE: 'WHILE' }, Object.assign({ BOOL: { block: this.expr(st.condition, 'Boolean') } }, b ? { DO: { block: b } } : {}));
                }
                case 'ForNumericStatement': {
                    if (!this.isVar(st.variable.name))
                        return null;
                    var from = Number(this.text(st.start)), to = Number(this.text(st.end));
                    var by = st.step ? Number(this.text(st.step)) : 1;
                    var signed = !Number.isFinite(from + to + by) || by === 0 || (to - from) * by < 0;
                    var b = this.body(st.body, st.range[1]);
                    return this.B(signed ? 'lc_numeric_for' : 'controls_for', { VAR: this.varField(st.variable.name) }, Object.assign({
                        FROM: { block: this.expr(st.start, 'Number') }, TO: { block: this.expr(st.end, 'Number') }, BY: { block: st.step ? this.expr(st.step, 'Number') : this.num(1) },
                    }, b ? { DO: { block: b } } : {}));
                }
                case 'ForGenericStatement': {
                    var it = st.iterators[0];
                    if (st.iterators.length !== 1 || !this.isCall(it) || this.dot(it.base) !== 'ipairs' || st.variables.length !== 2 || st.variables[0].name !== '_')
                        return null;
                    var v = st.variables[1].name;
                    if (!this.isVar(v))
                        return null;
                    var b = this.body(st.body, st.range[1]);
                    return this.B('controls_forEach', { VAR: this.varField(v) }, Object.assign({ LIST: { block: this.expr(this.args(it)[0], 'Array') } }, b ? { DO: { block: b } } : {}));
                }
                case 'BreakStatement': return this.B('controls_flow_statements', { FLOW: 'BREAK' });
                case 'DoStatement': {
                    var b = st.body;
                    if (b.length === 2 && b[0].type === 'LocalStatement' && b[0].variables.length === 1 && b[0].init.length === 1 && b[1].type === 'IfStatement'
                        && b[1].clauses.length === 1 && b[1].clauses[0].body.length === 1 && b[1].clauses[0].body[0].type === 'CallStatement'
                        && norm(this.text(b[1].clauses[0].condition)) === b[0].variables[0].name) {
                        var call = b[1].clauses[0].body[0].expression;
                        var args = this.args(call);
                        if (args[0] && args[0].type === 'Identifier' && args[0].name === b[0].variables[0].name) {
                            var fake = Object.assign({}, call, { arguments: [b[0].init[0]].concat(args.slice(1)) });
                            delete fake.argument;
                            return this.callStmt(fake);
                        }
                    }
                    return null;
                }
                default: return null;
            }
        };
        Lua2Blocks.prototype.callStmt = function (c) {
            var _this = this;
            var p = this.dot(c.base);
            var a = this.args(c);
            var S = function (type, fields, inputs) { return _this.B(type, fields, inputs); };
            var E = function (i) { return _this.expr(_this.unTostring(a[i])); };
            var one = function (type, name, check) {
                var _a;
                return (a.length === 1 ? S(type, null, (_a = {}, _a[name] = { block: _this.expr(_this.unTostring(a[0]), check) }, _a)) : null);
            };
            switch (p) {
                case 'print': return a.length === 1 ? S('lc_print', null, { TEXT: { block: this.expr(a[0]) } }) : null;
                case 'Services.ChatService.Show': return one('lc_show', 'TEXT');
                case 'Services.ChatService.Send': {
                    if (a.length !== 1)
                        return null;
                    var t = norm(this.text(a[0]));
                    var m = t.match(/^"\/" \.\. tostring\((.*)\):gsub\("\^\/", ""\)$/);
                    if (m && a[0].right) {
                        var inner = a[0].right.base && a[0].right.base.base;
                        if (inner)
                            return S('lc_command', null, { CMD: { block: this.expr(this.unTostring(inner)) } });
                    }
                    if (a[0].type === 'StringLiteral' && T.luaStrValue(a[0].raw).startsWith('/'))
                        return S('lc_command', null, { CMD: { block: this.textB(T.luaStrValue(a[0].raw).slice(1)) } });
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
                    if (a.length !== 1 || a[0].type !== 'StringLiteral')
                        return null;
                    var b = T.luaStrValue(a[0].raw);
                    return ['Left', 'Right', 'Middle'].includes(b) ? S('lc_click', { BUTTON: b }) : null;
                }
                case 'Services.EntityService.Attack': return one('lc_attack', 'TARGET', 'Entity');
                case 'Services.CameraService.SilentLookAt': return a.length === 1 ? S('lc_look', { HOW: 'silent' }, { TARGET: { block: E(0) } }) : null;
                case 'Services.CameraService.LookAt': return a.length >= 1 ? S('lc_look', { HOW: 'camera' }, { TARGET: { block: E(0) } }) : null;
                case 'Services.RenderService.Highlight': {
                    if (a.length !== 2)
                        return null;
                    var col = this.colors.find(function (_a) {
                        var _b = __read(_a, 2), code = _b[1];
                        return norm(code) === norm(_this.text(a[1]));
                    });
                    if (!col && this.colors.length)
                        return null;
                    return S('lc_highlight', { COLOR: col ? col[1] : this.text(a[1]) }, { TARGET: { block: this.expr(a[0], 'Entity') } });
                }
                case 'table.insert':
                    if (a.length === 2)
                        return this.B('lists_setIndex', { MODE: 'INSERT', WHERE: 'LAST' }, { LIST: { block: this.expr(a[0], 'Array') }, TO: { block: this.expr(a[1]) } });
                    return null;
            }
            var tm = p && p.match(/^Services\.PlayerService\.(\w+)$/);
            if (tm && TOGGLES.includes(tm[1]) && a.length === 1 && a[0].type === 'BooleanLiteral')
                return S('lc_toggle', { WHAT: tm[1], ON: String(a[0].value) });
            if (c.base.type === 'Identifier' && this.procs.has(c.base.name))
                return this.procCall(c, false);
            var info = this.apiInfo(c);
            if (info) {
                var b = this.svcBlock(info, c);
                if (b && info.kind === 'value')
                    return this.B('lc_call', null, { VALUE: { block: b } });
                return b;
            }
            return null;
        };
        Lua2Blocks.prototype.procCall = function (c, value) {
            var _this = this;
            var info = this.procs.get(c.base.name);
            var a = this.args(c);
            if (a.length > info.params.length)
                return null;
            var inputs = {};
            a.forEach(function (x, i) { inputs['ARG' + i] = { block: _this.expr(x) }; });
            return this.B(value ? 'procedures_callreturn' : 'procedures_callnoreturn', null, inputs, { name: c.base.name, params: info.params });
        };
        Lua2Blocks.prototype.unTostring = function (n) {
            if (n && n.type === 'CallExpression' && this.dot(n.base) === 'tostring' && n.arguments.length === 1)
                return n.arguments[0];
            return n;
        };
        Lua2Blocks.prototype.expr = function (n, check) {
            var before = this.real;
            try {
                var r = this.exprInner(n);
                if (r && fits(check, OUT[r.type]))
                    return r;
            }
            catch (e) { }
            this.real = before;
            return this.rawExpr(n);
        };
        Lua2Blocks.prototype.exprInner = function (n) {
            var _this = this;
            var E = function (x) { return _this.expr(x); };
            var t = norm(this.text(n));
            switch (n.type) {
                case 'NumericLiteral': return this.num(n.value);
                case 'StringLiteral': return this.textB(T.luaStrValue(n.raw));
                case 'BooleanLiteral': return this.B('logic_boolean', { BOOL: n.value ? 'TRUE' : 'FALSE' });
                case 'NilLiteral': return this.B('logic_null');
                case 'Identifier': {
                    var ctx = this.ctx[this.ctx.length - 1] || [];
                    if (n.name === 'player' && ctx.includes('player'))
                        return this.B('lc_event_player');
                    return this.isVar(n.name) ? this.B('variables_get', { VAR: this.varField(n.name) }) : null;
                }
                case 'UnaryExpression':
                    if (n.operator === 'not')
                        return this.B('logic_negate', null, { BOOL: { block: this.expr(n.argument, 'Boolean') } });
                    if (n.operator === '#')
                        return this.B('lists_length', null, { VALUE: { block: this.expr(n.argument, ['String', 'Array']) } });
                    if (n.argument.type === 'NumericLiteral')
                        return this.num(-n.argument.value);
                    return this.B('math_single', { OP: 'NEG' }, { NUM: { block: this.expr(n.argument, 'Number') } });
                case 'LogicalExpression': {
                    if (t === '(args or {})' || t === 'args or {}')
                        return this.B('lc_command_words');
                    if (n.operator === 'and' && n.left.type === 'Identifier' && n.right.type === 'MemberExpression') {
                        var r = norm(this.text(n.right));
                        var m = r.match(new RegExp('^' + n.left.name + '\\.(?:Position\\.)?(\\w+)$'));
                        if (m && (PROPS[m[1]] || /^[XYZ]$/.test(m[1])))
                            return this.B('lc_entity_prop', { PROP: m[1] }, { TARGET: { block: E(n.left) } });
                    }
                    if (n.operator === 'or' && n.right.type === 'NumericLiteral' && n.right.value === 0 && this.isCall(n.left)) {
                        var sm = (this.dot(n.left.base) || '').match(/^Services\.PlayerService\.(\w+)$/);
                        if (sm && STAT.includes(sm[1]))
                            return this.B('lc_my_stat', { WHAT: sm[1] });
                    }
                    return this.B('logic_operation', { OP: n.operator.toUpperCase() }, { A: { block: this.expr(n.left, 'Boolean') }, B: { block: this.expr(n.right, 'Boolean') } });
                }
                case 'BinaryExpression': {
                    if (n.operator === '~=' && n.right.type === 'NilLiteral')
                        return this.B('lc_exists', null, { THING: { block: E(n.left) } });
                    if (n.operator === '==' && n.right.type === 'BooleanLiteral' && n.right.value) {
                        var inner = this.amI(n.left);
                        if (inner)
                            return inner;
                    }
                    if (CMP[n.operator])
                        return this.B('logic_compare', { OP: CMP[n.operator] }, { A: { block: E(n.left) }, B: { block: E(n.right) } });
                    if (n.operator === '/' && norm(this.text(n.left)) === 'Services.RunService.GetTick()' && n.right.type === 'NumericLiteral' && n.right.value === 20)
                        return this.B('lc_time');
                    if (ARITH[n.operator])
                        return this.B('math_arithmetic', { OP: ARITH[n.operator] }, { A: { block: this.expr(n.left, 'Number') }, B: { block: this.expr(n.right, 'Number') } });
                    if (n.operator === '%')
                        return this.B('math_modulo', null, { DIVIDEND: { block: this.expr(n.left, 'Number') }, DIVISOR: { block: this.expr(n.right, 'Number') } });
                    if (n.operator === '..') {
                        var parts_1 = [];
                        var flat_1 = function (x) { if (x.type === 'BinaryExpression' && x.operator === '..') {
                            flat_1(x.left);
                            flat_1(x.right);
                        }
                        else
                            parts_1.push(x); };
                        flat_1(n);
                        var inputs_2 = {};
                        parts_1.forEach(function (p, i) { inputs_2['ADD' + i] = { block: E(_this.unTostring(p)) }; });
                        return this.B('text_join', null, inputs_2, { itemCount: parts_1.length });
                    }
                    return null;
                }
                case 'TableConstructorExpression':
                    if (n.fields.every(function (f) { return f.type === 'TableValue'; })) {
                        var inputs_3 = {};
                        n.fields.forEach(function (f, i) { inputs_3['ADD' + i] = { block: E(f.value) }; });
                        return this.B('lists_create_with', null, inputs_3, { itemCount: n.fields.length });
                    }
                    return null;
                case 'MemberExpression': {
                    if (n.indexer !== '.')
                        return null;
                    var pm = t.match(/^Services\.PlayerService\.GetPosition\(\)\.([XYZ])$/);
                    if (pm)
                        return this.B('lc_my_pos', { AXIS: pm[1] });
                    if (PROPS[n.identifier.name])
                        return this.B('lc_entity_prop', { PROP: n.identifier.name }, { TARGET: { block: E(n.base) } });
                    if (/^[XYZ]$/.test(n.identifier.name) && n.base.type === 'MemberExpression' && n.base.identifier.name === 'Position') {
                        return this.B('lc_entity_prop', { PROP: n.identifier.name }, { TARGET: { block: E(n.base.base) } });
                    }
                    return null;
                }
                case 'IndexExpression':
                    if (n.index.type === 'StringLiteral')
                        return null;
                    return this.B('lists_getIndex', { MODE: 'GET', WHERE: 'FROM_START' }, { VALUE: { block: this.expr(n.base, 'Array') }, AT: { block: this.expr(n.index, 'Number') } }, { isStatement: false });
                case 'CallExpression':
                case 'StringCallExpression':
                case 'TableCallExpression': return this.callExpr(n, t);
                default: return null;
            }
        };
        Lua2Blocks.prototype.amI = function (n) {
            var p = this.isCall(n) ? this.dot(n.base) : null;
            var m = p && p.match(/^Services\.PlayerService\.(\w+)$/);
            if (m && AM_I.includes(m[1]) && !this.args(n).length)
                return this.B('lc_am_i', { WHAT: m[1] });
            return null;
        };
        Lua2Blocks.prototype.callExpr = function (n, t) {
            var _this = this;
            var E = function (x) { return _this.expr(x); };
            var p = this.dot(n.base);
            var a = this.args(n);
            if (n.base.type === 'FunctionDeclaration')
                return this.iife(n, t);
            var sm = p && p.match(/^Services\.PlayerService\.(\w+)$/);
            if (sm && STAT.includes(sm[1]) && !a.length)
                return this.B('lc_my_stat', { WHAT: sm[1] });
            if (sm && AM_I.includes(sm[1]) && !a.length)
                return this.B('lc_am_i', { WHAT: sm[1] });
            if (p === 'Services.UserInputService.IsKeyDown' && a.length === 1) {
                var k = this.dot(a[0]);
                if (k && /^Enum\.KeyCode\.\w+$/.test(k) && (!this.keys || this.keys.has(k.split('.').pop())))
                    return this.B('lc_key_down', { KEY: k.split('.').pop() });
                return null;
            }
            if (p === 'Services.Players.GetNearestPlayer' && a.length === 1)
                return this.B('lc_nearest', { KIND: 'player' }, { RANGE: { block: this.expr(a[0], 'Number') } });
            if (p === 'Services.EntityService.GetTarget' && !a.length)
                return this.B('lc_looked_at');
            if (p === 'Services.Players.GetPlayers' && !a.length)
                return this.B('lc_players');
            if (p === 'math.random' && a.length === 2)
                return this.B('math_random_int', null, { FROM: { block: this.expr(a[0], 'Number') }, TO: { block: this.expr(a[1], 'Number') } });
            if (p === 'math.random' && !a.length)
                return this.B('math_random_float');
            if (p === 'math.floor' && a.length === 1)
                return this.B('math_round', { OP: 'ROUNDDOWN' }, { NUM: { block: this.expr(a[0], 'Number') } });
            if (p === 'math.ceil' && a.length === 1)
                return this.B('math_round', { OP: 'ROUNDUP' }, { NUM: { block: this.expr(a[0], 'Number') } });
            if (p === 'math.abs' && a.length === 1)
                return this.B('math_single', { OP: 'ABS' }, { NUM: { block: this.expr(a[0], 'Number') } });
            if (p === 'math.sqrt' && a.length === 1)
                return this.B('math_single', { OP: 'ROOT' }, { NUM: { block: this.expr(a[0], 'Number') } });
            if (t === 'tostring(message or "")')
                return this.B('lc_chat_message');
            if (p === 'tostring' && a.length === 1)
                return this.B('text_join', null, { ADD0: { block: E(a[0]) } }, { itemCount: 1 });
            if (n.base.type === 'Identifier' && this.procs.has(n.base.name) && this.procs.get(n.base.name).returns)
                return this.procCall(n, true);
            var info = this.apiInfo(n);
            if (info && info.kind === 'value')
                return this.svcBlock(info, n);
            return null;
        };
        Lua2Blocks.prototype.iife = function (n, t) {
            var fn = n.base;
            var a = this.args(n);
            if (fn.parameters.length === 1 && fn.parameters[0].name === 'e' && a.length === 1 && fn.body.length === 2) {
                var m = norm(this.text(fn)).match(/^function\(e\) if e == nil then return nil end return e\.(?:Position\.)?(\w+) end$/);
                if (m)
                    return this.B('lc_entity_prop', { PROP: m[1] }, { TARGET: { block: this.expr(a[0]) } });
            }
            if (!fn.parameters.length && !a.length) {
                var s = norm(this.text(fn));
                var held = s.match(/^function\(\) local it = Services\.ItemService\.GetHeldItem\(\) return (.*) end$/);
                if (held) {
                    var r = held[1];
                    if (r === 'it == nil or it.Empty')
                        return this.B('lc_holding', { WHAT: 'EMPTY' });
                    if (r === 'it ~= nil and it.Food ~= nil')
                        return this.B('lc_holding', { WHAT: 'FOOD' });
                    if (r === 'it and not it.Empty and it.Name or ""')
                        return this.B('lc_held_name');
                    var w = r.match(/^it ~= nil and not it\.Empty and \(it\.Id or ""\):match\("([^"]+)"\) ~= nil$/);
                    if (w)
                        return this.B('lc_holding', { WHAT: w[1] });
                }
                var loop = fn.body[1];
                if (fn.body.length === 3 && loop && loop.type === 'ForGenericStatement') {
                    var it = loop.iterators[0];
                    var inner = it && this.isCall(it) && this.args(it)[0];
                    if (inner && this.isCall(inner) && this.dot(inner.base) === 'Services.EntityService.GetLiving') {
                        var range = this.args(inner)[0];
                        var cond = norm(this.text(loop.body[0])).match(/^if (e\.TypeName ~= "Player"|e\.TypeName == "(\w+)") and/);
                        if (cond)
                            return this.B('lc_nearest', { KIND: cond[2] || 'mob' }, { RANGE: { block: this.expr(range, 'Number') } });
                    }
                }
            }
            return null;
        };
        return Lua2Blocks;
    }());
    T.luaToBlocks = function (src) {
        var r = new Lua2Blocks(T.cleanBlocksLua ? T.cleanBlocksLua(src, true) : src).run();
        return r;
    };
})(typeof window !== 'undefined' ? window : globalThis);
