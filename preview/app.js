'use strict';

const BASE = '../out/';
const I18N = window.PREVIEW_I18N || { labels: {}, blocks: {}, species: {}, nations: {}, groups: {}, units: {} };
const TIERS = ['I','II','III','IV','V','VI','VII','VIII','IX','X','XI'];
const state = { manifest: null, ships: [], filtered: [], ship: null, shipId: null, tab: 'view', idNames: {} };

const $ = (id) => document.getElementById(id);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const tierRoman = (t) => TIERS[t - 1] || String(t);

function tr(kind, key, fallback) {
  const m = I18N[kind];
  if (m && key != null && Object.prototype.hasOwnProperty.call(m, key)) return m[key];
  return fallback !== undefined ? fallback : key;
}
function zhLabel(labelKey) { return tr('labels', labelKey); }
function statLabel(stat) {
  if (!stat) return '';
  const lk = 'datatools.ship.labels.' + stat.charAt(0).toLowerCase() + stat.slice(1);
  return I18N.labels[lk] || stat;
}
function zhSpecies(s) { return tr('species', s, s || ''); }
function zhNation(n) { return tr('nations', n, n || ''); }
function zhGroup(g) { return tr('groups', g, g || ''); }
function zhUnit(u) { return tr('units', u, u ?? ''); }
function shipName(s) {
  const raw = s.name || '';
  const key = raw.startsWith('@') ? raw.slice(1) : raw;
  return state.idNames[key] || raw;
}
function fmtVal(v) {
  if (v === null || v === undefined) return '<span class="muted">null</span>';
  if (typeof v === 'number') {
    if (Number.isInteger(v)) return String(v);
    const s = String(v);
    return s.length <= 16 ? s : String(Number(v.toFixed(4)));
  }
  if (typeof v === 'boolean') return v ? 'true' : 'false';
  return esc(String(v));
}
async function loadJson(path) {
  const r = await fetch(path, { cache: 'no-store' });
  if (!r.ok) throw new Error(path + ' → HTTP ' + r.status);
  return r.json();
}

async function init() {
  try {
    state.manifest = await loadJson(BASE + 'manifest.json');
    const idx = await loadJson(BASE + 'meta/ships-index.json');
    state.ships = idx.ships || [];
  } catch (e) {
    $('manifest').innerHTML = '<span class="err">加载 out/ 失败：' + esc(e.message) + '（先运行 preview/compile.ps1 生成 out/）</span>';
    return;
  }
  try { state.idNames = await loadJson('i18n/ids-zh_sg.json'); } catch (e) { state.idNames = {}; }
  renderManifest();
  buildFilters();
  applyFilters();
  const m = location.hash.match(/ship=([^&]+)/);
  const t = location.hash.match(/tab=([a-zA-Z]+)/);
  if (t) state.tab = t[1];
  if (m) selectShip(m[1]);
}

function renderManifest() {
  const mm = state.manifest;
  $('manifest').innerHTML =
    '版本 <code>' + esc(mm.version) + '</code> · 编译时间 <code>' + esc(mm.compiledAt) + '</code> · ' +
    '舰船 <b>' + mm.counts.ships + '</b> · 源 sha256 <code>' + mm.source.sha256.slice(0, 12) + '…</code> · ' +
    '警告 ' + (mm.warnings.length ? '<span class="pill warn" title="' + esc(mm.warnings.join(' | ')) + '">' + mm.warnings.length + '</span>' : '0');
  $('manifest').title = 'source: ' + mm.source.fileName + ' (' + mm.source.bytes + ' bytes) · ' + mm.source.sha256;
}

function buildFilters() {
  const species = [...new Set(state.ships.map(s => s.species).filter(Boolean))].sort();
  const nations = [...new Set(state.ships.map(s => s.nation).filter(Boolean))].sort();
  const tiers = [...new Set(state.ships.map(s => s.tier).filter(Boolean))].sort((a, b) => a - b);
  $('f-species').innerHTML += species.map(s => '<option value="' + esc(s) + '">' + esc(zhSpecies(s)) + '</option>').join('');
  $('f-nation').innerHTML += nations.map(s => '<option value="' + esc(s) + '">' + esc(zhNation(s)) + '</option>').join('');
  $('f-tier').innerHTML += tiers.map(s => '<option value="' + s + '">' + esc(tierRoman(s)) + '</option>').join('');
  $('search').addEventListener('input', applyFilters);
  for (const id of ['f-species', 'f-nation', 'f-tier']) $(id).addEventListener('change', applyFilters);
  $('search').addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && state.filtered.length) selectShip(String(state.filtered[0].id));
  });
}

