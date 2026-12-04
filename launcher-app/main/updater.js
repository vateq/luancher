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
  const pick = re => (assets.find(a => re.test(a.name)) || {}).browser_download_url || '';
  cached = {
    current: app.getVersion(),
    version,
    available: !!version && newer(version, app.getVersion()),
    notes: String(rel.body || '').slice(0, 4000),
    page: rel.html_url || `https://github.com/${REPO}/releases/latest`,
    setupUrl: pick(/^Luancher-Setup-.*\.exe$/),
    portableUrl: pick(/^Luancher-Portable-.*\.exe$/),
    portable: !!portableExe(),
    canInstall: app.isPackaged,
  };
  return cached;
}

async function install(onProgress) {
  const info = cached && cached.available ? cached : await check();
  if (!info.available) throw new Error('Luancher is up to date');
  if (!app.isPackaged) { shell.openExternal(info.page); return 'page'; }
  const dir = path.join(os.tmpdir(), 'luancher-update');
  await fsp.mkdir(dir, { recursive: true });
  const portable = portableExe();
  const url = portable ? info.portableUrl : info.setupUrl;
  if (!url) { shell.openExternal(info.page); return 'page'; }
  const file = path.join(dir, path.basename(new URL(url).pathname));
  if (onProgress) onProgress('download');
  await net.download({ url, dest: file });
  if (onProgress) onProgress('install');
  if (portable) {
    // wait for this process to exit, copy the new exe over the old one, start it
    const cmd = path.join(dir, 'swap.cmd');
    await fsp.writeFile(cmd, [
      '@echo off',
      `:wait`,
      `tasklist /FI "PID eq ${process.pid}" 2>nul | find "${process.pid}" >nul && (timeout /t 1 /nobreak >nul & goto wait)`,
      `copy /y "${file}" "${portable}" >nul`,
      `start "" "${portable}"`,
      'del "%~f0"',
    ].join('\r\n'));
    spawn('cmd.exe', ['/c', cmd], { detached: true, stdio: 'ignore', windowsHide: true }).unref();
  } else {
    spawn(file, [], { detached: true, stdio: 'ignore' }).unref();
  }
  setTimeout(() => app.quit(), 400);
  return 'restart';
}

module.exports = { check, install, newer };
