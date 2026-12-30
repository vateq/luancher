'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');

// Keep the chat, Copy and Show in folder on the same packaged document.
async function documentation(dir) {
  for (const name of ['LUANCHER-FULL.md', 'LUA-API.md']) {
    const file = path.join(dir, name);
    try {
      const text = await fs.readFile(file, 'utf8');
      if (text.trim()) return { file, text };
    } catch (e) { if (e.code !== 'ENOENT') break; }
  }
  throw new Error('Documentation missing. Reinstall Luancher.');
}

module.exports = { documentation };
