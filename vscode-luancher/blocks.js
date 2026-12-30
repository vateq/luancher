'use strict';
// The mBlock editor: .mblock, .block and .blocks.lua files open as blocks (the launcher's ScratchCode editor, Blockly).
// The file stays a normal Lua script with the blocks saved in a comment at the end, so the game runs it as it is.
// Every change to the blocks rewrites the document (undo, dirty dot and Ctrl+S work like in a text file).
const vscode = require('vscode');
const path = require('path');
const fs = require('fs');

const SCRIPTS = [
  'blockly/blockly_compressed.js', 'blockly/blocks_compressed.js', 'blockly/lua_compressed.js', 'blockly/en.js',
  'luaparse.js', 'translate/apiblocks.js', 'translate/blockdefs.js', 'translate/blockgen.js', 'translate/lua2blocks.js',
  'scratch.js',
];

function nonce() {
  let s = '';
  const abc = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';
  for (let i = 0; i < 32; i++) s += abc[Math.floor(Math.random() * abc.length)];
  return s;
}

class BlocksEditorProvider {
  constructor(context, api) {
    this.context = context;
    this.api = api;           // { runFile(uri), resetGame() }
    const packed = available(context);
    const ui = path.join(context.extensionPath, '..', 'launcher-app', 'ui');
    this.root = vscode.Uri.file(packed ? path.join(context.extensionPath, 'blocks') : ui);
    this.devEditor = packed ? null : vscode.Uri.file(path.join(context.extensionPath, 'webview'));
  }

  html(webview, fileName) {
    const n = nonce();
    const src = file => {
      const root = this.devEditor && file === 'editor.js' ? this.devEditor : this.root;
      if (this.devEditor && file.startsWith('blockly/')) file = 'vendor/' + file;
      if (this.devEditor && file === 'luaparse.js') file = 'vendor/luaparse/luaparse.js';
      return webview.asWebviewUri(vscode.Uri.joinPath(root, ...file.split('/'))).toString();
    };
    const media = src('blockly/media') + '/';
    return `<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src ${webview.cspSource} data:; media-src ${webview.cspSource}; style-src ${webview.cspSource} 'unsafe-inline'; font-src ${webview.cspSource}; script-src 'nonce-${n}' ${webview.cspSource};">
<style>
  :root { --accent: #5b8cff; }
  html, body { margin: 0; padding: 0; height: 100%; overflow: hidden; background: #0f1218; color: #e8ebf2; font: 12px 'Segoe UI', system-ui, sans-serif; }
  #bar { display: flex; gap: 6px; align-items: center; height: 34px; padding: 0 8px; background: #151922; border-bottom: 1px solid #262d3d; }
  #bar button { background: #232a3a; color: #e8ebf2; border: 1px solid #313a50; border-radius: 5px; padding: 4px 10px; cursor: pointer; font: inherit; }
  #bar button:hover { border-color: var(--accent); }
  #bar button.primary { background: var(--accent); border-color: var(--accent); color: #fff; }
  #bar .name { margin-left: 6px; color: #9aa4b8; }
  #bar .spacer { flex: 1; }
  #wrap { position: absolute; top: 35px; left: 0; right: 0; bottom: 0; display: flex; }
  #blocks { flex: 1; position: relative; }
  #lua { width: 38%; display: none; border-left: 1px solid #262d3d; background: #10131a; overflow: auto; margin: 0; padding: 10px; font: 12px Consolas, monospace; color: #cdd6e6; white-space: pre; }
  #lua.on { display: block; }
  #msg { position: absolute; left: 50%; top: 45%; transform: translate(-50%, -50%); text-align: center; color: #9aa4b8; display: none; max-width: 480px; }
  #msg button { margin-top: 10px; }
</style></head>
<body>
<div id="bar">
  <button class="primary" id="run" title="Save and run in the game (F5)">&#9654; Execute</button>
  <button id="reset" title="Stop this script and undo its game changes">Clear</button>
  <button id="tidy" title="Put the blocks in a tidy column">Tidy up</button>
  <button id="showLua" title="The Lua the blocks make">Show Lua</button>
  <button id="text" title="Open the file as text">Open as text</button>
  <span class="name">${fileName.replace(/[<>&]/g, '')}</span>
  <span class="spacer"></span>
</div>
<div id="wrap"><div id="blocks"></div><pre id="lua"></pre></div>
<div id="msg"></div>
<script nonce="${n}">window.BLOCKLY_MEDIA = ${JSON.stringify(media)};</script>
${SCRIPTS.map(f => `<script nonce="${n}" src="${src(f)}"></script>`).join('\n')}
<script nonce="${n}" src="${src('editor.js')}"></script>
</body></html>`;
  }

