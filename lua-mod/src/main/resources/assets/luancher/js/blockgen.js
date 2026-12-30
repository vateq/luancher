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
    var T = root.CodeTranslate = root.CodeTranslate || {};
    var NameType = { DEVELOPER_VARIABLE: 'DEVELOPER_VARIABLE', VARIABLE: 'VARIABLE', PROCEDURE: 'PROCEDURE' };
    var inputTypes = { VALUE: 1, STATEMENT: 3, DUMMY: 5, END_ROW: 7 };
    var isNumber = function (s) { return /^\s*-?\d+(\.\d+)?\s*$/.test(s); };
    function wrap(text, limit) {
        return text.split('\n').map(function (line) {
            var e_1, _a;
            var words = line.trim().split(/\s+/);
            var out = [];
            var cur = '';
            try {
                for (var words_1 = __values(words), words_1_1 = words_1.next(); !words_1_1.done; words_1_1 = words_1.next()) {
                    var w = words_1_1.value;
                    if (cur && (cur + ' ' + w).length > limit) {
                        out.push(cur);
                        cur = w;
                    }
                    else
                        cur = cur ? cur + ' ' + w : w;
                }
            }
            catch (e_1_1) { e_1 = { error: e_1_1 }; }
            finally {
                try {
                    if (words_1_1 && !words_1_1.done && (_a = words_1.return)) _a.call(words_1);
                }
                finally { if (e_1) throw e_1.error; }
            }
            out.push(cur);
            return out.join('\n');
        }).join('\n');
    }
    var Names = (function () {
        function Names(reserved, prefix) {
            this.db = new Map();
            this.dbReverse = new Set();
            this.variableMap = null;
            this.variablePrefix = prefix || '';
            this.reservedWords = new Set(reserved ? reserved.split(',') : []);
        }
        Names.prototype.reset = function () { this.db.clear(); this.dbReverse.clear(); this.variableMap = null; };
        Names.prototype.setVariableMap = function (m) { this.variableMap = m; };
        Names.prototype.getNameForUserVariable = function (id) {
            var v = this.variableMap && this.variableMap.getVariableById(id);
            return v ? v.name : null;
        };
        Names.prototype.populateVariables = function (ws) {
            var e_2, _a;
            try {
                for (var _b = __values(ws.allUsedVarModels()), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var v = _c.value;
                    this.getName(v.getId(), NameType.VARIABLE);
                }
            }
            catch (e_2_1) { e_2 = { error: e_2_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_2) throw e_2.error; }
            }
        };
        Names.prototype.populateProcedures = function (ws) {
            var e_3, _a;
            try {
                for (var _b = __values(ws.procedureNames()), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var name_1 = _c.value;
                    this.getName(name_1, NameType.PROCEDURE);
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
        Names.prototype.getName = function (nameOrId, type) {
            var name = nameOrId;
            if (type === NameType.VARIABLE) {
                var v = this.getNameForUserVariable(nameOrId);
                if (v)
                    name = v;
            }
            var norm = name.toLowerCase();
            var prefix = type === NameType.VARIABLE || type === NameType.DEVELOPER_VARIABLE ? this.variablePrefix : '';
            if (!this.db.has(type))
                this.db.set(type, new Map());
            var typeDb = this.db.get(type);
            if (typeDb.has(norm))
                return prefix + typeDb.get(norm);
            var safe = this.getDistinctName(name, type);
            typeDb.set(norm, safe.substr(prefix.length));
            return safe;
        };
        Names.prototype.getDistinctName = function (name, type) {
            var safe = this.safeName(name);
            var i = null;
            while (this.dbReverse.has(safe + (i == null ? '' : i)) || this.reservedWords.has(safe + (i == null ? '' : i)))
                i = i ? i + 1 : 2;
            safe += i == null ? '' : i;
            this.dbReverse.add(safe);
            return (type === NameType.VARIABLE || type === NameType.DEVELOPER_VARIABLE ? this.variablePrefix : '') + safe;
        };
        Names.prototype.safeName = function (name) {
            if (!name)
                return 'unnamed';
            name = encodeURI(name.replace(/ /g, '_')).replace(/[^\w]/g, '_');
            if ('0123456789'.includes(name[0]))
                name = 'my_' + name;
            return name;
        };
        return Names;
    }());
    var CodeGenerator = (function () {
        function CodeGenerator(name) {
            this.forBlock = Object.create(null);
            this.FUNCTION_NAME_PLACEHOLDER_ = '{leCUI8hutHZI4480Dc}';
            this.STATEMENT_SUFFIX = this.STATEMENT_PREFIX = this.INFINITE_LOOP_TRAP = null;
            this.INDENT = '  ';
            this.COMMENT_WRAP = 60;
            this.ORDER_OVERRIDES = [];
            this.isInitialized = null;
            this.RESERVED_WORDS_ = '';
            this.definitions_ = Object.create(null);
            this.functionNames_ = Object.create(null);
            this.nameDB_ = undefined;
            this.name_ = name;
            this.FUNCTION_NAME_PLACEHOLDER_REGEXP_ = new RegExp(this.FUNCTION_NAME_PLACEHOLDER_, 'g');
        }
        CodeGenerator.prototype.workspaceToCode = function (ws) {
            var e_4, _a;
            var code = [];
            this.init(ws);
            try {
                for (var _b = __values(ws.getTopBlocks(true)), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var block = _c.value;
                    var line = this.blockToCode(block);
                    if (Array.isArray(line))
                        line = line[0];
                    if (line) {
                        if (block.outputConnection)
                            line = this.scrubNakedValue(line);
                        code.push(line);
                    }
                }
            }
            catch (e_4_1) { e_4 = { error: e_4_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_4) throw e_4.error; }
            }
            code = this.finish(code.join('\n'));
            return code.replace(/^\s+\n/, '').replace(/\n\s+$/, '\n').replace(/[ \t]+\n/g, '\n');
        };
        CodeGenerator.prototype.prefixLines = function (text, prefix) { return prefix + text.replace(/(?!\n$)\n/g, '\n' + prefix); };
        CodeGenerator.prototype.allNestedComments = function (block) {
            var e_5, _a;
            var out = [];
            try {
                for (var _b = __values(block.getDescendants(true)), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var b = _c.value;
                    var c = b.getCommentText();
                    if (c)
                        out.push(c);
                }
            }
            catch (e_5_1) { e_5 = { error: e_5_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_5) throw e_5.error; }
            }
            if (out.length)
                out.push('');
            return out.join('\n');
        };
        CodeGenerator.prototype.blockToCode = function (block, thisOnly) {
            if (!block)
                return '';
            if (!block.isEnabled())
                return thisOnly ? '' : this.blockToCode(block.getNextBlock());
            var fn = this.forBlock[block.type];
            if (typeof fn !== 'function')
                throw Error("".concat(this.name_, " generator does not know how to generate code for block type \"").concat(block.type, "\"."));
            var code = fn.call(block, block, this);
            if (Array.isArray(code)) {
                if (!block.outputConnection)
                    throw TypeError('Expecting string from statement block: ' + block.type);
                return [this.scrub_(block, code[0], thisOnly), code[1]];
            }
            if (typeof code === 'string')
                return this.scrub_(block, code, thisOnly);
            if (code === null)
                return '';
            throw SyntaxError('Invalid code generated: ' + code);
        };
        CodeGenerator.prototype.valueToCode = function (block, name, outerOrder) {
            var e_6, _a;
            var target = block.getInputTargetBlock(name);
            if (!target)
                return '';
            var tuple = this.blockToCode(target);
            if (tuple === '')
                return '';
            if (!Array.isArray(tuple))
                throw TypeError('Expecting tuple from value block: ' + target.type);
            var code = tuple[0];
            var innerOrder = tuple[1];
            if (!code)
                return '';
            var parens = false;
            var outer = Math.floor(outerOrder), inner = Math.floor(innerOrder);
            if (outer <= inner && (outer !== inner || (outer !== 0 && outer !== 99))) {
                parens = true;
                try {
                    for (var _b = __values(this.ORDER_OVERRIDES), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var o = _c.value;
                        if (o[0] === outerOrder && o[1] === innerOrder) {
                            parens = false;
                            break;
                        }
                    }
                }
                catch (e_6_1) { e_6 = { error: e_6_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_6) throw e_6.error; }
                }
            }
            if (parens)
                code = '(' + code + ')';
            return code;
        };
        CodeGenerator.prototype.statementToCode = function (block, name) {
            var target = block.getInputTargetBlock(name);
            var code = this.blockToCode(target);
            if (typeof code !== 'string')
                throw TypeError('Expecting code from statement block: ' + (target && target.type));
            if (code)
                code = this.prefixLines(code, this.INDENT);
            return code;
        };
        CodeGenerator.prototype.addLoopTrap = function (branch) { return branch; };
        CodeGenerator.prototype.injectId = function (msg, block) { return msg.replace(/%1/g, "'" + block.id.replace(/\$/g, '$$$$') + "'"); };
        CodeGenerator.prototype.addReservedWords = function (words) { this.RESERVED_WORDS_ += words + ','; };
        CodeGenerator.prototype.provideFunction_ = function (desiredName, code) {
            if (!this.definitions_[desiredName]) {
                var name_2 = this.nameDB_.getDistinctName(desiredName, NameType.PROCEDURE);
                this.functionNames_[desiredName] = name_2;
                if (Array.isArray(code))
                    code = code.join('\n');
                var text = code.trim().replace(this.FUNCTION_NAME_PLACEHOLDER_REGEXP_, name_2);
                var old = void 0;
                while (old !== text) {
                    old = text;
                    text = text.replace(/^(( {2})*) {2}/gm, '$1\0');
                }
                this.definitions_[desiredName] = text.replace(/\0/g, this.INDENT);
            }
            return this.functionNames_[desiredName];
        };
        CodeGenerator.prototype.getVariableName = function (id) { return this.nameDB_.getName(id, NameType.VARIABLE); };
        CodeGenerator.prototype.getProcedureName = function (name) { return this.nameDB_.getName(name, NameType.PROCEDURE); };
        CodeGenerator.prototype.getName = function (n, type) { return this.nameDB_.getName(n, type); };
        CodeGenerator.prototype.init = function () { this.definitions_ = Object.create(null); this.functionNames_ = Object.create(null); };
        CodeGenerator.prototype.scrub_ = function (block, code) { return code; };
        CodeGenerator.prototype.finish = function (code) { this.definitions_ = Object.create(null); this.functionNames_ = Object.create(null); return code; };
        CodeGenerator.prototype.scrubNakedValue = function (line) { return line; };
        return CodeGenerator;
    }());
    var LUA_RESERVED = '_,__inext,assert,bit,colors,colours,coroutine,disk,dofile,error,fs,fetfenv,getmetatable,gps,help,io,ipairs,keys,loadfile,'
        + 'loadstring,math,native,next,os,paintutils,pairs,parallel,pcall,peripheral,print,printError,rawequal,rawget,rawset,read,rednet,redstone,rs,'
        + 'select,setfenv,setmetatable,sleep,string,table,term,textutils,tonumber,tostring,turtle,type,unpack,vector,write,xpcall,_VERSION,__indext,'
        + 'HTTP,and,break,do,else,elseif,end,false,for,function,if,in,local,nil,not,or,repeat,return,then,true,until,while,add,sub,mul,div,mod,pow,'
        + 'unm,concat,len,eq,lt,le,index,newindex,call,assert,collectgarbage,dofile,error,_G,getmetatable,inpairs,load,loadfile,next,pairs,pcall,'
        + 'print,rawequal,rawget,rawlen,rawset,select,setmetatable,tonumber,tostring,type,_VERSION,xpcall,require,package,string,table,math,bit32,'
        + 'io,file,os,debug';
    T.luaReservedWords = LUA_RESERVED.split(',');
    var ORDER = { ATOMIC: 0, HIGH: 1, EXPONENTIATION: 2, UNARY: 3, MULTIPLICATIVE: 4, ADDITIVE: 5, CONCATENATION: 6, RELATIONAL: 7, AND: 8, OR: 9, NONE: 99 };
    var LuaGen = (function (_super) {
        __extends(LuaGen, _super);
        function LuaGen(forBlock) {
            var _this = _super.call(this, 'Lua') || this;
            _this.forBlock = forBlock;
            for (var k in ORDER)
                _this['ORDER_' + k] = ORDER[k];
            _this.addReservedWords(LUA_RESERVED);
            return _this;
        }
        LuaGen.prototype.init = function (ws) {
            _super.prototype.init.call(this, ws);
            this.nameDB_ = new Names(this.RESERVED_WORDS_);
            this.nameDB_.setVariableMap(ws.getVariableMap());
            this.nameDB_.populateVariables(ws);
            this.nameDB_.populateProcedures(ws);
            this.isInitialized = true;
        };
        LuaGen.prototype.finish = function (code) {
            var defs = Object.values(this.definitions_);
            code = _super.prototype.finish.call(this, code);
            this.isInitialized = false;
            this.nameDB_.reset();
            return defs.join('\n\n') + '\n\n\n' + code;
        };
        LuaGen.prototype.scrubNakedValue = function (line) { return 'local _ = ' + line + '\n'; };
        LuaGen.prototype.quote_ = function (s) { return "'" + s.replace(/\\/g, '\\\\').replace(/\n/g, '\\\n').replace(/'/g, "\\'") + "'"; };
        LuaGen.prototype.multiline_quote_ = function (s) { return s.split(/\n/g).map(this.quote_).join(" .. '\\n' ..\n"); };
        LuaGen.prototype.scrub_ = function (block, code, thisOnly) {
            var e_7, _a;
            if (thisOnly === void 0) { thisOnly = false; }
            var comment = '';
            if (!block.outputConnection || !block.outputConnection.targetConnection) {
                var c = block.getCommentText();
                if (c) {
                    c = wrap(c, this.COMMENT_WRAP - 3);
                    comment += this.prefixLines(c, '-- ') + '\n';
                }
                try {
                    for (var _b = __values(block.inputList), _c = _b.next(); !_c.done; _c = _b.next()) {
                        var input = _c.value;
                        if (input.type === inputTypes.VALUE) {
                            var child = input.connection.targetBlock();
                            var cc = child && this.allNestedComments(child);
                            if (cc)
                                comment += this.prefixLines(cc, '-- ');
                        }
                    }
                }
                catch (e_7_1) { e_7 = { error: e_7_1 }; }
                finally {
                    try {
                        if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                    }
                    finally { if (e_7) throw e_7.error; }
                }
            }
            var next = block.nextConnection && block.nextConnection.targetBlock();
            return comment + code + (thisOnly ? '' : this.blockToCode(next));
        };
        return LuaGen;
    }(CodeGenerator));
    var DEFAULT_ITEMS = { text_join: 2, lists_create_with: 3 };
    var valueTypes = null;
    function isValueType(type) {
        var e_8, _a;
        if (!valueTypes) {
            valueTypes = new Set(T.BUILTIN_VALUE_TYPES || []);
            try {
                for (var _b = __values((T.BLOCKS ? T.BLOCKS.defs : [])), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var _d = __read(_c.value, 2), type_1 = _d[0], json = _d[1];
                    if ('output' in json)
                        valueTypes.add(type_1);
                }
            }
            catch (e_8_1) { e_8 = { error: e_8_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_8) throw e_8.error; }
            }
        }
        return valueTypes.has(type);
    }
    var JBlock = (function () {
        function JBlock(ws, json, parent, asValue) {
            var e_9, _a;
            var _this = this;
            this.workspace = ws;
            this.type = json.type;
            this.id = json.id || ('b' + (++ws.counter));
            this.json = json;
            this.fields = json.fields || {};
            this.extraState = json.extraState;
            this.parent = parent;
            this.children = [];
            this.inputs = {};
            try {
                for (var _b = __values(Object.keys(json.inputs || {})), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var name_3 = _c.value;
                    var conn = json.inputs[name_3];
                    var st = conn.block || conn.shadow;
                    if (!st)
                        continue;
                    var child = new JBlock(ws, st, this, null);
                    this.inputs[name_3] = child;
                    this.children.push(child);
                }
            }
            catch (e_9_1) { e_9 = { error: e_9_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_9) throw e_9.error; }
            }
            this.next = json.next && (json.next.block || json.next.shadow) ? new JBlock(ws, json.next.block || json.next.shadow, this, false) : null;
            if (this.next)
                this.children.push(this.next);
            var value = asValue === false ? false : isValueType(this.type);
            if (this.type === 'lists_getIndex' && this.extraState && this.extraState.isStatement)
                value = false;
            this.outputConnection = value ? { targetConnection: parent ? parent : null } : null;
            this.nextConnection = value ? null : { targetBlock: function () { return _this.next; } };
            this.inputList = Object.keys(this.inputs).map(function (name) {
                var child = _this.inputs[name];
                return { name: name, type: child.outputConnection ? inputTypes.VALUE : inputTypes.STATEMENT, connection: { targetBlock: function () { return child; } } };
            });
            var es = this.extraState;
            if (es && typeof es === 'object' && 'itemCount' in es)
                this.itemCount_ = es.itemCount;
            else if (this.type in DEFAULT_ITEMS)
                this.itemCount_ = DEFAULT_ITEMS[this.type];
            this.hasReturnValue_ = typeof es === 'string' ? /value="1"/.test(es) : !(es && es.hasReturnValue === false);
            this.suppressPrefixSuffix = false;
            ws.all.push(this);
        }
        JBlock.prototype.getFieldValue = function (name) {
            if (name === 'NAME' && /^procedures_call/.test(this.type) && this.extraState)
                return this.extraState.name || '';
            var f = this.fields[name];
            if (f && typeof f === 'object')
                return f.id;
            if (f === undefined || f === null)
                return null;
            return typeof f === 'string' ? f : String(f);
        };
        JBlock.prototype.getField = function (name) { return name in this.fields ? { name: name } : null; };
        JBlock.prototype.getInput = function (name) {
            var es = (this.extraState && typeof this.extraState === 'object') ? this.extraState : {};
            if (this.type === 'controls_if') {
                var m = /^(IF|DO)(\d+)$/.exec(name);
                if (m)
                    return Number(m[2]) <= (es.elseIfCount || 0) ? { name: name } : null;
                if (name === 'ELSE')
                    return es.hasElse ? { name: name } : null;
            }
            if (this.type === 'procedures_defnoreturn' || this.type === 'procedures_defreturn') {
                if (name === 'STACK')
                    return es.hasStatements === false ? null : { name: name };
                if (name === 'RETURN')
                    return this.type === 'procedures_defreturn' ? { name: name } : null;
            }
            return { name: name };
        };
        JBlock.prototype.getInputTargetBlock = function (name) { return this.inputs[name] || null; };
        JBlock.prototype.getVars = function () {
            var es = this.extraState || {};
            return (es.params || []).map(function (p) { return (typeof p === 'string' ? p : p.name); });
        };
        JBlock.prototype.getVarModels = function () {
            var e_10, _a, e_11, _b;
            var out = [];
            try {
                for (var _c = __values(Object.keys(this.fields)), _d = _c.next(); !_d.done; _d = _c.next()) {
                    var k = _d.value;
                    var f = this.fields[k];
                    if (f && typeof f === 'object' && f.id) {
                        var v = this.workspace.getVariableById(f.id);
                        if (v)
                            out.push(v);
                    }
                }
            }
            catch (e_10_1) { e_10 = { error: e_10_1 }; }
            finally {
                try {
                    if (_d && !_d.done && (_a = _c.return)) _a.call(_c);
                }
                finally { if (e_10) throw e_10.error; }
            }
            if (/^procedures_def/.test(this.type)) {
                try {
                    for (var _e = __values((this.extraState && this.extraState.params) || []), _f = _e.next(); !_f.done; _f = _e.next()) {
                        var p = _f.value;
                        var v = p && p.id ? this.workspace.getVariableById(p.id) : null;
                        if (v)
                            out.push(v);
                    }
                }
                catch (e_11_1) { e_11 = { error: e_11_1 }; }
                finally {
                    try {
                        if (_f && !_f.done && (_b = _e.return)) _b.call(_e);
                    }
                    finally { if (e_11) throw e_11.error; }
                }
            }
            return out;
        };
        JBlock.prototype.getCommentText = function () { return (this.json.icons && this.json.icons.comment && this.json.icons.comment.text) || null; };
        JBlock.prototype.getDescendants = function () {
            var e_12, _a;
            var out = [this];
            try {
                for (var _b = __values(this.children), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var c = _c.value;
                    out.push.apply(out, __spreadArray([], __read(c.getDescendants()), false));
                }
            }
            catch (e_12_1) { e_12 = { error: e_12_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_12) throw e_12.error; }
            }
            return out;
        };
        JBlock.prototype.getChildren = function () { return this.children.slice(); };
        JBlock.prototype.getNextBlock = function () { return this.next; };
        JBlock.prototype.isEnabled = function () { return !(this.json.enabled === false || (this.json.disabledReasons && this.json.disabledReasons.length)); };
        JBlock.prototype.isInsertionMarker = function () { return false; };
        JBlock.prototype.getSurroundLoop = function () { return null; };
        JBlock.prototype.getRelativeToSurfaceXY = function () { return { x: this.json.x || 0, y: this.json.y || 0 }; };
        return JBlock;
    }());
    var JWorkspace = (function () {
        function JWorkspace(state) {
            var e_13, _a;
            var _this = this;
            this.counter = 0;
            this.all = [];
            this.variables = new Map();
            var _loop_1 = function (v) {
                var model = { name: v.name, id: v.id, type: v.type || '', getId: function () { return v.id; } };
                this_1.variables.set(v.id, model);
            };
            var this_1 = this;
            try {
                for (var _b = __values((state && state.variables) || []), _c = _b.next(); !_c.done; _c = _b.next()) {
                    var v = _c.value;
                    _loop_1(v);
                }
            }
            catch (e_13_1) { e_13 = { error: e_13_1 }; }
            finally {
                try {
                    if (_c && !_c.done && (_a = _b.return)) _a.call(_b);
                }
                finally { if (e_13) throw e_13.error; }
            }
            var list = (state && state.blocks && state.blocks.blocks) || [];
            this.top = list.map(function (b) { return new JBlock(_this, b, null, undefined); });
        }
        JWorkspace.prototype.getVariableById = function (id) { return this.variables.get(id) || null; };
        JWorkspace.prototype.getVariableMap = function () {
            var _this = this;
            return { getVariableById: function (id) { return _this.getVariableById(id); } };
        };
        JWorkspace.prototype.getAllVariables = function () { return __spreadArray([], __read(this.variables.values()), false); };
        JWorkspace.prototype.getTopBlocks = function (ordered) {
            var list = this.top.slice();
            if (ordered && list.length > 1) {
                var offset_1 = Math.sin(3 * Math.PI / 180);
                list.sort(function (a, b) {
                    var p = a.getRelativeToSurfaceXY(), q = b.getRelativeToSurfaceXY();
                    return p.y + offset_1 * p.x - (q.y + offset_1 * q.x);
                });
            }
            return list;
        };
        JWorkspace.prototype.getAllBlocks = function () {
            var out = this.top.slice();
            for (var i = 0; i < out.length; i++)
                out.push.apply(out, __spreadArray([], __read(out[i].getChildren()), false));
            return out;
        };
        JWorkspace.prototype.allUsedVarModels = function () {
            var e_14, _a, e_15, _b;
            var seen = new Set();
            try {
                for (var _c = __values(this.getAllBlocks()), _d = _c.next(); !_d.done; _d = _c.next()) {
                    var b = _d.value;
                    try {
                        for (var _e = (e_15 = void 0, __values(b.getVarModels())), _f = _e.next(); !_f.done; _f = _e.next()) {
                            var v = _f.value;
                            if (v.getId())
                                seen.add(v);
                        }
                    }
                    catch (e_15_1) { e_15 = { error: e_15_1 }; }
                    finally {
                        try {
                            if (_f && !_f.done && (_b = _e.return)) _b.call(_e);
                        }
                        finally { if (e_15) throw e_15.error; }
                    }
                }
            }
            catch (e_14_1) { e_14 = { error: e_14_1 }; }
            finally {
                try {
                    if (_d && !_d.done && (_a = _c.return)) _a.call(_c);
                }
                finally { if (e_14) throw e_14.error; }
            }
            return __spreadArray([], __read(seen), false);
        };
        JWorkspace.prototype.procedureNames = function () {
            var _this = this;
            var cmp = function (a, b) { var x = a.toLowerCase(), y = b.toLowerCase(); return x < y ? -1 : x > y ? 1 : 0; };
            var names = function (type) { return _this.all.filter(function (b) { return b.type === type; }).map(function (b) { return b.getFieldValue('NAME') || ''; }).sort(cmp); };
            return names('procedures_defnoreturn').concat(names('procedures_defreturn'));
        };
        return JWorkspace;
    }());
    T.blocklyShim = {
        'CodeGenerator$$module$build$src$core$generator': CodeGenerator,
        'Names$$module$build$src$core$names': Names,
        'NameType$$module$build$src$core$names': NameType,
        'inputTypes$$module$build$src$core$inputs$input_types': inputTypes,
        'isNumber$$module$build$src$core$utils$string': isNumber,
        'wrap$$module$build$src$core$utils$string': wrap,
    };
    if (!root.Blockly)
        root.Blockly = { __namespace__: T.blocklyShim, shim: true };
    var gen = null;
    function generator() {
        if (gen)
            return gen;
        var lua = root.lua;
        if (!lua || !lua.luaGenerator)
            throw new Error('Blockly\'s Lua generator is not loaded');
        if (!lua.luaGenerator.__luancherPatched) {
            T.BLOCKS.patchGenerator(lua.luaGenerator);
            lua.luaGenerator.__luancherPatched = true;
        }
        gen = new LuaGen(lua.luaGenerator.forBlock);
        return gen;
    }
    function variableNames(ws) {
        var g = generator();
        var names = new Names(g.RESERVED_WORDS_);
        names.setVariableMap(ws.getVariableMap());
        names.populateVariables(ws);
        names.populateProcedures(ws);
        return ws.getAllVariables().map(function (v) { return names.getName(v.id, NameType.VARIABLE); });
    }
    T.blocksToCode = function (state) {
        var ws = new JWorkspace(state);
        var code = generator().workspaceToCode(ws).replace(/\n{3,}/g, '\n\n').trim();
        return { code: code, names: variableNames(ws) };
    };
    T.blocksFile = function (state, name) {
        var B = T.BLOCKS;
        var _a = T.blocksToCode(state), code = _a.code, names = _a.names;
        if (!code)
            code = '-- (no blocks yet: drag an event from "Events", then put blocks inside it)';
        var json = JSON.stringify(state).replace(/\](?===\])/g, '\\u005d');
        return B.header(name) + B.localsLine(code, names) + code + '\n\n' + B.MARK + '\n' + json + '\n' + B.END + '\n';
    };
    T.blockgen = { Names: Names, CodeGenerator: CodeGenerator, LuaGen: LuaGen, JWorkspace: JWorkspace, ORDER: ORDER };
})(typeof window !== 'undefined' ? window : globalThis);
