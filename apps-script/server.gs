/**
 * Meu Treino — ponte entre a planilha de treino, o app do celular e o app do relógio.
 * Roda na SUA conta Google. Só LÊ a planilha da treinadora (nunca altera).
 * Os registros dos treinos ficam numa planilha sua, "Meu Treino — registros",
 * criada automaticamente na primeira vez.
 */

const SPREADSHEET_ID = '1Pdq0UsoiSy7ovP4C1H6k84seyTpT8KGZrWO9n8mGzmA';
const SHEET_GID = 0;
const KEY = 'COLOQUE_A_CHAVE_AQUI';   // a chave real fica só no seu Apps Script

const SESSION_COLS = ['id', 'device', 'fichaId', 'period', 'ti', 'treinoName', 'startedAt', 'finishedAt', 'hrAvg', 'hrMax', 'updatedAt'];
const SET_COLS = ['id', 'sessionId', 'step', 'key', 'name', 'load', 'loadKg', 'reps', 'at', 'hr', 'device'];

// ---------------- GET ----------------
function doGet(e) {
  const p = (e && e.parameter) || {};
  if (p.key !== KEY) return json_({ error: 'unauthorized' });
  if (p.mode === 'log') return json_(readLog_());
  if (p.mode === 'watch') return json_(watchPayload_());
  return json_(readFicha_());
}

// ---------------- POST ----------------
// corpo (texto JSON): { key, sessions:[{...,sets:[...]}], deleteSessions:[ids], config:{overrides, aliases, restDefault} }
function doPost(e) {
  let body;
  try { body = JSON.parse(e.postData.contents); } catch (err) { return json_({ error: 'bad json' }); }
  if (!body || body.key !== KEY) return json_({ error: 'unauthorized' });
  const lock = LockService.getScriptLock();
  lock.waitLock(20000);
  try {
    const out = { ok: true, sessions: 0, sets: 0, deleted: 0 };
    if (body.sessions && body.sessions.length) Object.assign(out, upsert_(body.sessions));
    if (body.deleteSessions && body.deleteSessions.length) out.deleted = delete_(body.deleteSessions);
    if (body.config) saveConfig_(body.config);
    return json_(out);
  } finally {
    lock.releaseLock();
  }
}

/** Rode esta função uma vez no editor para autorizar e testar. */
function testar() {
  const f = readFicha_();
  Logger.log('Ficha: ' + f.values.length + ' linhas, ' + f.merges.length + ' células mescladas');
  const w = watchPayload_();
  Logger.log('Ficha atual: ' + (w.ficha ? w.ficha.period : '—') + ' | registros: ' + logBook_().getUrl());
}

// ---------------- planilha da treinadora ----------------
function readFicha_() {
  const ss = SpreadsheetApp.openById(SPREADSHEET_ID);
  const sheet = ss.getSheets().filter(function (s) { return s.getSheetId() === SHEET_GID; })[0] || ss.getSheets()[0];
  const range = sheet.getDataRange();
  const values = range.getDisplayValues().map(function (row) {
    while (row.length && row[row.length - 1] === '') row.pop();
    return row;
  });
  const merges = range.getMergedRanges().map(function (m) {
    return [m.getRow() - 1, m.getColumn() - 1, m.getNumRows(), m.getNumColumns()];
  });
  return { sheet: sheet.getName(), fetchedAt: new Date().toISOString(), values: values, merges: merges };
}

// ---------------- resumo para o relógio ----------------
function watchPayload_() {
  const raw = readFicha_();
  const parsed = TreinoParser.parse(raw.values, raw.merges);
  const ficha = parsed.fichas[parsed.fichas.length - 1] || null;
  const cfg = readConfig_();
  const aliases = cfg.aliases || {};
  const canon = function (k) { let g = 0; while (aliases[k] && g++ < 10) k = aliases[k]; return k; };
  const log = readLog_();

  // próxima sugestão de treino (rodízio)
  let nextTi = 0;
  if (ficha) {
    const mine = log.sessions.filter(function (s) { return s.fichaId === ficha.id && s.sets.length; })
      .sort(function (a, b) { return String(a.startedAt).localeCompare(String(b.startedAt)); });
    if (mine.length) nextTi = (Number(mine[mine.length - 1].ti) + 1) % ficha.treinos.length;
  }
  // última carga usada por exercício
  const lastUsed = {};
  log.sessions.forEach(function (s) {
    s.sets.forEach(function (st) {
      if (!st.load) return;
      const k = canon(st.key);
      if (!lastUsed[k] || String(st.at) > String(lastUsed[k].at)) lastUsed[k] = { load: st.load, at: st.at };
    });
  });
  // aplica as edições feitas no celular e anexa a última carga usada a cada exercício
  const ov = cfg.overrides || {};
  if (ficha) ficha.treinos.forEach(function (t, ti) {
    t.exercises.forEach(function (ex) {
      const o = ov[ficha.id + '|' + ti + '|' + ex.key];
      if (o) {
        if (o.name != null) ex.name = o.name;
        if (o.series != null) { ex.series = o.series; const ps = TreinoParser.parseSeries(o.series); ex.sets = ps.sets; ex.reps = ps.reps; ex.unilateral = ps.unilateral; ex.durationSec = ps.durationSec; }
        if (o.rest != null) { ex.rest = o.rest; ex.restSec = TreinoParser.parseRest(o.rest); }
        if (o.load != null) { ex.load = o.load; ex.loadKg = TreinoParser.parseLoadKg(o.load); }
        ex.edited = true;
      }
      ex.lastUsed = lastUsed[canon(ex.key)] || null;
    });
  });

  return {
    fetchedAt: raw.fetchedAt, fichaCount: parsed.fichas.length, ficha: ficha, nextTi: nextTi,
    restDefault: cfg.restDefault || 30,
  };
}

