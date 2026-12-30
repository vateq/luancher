'use strict';
// node main/distribution.test.js checks actual inputs, without running a build.
// --preview prints only the verified filter proposal. Never writes a staging tree.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { isBuiltin } = require('node:module');
const { getMainFileMatchers, getFileMatchers } = require('app-builder-lib/out/fileMatcher');
const root = path.dirname(__dirname);
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const pkg = JSON.parse(read('package.json'));
const props = Object.fromEntries(read('../lua-mod/gradle.properties').trim().split(/\r?\n/).map(line => line.split('=')));
const jar = props.archives_base_name + '-' + props.mod_version + '.jar';
const mod = 'resources/mods/' + jar;
const posix = path.posix;
const all = dir => fs.readdirSync(path.join(root, dir), { withFileTypes: true })
  .flatMap(e => e.isDirectory() ? all(dir + '/' + e.name) : [dir + '/' + e.name]);
const actual = ['package.json', ...['main', 'ui', 'resources'].flatMap(all)];
// Example scripts stay out of the packaged launcher. Only the libraries for require ship with it.
const required = new Set(['package.json', 'resources/imports/imports.json', mod]);
function mainFile(file) {
  if (required.has(file)) return;
  required.add(file);
  const source = read(file);
  for (const [, args] of source.matchAll(/path\.join\(__dirname((?:,\s*'[^']+')+)\)/g)) {
    const parts = [...args.matchAll(/'([^']+)'/g)].map(m => m[1]);
    const target = posix.join(posix.dirname(file), ...parts);
    if (target !== 'resources' && !target.endsWith('.js')) required.add(target);
  }
  for (const [, id] of source.matchAll(/\brequire\(\s*['"]([^'"]+)['"]\s*\)/g)) {
    if (isBuiltin(id) || id === 'electron' || id === 'original-fs') continue;
    assert.ok(id.startsWith('.'), 'Undeclared runtime dependency ' + id);
    const target = posix.join(posix.dirname(file), id);
    mainFile(posix.extname(target) ? target : target + '.js');
  }
}
mainFile(pkg.main);
mainFile('main/preload.js');
assert.ok(required.has('ui/icon-64.png') && required.has('ui/index.html'));
for (const [, file] of read('ui/index.html').matchAll(/(?:src|href)="([^"#]+)"/g)) required.add('ui/' + file);
for (const [, file] of read('ui/block-tools.js').matchAll(/'([^']+\.js)'/g)) required.add('ui/' + file);
for (const file of all('ui/vendor')) if (/\/media\/[^/]+\.(mp3|svg|png|gif)$|\/LICENSE\.txt$/i.test(file)) required.add(file);
for (const file of ['LUANCHER-FULL.md', 'LUA-API.md', 'api.json', 'completions.txt']) required.add('resources/docs/' + file);
for (const lib of JSON.parse(read('resources/imports/imports.json'))) required.add('resources/imports/' + lib.file);

function filters(config) {
  const dest = path.join(root, config.directories.output);
  const resources = path.join(dest, 'resources');
  const macroExpander = text => text.replaceAll('${version}', pkg.version);
  const info = { projectDir: root, buildResourcesDir: 'build', config, debugLogger: { isEnabled: false } };
  const main = getMainFileMatchers(root, path.join(resources, 'app'), macroExpander, config.win, { info }, dest, false);
  const extra = getFileMatchers(config, 'extraResources', resources, {
    macroExpander, customBuildOptions: config.win, globalOutDir: dest, defaultSrc: root,
  });
  assert.equal(extra.length, 1);
  assert.equal(extra[0].from, path.join(root, 'resources'));
  assert.equal(extra[0].to, path.join(resources, 'resources'));
  const check = matcher => {
    const allowed = matcher.createFilter();
    return file => allowed(path.join(root, file), { isDirectory: () => false });
  };
  const appFiles = main.map(check), loose = check(extra[0]);
  return file => file.startsWith('resources/') ? loose(file) : appFiles.some(f => f(file));
}
const included = filters(pkg.build);
const privateFiles = ['resources/scripts/hello.lua', 'resources/scripts/modmenu.lua', 'resources/scripts/pvp.lua', 'resources/scripts/aim_assist.lua', 'ui/.env',
  'main/config.json', 'resources/ai/settings.json', 'resources/scripts/private.lua',
  'main/.config.json.recovery-2026-03-15T11-00-00-000Z-00000000-0000-0000-0000-000000000000.bak',
  'resources/ai/.settings.json.recovery-2026-03-15T11-00-00-000Z-00000000-0000-0000-0000-000000000000.bak',
  'resources/mods/obsolete.jar', 'resources/luancher-bridge.json', 'resources/docs/.env',
  'resources/imports/notes.old.lua', 'ui/translate/example.test.cjs', 'ui/lang/local.test.js'];
const leaked = match => [...new Set([...actual, ...privateFiles])].filter(file => !required.has(file) && match(file));
const missing = match => [...required].filter(file => !match(file));
function proposedFilters() {
  const proposed = structuredClone(pkg.build);
  proposed.files = [...required].filter(f => !f.startsWith('resources/'));
  proposed.extraResources[0].filter = [...required].filter(f => f.startsWith('resources/')).map(f => f.slice(10));
  const allow = filters(proposed);
  assert.deepEqual(missing(allow), []);
  assert.deepEqual(leaked(allow), []);
  return { files: proposed.files, extraResources: proposed.extraResources };
}
if (process.argv.includes('--preview')) {
  console.log(JSON.stringify(proposedFilters(), null, 2));
  return;
}

test('portable and NSIS use the expected artifacts, icon, entry point and common runtime inputs', () => {
  for (const [command, targets] of [['dist', 'portable'], ['dist:setup', 'nsis'], ['dist:all', 'portable nsis']]) {
    assert.equal(pkg.scripts[command], 'electron-builder --win ' + targets);
  }
  assert.equal(pkg.build.portable.artifactName, 'Luancher.exe');
  assert.equal(pkg.build.nsis.artifactName.replace('${version}', pkg.version), 'Luancher-Setup-' + pkg.version + '.exe');
  assert.ok(fs.statSync(path.join(root, pkg.build.win.icon)).size > 0);
  assert.match(read('main/main.js'), /path\.join\(process\.resourcesPath, 'resources'\)/);
  assert.deepEqual(missing(included), []);
  for (const file of required) {
    if (file === mod && !actual.includes(mod)) continue; // Simulate the Gradle output in clean worktrees.
    assert.ok(fs.statSync(path.join(root, file)).size > 0, file);
  }
  assert.ok(!included(privateFiles[0]) && !included(privateFiles[1]));
  console.log('Expected runtime files including the generated JAR:', required.size);
});
test('release inputs exclude tests, private data and stale JARs', () => {
  assert.deepEqual(leaked(included), [], 'Unexpected packaged paths (real files and synthetic probes): ' + leaked(included).join(', '));
});
test('portable helper and manual instructions stage the current Gradle artifact', () => {
  assert.equal(pkg.version, props.mod_version);
  assert.match(read('../README.md'), new RegExp('build[\\\\/]libs[\\\\/]' + jar.replaceAll('.', '\\.')));
  const bat = read('../update-exe.bat');
  assert.match(bat, /findstr \/b "mod_version=" gradle\.properties/);
  assert.match(bat, /build\\libs\\luancher-lua-%MODVER%\.jar/);
});
test('in-memory allowlist keeps both runtime trees and rejects every private probe', () => {
  proposedFilters();
});
