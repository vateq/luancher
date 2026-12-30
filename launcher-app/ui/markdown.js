'use strict';
// Minimal Markdown renderer for the Docs tab: headings (with ids), paragraphs, lists, code blocks
// (Lua highlighted), tables, block quotes, rules, inline code, bold, italics and links.
(function () {
  const esc = s => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  const slug = s => s.toLowerCase().replace(/<[^>]+>/g, '').replace(/[`*]/g, '').replace(/[^\w\- ]+/g, '').trim().replace(/\s/g, '-');

  function inline(s) {
    const codes = [];
    s = s.replace(/\u0000/g, '');
    s = s.replace(/`([^`]+)`/g, (_, c) => { codes.push(c); return '\u0000' + (codes.length - 1) + '\u0000'; });
    s = esc(s);
    s = s.replace(/\*\*([^*]+)\*\*/g, '<b>$1</b>').replace(/(^|[^*])\*([^*\s][^*]*)\*/g, '$1<i>$2</i>');
    s = s.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_, text, href) => {
      if (/^#[\w-]+$/.test(href)) return `<a href="${href}" data-anchor="${href.slice(1)}">${text}</a>`;
      if (/^https:\/\/[^"\x27<>\s\u0000]+$/.test(href)) return `<a href="${href}" target="_blank" rel="noopener noreferrer">${text}</a>`;
      return text;
    });
    return s.replace(/\u0000(\d+)\u0000/g, (_, i) => '<code>' + esc(codes[Number(i)]) + '</code>');
  }

  function render(md) {
    const lines = md.replace(/\r/g, '').split('\n');
    const out = [];
    const toc = [];
    const ids = new Set();
    let i = 0;
    const isBlockStart = l => /^(#{1,6}\s|```|>|\s*[-*]\s|\s*\d+\.\s|\||---\s*$|<a id=)/.test(l);
    while (i < lines.length) {
      const line = lines[i];
      if (/^```/.test(line)) {
        const lang = line.slice(3).trim();
        const buf = [];
        i++;
        while (i < lines.length && !/^```/.test(lines[i])) buf.push(lines[i++]);
        i++;
        const code = buf.join('\n');
        out.push((lang === 'lua' ? '<pre data-lua><code>' : '<pre><code>') + ((lang === 'lua' || !lang) && window.highlightLua ? window.highlightLua(code).replace(/\n$/, '') : esc(code)) + '</code></pre>');
        continue;
      }
      const h = line.match(/^(#{1,6})\s+(.*)$/);
      if (h) {
        const level = h[1].length;
        const base = slug(h[2]) || 'heading';
        let id = base, suffix = 1;
        while (ids.has(id)) id = base + '-' + suffix++;
        ids.add(id);
        out.push(`<h${level} id="${id}">${inline(h[2])}</h${level}>`);
        toc.push({ level, text: h[2].replace(/`/g, ''), id });
        i++;
        continue;
      }
      if (/^---\s*$/.test(line)) { out.push('<hr>'); i++; continue; }
      if (/^<a id=/.test(line)) { i++; continue; }
      if (/^>/.test(line)) {
        const buf = [];
        while (i < lines.length && /^>/.test(lines[i])) buf.push(lines[i++].replace(/^>\s?/, ''));
        out.push('<blockquote>' + render(buf.join('\n')).html + '</blockquote>');
        continue;
      }
      if (/^\|/.test(line)) {
        const rows = [];
        while (i < lines.length && /^\|/.test(lines[i])) rows.push(lines[i++]);
        const cells = r => r.replace(/^\||\|$/g, '').split(/(?<!\\)\|/).map(c => inline(c.trim().replace(/\\\|/g, '|')));
        let html = '<table><thead><tr>' + cells(rows[0]).map(c => '<th>' + c + '</th>').join('') + '</tr></thead><tbody>';
        for (const r of rows.slice(2)) html += '<tr>' + cells(r).map(c => '<td>' + c + '</td>').join('') + '</tr>';
        out.push(html + '</tbody></table>');
        continue;
      }
      if (/^\s*([-*]|\d+\.)\s/.test(line)) {
        const ordered = /^\s*\d+\./.test(line);
        const items = [];
        while (i < lines.length && (/^\s*([-*]|\d+\.)\s/.test(lines[i]) || (/^\s{2,}\S/.test(lines[i]) && items.length))) {
          if (/^\s*([-*]|\d+\.)\s/.test(lines[i])) items.push(lines[i].replace(/^\s*([-*]|\d+\.)\s/, ''));
          else items[items.length - 1] += ' ' + lines[i].trim();
          i++;
        }
        const tag = ordered ? 'ol' : 'ul';
        out.push(`<${tag}>` + items.map(t => '<li>' + inline(t) + '</li>').join('') + `</${tag}>`);
        continue;
      }
      if (!line.trim()) { i++; continue; }
      const buf = [line];
      i++;
      while (i < lines.length && lines[i].trim() && !isBlockStart(lines[i])) buf.push(lines[i++]);
      out.push('<p>' + inline(buf.join(' ')) + '</p>');
    }
    return { html: out.join('\n'), toc };
  }

  window.renderMarkdown = render;
})();