function applyFilters() {
  const q = $('search').value.trim().toLowerCase();
  const sp = $('f-species').value, na = $('f-nation').value, ti = $('f-tier').value;
  state.filtered = state.ships.filter(s => {
    if (sp && s.species !== sp) return false;
    if (na && s.nation !== na) return false;
    if (ti && String(s.tier) !== ti) return false;
    if (!q) return true;
    const nm = shipName(s);
    return [s.index, s.name, nm, s.nation, s.species, s.group, String(s.tier), String(s.id)]
      .filter(Boolean).some(v => String(v).toLowerCase().includes(q));
  });
  $('count').textContent = state.filtered.length + ' / ' + state.ships.length + ' 艘';
  $('ship-list').innerHTML = state.filtered.map(s =>
    '<li data-id="' + s.id + '" class="' + (String(s.id) === state.shipId ? 'active' : '') + '">' +
      '<span class="si">' + esc(s.index) + '<span class="tag">' + esc(tierRoman(s.tier)) + ' · ' + esc(zhSpecies(s.species)) + '</span></span>' +
      '<span class="sn">' + esc(shipName(s)) + ' · ' + esc(zhNation(s.nation)) + '</span></li>').join('');
  $('ship-list').querySelectorAll('li').forEach(li => li.addEventListener('click', () => selectShip(li.dataset.id)));
}

async function selectShip(id) {
  state.shipId = String(id);
  history.replaceState(null, '', '#ship=' + encodeURIComponent(id) + '&tab=' + state.tab);
  document.querySelectorAll('#ship-list li').forEach(li => li.classList.toggle('active', li.dataset.id === String(id)));
  $('empty').hidden = true;
  $('ship').hidden = false;
  $('ship').innerHTML = '<p class="muted">加载中…</p>';
  try {
    state.ship = await loadJson(BASE + 'ships/' + id + '.json');
  } catch (e) {
    $('ship').innerHTML = '<p class="err">' + esc(e.message) + '</p>';
    return;
  }
  renderShip();
}

function renderShip() {
  const s = state.ship;
  const tabs = ['view', 'derived', 'stats', 'aircraft', 'abilities', 'antiAir', 'blueprint', 'modules', 'raw'];
  const tabNames = { view: 'view 行', derived: '派生', stats: '统计行', aircraft: '机组 / 空袭 / 深弹', abilities: '特殊能力', antiAir: '防空扇区', blueprint: '蓝图', modules: '模块 / 扩展', raw: '原始 JSON' };
  const st = s.stats && s.stats.stock ? s.stats.stock : { rows: [], derived: [] };
  const head =
    '<div class="ship-head">' +
      '<div class="ship-title">' +
        '<span class="ix">' + esc(s.index) + '</span>' +
        '<h2 title="' + esc(s.name) + '">' + esc(shipName(s)) + '</h2>' +
        '<span class="pill" title="' + esc(s.species) + '">' + esc(zhSpecies(s.species)) + ' · T' + esc(tierRoman(s.tier)) + '</span>' +
        '<span class="pill" title="' + esc(s.nation) + '">' + esc(zhNation(s.nation)) + '</span>' +
        (s.isPaperShip ? '<span class="pill warn">图纸船</span>' : '') +
        '<span class="pill" title="' + esc(s.group) + '">' + esc(zhGroup(s.group)) + '</span>' +
      '</div>' +
      '<div class="kv">' +
        '<div><span class="k">id </span><span class="v">' + esc(s.id) + '</span></div>' +
        '<div><span class="k">type </span><span class="v">' + esc(s.type || '') + '</span></div>' +
        '<div><span class="k">造价 </span><span class="v">经验 ' + esc(s.cost?.xp) + ' / 金 ' + esc(s.cost?.gold) + ' / 银 ' + esc(s.cost?.cr) + '</span></div>' +
        '<div><span class="k">后续舰 </span><span class="v">' + esc((s.nextShips || []).map(n => n.index || n.name).join(', ') || '—') + '</span></div>' +
        '<div><span class="k">rows / derived </span><span class="v">' + st.rows.length + ' / ' + st.derived.length + '</span></div>' +
        '<div class="links"><a href="' + BASE + 'ships/' + s.id + '.json" target="_blank">打开原始 JSON ↗</a></div>' +
      '</div>' +
    '</div>';
  const tabsHtml = '<div class="tabs">' + tabs.map(t => '<button data-tab="' + t + '" class="' + (state.tab === t ? 'on' : '') + '">' + tabNames[t] + '</button>').join('') + '</div>';
  $('ship').innerHTML = head + tabsHtml + '<div class="tabpane" id="pane"></div>';
  $('ship').querySelectorAll('.tabs button').forEach(b => b.addEventListener('click', () => {
    state.tab = b.dataset.tab;
    history.replaceState(null, '', '#ship=' + state.shipId + '&tab=' + state.tab);
    $('ship').querySelectorAll('.tabs button').forEach(x => x.classList.toggle('on', x === b));
    renderPane();
  }));
  renderPane();
}


