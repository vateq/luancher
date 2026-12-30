'use strict';
const ACCENT_NOW = () => getComputedStyle(document.documentElement).getPropertyValue('--accent').trim() || '#3ddc84';
// ScratchCode addon: build scripts from blocks (Blockly). A block script is saved as a normal Lua file
// (name.blocks.lua): the Lua the blocks make, plus the blocks themselves in a comment at the end, so the game runs it
// like any script and the launcher can open the blocks again.
(function () {

  const { KEYS, COLORS, defs, toolbox, patchGenerator, header, MARK, END } = window.CodeTranslate.BLOCKS;
  const isBlockFile = name => /\.(blocks\.lua|mblock|block)$/i.test(name || '');

  // ------------------------------------------------------------------ setup
  let ready = false, workspace = null, onChange = null;
  function setup() {
    if (ready) return true;
    if (!window.Blockly || !window.lua) return false;
    const B = window.Blockly, gen = window.lua.luaGenerator;
    for (const [type, json] of defs) B.Blocks[type] = { init() { this.jsonInit(json); } };
    // the Lua of the blocks (Blockly's generators, changed for Lua 5.1, plus ours)
    if (!gen.__luancherPatched) { patchGenerator(gen); gen.__luancherPatched = true; }
    // no "Describe this function..." comment on new function blocks
    B.Msg.PROCEDURES_DEFNORETURN_COMMENT = '';
    B.Msg.PROCEDURES_DEFRETURN_COMMENT = '';
    B.Theme.defineTheme('luancher', {
      name: 'luancher', base: B.Themes.Classic,
      componentStyles: {
        workspaceBackgroundColour: '#0f1218', toolboxBackgroundColour: '#151922', toolboxForegroundColour: '#e8ebf2',
        flyoutBackgroundColour: '#1b2030', flyoutForegroundColour: '#e8ebf2', flyoutOpacity: 0.97, scrollbarColour: '#313a50',
        insertionMarkerColour: ACCENT_NOW(), insertionMarkerOpacity: 0.4, scrollbarOpacity: 0.8, cursorColour: ACCENT_NOW(),
      },
      fontStyle: { family: 'Segoe UI, system-ui, sans-serif', size: 11 },
    });
    ready = true;
    return true;
  }

  function mount(div, change) {
    if (!setup()) throw new Error('The block editor did not load');
    onChange = change;
    if (workspace) return workspace;
    workspace = window.Blockly.inject(div, {
      toolbox, theme: 'luancher', media: window.BLOCKLY_MEDIA || 'vendor/blockly/media/', renderer: 'zelos', trashcan: true, sounds: false,
      grid: { spacing: 24, length: 2, colour: '#1f2533', snap: true },
      zoom: { controls: true, wheel: true, startScale: 0.75, maxScale: 2, minScale: 0.3, scaleSpeed: 1.15 },
      move: { scrollbars: true, drag: true, wheel: false },
    });
    workspace.addChangeListener(e => { if (!e.isUiEvent && onChange) onChange(); });
    return workspace;
  }

  // Lua made by blockgen.js (the same code the game uses), or by Blockly when that fails
  function toLua(name) {
    const state = window.Blockly.serialization.workspaces.save(workspace);
    try {
      return window.CodeTranslate.blocksFile(state, name).split('\n' + MARK)[0].replace(/\n+$/, '\n');
    } catch (e) {
      console.error('blockgen:', e);
      const gen = window.lua.luaGenerator;
      let code = gen.workspaceToCode(workspace).replace(/\n{3,}/g, '\n\n').trim();
      if (!code) code = '-- (no blocks yet: drag an event from "Events", then put blocks inside it)';
      return header(name) + code + '\n';
    }
  }

  function serialize(name) {
    const state = window.Blockly.serialization.workspaces.save(workspace);
    // A block field must never end the Lua long comment. Escape overlapping terminators too.
    const json = JSON.stringify(state).replace(/\](?===\])/g, '\\u005d');
    return toLua(name) + '\n' + MARK + '\n' + json + '\n' + END + '\n';
  }

  // the blocks saved in a file, or null
  function blocksOf(text) {
    if (!text) return null;
    const line = text.lastIndexOf('\n' + MARK);
    const i = line >= 0 ? line + 1 : text.indexOf(MARK);
    if (i < 0) return null;
    const start = i + MARK.length, first = text.indexOf(END, start);
    try { return JSON.parse(text.slice(start, first < 0 ? undefined : first)); }
    catch {
      // Older files could contain a literal terminator inside a JSON field.
      const last = text.lastIndexOf(END);
      if (last <= first) return null;
      try { return JSON.parse(text.slice(start, last)); } catch { return null; }
    }
  }

  function load(text) {
    const state = blocksOf(text);
    window.Blockly.Events.disable();
    try {
      workspace.clear();
      if (state) window.Blockly.serialization.workspaces.load(state, workspace);
    } finally { window.Blockly.Events.enable(); }
    window.Blockly.svgResize(workspace);
    showStart();
  }

  const STARTER = {
    blocks: { languageVersion: 0, blocks: [
      { type: 'lc_on_start', x: 40, y: 40, inputs: { DO: { block: { type: 'lc_show', inputs: { TEXT: { shadow: { type: 'text', fields: { TEXT: 'My block script is running!' } } } } } } } },
      { type: 'lc_on_key', x: 40, y: 170, fields: { KEY: 'R', MODE: 'Press' }, inputs: { DO: { block: { type: 'controls_if',
        inputs: { IF0: { block: { type: 'lc_exists', inputs: { THING: { block: { type: 'lc_nearest', fields: { KIND: 'player' }, inputs: { RANGE: { shadow: { type: 'math_number', fields: { NUM: 6 } } } } } } } } },
          DO0: { block: { type: 'lc_show', inputs: { TEXT: { block: { type: 'text_join', extraState: { itemCount: 2 }, inputs: {
            ADD0: { block: { type: 'text', fields: { TEXT: 'Nearest player: ' } } },
            ADD1: { block: { type: 'lc_entity_prop', fields: { PROP: 'Name' }, inputs: { TARGET: { block: { type: 'lc_nearest', fields: { KIND: 'player' }, inputs: { RANGE: { shadow: { type: 'math_number', fields: { NUM: 6 } } } } } } } } } } } } } } } } } } } },
    ] },
  };

  function starterFile(name) {
    return window.CodeTranslate.blocksFile(STARTER, name);
  }

  // blocks made by the language switch: load them and tidy them into a column
  function loadState(state) {
    window.Blockly.Events.disable();
    try {
      workspace.clear();
      window.Blockly.serialization.workspaces.load(state, workspace);
      workspace.cleanUp();
    } finally { window.Blockly.Events.enable(); }
    window.Blockly.svgResize(workspace);
    showStart();
  }

  // show the first blocks at the top left (the middle of a big script is not a good start)
  function showStart() {
    const first = workspace.getTopBlocks(true)[0];
    if (!first) { workspace.scrollCenter(); return; }
    const xy = first.getRelativeToSurfaceXY();
    const s = workspace.scale;
    workspace.scroll(24 - xy.x * s, 24 - xy.y * s);
  }

  function resize() { if (workspace) window.Blockly.svgResize(workspace); }

  window.ScratchCode = {
    isBlockFile, blocksOf, mount, load, loadState, serialize, toLua: name => toLua(name), starterFile: name => { setup(); return starterFile(name); }, resize,
    available: () => setup(), meta: { keys: KEYS.map(k => k[1]), colors: COLORS },
  };
})();