  async resolveCustomTextEditor(document, panel) {
    const name = path.basename(document.fileName);
    if (this.devEditor && !fs.existsSync(path.join(this.root.fsPath, 'scratch.js'))) {
      panel.webview.html = '<p>Missing block editor files. Reinstall the Luancher VSIX or use Open as text.</p>';
      return;
    }
    panel.webview.options = { enableScripts: true, localResourceRoots: [this.root, this.devEditor].filter(Boolean) };
    panel.webview.html = this.html(panel.webview, name);
    let lastSent = null;      // the text the webview made last (so its own edits are not sent back)
    let ready = false;

    const norm = t => t.split('\r\n').join('\n');
    const sendText = () => {
      const text = norm(document.getText());
      if (text === lastSent) return;
      lastSent = text;
      panel.webview.postMessage({ type: 'load', text, name });
    };

    const changeSub = vscode.workspace.onDidChangeTextDocument(e => {
      if (e.document.uri.toString() === document.uri.toString() && ready && e.contentChanges.length) sendText();
    });
    panel.onDidDispose(() => changeSub.dispose());

    // Webview events can arrive while a workspace edit is still in flight.
    // Execute must wait for all preceding edits and never run stale source.
    let pending = Promise.resolve();
    let unapplied = false;
    async function receive(msg) {
      switch (msg.type) {
        case 'ready':
          ready = true;
          lastSent = null;
          sendText();
          break;
        case 'edit': {
          unapplied = false;
          if (norm(msg.text) === norm(document.getText())) return;
          unapplied = true;
          lastSent = norm(msg.text);
          const edit = new vscode.WorkspaceEdit();
          edit.replace(document.uri, new vscode.Range(0, 0, document.lineCount, 0), msg.text);
          if (!(await vscode.workspace.applyEdit(edit))) {
            lastSent = null;
            vscode.window.showErrorMessage('Could not update the script. Check whether the file is read-only and retry before executing.');
          } else unapplied = false;
          break;
        }
        case 'run':
          if (unapplied) return vscode.window.showWarningMessage('Execution cancelled. Fix the file permissions and edit the blocks again to sync the Lua source.');
          // Execute already saves dirty documents. A second save could also trigger Run on Save.
          await this.api.runFile(document.uri);
          break;
        case 'reset':
          await this.api.resetGame(document.uri);
          break;
        case 'text':
          vscode.commands.executeCommand('vscode.openWith', document.uri, 'default');
          break;
        case 'error':
          vscode.window.showErrorMessage('Luancher blocks: ' + msg.text);
          break;
      }
    }
    panel.webview.onDidReceiveMessage(msg => {
      pending = pending.then(() => receive.call(this, msg)).catch(error => {
        lastSent = null;
        vscode.window.showErrorMessage('Luancher blocks: ' + error.message);
      });
      return pending;
    });
  }
}

function register(context, api) {
  const provider = new BlocksEditorProvider(context, api);
  context.subscriptions.push(
    vscode.window.registerCustomEditorProvider('luancher.blocks', provider, {
      webviewOptions: { retainContextWhenHidden: true },
      supportsMultipleEditorsPerDocument: false,
    }),
    vscode.commands.registerCommand('luancher.openBlocks', uri => {
      uri = uri instanceof vscode.Uri ? uri : vscode.window.activeTextEditor && vscode.window.activeTextEditor.document.uri;
      if (!uri) return vscode.window.showInformationMessage('Open a block script first or create one with Luancher: New script.');
      return vscode.commands.executeCommand('vscode.openWith', uri, 'luancher.blocks');
    }),
    vscode.commands.registerCommand('luancher.openAsText', uri => {
      const tab = vscode.window.tabGroups && vscode.window.tabGroups.activeTabGroup.activeTab;
      uri = uri instanceof vscode.Uri ? uri : tab && tab.input && tab.input.uri;
      if (!uri) return vscode.window.showInformationMessage('Open a block script to view its Lua source.');
      return vscode.commands.executeCommand('vscode.openWith', uri, 'default');
    }),
  );
  return provider;
}

// The blocks files are packed from the launcher (launcher-app/ui) by tools/make-vsix.py; in a dev checkout they are
// read from there directly when the blocks folder is missing.
function available(context) {
  return fs.existsSync(path.join(context.extensionPath, 'blocks', 'scratch.js'));
}

module.exports = { register, available };