function kvGrid(pairs) {
  var out = '<div class="kv">';
  for (const [k, v] of pairs) {
    if (v === null || v === undefined || v === '') continue;
    out += '<div><span class="k">' + esc(k) + ' </span><span class="v">' + esc(String(v)) + '</span></div>';
  }
  return out + '</div>';
}

function planeCard(p) {
  const h = [];
  h.push('<div class="plane"><div class="plane-title"><b class="mono">' + esc(p.name) + '</b>' +
    (p.role ? ' <span class="pill">' + esc(p.role) + '</span>' : '') + '</div>');
  h.push(kvGrid([
    ['编队规模', p.squadronSize], ['攻击编队', p.attackFlightSize], ['攻击次数', p.attackCount],
    ['每次投弹', p.projectilesPerAttack], ['攻击冷却 s', p.attackCooldown], ['载弹航速 kn', p.speedWithOrdnance],
    ['俯冲角 °', p.angleOfDive],
    ['机库恢复', p.hangarRestore ? (p.hangarRestore.planes + ' 架 / ' + p.hangarRestore.time + ' s') : null],
    ['subtypes', (p.subtypes && p.subtypes.length) ? p.subtypes.join(', ') : null]
  ]));
  const o = p.ordnance;
  if (o) {
    h.push('<div class="ordnance"><div class="muted small">机载弹药 ordnance</div>' + kvGrid([
      ['name', o.name], ['kind', o.kind], ['species', o.species], ['ammoType', o.ammoType],
      ['alphaDamage', o.alphaDamage], ['damage', o.damage], ['起火率 burnProb', o.burnProb],
      ['进水 uwCritical', o.floodChance], ['HE 穿深 mm', o.hePenetration],
      ['弹径 m', o.bulletDiameter], ['质量 kg', o.bulletMass], ['弹速 m/s', o.bulletSpeed],
      ['鱼雷速度 kn', o.speed], ['maxDist(BW)', o.maxDist], ['落时系数', o.fallingTimeCoef]
    ]) + '</div>');
  }
  return h.join('') + '</div>';
}

function detailObject(d) {
  if (!d) return '';
  const parts = [];
  for (const k in d) {
    const v = d[k];
    if (v === null || v === undefined) continue;
    parts.push(k + '=' + (typeof v === 'object' ? JSON.stringify(v) : String(v)));
  }
  return parts.join(' ');
}

function renderAircraftTab(s) {
  const a = s.aircraft;
  if (!a) return '<p class="muted">（无机组 / 空袭 / 深弹数据）</p>';
  let html = '';
  const sqs = a.squadrons || [];
  html += '<h3 class="sec">机队 squadrons <span class="muted small">' + sqs.length + ' 组</span></h3>';
  if (!sqs.length) html += '<p class="muted small">（无机队）</p>';
  for (const sq of sqs) {
    html += '<h4 class="blk">' + esc(sq.slot) + ' · ' + esc(sq.upgrade) + ' ' + (sq.stock ? '<span class="pill">stock</span>' : '<span class="pill warn">升级</span>') + '</h4>';
    for (const p of (sq.planes || [])) html += planeCard(p);
  }
  const strikes = a.airStrikes || [];
  html += '<h3 class="sec">空袭 airStrikes <span class="muted small">' + strikes.length + ' 个</span></h3>';
  for (const st of strikes) {
    html += '<h4 class="blk">airSupport</h4>' + kvGrid([
      ['飞机', (st.planes || []).join(', ')], ['charges', st.charges], ['reloadTime s', st.reloadTime],
      ['maxDist m', st.maxDist], ['minDist m', st.minDist]
    ]);
    for (const p of (st.aircraft || [])) html += planeCard(p);
  }
  const dc = a.depthCharges;
  html += '<h3 class="sec">深弹 depthCharges</h3>';
  if (!dc) html += '<p class="muted small">（无）</p>';
  else {
    html += kvGrid([['maxPacks', dc.maxPacks], ['reloadTime s', dc.reloadTime], ['numShots', dc.numShots]]);
    html += '<table class="dt"><thead><tr><th>hardpoint</th><th>numBombs</th><th>ammoList</th></tr></thead><tbody>';
    for (const l of (dc.launchers || [])) html += '<tr><td class="mono">' + esc(l.hardpoint) + '</td><td>' + esc(l.numBombs) + '</td><td class="mono">' + esc((l.ammo || []).join(', ')) + '</td></tr>';
    html += '</tbody></table>';
  }
  return html;
}