// ---------------- planilha de registros (sua) ----------------
function logBook_() {
  const props = PropertiesService.getScriptProperties();
  let id = props.getProperty('LOG_ID');
  if (id) { try { return SpreadsheetApp.openById(id); } catch (e) { id = null; } }
  const ss = SpreadsheetApp.create('Meu Treino — registros');
  // tudo como texto puro, para o Sheets não transformar "10/10" ou datas em outra coisa
  const mk = function (sh, head) { sh.getRange(1, 1, sh.getMaxRows(), Math.max(head.length, 2)).setNumberFormat('@'); sh.appendRow(head); sh.setFrozenRows(1); };
  mk(ss.getSheets()[0].setName('sessoes'), SESSION_COLS);
  mk(ss.insertSheet('series'), SET_COLS);
  mk(ss.insertSheet('config'), ['chave', 'valor']);
  props.setProperty('LOG_ID', ss.getId());
  return ss;
}

function rows_(sheet) {
  const v = sheet.getDataRange().getValues();
  const head = v.shift() || [];
  return v.map(function (r) { const o = {}; head.forEach(function (h, i) { o[h] = r[i] instanceof Date ? r[i].toISOString() : r[i]; }); return o; });
}

function readLog_() {
  const ss = logBook_();
  const sessions = rows_(ss.getSheetByName('sessoes'));
  const sets = rows_(ss.getSheetByName('series'));
  const byId = {};
  sessions.forEach(function (s) { s.sets = []; s.ti = Number(s.ti); byId[s.id] = s; });
  sets.forEach(function (st) {
    st.step = Number(st.step);
    st.loadKg = st.loadKg === '' ? null : Number(st.loadKg);
    st.hr = st.hr === '' ? null : Number(st.hr);
    if (byId[st.sessionId]) byId[st.sessionId].sets.push(st);
  });
  return { sessions: sessions };
}

function upsert_(sessions) {
  const ss = logBook_();
  const shS = ss.getSheetByName('sessoes'), shT = ss.getSheetByName('series');
  const sIds = shS.getDataRange().getValues().map(function (r) { return String(r[0]); });
  const tIds = {};
  shT.getDataRange().getValues().forEach(function (r) { tIds[String(r[0])] = true; });
  let nS = 0, nT = 0;
  const now = new Date().toISOString();
  const newSets = [];
  sessions.forEach(function (s) {
    const row = SESSION_COLS.map(function (c) { return c === 'updatedAt' ? now : (s[c] == null ? '' : s[c]); });
    const idx = sIds.indexOf(String(s.id));
    if (idx > 0) shS.getRange(idx + 1, 1, 1, row.length).setValues([row]);
    else { shS.appendRow(row); sIds.push(String(s.id)); }
    nS++;
    (s.sets || []).forEach(function (st) {
      if (!st.id || tIds[st.id]) return;
      tIds[st.id] = true;
      const r = SET_COLS.map(function (c) { return c === 'sessionId' ? s.id : c === 'device' ? (st.device || s.device || '') : (st[c] == null ? '' : st[c]); });
      newSets.push(r); nT++;
    });
  });
  if (newSets.length) shT.getRange(shT.getLastRow() + 1, 1, newSets.length, SET_COLS.length).setValues(newSets);
  return { sessions: nS, sets: nT };
}

function delete_(ids) {
  const ss = logBook_();
  const set = {}; ids.forEach(function (i) { set[String(i)] = true; });
  let n = 0;
  [['sessoes', 0], ['series', 1]].forEach(function (pair) {
    const sh = ss.getSheetByName(pair[0]);
    const v = sh.getDataRange().getValues();
    for (let r = v.length - 1; r >= 1; r--) if (set[String(v[r][pair[1]])]) { sh.deleteRow(r + 1); if (pair[0] === 'sessoes') n++; }
  });
  return n;
}

function readConfig_() {
  const sh = logBook_().getSheetByName('config');
  const out = {};
  sh.getDataRange().getValues().slice(1).forEach(function (r) { try { out[r[0]] = JSON.parse(r[1]); } catch (e) {} });
  return out;
}

function saveConfig_(cfg) {
  const sh = logBook_().getSheetByName('config');
  const v = sh.getDataRange().getValues();
  Object.keys(cfg).forEach(function (k) {
    const val = JSON.stringify(cfg[k]);
    let found = false;
    for (let r = 1; r < v.length; r++) if (v[r][0] === k) { sh.getRange(r + 1, 2).setValue(val); found = true; break; }
    if (!found) { sh.appendRow([k, val]); v.push([k, val]); }
  });
}

function json_(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}
