'use strict';

// Completion context for an incomplete line. The packaged launcher cannot import
// VS Code modules. Both clients read the same generated type and option metadata.
(() => {
  function mask(source, python) {
    const tokens = python ? /#[^\n]*|"{3}|'{3}|["']/g : /--\[(=*)\[|--[^\n]*|\[(=*)\[|["']/g;
    let out = '', start = 0, m;
    while ((m = tokens.exec(source))) {
      const token = m[0];
      if (token[0] === '#' || (token.startsWith('--') && m[1] == null)) {
        if (tokens.lastIndex === source.length) return null;
      } else if (token === '"' || token === "'") {
        let i = tokens.lastIndex;
        while (i < source.length && source[i] !== token && source[i] !== '\n') i += source[i] === '\\' ? 2 : 1;
        if (i >= source.length) return null;
        tokens.lastIndex = i + Number(source[i] === token);
      } else {
        const close = python ? token : ']' + (m[1] ?? m[2]) + ']';
        const i = source.indexOf(close, tokens.lastIndex);
        if (i < 0) return null;
        tokens.lastIndex = i + close.length;
      }
      out += source.slice(start, m.index) + source.slice(m.index, tokens.lastIndex).replace(/[^\n]/g, ' ');
      start = tokens.lastIndex;
    }
    return out + source.slice(start);
  }

  function index(items, data) {
    const members = new Map(), meta = new Map();
    function add(owner, item) {
      const name = owner.toLowerCase();
      if (!members.has(name)) members.set(name, new Map());
      members.get(name).set(item.label, item);
    }
    for (const item of items) add(item.parent.slice(0, -1), item);
    const field = (owner, label, detail) => add(owner, { label, detail, parent: owner + '.' });
    // These are assigned outside the defaults table in ui.lua. Generated
    // descriptions take precedence as soon as the bundled API includes them.
    for (const [key, detail] of Object.entries({
      Tooltip: 'string · Hover text', TabIndex: 'integer · Negative values skip keyboard navigation',
      RememberPosition: 'boolean or string · Set after Position on Frame or ScrollingFrame',
    })) if (!members.get('inst')?.has(key)) field('Inst', key, detail);
    for (const [owner, fields] of Object.entries(data.records || {})) {
      for (const [name, type] of Object.entries(fields)) {
        field(owner, name, type);
        meta.set(owner + '.' + name, { type });
      }
    }
    for (const [prefix, groups] of [['Services.', data.services], ['', data.classes]]) {
      for (const group of groups || []) for (const item of group.items) {
        const owner = prefix + group.name;
        meta.set(owner + '.' + item.name, item);
        const fn = item.kind === 'method' || item.kind === 'fn';
        const path = owner + '.' + item.name, split = path.lastIndexOf('.');
        const parent = path.slice(0, split) + (item.sep || '.');
        add(path.slice(0, split), { label: path.slice(split + 1), detail: (fn ? '(' + (item.params || '') + ') ' : '') +
          (item.desc || item.type || ''), parent, fn });
      }
    }
    return { members, meta, tables: data.optionTables || {} };
  }

  function splitArgs(text) {
    let depth = 0, start = 0;
    const values = [];
    for (const m of text.matchAll(/[()[\]{},]/g)) {
      if ('([{'.includes(m[0])) depth++;
      else if (m[0] !== ',') depth--;
      else if (!depth) { values.push(text.slice(start, m.index).trim()); start = m.index + 1; }
    }
    values.push(text.slice(start).trim());
    return values;
  }

  function infer(text, meta) {
    const aliases = new Map(), blocks = [];
    const type = key => {
      const item = meta.get(key);
      if (item?.kind === 'event') return 'Signal';
      return item?.type?.split(',')[0].replace(/(?:\?| or nil)$/, '') || key;
    };
    function resolve(path, value = true) {
      const parts = path.replace(/\[[^\]\n]*\]/g, '.[]').split(/[.:]/);
      const root = parts.shift();
      let key = aliases.get(root) || root;
      for (const part of parts) {
        key = type(key);
        key = part === '[]' ? key.replace(/\[\]$/, '') : key + '.' + part;
      }
      return value ? type(key) : key;
    }
    const assign = /(?:^|[\n;])[ \t]*(?:local[ \t]+)?([A-Za-z_]\w*(?:[ \t]*,[ \t]*[A-Za-z_]\w*)*)[ \t]*=(?!=)[ \t]*([^\n;]+)/g;
    for (const m of text.matchAll(assign)) {
      const names = m[1].split(/\s*,\s*/), values = splitArgs(m[2]);
      const safe = /^pcall\s*\(\s*([\w.]+)\s*[,)]/.exec(m[2]);
      const keys = names.map((_, i) => {
        if (safe && i === 1) return resolve(safe[1], false);
        const rhs = /^([\w.:\[\]]+)\s*(?:\(|$)/.exec(values[i] || '');
        return rhs && resolve(rhs[1], false);
      });
      names.forEach((name, i) => keys[i] ? aliases.set(name, keys[i]) : aliases.delete(name));
    }
    for (const m of text.matchAll(/\b(function|do|if|repeat|until|end)\b/g)) {
      if (m[1] === 'end' || m[1] === 'until') blocks.pop();
      else blocks.push(m);
    }
    for (const m of blocks) {
      const before = text.slice(Math.max(0, m.index - 256), m.index);
      if (m[1] === 'do') {
        const loop = /for\s+\w+\s*,\s*(\w+)\s+in\s+(?:i?pairs\s*\(\s*)?([\w.:]+)/.exec(before.split('\n').pop());
        if (loop) aliases.set(loop[1], resolve(loop[2]).replace(/\[\]$/, ''));
      }
      if (m[1] !== 'function') continue;
      const call = /([\w.:]+?)(?:\([^()\n]*\))?[.:](?:Once|Connect)\s*\(\s*$/.exec(before);
      const args = /^function\s*\(([\w,\s]*)\)/.exec(text.slice(m.index, m.index + 180));
      if (!call || !args) continue;
      const event = meta.get(resolve(call[1], false));
      const types = event?.payloadTypes || [event?.changeType, event?.changeType];
      args[1].split(/\s*,\s*/).forEach((name, i) => {
        if (types[i]) aliases.set(name.trim(), types[i].replace(/\?$/, ''));
        else aliases.delete(name.trim());
      });
    }
    return resolve;
  }

  // Commas inside nested calls and tables do not advance the outer argument.
  function options(text, resolve, api) {
    const src = text.slice(-4096), stack = [];
    for (const m of src.matchAll(/[()[\]{},;]/g)) {
      const ch = m[0], parent = stack.at(-1);
      if ('({['.includes(ch)) stack.push({ ch, start: m.index, part: m.index + 1, arg: 1, used: new Set() });
      else if (ch === ',' || ch === ';') {
        if (!parent) continue;
        const key = /^\s*(\w+)\s*=/.exec(src.slice(parent.part, m.index));
        if (key) parent.used.add(key[1]);
        parent.part = m.index + 1;
        parent.arg++;
      } else stack.pop();
    }
    const table = stack.at(-1), call = stack.at(-2);
    if (table?.ch !== '{' || call?.ch !== '(' || src.slice(call.part, table.start).trim() || src.slice(table.part).trim()) return;
    const target = src.slice(0, call.start).match(/([\w.:]+)\s*$/);
    const meta = target && api.meta.get(resolve(target[1], false));
    if (meta?.optionsAt !== call.arg) return;
    return Object.entries(api.tables[meta.optionsType] || {}).filter(([key]) => !table.used.has(key))
      .map(([label, detail]) => ({ label, detail, option: true }));
  }
  function context(api, before, python) {
    const text = mask(before, python);
    if (text == null) return { items: [] };
    const resolve = infer(text, api.meta);
    // Only scan a possible member expression. A failed unanchored match
    // over a long token (e.g. generated data) would revisit every suffix.
    const receiver = /[.:]$/.test(text) && /([\w.:\[\]]+)[.:]$/.exec(text.slice(-512));
    if (!receiver && !python) {
      const fields = options(text, resolve, api);
      if (fields) return { items: fields, options: true };
    }
    const parent = receiver ? resolve(receiver[1]) : '';
    return { items: Array.from(api.members.get(parent.toLowerCase())?.values() || []) };
  }
  window.LuaHints = { index, context };
})();