function renderAbilitiesTab(s) {
  const sa = s.specialAbilities;
  if (!sa) return '<p class="muted">（无特殊能力）</p>';
  let html = '';
  const ci = sa.combatInstructions;
  if (ci) {
    const title = ci.titleKey ? (state.idNames[ci.titleKey] || ci.titleKey) : (ci.name || '');
    html += '<h3 class="sec">战斗指令 Combat Instructions</h3>';
    html += kvGrid([
      ['name', ci.name], ['标题', title], ['titleKey', ci.titleKey], ['hull', ci.hull],
      ['自动触发', ci.automatic ? '是 (自动)' : '否 (手动)'], ['持续时间 s', ci.duration], ['准备时间 s', ci.preparation],
      ['衰减 delay', ci.decay ? ci.decay.delay : null],
      ['衰减 loss', ci.decay ? ci.decay.loss : null],
      ['衰减 period', ci.decay ? ci.decay.period : null]
    ]);
    html += '<div class="muted small">modifiers</div><pre class="json">' + esc(JSON.stringify(ci.modifiers, null, 2)) + '</pre>';
    html += '<div class="muted small">triggers（填充进度条的事件）</div>';
    html += '<table class="dt"><thead><tr><th>event</th><th>progressName</th><th>gain</th><th>requiredCount</th><th>maxActivations</th><th>startsEnabled</th><th>details</th></tr></thead><tbody>';
    for (const t of (ci.triggers || [])) {
      html += '<tr><td class="mono">' + esc(t.event) + '</td><td>' + esc(t.progressName || '') + '</td><td class="num">' + fmtVal(t.gain) + '</td><td>' + esc(t.requiredCount) + '</td><td>' + esc(t.maxActivations) + '</td><td>' + esc(t.startsEnabled) + '</td><td class="mono">' + esc(detailObject(t.details)) + '</td></tr>';
    }
    html += '</tbody></table>';
  }
  const alt = sa.alternativeFireMode;
  if (alt) {
    html += '<h3 class="sec">备选射击模式 Alternative Fire Mode</h3>';
    html += kvGrid([
      ['component', alt.component], ['shotsCount', alt.shotsCount], ['burstReloadTime s', alt.burstReloadTime],
      ['fullReloadTime s', alt.fullReloadTime], ['secondaryAmmo', (alt.secondaryAmmo || []).map(x => x.name + (x.limit != null ? ' ×' + x.limit : '')).join(', ') || null]
    ]);
    html += '<div class="muted small">modifiers</div><pre class="json">' + esc(JSON.stringify(alt.modifiers, null, 2)) + '</pre>';
  }
  return html;
}


function renderAntiAirTab(s) {
  const ps = s.prioritySector;
  if (!ps) return '<p class="muted">（该船无防空优先扇区 prioritySector：没有 prioritySectorPhases，或没有 AA aura）</p>';
  return '<h3 class="sec">防空优先扇区 Priority Sector</h3>' + kvGrid([
    ['instantDamage（激活瞬间伤害，% 编队血量）', ps.instantDamage],
    ['strength（扇区内峰值伤害倍率）', ps.strength],
    ['duration s（相位总时长）', ps.duration],
    ['cooldown s（冷却）', ps.cooldown]
  ]) + '<p class="muted small">数据来自 hull airDefense 组件的 prioritySectorPhases / prioritySectorCooldown（wowsunpack anti_air::priority_sector 同公式）。</p>';
}

