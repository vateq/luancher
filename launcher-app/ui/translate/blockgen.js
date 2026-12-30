'use strict';
// Lua from saved blocks (the JSON that Blockly saves), without Blockly itself: a small copy of the parts of Blockly's
// code generator that its Lua generator uses, working on the JSON. The launcher and the game both make Lua with this
// file and Blockly's own Lua block generators (vendor/blockly/lua_compressed.js), so a block script turns into the same
// Lua in both. In the game (Rhino) it also stands in for Blockly when lua_compressed.js loads.
(function (root) {
  const T = root.CodeTranslate = root.CodeTranslate || {};

  const NameType = { DEVELOPER_VARIABLE: 'DEVELOPER_VARIABLE', VARIABLE: 'VARIABLE', PROCEDURE: 'PROCEDURE' };
  const inputTypes = { VALUE: 1, STATEMENT: 3, DUMMY: 5, END_ROW: 7 };
  const isNumber = s => /^\s*-?\d+(\.\d+)?\s*$/.test(s);
  // Blockly wraps long comments by "fitness"; a plain greedy wrap is close enough for comments
  function wrap(text, limit) {
    return text.split('\n').map(line => {
      const words = line.trim().split(/\s+/);
      const out = [];
      let cur = '';
      for (const w of words) {
        if (cur && (cur + ' ' + w).length > limit) { out.push(cur); cur = w; } else cur = cur ? cur + ' ' + w : w;
      }
      out.push(cur);
      return out.join('\n');
    }).join('\n');
  }

  // ---------------------------------------------------------------- Blockly.Names
  class Names {
    constructor(reserved, prefix) {
      this.db = new Map();
      this.dbReverse = new Set();
      this.variableMap = null;
      this.variablePrefix = prefix || '';
      this.reservedWords = new Set(reserved ? reserved.split(',') : []);
    }
    reset() { this.db.clear(); this.dbReverse.clear(); this.variableMap = null; }
    setVariableMap(m) { this.variableMap = m; }
    getNameForUserVariable(id) {
      const v = this.variableMap && this.variableMap.getVariableById(id);
      return v ? v.name : null;
    }
    populateVariables(ws) { for (const v of ws.allUsedVarModels()) this.getName(v.getId(), NameType.VARIABLE); }
    populateProcedures(ws) { for (const name of ws.procedureNames()) this.getName(name, NameType.PROCEDURE); }
    getName(nameOrId, type) {
      let name = nameOrId;
      if (type === NameType.VARIABLE) { const v = this.getNameForUserVariable(nameOrId); if (v) name = v; }
      const norm = name.toLowerCase();
      const prefix = type === NameType.VARIABLE || type === NameType.DEVELOPER_VARIABLE ? this.variablePrefix : '';
      if (!this.db.has(type)) this.db.set(type, new Map());
      const typeDb = this.db.get(type);
      if (typeDb.has(norm)) return prefix + typeDb.get(norm);
      const safe = this.getDistinctName(name, type);
      typeDb.set(norm, safe.substr(prefix.length));
      return safe;
    }
    getDistinctName(name, type) {
      let safe = this.safeName(name);
      let i = null;
      while (this.dbReverse.has(safe + (i == null ? '' : i)) || this.reservedWords.has(safe + (i == null ? '' : i))) i = i ? i + 1 : 2;
      safe += i == null ? '' : i;
      this.dbReverse.add(safe);
      return (type === NameType.VARIABLE || type === NameType.DEVELOPER_VARIABLE ? this.variablePrefix : '') + safe;
    }
    safeName(name) {
      if (!name) return 'unnamed';
      name = encodeURI(name.replace(/ /g, '_')).replace(/[^\w]/g, '_');
      if ('0123456789'.includes(name[0])) name = 'my_' + name;
      return name;
    }
  }

  // ---------------------------------------------------------------- Blockly.CodeGenerator (the parts generators use)
  class CodeGenerator {
    constructor(name) {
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
    workspaceToCode(ws) {
      let code = [];
      this.init(ws);
      for (const block of ws.getTopBlocks(true)) {
        let line = this.blockToCode(block);
        if (Array.isArray(line)) line = line[0];
        if (line) {
          if (block.outputConnection) line = this.scrubNakedValue(line);
          code.push(line);
        }
      }
      code = this.finish(code.join('\n'));
      return code.replace(/^\s+\n/, '').replace(/\n\s+$/, '\n').replace(/[ \t]+\n/g, '\n');
    }
    prefixLines(text, prefix) { return prefix + text.replace(/(?!\n$)\n/g, '\n' + prefix); }
    allNestedComments(block) {
      const out = [];
      for (const b of block.getDescendants(true)) { const c = b.getCommentText(); if (c) out.push(c); }
      if (out.length) out.push('');
      return out.join('\n');
    }
    blockToCode(block, thisOnly) {
      if (!block) return '';
      if (!block.isEnabled()) return thisOnly ? '' : this.blockToCode(block.getNextBlock());
      const fn = this.forBlock[block.type];
      if (typeof fn !== 'function') throw Error(`${this.name_} generator does not know how to generate code for block type "${block.type}".`);
      const code = fn.call(block, block, this);
      if (Array.isArray(code)) {
        if (!block.outputConnection) throw TypeError('Expecting string from statement block: ' + block.type);
        return [this.scrub_(block, code[0], thisOnly), code[1]];
      }
      if (typeof code === 'string') return this.scrub_(block, code, thisOnly);
      if (code === null) return '';
      throw SyntaxError('Invalid code generated: ' + code);
    }
    valueToCode(block, name, outerOrder) {
      const target = block.getInputTargetBlock(name);
      if (!target) return '';
      const tuple = this.blockToCode(target);
      if (tuple === '') return '';
      if (!Array.isArray(tuple)) throw TypeError('Expecting tuple from value block: ' + target.type);
      let code = tuple[0];
      const innerOrder = tuple[1];
      if (!code) return '';
      let parens = false;
      const outer = Math.floor(outerOrder), inner = Math.floor(innerOrder);
      if (outer <= inner && (outer !== inner || (outer !== 0 && outer !== 99))) {
        parens = true;
        for (const o of this.ORDER_OVERRIDES) if (o[0] === outerOrder && o[1] === innerOrder) { parens = false; break; }
      }
      if (parens) code = '(' + code + ')';
      return code;
    }
    statementToCode(block, name) {
      const target = block.getInputTargetBlock(name);
      let code = this.blockToCode(target);
      if (typeof code !== 'string') throw TypeError('Expecting code from statement block: ' + (target && target.type));
      if (code) code = this.prefixLines(code, this.INDENT);
      return code;
    }
    addLoopTrap(branch) { return branch; }
    injectId(msg, block) { return msg.replace(/%1/g, "'" + block.id.replace(/\$/g, '$$$$') + "'"); }
    addReservedWords(words) { this.RESERVED_WORDS_ += words + ','; }
    provideFunction_(desiredName, code) {
      if (!this.definitions_[desiredName]) {
        const name = this.nameDB_.getDistinctName(desiredName, NameType.PROCEDURE);
        this.functionNames_[desiredName] = name;
        if (Array.isArray(code)) code = code.join('\n');
        let text = code.trim().replace(this.FUNCTION_NAME_PLACEHOLDER_REGEXP_, name);
        let old;
        while (old !== text) { old = text; text = text.replace(/^(( {2})*) {2}/gm, '$1\0'); }
        this.definitions_[desiredName] = text.replace(/\0/g, this.INDENT);
      }
      return this.functionNames_[desiredName];
    }
    getVariableName(id) { return this.nameDB_.getName(id, NameType.VARIABLE); }
    getProcedureName(name) { return this.nameDB_.getName(name, NameType.PROCEDURE); }
    getName(n, type) { return this.nameDB_.getName(n, type); }
    init() { this.definitions_ = Object.create(null); this.functionNames_ = Object.create(null); }
    scrub_(block, code) { return code; }
    finish(code) { this.definitions_ = Object.create(null); this.functionNames_ = Object.create(null); return code; }
    scrubNakedValue(line) { return line; }
  }

  // Blockly's LuaGenerator class (init, finish and comments), on top of the copy above
  const LUA_RESERVED = '_,__inext,assert,bit,colors,colours,coroutine,disk,dofile,error,fs,fetfenv,getmetatable,gps,help,io,ipairs,keys,loadfile,'
    + 'loadstring,math,native,next,os,paintutils,pairs,parallel,pcall,peripheral,print,printError,rawequal,rawget,rawset,read,rednet,redstone,rs,'
    + 'select,setfenv,setmetatable,sleep,string,table,term,textutils,tonumber,tostring,turtle,type,unpack,vector,write,xpcall,_VERSION,__indext,'
    + 'HTTP,and,break,do,else,elseif,end,false,for,function,if,in,local,nil,not,or,repeat,return,then,true,until,while,add,sub,mul,div,mod,pow,'
    + 'unm,concat,len,eq,lt,le,index,newindex,call,assert,collectgarbage,dofile,error,_G,getmetatable,inpairs,load,loadfile,next,pairs,pcall,'
    + 'print,rawequal,rawget,rawlen,rawset,select,setmetatable,tonumber,tostring,type,_VERSION,xpcall,require,package,string,table,math,bit32,'
    + 'io,file,os,debug';
  T.luaReservedWords = LUA_RESERVED.split(',');
  const ORDER = { ATOMIC: 0, HIGH: 1, EXPONENTIATION: 2, UNARY: 3, MULTIPLICATIVE: 4, ADDITIVE: 5, CONCATENATION: 6, RELATIONAL: 7, AND: 8, OR: 9, NONE: 99 };
  class LuaGen extends CodeGenerator {
    constructor(forBlock) {
      super('Lua');
      this.forBlock = forBlock;
      for (const k in ORDER) this['ORDER_' + k] = ORDER[k];
      this.addReservedWords(LUA_RESERVED);
    }
    init(ws) {
      super.init(ws);
      this.nameDB_ = new Names(this.RESERVED_WORDS_);
      this.nameDB_.setVariableMap(ws.getVariableMap());
      this.nameDB_.populateVariables(ws);
      this.nameDB_.populateProcedures(ws);
      this.isInitialized = true;
    }
    finish(code) {
      const defs = Object.values(this.definitions_);
      code = super.finish(code);
      this.isInitialized = false;
      this.nameDB_.reset();
      return defs.join('\n\n') + '\n\n\n' + code;
    }
    scrubNakedValue(line) { return 'local _ = ' + line + '\n'; }
    quote_(s) { return "'" + s.replace(/\\/g, '\\\\').replace(/\n/g, '\\\n').replace(/'/g, "\\'") + "'"; }
    multiline_quote_(s) { return s.split(/\n/g).map(this.quote_).join(" .. '\\n' ..\n"); }
    scrub_(block, code, thisOnly = false) {
      let comment = '';
      if (!block.outputConnection || !block.outputConnection.targetConnection) {
        let c = block.getCommentText();
        if (c) { c = wrap(c, this.COMMENT_WRAP - 3); comment += this.prefixLines(c, '-- ') + '\n'; }
        for (const input of block.inputList) {
          if (input.type === inputTypes.VALUE) {
            const child = input.connection.targetBlock();
            const cc = child && this.allNestedComments(child);
            if (cc) comment += this.prefixLines(cc, '-- ');
          }
        }
      }
      const next = block.nextConnection && block.nextConnection.targetBlock();
      return comment + code + (thisOnly ? '' : this.blockToCode(next));
    }
  }

  // ---------------------------------------------------------------- the saved JSON as blocks and a workspace
  const DEFAULT_ITEMS = { text_join: 2, lists_create_with: 3 };
  let valueTypes = null;   // block types with an output (value blocks)
  function isValueType(type) {
    if (!valueTypes) {
      valueTypes = new Set(T.BUILTIN_VALUE_TYPES || []);
      for (const [type, json] of (T.BLOCKS ? T.BLOCKS.defs : [])) if ('output' in json) valueTypes.add(type);
    }
    return valueTypes.has(type);
  }

  class JBlock {
    constructor(ws, json, parent, asValue) {
      this.workspace = ws;
      this.type = json.type;
      this.id = json.id || ('b' + (++ws.counter));
      this.json = json;
      this.fields = json.fields || {};
      this.extraState = json.extraState;
      this.parent = parent;
      this.children = [];
      this.inputs = {};
      for (const name of Object.keys(json.inputs || {})) {
        const conn = json.inputs[name];
        const st = conn.block || conn.shadow;
        if (!st) continue;
        const child = new JBlock(ws, st, this, null);
        this.inputs[name] = child;
        this.children.push(child);
      }
      this.next = json.next && (json.next.block || json.next.shadow) ? new JBlock(ws, json.next.block || json.next.shadow, this, false) : null;
      if (this.next) this.children.push(this.next);
      let value = asValue === false ? false : isValueType(this.type);
      if (this.type === 'lists_getIndex' && this.extraState && this.extraState.isStatement) value = false;
      this.outputConnection = value ? { targetConnection: parent ? parent : null } : null;
      this.nextConnection = value ? null : { targetBlock: () => this.next };
      this.inputList = Object.keys(this.inputs).map(name => {
        const child = this.inputs[name];
        return { name, type: child.outputConnection ? inputTypes.VALUE : inputTypes.STATEMENT, connection: { targetBlock: () => child } };
      });
      const es = this.extraState;
      if (es && typeof es === 'object' && 'itemCount' in es) this.itemCount_ = es.itemCount;
      else if (this.type in DEFAULT_ITEMS) this.itemCount_ = DEFAULT_ITEMS[this.type];
      this.hasReturnValue_ = typeof es === 'string' ? /value="1"/.test(es) : !(es && es.hasReturnValue === false);
      this.suppressPrefixSuffix = false;
      ws.all.push(this);
    }
    getFieldValue(name) {
      // a call block keeps the function's name in its extra state (its NAME field is only a label)
      if (name === 'NAME' && /^procedures_call/.test(this.type) && this.extraState) return this.extraState.name || '';
      const f = this.fields[name];
      if (f && typeof f === 'object') return f.id;
      if (f === undefined || f === null) return null;
      return typeof f === 'string' ? f : String(f);
    }
    getField(name) { return name in this.fields ? { name } : null; }
    getInput(name) {
      const es = (this.extraState && typeof this.extraState === 'object') ? this.extraState : {};
      if (this.type === 'controls_if') {
        const m = /^(IF|DO)(\d+)$/.exec(name);
        if (m) return Number(m[2]) <= (es.elseIfCount || 0) ? { name } : null;
        if (name === 'ELSE') return es.hasElse ? { name } : null;
      }
      if (this.type === 'procedures_defnoreturn' || this.type === 'procedures_defreturn') {
        if (name === 'STACK') return es.hasStatements === false ? null : { name };
        if (name === 'RETURN') return this.type === 'procedures_defreturn' ? { name } : null;
      }
      return { name };
    }
    getInputTargetBlock(name) { return this.inputs[name] || null; }
    getVars() {
      const es = this.extraState || {};
      return (es.params || []).map(p => (typeof p === 'string' ? p : p.name));
    }
    getVarModels() {
      const out = [];
      for (const k of Object.keys(this.fields)) {
        const f = this.fields[k];
        if (f && typeof f === 'object' && f.id) { const v = this.workspace.getVariableById(f.id); if (v) out.push(v); }
      }
      if (/^procedures_def/.test(this.type)) {
        for (const p of (this.extraState && this.extraState.params) || []) {
          const v = p && p.id ? this.workspace.getVariableById(p.id) : null;
          if (v) out.push(v);
        }
      }
      return out;
    }
    getCommentText() { return (this.json.icons && this.json.icons.comment && this.json.icons.comment.text) || null; }
    getDescendants() { const out = [this]; for (const c of this.children) out.push(...c.getDescendants()); return out; }
    getChildren() { return this.children.slice(); }
    getNextBlock() { return this.next; }
    isEnabled() { return !(this.json.enabled === false || (this.json.disabledReasons && this.json.disabledReasons.length)); }
    isInsertionMarker() { return false; }
    getSurroundLoop() { return null; }
    getRelativeToSurfaceXY() { return { x: this.json.x || 0, y: this.json.y || 0 }; }
  }

  class JWorkspace {
    constructor(state) {
      this.counter = 0;
      this.all = [];
      this.variables = new Map();
      for (const v of (state && state.variables) || []) {
        const model = { name: v.name, id: v.id, type: v.type || '', getId: () => v.id };
        this.variables.set(v.id, model);
      }
      const list = (state && state.blocks && state.blocks.blocks) || [];
      this.top = list.map(b => new JBlock(this, b, null, undefined));
    }
    getVariableById(id) { return this.variables.get(id) || null; }
    getVariableMap() { return { getVariableById: id => this.getVariableById(id) }; }
    getAllVariables() { return [...this.variables.values()]; }
    getTopBlocks(ordered) {
      const list = this.top.slice();
      if (ordered && list.length > 1) {
        const offset = Math.sin(3 * Math.PI / 180);
        list.sort((a, b) => {
          const p = a.getRelativeToSurfaceXY(), q = b.getRelativeToSurfaceXY();
          return p.y + offset * p.x - (q.y + offset * q.x);
        });
      }
      return list;
    }
    getAllBlocks() {
      const out = this.top.slice();
      for (let i = 0; i < out.length; i++) out.push(...out[i].getChildren());
      return out;
    }
    allUsedVarModels() {
      const seen = new Set();
      for (const b of this.getAllBlocks()) for (const v of b.getVarModels()) if (v.getId()) seen.add(v);
      return [...seen];
    }
    procedureNames() {
      const cmp = (a, b) => { const x = a.toLowerCase(), y = b.toLowerCase(); return x < y ? -1 : x > y ? 1 : 0; };
      const names = type => this.all.filter(b => b.type === type).map(b => b.getFieldValue('NAME') || '').sort(cmp);
      return names('procedures_defnoreturn').concat(names('procedures_defreturn'));
    }
  }

  // what Blockly's lua_compressed.js needs to load without Blockly (the game)
  T.blocklyShim = {
    'CodeGenerator$$module$build$src$core$generator': CodeGenerator,
    'Names$$module$build$src$core$names': Names,
    'NameType$$module$build$src$core$names': NameType,
    'inputTypes$$module$build$src$core$inputs$input_types': inputTypes,
    'isNumber$$module$build$src$core$utils$string': isNumber,
    'wrap$$module$build$src$core$utils$string': wrap,
  };
  if (!root.Blockly) root.Blockly = { __namespace__: T.blocklyShim, shim: true };

  let gen = null;
  function generator() {
    if (gen) return gen;
    const lua = root.lua;
    if (!lua || !lua.luaGenerator) throw new Error('Blockly\'s Lua generator is not loaded');
    if (!lua.luaGenerator.__luancherPatched) {
      T.BLOCKS.patchGenerator(lua.luaGenerator);
      lua.luaGenerator.__luancherPatched = true;
    }
    gen = new LuaGen(lua.luaGenerator.forBlock);
    return gen;
  }

  // the names the generator gives the variables (they can differ from the names in the blocks: "print" -> "print2")
  function variableNames(ws) {
    const g = generator();
    const names = new Names(g.RESERVED_WORDS_);
    names.setVariableMap(ws.getVariableMap());
    names.populateVariables(ws);
    names.populateProcedures(ws);
    return ws.getAllVariables().map(v => names.getName(v.id, NameType.VARIABLE));
  }

  // Lua from a saved block state: { code, names } (code without the file header)
  T.blocksToCode = function (state) {
    const ws = new JWorkspace(state);
    const code = generator().workspaceToCode(ws).replace(/\n{3,}/g, '\n\n').trim();
    return { code, names: variableNames(ws) };
  };

  // the whole .blocks.lua file: header, locals, the Lua, and the blocks in a comment (to open them again)
  T.blocksFile = function (state, name) {
    const B = T.BLOCKS;
    let { code, names } = T.blocksToCode(state);
    if (!code) code = '-- (no blocks yet: drag an event from "Events", then put blocks inside it)';
    // A text field can contain the long comment terminator. JSON.parse restores the escaped bracket.
    const json = JSON.stringify(state).replace(/\](?===\])/g, '\\u005d');
    return B.header(name) + B.localsLine(code, names) + code + '\n\n' + B.MARK + '\n' + json + '\n' + B.END + '\n';
  };

  T.blockgen = { Names, CodeGenerator, LuaGen, JWorkspace, ORDER };
})(typeof window !== 'undefined' ? window : globalThis);
