'use strict';
const path = require('path');
const os = require('os');

const appData = process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming');
// LUANCHER_HOME lets tests and portable setups keep data elsewhere.
const root = process.env.LUANCHER_HOME || path.join(appData, 'Luancher');

module.exports = {
  root,
  config: path.join(root, 'config.json'),
  versions: path.join(root, 'versions'),
  libraries: path.join(root, 'libraries'),
  assets: path.join(root, 'assets'),
  runtime: path.join(root, 'runtime'),
  instances: path.join(root, 'instances'),
  logs: path.join(root, 'logs'),
  /** The official launcher's folder, used only as a read-only source of already-downloaded files. */
  officialMinecraft: path.join(appData, '.minecraft'),
  instanceDir: id => path.join(root, 'instances', id),
};
