'use strict';
// Launcher updates from GitHub Releases: check the newest release, download the right file and swap it in.
// Installed launcher: runs the new Luancher-Setup-<v>.exe. Portable: downloads Luancher-Portable-<v>.exe and a small
// script replaces the running exe once the launcher has closed, then starts it again.
const { app, shell } = require('electron');
const fs = require('fs');
const fsp = fs.promises;
const os = require('os');
const path = require('path');
const { spawn } = require('child_process');
const net = require('./net');
const paths = require('./paths');
const previous = require('./previous-version');
const storage = require('./update-storage');
const local = require('./local-files');
const recovery = require('./recovery');

const REPO = 'vateq/luancher';

function newer(a, b) {
  const pa = String(a).replace(/^v/, '').split('.').map(n => parseInt(n, 10) || 0);
  const pb = String(b).replace(/^v/, '').split('.').map(n => parseInt(n, 10) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    if ((pa[i] || 0) !== (pb[i] || 0)) return (pa[i] || 0) > (pb[i] || 0);
  }
  return false;
}

const portableExe = () => process.env.PORTABLE_EXECUTABLE_FILE || '';

let cached = null;
async function check() {
  const rel = await net.getJson(`https://api.github.com/repos/${REPO}/releases/latest`);
  const version = String(rel.tag_name || '').replace(/^v/, '');
  const assets = rel.assets || [];
  const pick = re => assets.find(a => re.test(a.name) && a.browser_download_url?.startsWith('https://github.com/' + REPO + '/releases/download/'));
  const setup = pick(/^Luancher-Setup-[\w.-]+\.exe$/i);
  const portable = pick(/^Luancher-Portable-[\w.-]+\.exe$/i) || pick(/^Luancher\.exe$/i);
  cached = {
    current: app.getVersion(),
    version,
    available: !!version && newer(version, app.getVersion()),
    notes: String(rel.body || '').slice(0, 4000),
    page: `https://github.com/${REPO}/releases/latest`,
    setupUrl: setup?.browser_download_url || '',
    portableUrl: portable?.browser_download_url || '',
    asset: portableExe() ? portable : setup,
    portable: !!portableExe(),
    canInstall: app.isPackaged,
  };
  return cached;
}

async function install(onProgress) {
  const info = cached && cached.available ? cached : await check();
  if (!info.available) throw new Error('Luancher is up to date');
  if (!app.isPackaged) { shell.openExternal(info.page); return 'page'; }
  const portable = portableExe();
  const asset = info.asset;
  const url = asset?.browser_download_url;
  if (!url || !!portable !== info.portable) { shell.openExternal(info.page); return 'page'; }
  const sha256 = /^sha256:([a-f0-9]{64})$/i.exec(info.asset.digest || '')?.[1];
  if (!sha256 || !(info.asset.size > 0)) { shell.openExternal(info.page); return 'page'; }
  try {
    return await prepare(info, portable, sha256.toLowerCase(), onProgress);
  } catch (e) { throw net.explain(e); }
}

async function prepare(info, portable, sha256, onProgress) {
  const asset = info.asset;
  const dir = await storage.downloadFolder(paths.root, info, sha256);
  const file = path.join(dir, info.asset.name);
  const release = recovery.acquire(file, file + '.part');
  try {
    for (const candidate of [file, file + '.part']) {
      try { if ((await local.regular(candidate)).nlink !== 1) throw Error(local.unsafe); }
      catch (e) { if (e.code !== 'ENOENT') throw e; }
    }
    onProgress?.('download');
    // Keep an incomplete transfer under its digest, so retries can resume.
    await net.download({ url: asset.browser_download_url, dest: file, size: asset.size, sha256 });
    if (!await net.isValid(file, null, asset.size, sha256)) throw new Error('Checksum mismatch. Retry the download.');
    await previous.save(paths.root, portable || app.getPath('exe'), !!portable, app.getVersion());
    onProgress?.('install');
    return await handoff(file, asset.size, sha256, portable);
  } finally { release(); }
}

async function handoff(file, size, sha256, portable) {
  const launch = async (exe, args, options) => {
    const child = spawn(exe, args, { ...options, detached: true, stdio: 'ignore' });
    await require('events').once(child, 'spawn');
    child.unref();
  };
  if (portable) {
    // Verify a same-volume copy before asking the current launcher to exit.
    const stage = portable + '.' + require('node:crypto').randomUUID() + '.new';
    const dir = await fsp.mkdtemp(path.join(os.tmpdir(), 'luancher-update-'));
    const cmd = path.join(dir, 'swap.cmd');
    let copied = false;
    try {
      await fsp.copyFile(file, stage, fs.constants.COPYFILE_EXCL);
      copied = true;
      if (!await net.isValid(stage, null, size, sha256)) throw new Error('Checksum mismatch. Retry the download.');
      await fsp.writeFile(cmd, [
        '@echo off',
        `:wait`,
        `tasklist /FI "PID eq ${process.pid}" 2>nul | find "${process.pid}" >nul && (timeout /t 1 /nobreak >nul & goto wait)`,
        'set /a tries=0',
        ':replace',
        'move /y "%STAGE_EXE%" "%OLD_EXE%" >nul 2>nul && goto ready',
        'set /a tries+=1',
        'if %tries% geq 20 goto fallback',
        'waitfor /t 1 LuancherPortableRetry >nul 2>nul',
        'goto replace',
        ':fallback',
        'del "%STAGE_EXE%" >nul 2>nul',
        ':ready',
        'start "" "%OLD_EXE%"',
        'del "%~f0"',
      ].join('\r\n'));
      await launch('cmd.exe', ['/d', '/v:off', '/c', 'swap.cmd'], {
        cwd: dir, windowsHide: true, env: { ...process.env, OLD_EXE: portable, STAGE_EXE: stage },
      });
    } catch (e) {
      if (copied) await fsp.unlink(stage).catch(() => {});
      await fsp.unlink(cmd).catch(() => {});
      await fsp.rmdir(dir).catch(() => {});
      throw e;
    }
  } else {
    await launch(file, []);
  }
  setTimeout(() => app.quit(), 400);
  return 'restart';
}

async function previousVersion(reveal = false) {
  if (!app.isPackaged) return null;
  const value = await previous.previous(paths.root, !!portableExe(), app.getVersion(), reveal);
  if (!reveal) return value;
  shell.showItemInFolder(value);
}

let cleanup;
function ready() {
  if (!app.isPackaged) return;
  const exe = portableExe();
  return cleanup ??= storage.prune(paths.root, !!exe, app.getVersion(), exe || app.getPath('exe'), newer)
    .catch(() => { /* missing, inaccessible or untrusted folders are left alone */ });
}
module.exports = { check, install, newer, previousVersion, ready };
