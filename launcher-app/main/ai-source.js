'use strict';
// Public GitHub source for the AI, to learn how another open mod does something. Only the repository name leaves
// this computer: no account, no cookies, no part of the chat.
const { fetchDownload } = require('./net');

const LOOKUP = /^\s*`?LOOKUP[ \t]+([\w.-]{1,100})\/([\w.-]{1,100})[ \t]*:[ \t]*([^\r\n`]{1,300})`?\s*$/;
const CODE = /\.(?:java|kt|lua|luau|js|ts|cs|cpp|h|py|rs|go)$/i;
const HOSTS = new Set(['api.github.com', 'raw.githubusercontent.com']);

function parse(reply) {
  const m = LOOKUP.exec(reply);
  if (!m || [m[1], m[2]].some(part => /^\.+$/.test(part))) return null;
  const words = [...new Set(m[3].split(/[\s,;]+/).map(w => w.replace(/\.\w+$/, '').toLowerCase()).filter(w => /^[\w-]{3,}$/.test(w)))].slice(0, 8);
  return words.length ? { repo: m[1] + '/' + m[2], words } : null;
}
// While an answer arrives: can it still turn into a lookup line?
const maybe = text => {
  const start = text.trimStart().replace(/^`/, '');
  return 'LOOKUP '.startsWith(start.slice(0, 7)) && !/\n\s*\S/.test(start);
};

async function get(url, max, signal) {
  const res = await fetchDownload(url, { signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]) }, undefined,
    href => { if (!HOSTS.has(new URL(href).hostname)) throw new Error('Unexpected host'); });
  if (!res.ok) throw new Error('HTTP ' + res.status);
  const parts = [];
  let size = 0;
  for await (const part of res.body) {
    if ((size += part.length) > max) throw new Error('Too large');
    parts.push(part);
  }
  return Buffer.concat(parts).toString('utf8');
}

// The files whose names fit best, up to "room" characters. Null when there is nothing to read.
async function read({ repo, words }, room, signal) {
  try {
    if (room < 2000) return null;
    const { tree } = JSON.parse(await get('https://api.github.com/repos/' + repo + '/git/trees/HEAD?recursive=1', 16e6, signal));
    const score = path => {
      const name = path.split('/').pop().replace(/\.\w+$/, '').toLowerCase();
      return Math.max(...words.map(w => name === w ? 3 : name.includes(w) ? 2 : path.toLowerCase().includes('/' + w + '/') ? 1 : 0));
    };
    const files = tree.filter(f => f.type === 'blob' && CODE.test(f.path) && f.size < 200000 && score(f.path))
      .sort((a, b) => score(b.path) - score(a.path) || a.path.length - b.path.length).slice(0, 6);
    const texts = await Promise.all(files.map(f => get('https://raw.githubusercontent.com/' + repo + '/HEAD/' +
      f.path.split('/').map(encodeURIComponent).join('/'), 200000, signal).catch(() => '')));
    let text = '', left = texts.filter(Boolean).length;
    files.forEach((f, i) => {
      if (!texts[i]) return;
      // Import lines teach nothing and cost room.
      const body = texts[i].replace(/^(?:import|package) .*\r?\n/gm, '');
      // Every file gets a fair part. What a short one leaves goes to the next.
      text += ('\n--- ' + f.path + '\n' + body).slice(0, Math.floor((room - text.length) / left--));
    });
    return text || null;
  } catch {
    signal.throwIfAborted();
    return null;
  }
}

module.exports = { parse, maybe, read };
