'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { catalog, search } = require('../launcher-app/ui/docs-view');
const api = require('../launcher-app/resources/docs/api.json');
function benchmark() {
  const cases = fs.readFileSync(__dirname + '/docs-search.txt', 'utf8').trim().split(/\r?\n/)
    .filter(row => row && !row.startsWith('#')).map(row => row.split('|'));
  const entries = catalog({ ...api, guide: api.guideMarkdown });
  const messages = entries.filter(e => e.kind === 'error');
  const keys = new Set(entries.map(e => e.key));
  const unknown = cases.filter(([key]) => !keys.has(key));
  assert.deepEqual(unknown, []);
  assert(cases.length >= 60);
  assert.equal(new Set(cases.map(row => row[1])).size, cases.length);
  const times = [], failures = [];
  let first = 0;
  for (const [key, query] of cases) {
    const start = performance.now();
    const top = search(entries, query, messages).slice(0, 3).map(e => e.key);
    times.push(performance.now() - start);
    if (!top.includes(key)) failures.push(query);
    if (top[0] === key) first++;
  }
  times.sort((a,b) => a - b);
  console.log('Search on ' + entries.length + ' entries. Top 1 ' + first + ', top 3 ' +
    (cases.length - failures.length) + '/' + cases.length + ', median ' + times[times.length >> 1].toFixed(2) +
    ' ms, p95 ' + times[Math.floor(times.length * 0.95)].toFixed(2) + ' ms.');
  if (failures.length) console.log('Missed:', failures.join(', '));
  return failures;
}
if (require.main === module) assert.deepEqual(benchmark(), []);
module.exports = benchmark;
