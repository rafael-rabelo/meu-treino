// Mock mínimo do Apps Script (SpreadsheetApp etc.) para testar o servidor fora do Google
const vm = require('vm'), fs = require('fs'), path = require('path');
function makeSheet(name, values, merges, id) {
  let v = values.map(r => r.slice());
  const sh = {
    getName: () => name, setName(n) { name = n; return sh; }, getSheetId: () => id,
    getMaxRows: () => 1000, setFrozenRows() {}, getLastRow: () => v.length,
    appendRow(r) { v.push(r.slice()); return sh; }, deleteRow(i) { v.splice(i - 1, 1); },
    getDataRange() {
      const w = Math.max(1, ...v.map(r => r.length));
      const full = v.map(r => { const a = r.slice(); while (a.length < w) a.push(''); return a; });
      return { getValues: () => full.map(r => r.slice()), getDisplayValues: () => full.map(r => r.map(x => String(x))),
        getMergedRanges: () => (merges || []).map(m => ({ getRow: () => m[0] + 1, getColumn: () => m[1] + 1, getNumRows: () => m[2], getNumColumns: () => m[3] })) };
    },
    getRange(r, c) {
      return { setNumberFormat() { return this; },
        setValues(vals) { vals.forEach((row, i) => { while (v.length < r + i) v.push([]); row.forEach((x, j) => { v[r + i - 1][c + j - 1] = x; }); }); },
        setValue(x) { while (v.length < r) v.push([]); v[r - 1][c - 1] = x; } };
    },
  };
  return sh;
}
function makeSS(id, sheets) {
  return { getId: () => id, getUrl: () => 'mock://' + id, getSheets: () => sheets, getSheetByName: n => sheets.find(s => s.getName() === n),
    insertSheet(n) { const s = makeSheet(n, [], [], sheets.length); sheets.push(s); return s; } };
}
module.exports = function load(codePaths, fixture, key) {
  const files = { TRAINER: makeSS('TRAINER', [makeSheet('Página1', fixture.values, fixture.merges, 0)]) };
  const props = {};
  const ctx = {
    console, Logger: { log: (x) => console.log('[Logger]', x) },
    SpreadsheetApp: { openById: id => files[id] || files.TRAINER, create: () => (files.LOG = makeSS('LOG', [makeSheet('Sheet1', [], [], 0)])) },
    PropertiesService: { getScriptProperties: () => ({ getProperty: k => props[k] || null, setProperty: (k, v) => { props[k] = v; } }) },
    LockService: { getScriptLock: () => ({ waitLock() {}, releaseLock() {} }) },
    ContentService: { MimeType: { JSON: 'json' }, createTextOutput: t => ({ setMimeType() { return this; }, getContent: () => t }) },
  };
  vm.createContext(ctx);
  let code = codePaths.map(p => fs.readFileSync(p, 'utf8')).join('\n');
  if (key) code = code.replace(/const KEY = '[^']*';/, "const KEY = '" + key + "';");
  vm.runInContext(code, ctx);
  return ctx;
};
