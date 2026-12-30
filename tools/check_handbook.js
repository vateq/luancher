'use strict';
// Check only the rendered reference. A name occurring in an example or in a
// different service must not hide a missing declaration or explanation.
const assert = require('node:assert/strict');

function reference(markdown) {
  const entries = new Map();
  let section, owner, fenced = false;
  for (const line of markdown.split(/\r?\n/)) {
    if (line.startsWith('```')) { fenced = !fenced; continue; }
    if (fenced) continue;
    if (line.startsWith('## ')) { section = line.slice(3); owner = ''; }
    if (line.startsWith('### ')) owner = line.slice(4);
    const row = line.match(/^- `([^`]+)`\s*(.*)$/);
    if (!row) continue;
    const [, sig, desc] = row;
    const name = sig.split('(')[0];
    if (section === 'Services' || section === 'Objects') {
      if (sig.includes(' : ')) {
        const [names, type] = sig.split(' : ');
        for (const field of names.split(', ')) entries.set(owner + '.' + field, { desc, type });
      } else if (sig.includes('(')) {
        const key = section === 'Services' ? owner + '.' + name.replace(/^\w+\./, '').replace(/:Connect$/, '') : name.replace(/^\w+/, owner);
        entries.set(key, { desc, type: name.endsWith(':Connect') ? 'Signal' : 'function' });
      }
    } else if (section === 'Runtime and game tree') entries.set(name, { desc });
    else if (section === 'Libraries') entries.set('require.' + owner + name.replace(/^\w+/, ''), { desc });
    else if (section === 'Enums') {
      for (const member of desc.replace(/^— /, '').split(', ')) entries.set(name + '.' + member.split('=')[0], { desc });
    }
  }
  return entries;
}

function checkHandbook(markdown, tasks) {
  const entries = reference(markdown);
  const errors = [];
  for (const task of tasks) {
    const descriptions = [];
    function check(call) {
      if (!entries.has(call) && /:(Connect|Once)$/.test(call)) {
        const [base, method] = call.split(':');
        if (entries.get(base)?.type === 'Signal') {
          check(base);
          check('Signal:' + method);
          return;
        }
      }
      const entry = entries.get(call);
      if (!entry || !/[a-zA-Z]{3}/.test(entry.desc)) errors.push(task.id + ' missing name or explanation for ' + call);
      else if (!['print', 'wait', 'waitTicks', 'pcall'].includes(call)) descriptions.push(entry.desc);
    }
    task.requiredCalls.forEach(check);
    for (const member of task.requiredMembers || []) {
      if (!entries.has(member)) errors.push(task.id + ' missing member ' + member);
    }
    // A user should be able to find at least one entry from the task wording alone.
    const terms = task.prompt.toLowerCase().match(/[a-z]{4,}/g) || [];
    const words = descriptions.join(' ').toLowerCase();
    if (!terms.some(term => {
      const stem = term.replace(/(?:ing|es|s)$/, '').slice(0, 7);
      return stem.length >= 4 && !/^(?:this|that|with|when|your|from|then|them|using|without|print|show|read|after|first|before|and|current|make|only|into|each|under|return|value|once)$/.test(term)
        && words.includes(stem);
    })) errors.push(task.id + ' lacks a topic match');
  }
  assert.deepEqual(errors, [], errors.join('\n'));
}
module.exports = { checkHandbook, reference };
