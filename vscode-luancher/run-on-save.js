'use strict';
const { SCRIPT_RE } = require('./templates');

// A save caused by Execute or Debug must not start another run.
function createSaveRuns(enabled, instanceOfFile, runUri) {
  const timers = new Map(), explicit = new Set();
  function cancel(doc) {
    clearTimeout(timers.get(doc));
    timers.delete(doc);
  }
  async function saveBeforeRun(doc) {
    cancel(doc);
    if (!doc.isDirty) return true;
    explicit.add(doc);
    try { return await doc.save(); }
    finally { explicit.delete(doc); }
  }
  function saved(doc) {
    cancel(doc);
    if (explicit.has(doc) || !enabled() || !SCRIPT_RE.test(doc.fileName) || !instanceOfFile(doc.fileName)) return;
    timers.set(doc, setTimeout(() => {
      timers.delete(doc);
      if (enabled() && !doc.isDirty && !doc.isClosed) runUri(doc.uri);
    }, 150));
  }
  function dispose() { for (const doc of timers.keys()) cancel(doc); }
  return { saved, cancel, saveBeforeRun, dispose };
}

module.exports = { createSaveRuns };
