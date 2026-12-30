'use strict';

// Load the Blockly runtime and its dependent generators in order. A failed
// fetch retries only the missing files, never a second copy of Blockly.
(() => {
  const sources = [
    'vendor/blockly/blockly_compressed.js',
    'vendor/blockly/blocks_compressed.js',
    'vendor/blockly/lua_compressed.js',
    'vendor/blockly/en.js',
    'translate/apiblocks.js',
    'translate/blockdefs.js',
    'translate/blockgen.js',
    'translate/lua2blocks.js',
    'scratch.js',
  ];
  let loaded = 0, pending;
  async function load() {
    for (; loaded < sources.length; loaded++) {
      await new Promise((resolve, reject) => {
        const tag = document.createElement('script');
        tag.src = sources[loaded];
        tag.onload = resolve;
        tag.onerror = () => { tag.remove(); reject(new Error('Could not load the editor tools. Restart Luancher and try again.')); };
        document.head.append(tag);
      });
    }
  }
  window.loadBlockTools = () => pending ??= load().catch(error => { pending = null; throw error; });
})();
