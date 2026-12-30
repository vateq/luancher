'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');
const { directory, regular, component } = require('./local-files');

const report = /^crash-[\w.-]+\.txt$/i;
const fatal = /^hs_err_pid\d+\.log$/i;
const hints = [
  [/native memory allocation|insufficient memory for the java runtime|unable to create native thread|could not reserve enough space|failed to map memory/i,
    'System memory may be low. Close other apps or reduce game memory.'],
  [/java\.lang\.OutOfMemoryError|GC overhead limit exceeded/i,
    'Java ran out of memory. Check Settings and reduce packs or render distance.'],
  [/UnsupportedClassVersionError|compiled by a more recent version of the Java Runtime/i,
    'Java is too old for a component. Clear Custom Java or check mod versions.'],
  [/no space left on device|not enough space on the disk|disk full/i, 'Disk full. Free up space and try again.'],
  [/ModResolutionException|Incompatible mods found|requires version .+? of mod/i,
    'Check required mods and their Minecraft and Fabric versions.'],
  [/MixinApplyError|InvalidMixinException|MixinTransformerError|Mixin (?:apply|transformation).*failed/i,
    'A mod transformation failed. Check recently updated mods for conflicts.'],
  [/GLFW error 6554[23]|WGL: The driver does not appear to support OpenGL|failed to create (?:an? )?OpenGL context/i,
    'OpenGL could not start. Check the graphics driver and disable shaders.'],
];
const unknown = 'No clear cause found. Check the report and the last console errors.';

async function reportPath(instances, id, name) {
  component(name);
  if (!report.test(name) && !fatal.test(name)) throw new Error('Access denied');
  const dir = await directory(instances, report.test(name) ? [id, 'crash-reports'] : [id]);
  const file = path.join(dir, name);
  await regular(file);
  return file;
}

// Only known hints and exception/stack identifiers can leave the main process.
async function diagnose(file, excerpt = false) {
  const handle = await fs.open(file, 'r');
  try {
    const preview = Buffer.alloc(256 * 1024);
    const { bytesRead } = await handle.read(preview, 0, preview.length, 0);
    const text = preview.toString('utf8', 0, bytesRead);
    const hint = hints.find(([pattern]) => pattern.test(text))?.[1] || unknown;
    if (!excerpt) return hint;
    const names = new Set([hint]);
    for (const match of text.matchAll(/^[ \t]*(?:(?:Caused by: |Suppressed: )?([\w.$]{1,160}(?:Error|Exception))\b|at ([\w.$]{1,160})\()/gm)) {
      names.add(match[1] || match[2]);
      if (names.size >= 12) break;
    }
    return [...names].join('\n');
  } finally { await handle.close(); }
}

async function listCrashes(instances, id) {
  const reports = [];
  for (const [parts, pattern] of [[[id, 'crash-reports'], report], [[id], fatal]]) {
    let dir;
    try { dir = await directory(instances, parts); }
    catch (e) { if (e.code === 'ENOENT') continue; throw e; }
    for (const entry of await fs.readdir(dir, { withFileTypes: true })) {
      if (!entry.isFile() || !pattern.test(entry.name)) continue;
      try {
        const { mtimeMs } = await regular(path.join(dir, entry.name));
        reports.push({ name: entry.name, modified: mtimeMs });
      } catch { /* report rotated */ }
    }
  }
  const recent = reports.sort((a, b) => b.modified - a.modified).slice(0, 8);
  for (const item of recent) {
    try { item.hint = await diagnose(await reportPath(instances, id, item.name)); }
    catch { item.hint = unknown; }
  }
  return recent;
}

const excerpt = async (instances, id, name) => diagnose(await reportPath(instances, id, name), true);
module.exports = { listCrashes, reportPath, excerpt };