function renderPane() {
  const s = state.ship;
  const st = (s.stats && s.stats.stock) || { rows: [], derived: [] };
  let html = '';
  if (state.tab === 'view') {
    const secs = (s.view && s.view.sections) || [];
    if (!secs.length) html = '<p class="muted">（无 view 行）</p>';
    for (const sec of secs) {
      html += '<h3 class="sec">' + esc(sec.key) + ' <span class="muted small">' + sec.blocks.length + ' 块</span></h3>';
      for (const blk of sec.blocks) {
        html += '<h4 class="blk">' + esc(sec.key) + ' / ' + esc(blk.key) + ' · ' + esc(tr('blocks', blk.titleKey, blk.titleKey)) +
                ' <span class="muted">(' + esc(blk.titleKey) + ')</span></h4>';
        html += '<table class="dt"><thead><tr><th>键 key</th><th>标签 labelKey</th><th>限定 qualifier</th><th>值 value</th><th>格式</th><th>单位</th><th>越大越好</th></tr></thead><tbody>';
        for (const r of blk.rows) {
          const q = r.labelArgs && r.labelArgs.qualifier;
          const pos = r.positive === true ? '<span class="pos-true">true</span>' : r.positive === false ? '<span class="pos-false">false</span>' : '<span class="muted">—</span>';
          html += '<tr><td class="mono">' + esc(r.key) + '</td>' +
                  '<td>' + esc(zhLabel(r.labelKey)) + '<div class="muted small mono">' + esc(r.labelKey) + '</div></td>' +
                  '<td class="qual">' + esc(q ?? '') + '</td>' +
                  '<td class="num" title="' + esc(JSON.stringify(r.value)) + '">' + fmtVal(r.value) + '</td>' +
                  '<td class="mono">' + esc(r.format) + '</td>' +
                  '<td class="mono" title="' + esc(r.unit ?? '') + '">' + esc(zhUnit(r.unit)) + '</td><td>' + pos + '</td></tr>';
        }
        html += '</tbody></table>';
      }
    }
  } else if (state.tab === 'derived') {
    const ds = st.derived || [];
    html += '<div class="statline">stats.stock.derived — ' + ds.length + ' 行</div>';
    html += '<table class="dt"><thead><tr><th>派生项</th><th>限定 qualifier</th><th>值 value</th><th>单位</th><th>消耗品 consumable</th></tr></thead><tbody>';
    for (const r of ds) {
      html += '<tr><td>' + esc(statLabel(r.stat)) + '<div class="muted small mono">' + esc(r.stat) + '</div></td>' +
              '<td class="qual">' + esc(r.qualifier ?? '') + '</td>' +
              '<td class="num" title="' + esc(JSON.stringify(r.value)) + '">' + fmtVal(r.value) + '</td>' +
              '<td class="mono">' + esc(zhUnit(r.unit)) + '</td><td class="mono">' + esc(r.consumable ?? '') + '</td></tr>';
    }
    html += '</tbody></table>';
  } else if (state.tab === 'stats') {
    const rows = st.rows || [];
    html += '<div class="statline">stats.stock.rows — ' + rows.length + ' 行（TtxStat）</div>';
    html += '<table class="dt"><thead><tr><th>统计项</th><th>限定 qualifier</th><th>值 value</th></tr></thead><tbody>';
    for (const r of rows) {
      html += '<tr><td>' + esc(statLabel(r.stat)) + '<div class="muted small mono">' + esc(r.stat) + '</div></td>' +
              '<td class="qual">' + esc(r.qualifier ?? '') + '</td><td class="num">' + fmtVal(r.value) + '</td></tr>';
    }
    html += '</tbody></table>';
  } else if (state.tab === 'aircraft') {
    html = renderAircraftTab(s);
  } else if (state.tab === 'abilities') {
    html = renderAbilitiesTab(s);
  } else if (state.tab === 'antiAir') {
    html = renderAntiAirTab(s);
  } else if (state.tab === 'blueprint') {
    html = '<pre class="json">' + esc(JSON.stringify(s.blueprint, null, 2)) + '</pre>';
  } else if (state.tab === 'modules') {
    html = '<pre class="json">' + esc(JSON.stringify({ modules: s.modules, extras: s.extras, cost: s.cost, nextShips: s.nextShips }, null, 2)) + '</pre>';
  } else if (state.tab === 'raw') {
    html = '<pre class="json">' + esc(JSON.stringify(s, null, 2)) + '</pre>';
  }
  $('pane').innerHTML = html;
}

init();
