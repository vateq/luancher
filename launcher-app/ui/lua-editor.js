'use strict';
// A small Lua code editor on top of a <textarea>: syntax highlighting (a <pre> drawn under the transparent
// textarea), line numbers, auto indent and API completions from completions.txt.
(function () {
  const KEYWORDS = new Set(['and', 'break', 'do', 'else', 'elseif', 'end', 'false', 'for', 'function', 'if', 'in', 'local', 'nil',
    'not', 'or', 'repeat', 'return', 'then', 'true', 'until', 'while']);
  const GLOBALS = new Set(['Services', 'Enum', 'game', 'script']);
  const CONSTS = new Set(['Vector3', 'Vector2', 'UDim', 'UDim2', 'Color3', 'math',
    'string', 'table', 'os', 'coroutine']);

  const esc = s => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

  // ---------------------------------------------------------------- Python (PyCode) colours
  const PY_KEYWORDS = new Set(['and', 'as', 'assert', 'break', 'class', 'continue', 'def', 'del', 'elif', 'else', 'except', 'finally', 'for',
    'from', 'global', 'if', 'import', 'in', 'is', 'lambda', 'nonlocal', 'not', 'or', 'pass', 'raise', 'return', 'try', 'while', 'with', 'yield']);
  const PY_CONSTS = new Set(['None', 'True', 'False', 'self', 'Vector3', 'Vector2', 'Color3', 'math', 'random', 'time']);
  const PY_BUILTINS = new Set(['print', 'len', 'str', 'int', 'float', 'bool', 'list', 'dict', 'tuple', 'set', 'range', 'abs', 'min', 'max', 'sum',
    'sorted', 'reversed', 'enumerate', 'zip', 'map', 'filter', 'any', 'all', 'round', 'isinstance', 'type', 'repr', 'wait', 'spawn']);
  function highlightPy(code) {
    let out = '';
    let i = 0;
    const n = code.length;
    while (i < n) {
      const c = code[i];
      if (c === '#') {
        const j = code.indexOf('\n', i);
        const end = j < 0 ? n : j;
        out += '<span class="tk-com">' + esc(code.slice(i, end)) + '</span>';
        i = end;
        continue;
      }
      const sm = code.slice(i, i + 5).match(/^([rRbBfF]{0,2})('''|"""|'|")/);
      if (sm && !/[A-Za-z0-9_]/.test(code[i - 1] || '')) {
        const q = sm[2];
        let j = i + sm[0].length;
        if (q.length === 3) { const k = code.indexOf(q, j); j = k < 0 ? n : k + 3; } else {
          while (j < n && code[j] !== q && code[j] !== '\n') { if (code[j] === '\\') j++; j++; }
          j = Math.min(n, j + 1);
        }
        out += '<span class="tk-str">' + esc(code.slice(i, j)) + '</span>';
        i = j;
        continue;
      }
      if (/[0-9]/.test(c) || (c === '.' && /[0-9]/.test(code[i + 1] || ''))) {
        const m = code.slice(i).match(/^(0x[0-9a-fA-F_]+|[0-9_]*\.?[0-9_]+(e[+-]?[0-9]+)?)/);
        out += '<span class="tk-num">' + m[0] + '</span>';
        i += m[0].length;
        continue;
      }
      if (c === '@' && /[A-Za-z_]/.test(code[i + 1] || '')) {
        const m = code.slice(i).match(/^@[A-Za-z_][\w.]*/)[0];
        out += '<span class="tk-fn">' + esc(m) + '</span>';
        i += m.length;
        continue;
      }
      if (/[A-Za-z_]/.test(c)) {
        const m = code.slice(i).match(/^[A-Za-z_][A-Za-z0-9_]*/)[0];
        const prev = code[i - 1];
        const after = code.slice(i + m.length).match(/^\s*\(/);
        let cls = null;
        if (PY_KEYWORDS.has(m)) cls = 'tk-kw';
        else if (GLOBALS.has(m) && prev !== '.') cls = 'tk-svc';
        else if (prev === '.' && /Service$|^Blocks$|^Players$|^UserInterface$|^Entities$/.test(m)) cls = 'tk-svc';
        else if (PY_CONSTS.has(m) && prev !== '.') cls = 'tk-const';
        else if (after || (PY_BUILTINS.has(m) && prev !== '.')) cls = 'tk-fn';
        out += cls ? '<span class="' + cls + '">' + m + '</span>' : m;
        i += m.length;
        continue;
      }
      out += esc(c);
      i++;
    }
    return out + '\n';
  }

  function highlight(code) {
    let out = '';
    let i = 0;
    const n = code.length;
    while (i < n) {
      const c = code[i];
      // comments
      if (c === '-' && code[i + 1] === '-') {
        let end;
        const long = code.slice(i + 2).match(/^\[(=*)\[/);
        if (long) {
          const close = ']' + long[1] + ']';
          const j = code.indexOf(close, i + 2 + long[0].length);
          end = j < 0 ? n : j + close.length;
        } else {
          const j = code.indexOf('\n', i);
          end = j < 0 ? n : j;
        }
        out += '<span class="tk-com">' + esc(code.slice(i, end)) + '</span>';
        i = end;
        continue;
      }
      // strings
      if (c === '"' || c === "'") {
        let j = i + 1;
        while (j < n && code[j] !== c && code[j] !== '\n') { if (code[j] === '\\') j++; j++; }
        j = Math.min(n, j + 1);
        out += '<span class="tk-str">' + esc(code.slice(i, j)) + '</span>';
        i = j;
        continue;
      }
      if (c === '[') {
        const long = code.slice(i).match(/^\[(=*)\[/);
        if (long) {
          const close = ']' + long[1] + ']';
          const j = code.indexOf(close, i + long[0].length);
          const end = j < 0 ? n : j + close.length;
          out += '<span class="tk-str">' + esc(code.slice(i, end)) + '</span>';
          i = end;
          continue;
        }
      }
      // numbers
      if (/[0-9]/.test(c) || (c === '.' && /[0-9]/.test(code[i + 1] || ''))) {
        const m = code.slice(i).match(/^(0x[0-9a-fA-F]+|[0-9]*\.?[0-9]+(e[+-]?[0-9]+)?)/);
        out += '<span class="tk-num">' + m[0] + '</span>';
        i += m[0].length;
        continue;
      }
      // identifiers
      if (/[A-Za-z_]/.test(c)) {
        const m = code.slice(i).match(/^[A-Za-z_][A-Za-z0-9_]*/)[0];
        const prev = code[i - 1];
        const after = code.slice(i + m.length).match(/^\s*\(/);
        let cls = null;
        if (KEYWORDS.has(m)) cls = 'tk-kw';
        else if (GLOBALS.has(m) && prev !== '.' && prev !== ':') cls = 'tk-svc';
        else if (prev === '.' && /Service$|^Blocks$|^Players$|^UserInterface$|^Entities$/.test(m)) cls = 'tk-svc';
        else if (CONSTS.has(m) && prev !== '.') cls = 'tk-const';
        else if (after) cls = 'tk-fn';
        out += cls ? '<span class="' + cls + '">' + m + '</span>' : m;
        i += m.length;
        continue;
      }
      out += esc(c);
      i++;
    }
    return out + '\n';
  }

  function parseCompletions(text) {
    const list = [];
    for (let row of String(text || '').split('\n')) {
      row = row.trim();
      if (!row || row.startsWith('#')) continue;
      const bar = row.indexOf('|');
      const p = bar < 0 ? row : row.slice(0, bar).trim();
      const detail = bar < 0 ? '' : row.slice(bar + 1).trim();
      const cut = Math.max(p.lastIndexOf('.'), p.lastIndexOf(':'));
      list.push({ path: p, label: p.slice(cut + 1), parent: cut < 0 ? '' : p.slice(0, cut + 1), detail, fn: detail.startsWith('(') });
    }
    return list;
  }

  class LuaEditor {
    constructor({ textarea, highlight: hl, gutter, popup, minimap, onChange, onRun, onBreakpoints }) {
      this.ta = textarea; this.hl = hl; this.gutter = gutter; this.popup = popup; this.map = minimap || null;
      this.onChange = onChange; this.onRun = onRun; this.onBreakpoints = onBreakpoints;
      // debugger: lines with a breakpoint (click a line number) and the line a paused script stopped on
      this.breakpoints = new Set();
      this.pausedLine = 0;
      this.canBreak = true;
      this.pauseBar = document.createElement('div');
      this.pauseBar.className = 'dbg-line';
      this.pauseBar.hidden = true;
      this.ta.parentNode.insertBefore(this.pauseBar, this.ta.parentNode.firstChild);
      this.gutter.addEventListener('mousedown', e => {
        if (!this.canBreak || this.ta.disabled) return;
        const r = this.gutter.getBoundingClientRect();
        const line = Math.floor((e.clientY - r.top - 12 + this.gutter.scrollTop) / 20) + 1;
        if (line < 1 || line > this.ta.value.split('\n').length) return;
        e.preventDefault();
        this.toggleBreakpoint(line);
      });
      this.items = [];
      this.matches = [];
      this.sel = 0;
      this.charW = 7.8;
      this.lang = 'lua';
      this.ta.addEventListener('input', () => { this.shiftBreakpoints(); this.refresh(); this.onChange && this.onChange(); this.suggest(false); });
      this.ta.addEventListener('scroll', () => this.syncScroll());
      this.ta.addEventListener('keydown', e => this.keydown(e));
      this.ta.addEventListener('blur', () => setTimeout(() => this.hide(), 150));
      this.ta.addEventListener('click', () => this.hide());
      if (this.map) {
        let dragging = false;
        const go = e => {
          const r = this.map.getBoundingClientRect();
          const lines = this.ta.value.split('\n').length;
          const row = this.mapRow(lines, r.height);
          const top = this.mapTop(lines, r.height, row);
          const line = (e.clientY - r.top + top) / row;
          const visible = this.ta.clientHeight / 20;
          this.ta.scrollTop = Math.max(0, (line - visible / 2) * 20);
          this.syncScroll();
        };
        this.map.addEventListener('mousedown', e => { dragging = true; go(e); e.preventDefault(); });
        window.addEventListener('mousemove', e => { if (dragging) go(e); });
        window.addEventListener('mouseup', () => { dragging = false; });
        this.map.addEventListener('wheel', e => { this.ta.scrollTop += e.deltaY; this.syncScroll(); }, { passive: true });
        new ResizeObserver(() => this.drawMap()).observe(this.map);
      }
    }
    // ---------------------------------------------------------------- minimap
    mapRow(lines, h) { return Math.max(0.5, Math.min(3, (h - 8) / Math.max(1, lines))); }
    mapTop(lines, h, row) {
      const total = lines * row, room = h - 8;
      if (total <= room) return 0;
      const max = Math.max(1, this.ta.scrollHeight - this.ta.clientHeight);
      return (total - room) * (this.ta.scrollTop / max);
    }
    drawMap() {
      const cv = this.map;
      if (!cv) return;
      const dpr = window.devicePixelRatio || 1;
      const w = cv.clientWidth, h = cv.clientHeight;
      if (!w || !h) return;
      if (cv.width !== Math.round(w * dpr) || cv.height !== Math.round(h * dpr)) { cv.width = Math.round(w * dpr); cv.height = Math.round(h * dpr); }
      const g = cv.getContext('2d');
      g.setTransform(dpr, 0, 0, dpr, 0, 0);
      g.clearRect(0, 0, w, h);
      const lines = this.ta.value.split('\n');
      const row = this.mapRow(lines.length, h);
      const top = this.mapTop(lines.length, h, row);
      const scale = (w - 10) / 100; // 100 columns fill the map
      let inBlock = false;
      for (let i = 0; i < lines.length; i++) {
        const y = 4 + i * row - top;
        if (y > h) break;
        const t = lines[i];
        const indent = t.match(/^\s*/)[0].length;
        const body = t.trim();
        if (!body) continue;
        let color;
        const py = this.lang === 'python';
        if (inBlock || body.startsWith(py ? '#' : '--')) color = 'rgba(92,104,128,.75)';
        else if (py ? /^(def|class|@)/.test(body) : /^(local\s+)?function\b/.test(body)) color = 'rgba(199,146,234,.85)';
        else if (py ? /^(if|for|while|return|else|elif|try|except|finally|break|continue)\b/.test(body)
          : /^(if|for|while|repeat|return|end|else|elseif|until|do)\b/.test(body)) color = 'rgba(255,203,107,.7)';
        else if (/["']/.test(body)) color = 'rgba(195,232,141,.65)';
        else color = 'rgba(200,208,224,.55)';
        if (py) inBlock = false;
        else if (body.startsWith('--[[')) inBlock = !body.includes(']]');
        else if (inBlock && body.includes(']]')) inBlock = false;
        if (y + row < 0) continue;
        g.fillStyle = color;
        g.fillRect(5 + Math.min(indent, 60) * scale, y, Math.max(1, Math.min(body.length, 100) * scale), Math.max(0.5, row - (row >= 2 ? 0.8 : 0)));
      }
      // visible part
      const vy = 4 + (this.ta.scrollTop / 20) * row - top;
      const vh = Math.max(6, (this.ta.clientHeight / 20) * row);
      g.fillStyle = 'rgba(255,255,255,.08)';
      g.fillRect(0, vy, w, vh);
      g.strokeStyle = 'rgba(' + (getComputedStyle(document.documentElement).getPropertyValue('--accent-rgb').trim() || '61, 220, 132') + ', .45)';
      g.strokeRect(0.5, vy + 0.5, w - 1, vh - 1);
    }
    setCompletions(text) { this.items = parseCompletions(text); }
    get value() { return this.ta.value; }
    set value(v) { this.ta.value = v; this.lineCount = v.split('\n').length;this.ta.scrollTop = 0; this.ta.scrollLeft = 0; this.refresh(); }
    set disabled(d) { this.ta.disabled = d; }
    refresh() {
      this.hl.innerHTML = this.lang === 'python' ? highlightPy(this.ta.value) : highlight(this.ta.value);
      const lines = this.ta.value.split('\n').length;
      const err = this.errorLine && this.errorLine <= lines;
      if (err || this.breakpoints.size || this.pausedLine) {
        let s = '';
        for (let i = 1; i <= lines; i++) {
          const cls = [this.breakpoints.has(i) ? 'gutter-bp' : '', i === this.pausedLine ? 'gutter-cur' : '', err && i === this.errorLine ? 'gutter-err' : ''].filter(Boolean).join(' ');
          const title = err && i === this.errorLine ? ` title="${this.errorMsg.replace(/[&<>"]/g, c => '&#' + c.charCodeAt(0) + ';')}"` : '';
          s += cls ? `<span class="${cls}"${title}>${i}</span>\n` : i + '\n';
        }
        this.gutter.innerHTML = s;
      } else {
        let s = '';
        for (let i = 1; i <= lines; i++) s += i + '\n';
        this.gutter.textContent = s;
      }
      this.syncScroll();
    }
    toggleBreakpoint(line) {
      if (this.breakpoints.has(line)) this.breakpoints.delete(line); else this.breakpoints.add(line);
      this.refresh();
      if (this.onBreakpoints) this.onBreakpoints([...this.breakpoints].sort((a, b) => a - b));
    }
    setBreakpoints(lines) { this.breakpoints = new Set(lines || []); this.lineCount = this.ta.value.split('\n').length; this.refresh(); }
    // lines added or removed above a breakpoint move it with its line
    shiftBreakpoints() {
      const count = this.ta.value.split('\n').length;
      const delta = count - (this.lineCount || count);
      this.lineCount = count;
      if (!delta || !this.breakpoints.size) return;
      const c = this.ta.value.slice(0, this.ta.selectionStart).split('\n').length;
      const next = new Set();
      for (const bp of this.breakpoints) {
        if (delta > 0) next.add(bp > c - delta ? bp + delta : bp);
        else if (bp <= c) next.add(bp);
        else if (bp > c - delta) next.add(bp + delta);
      }
      this.breakpoints = next;
      if (this.onBreakpoints) this.onBreakpoints([...next].sort((a, b) => a - b));
    }
    // the line a paused script waits on (0 = none): highlighted and scrolled into view
    setPausedLine(line) {
      if (this.pausedLine === (line || 0)) return;
      this.pausedLine = line || 0;
      this.refresh();
      if (line) {
        const top = (line - 1) * 20;
        if (top < this.ta.scrollTop || top > this.ta.scrollTop + this.ta.clientHeight - 60) { this.ta.scrollTop = Math.max(0, top - 120); this.syncScroll(); }
      }
    }
    // the line with a syntax error (0 = none): its number turns red
    setError(line, msg) {
      if (this.errorLine === line && this.errorMsg === msg) return;
      this.errorLine = line || 0;
      this.errorMsg = msg || '';
      this.refresh();
    }
    gotoLine(line) {
      const lines = this.ta.value.split('\n');
      let pos = 0;
      for (let i = 0; i < Math.min(line - 1, lines.length); i++) pos += lines[i].length + 1;
      this.ta.focus();
      this.ta.setSelectionRange(pos, pos + (lines[line - 1] || '').length);
      const lh = parseFloat(getComputedStyle(this.ta).lineHeight) || 18;
      this.ta.scrollTop = Math.max(0, (line - 6) * lh);
      this.syncScroll();
    }
    syncScroll() {
      this.hl.scrollTop = this.ta.scrollTop;
      this.hl.scrollLeft = this.ta.scrollLeft;
      this.gutter.scrollTop = this.ta.scrollTop;
      this.pauseBar.hidden = !this.pausedLine;
      if (this.pausedLine) this.pauseBar.style.top = (12 + (this.pausedLine - 1) * 20 - this.ta.scrollTop) + 'px';
      if (!this.popup.hidden) this.place();
      if (this.map && !this.mapQueued) {
        this.mapQueued = true;
        requestAnimationFrame(() => { this.mapQueued = false; this.drawMap(); });
      }
    }
    measureChar() {
      const c = document.createElement('canvas').getContext('2d');
      c.font = getComputedStyle(this.ta).font;
      this.charW = c.measureText('M'.repeat(50)).width / 50 || 7.8;
    }
    // ---------------------------------------------------------------- keys
    keydown(e) {
      const ta = this.ta;
      if (!this.popup.hidden) {
        if (e.key === 'ArrowDown') { e.preventDefault(); this.move(1); return; }
        if (e.key === 'ArrowUp') { e.preventDefault(); this.move(-1); return; }
        if (e.key === 'Enter' || e.key === 'Tab') { e.preventDefault(); this.accept(); return; }
        if (e.key === 'Escape') { e.preventDefault(); this.hide(); return; }
      }
      if (e.key === ' ' && e.ctrlKey) { e.preventDefault(); this.suggest(true); return; }
      if ((e.key === 'F5') || (e.key === 'Enter' && e.ctrlKey)) { e.preventDefault(); this.onRun && this.onRun(); return; }
      const py = this.lang === 'python';
      const unit = py ? '    ' : '  ';
      if (e.key === 'Tab') {
        e.preventDefault();
        const { selectionStart: s, selectionEnd: end } = ta;
        if (s !== end && ta.value.slice(s, end).includes('\n')) {
          const lineStart = ta.value.lastIndexOf('\n', s - 1) + 1;
          const block = ta.value.slice(lineStart, end);
          const changed = e.shiftKey ? block.replace(py ? /^ {1,4}/gm : /^ {1,2}/gm, '') : block.replace(/^/gm, unit);
          ta.setRangeText(changed, lineStart, end, 'select');
        } else if (e.shiftKey) {
          const lineStart = ta.value.lastIndexOf('\n', s - 1) + 1;
          if (ta.value.slice(lineStart, lineStart + unit.length) === unit) ta.setRangeText('', lineStart, lineStart + unit.length, 'end');
        } else ta.setRangeText(unit, s, end, 'end');
        ta.dispatchEvent(new Event('input'));
      } else if (e.key === 'Enter') {
        e.preventDefault();
        const s = ta.selectionStart;
        const lineStart = ta.value.lastIndexOf('\n', s - 1) + 1;
        const line = ta.value.slice(lineStart, s);
        const indent = line.match(/^\s*/)[0];
        const opens = py ? /[:{([]\s*$/.test(line.replace(/#.*$/, ''))
          : /(\bthen|\bdo|\bfunction\b[^)]*\)|\belse|\brepeat|[{(])\s*$/.test(line.replace(/--.*$/, ''));
        // after return / pass / break the next Python line usually goes one level out
        const closes = py && /^\s*(return|pass|break|continue|raise)\b/.test(line);
        const ind = closes ? indent.slice(0, Math.max(0, indent.length - 4)) : indent;
        ta.setRangeText('\n' + ind + (opens ? unit : ''), s, ta.selectionEnd, 'end');
        ta.dispatchEvent(new Event('input'));
        this.hide();
      } else if (e.key === '/' && e.ctrlKey) {
        e.preventDefault();
        const s = ta.selectionStart, end = ta.selectionEnd;
        const lineStart = ta.value.lastIndexOf('\n', s - 1) + 1;
        let lineEnd = ta.value.indexOf('\n', end); if (lineEnd < 0) lineEnd = ta.value.length;
        const block = ta.value.slice(lineStart, lineEnd);
        const mark = py ? '#' : '--';
        const all = block.split('\n').every(l => l.trim().startsWith(mark) || !l.trim());
        const changed = all ? block.replace(py ? /^(\s*)# ?/gm : /^(\s*)-- ?/gm, '$1') : block.replace(/^(\s*)(?=\S)/gm, '$1' + mark + ' ');
        ta.setRangeText(changed, lineStart, lineEnd, 'select');
        ta.dispatchEvent(new Event('input'));
      }
    }
    // ---------------------------------------------------------------- completions
    prefix() {
      const s = this.ta.selectionStart;
      const before = this.ta.value.slice(0, s);
      const m = before.match(/[A-Za-z_][A-Za-z0-9_.:]*$/);
      return m ? m[0] : '';
    }
    suggest(force) {
      if (!this.items.length || this.ta.selectionStart !== this.ta.selectionEnd) return this.hide();
      const p = this.prefix();
      const cut = Math.max(p.lastIndexOf('.'), p.lastIndexOf(':'));
      const parent = cut < 0 ? '' : p.slice(0, cut + 1).replace(/:$/, '.');
      const word = p.slice(cut + 1).toLowerCase();
      if (!force && (word.length < 2 && cut < 0)) return this.hide();
      if (!force && !word && cut < 0) return this.hide();
      const seen = new Set();
      this.matches = this.items.filter(it => {
        const itParent = it.parent.replace(/:$/, '.');
        if (itParent.toLowerCase() !== parent.toLowerCase()) return false;
        if (!it.label.toLowerCase().startsWith(word)) return false;
        if (seen.has(it.label)) return false;
        seen.add(it.label);
        return true;
      }).slice(0, 2000);
      if (!this.matches.length || (this.matches.length === 1 && this.matches[0].label.toLowerCase() === word && !force)) return this.hide();
      this.word = p.slice(cut + 1);
      this.sel = 0;
      this.render();
      this.popup.hidden = false;
      this.place();
    }
    render() {
      this.popup.innerHTML = '';
      this.matches.forEach((m, i) => {
        const li = document.createElement('li');
        if (i === this.sel) li.className = 'sel';
        const a = document.createElement('span');
        a.className = 'c-label' + (m.fn ? ' fn' : '');
        a.textContent = m.label + (m.fn ? '()' : '');
        const b = document.createElement('span');
        b.className = 'c-detail';
        b.textContent = m.detail;
        li.append(a, b);
        li.onmousedown = ev => { ev.preventDefault(); this.sel = i; this.accept(); };
        this.popup.appendChild(li);
      });
    }
    move(d) {
      const old = this.popup.children[this.sel];
      if (old) old.classList.remove('sel');
      this.sel = (this.sel + d + this.matches.length) % this.matches.length;
      const el = this.popup.children[this.sel];
      if (el) el.classList.add('sel');
      el && el.scrollIntoView({ block: 'nearest' });
    }
    accept() {
      const m = this.matches[this.sel];
      if (!m) return this.hide();
      const s = this.ta.selectionStart;
      let text = m.label;
      if (m.fn && this.ta.value[s] !== '(') text += '()';
      this.ta.setRangeText(text, s - this.word.length, s, 'end');
      if (m.fn) this.ta.selectionStart = this.ta.selectionEnd = this.ta.selectionStart - 1;
      this.hide();
      this.ta.dispatchEvent(new Event('input'));
      this.hide();
    }
    place() {
      const s = this.ta.selectionStart;
      const before = this.ta.value.slice(0, s);
      const line = before.split('\n').length - 1;
      const col = before.length - before.lastIndexOf('\n') - 1;
      const x = 14 + col * this.charW - this.ta.scrollLeft - (this.word || '').length * this.charW;
      let y = 12 + (line + 1) * 20 - this.ta.scrollTop + 2;
      const h = this.ta.clientHeight;
      if (y + 240 > h && y > 260) y = y - 20 - Math.min(244, this.popup.offsetHeight || 240) - 4;
      this.popup.style.left = Math.max(4, x) + 'px';
      this.popup.style.top = y + 'px';
    }
    hide() { this.popup.hidden = true; }
  }

  window.LuaEditor = LuaEditor;
  window.highlightLua = highlight;
  window.highlightPy = highlightPy;
})();
