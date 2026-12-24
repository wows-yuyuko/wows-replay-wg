'use strict';

const BASE = '../out/';
const I18N = window.PREVIEW_I18N || { labels: {}, blocks: {}, species: {}, nations: {}, groups: {}, units: {} };
const TIERS = ['I','II','III','IV','V','VI','VII','VIII','IX','X','XI'];
const state = { manifest: null, ships: [], filtered: [], ship: null, shipId: null, tab: 'hull', idNames: {} };

// 界面分组（2026-12-23 调整）：船体 → 主炮 → 鱼雷 → 飞机 → 副炮 → 空袭 → 防空 → 声纳 → 消耗品
const GROUPS = ['hull', 'mainGun', 'torpedoes', 'aircraft', 'secondaries', 'airstrike', 'antiAir', 'sonar', 'consumables', 'special'];
const GROUP_NAMES = { hull: '船体', mainGun: '主炮', torpedoes: '鱼雷', aircraft: '飞机', secondaries: '副炮', airstrike: '空袭', antiAir: '防空', sonar: '声纳', consumables: '消耗品', special: '特殊指令' };
const LEGACY_TABS = ['view', 'derived', 'stats', 'aircraftAll', 'abilities', 'antiAirSector', 'blueprint', 'modules', 'raw'];
const LEGACY_NAMES = { view: 'view 行', derived: '派生', stats: '统计行', aircraftAll: '机组 / 空袭 / 深弹（旧合并视图）', abilities: '特殊能力（旧视图）', antiAirSector: '防空扇区（旧视图）', blueprint: '蓝图 blueprint', modules: '模块 / 扩展', raw: '原始 JSON' };
const SONAR_TYPES = ['sonar', 'hydrophone', 'rls', 'submarineLocator'];
const SONAR_TYPE_ZH = { sonar: '对海搜索（声纳）', hydrophone: '水听器', rls: '雷达', submarineLocator: '反潜探测' };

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
  const tabs = GROUPS.concat(['data']);
  const tabNames = Object.assign({}, GROUP_NAMES, { data: '数据源 / 原始 JSON' });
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
  const activeTab = LEGACY_TABS.includes(state.tab) ? 'data' : state.tab;
  const tabsHtml = '<div class="tabs">' + tabs.map(t => '<button data-tab="' + t + '" class="' + (activeTab === t ? 'on' : '') + '">' + tabNames[t] + '</button>').join('') + '</div>';
  $('ship').innerHTML = head + tabsHtml + '<div class="tabpane" id="pane"></div>';
  $('ship').querySelectorAll('.tabs button').forEach(b => b.addEventListener('click', () => {
    state.tab = b.dataset.tab;
    history.replaceState(null, '', '#ship=' + state.shipId + '&tab=' + state.tab);
    renderShip();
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

function combatInstructionsHtml(s) {
  const ci = s.specialAbilities && s.specialAbilities.combatInstructions;
  if (!ci) return '<p class="muted small">（无作战指令）</p>';
  let html = '';
  const title = ci.titleKey ? (state.idNames[ci.titleKey] || ci.titleKey) : (ci.name || '');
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
  return html;
}

function fmtShellNum(v) {
  if (v === null || v === undefined) return '—';
  if (typeof v === 'number') return Number.isInteger(v) ? String(v) : String(Number(v.toFixed(2)));
  return String(v);
}

/** 替代射击的替代弹药（会改主炮 AP / HE 等参数）：弹种全字段 + 与标准弹对比。 */
function altAmmoHtml(s, alt) {
  const ammo = alt.secondaryAmmo || [];
  if (!ammo.length) return '<p class="muted small">（该模式不使用替代弹药，仍用标准弹）</p>';
  const std = (s.blueprint && s.blueprint.artillery && s.blueprint.artillery.shells) || [];
  const labels = { damage: '伤害', caliber: '口径', speed: '初速', penetration: '穿深', burnChance: '起火率', floodChance: '进水率', maxAmmo: '备弹' };
  let h = '<div class="muted small">替代弹药（会改变主炮参数）</div>';
  h += '<table class="dt"><thead><tr><th>替代弹药 name</th><th>类型</th><th>伤害</th><th>口径 mm</th><th>初速 m/s</th><th>穿深 mm</th><th>起火率 %</th><th>进水率</th><th>备弹</th><th>对比标准弹</th></tr></thead><tbody>';
  for (const a of ammo) {
    const sh = a.shell || {};
    const base = std.find(x => x.ammo === sh.ammo);
    const diffs = [];
    if (base) for (const k in labels) if (base[k] !== sh[k]) diffs.push(labels[k] + ' ' + fmtShellNum(base[k]) + ' → ' + fmtShellNum(sh[k]));
    const lim = a.limit == null ? '—' : (a.limit === -1 ? '∞' : a.limit);
    h += '<tr>' +
      '<td class="mono">' + esc(a.name) + '</td>' +
      '<td><span class="pill">' + esc(sh.ammo || '') + '</span></td>' +
      '<td class="num">' + fmtShellNum(sh.damage) + '</td>' +
      '<td class="num">' + fmtShellNum(sh.caliber) + '</td>' +
      '<td class="num">' + fmtShellNum(sh.speed) + '</td>' +
      '<td class="num">' + fmtShellNum(sh.penetration) + '</td>' +
      '<td class="num">' + fmtShellNum(sh.burnChance) + '</td>' +
      '<td class="num">' + fmtShellNum(sh.floodChance) + '</td>' +
      '<td class="num">' + esc(lim) + '</td>' +
      '<td>' + (diffs.length ? esc(diffs.join('；')) : '<span class="muted">（与标准弹同值）</span>') + '</td></tr>';
  }
  h += '</tbody></table>';
  if (std.length) {
    h += '<details><summary>标准主炮弹（blueprint.artillery.shells）</summary><table class="dt"><thead><tr><th>name</th><th>ammo</th><th>damage</th><th>caliber</th><th>speed</th><th>penetration</th><th>burnChance</th><th>floodChance</th><th>maxAmmo</th></tr></thead><tbody>';
    for (const b of std) {
      h += '<tr><td class="mono">' + esc(b.name) + '</td><td>' + esc(b.ammo || '') + '</td><td class="num">' + fmtShellNum(b.damage) + '</td><td class="num">' + fmtShellNum(b.caliber) + '</td><td class="num">' + fmtShellNum(b.speed) + '</td><td class="num">' + fmtShellNum(b.penetration) + '</td><td class="num">' + fmtShellNum(b.burnChance) + '</td><td class="num">' + fmtShellNum(b.floodChance) + '</td><td class="num">' + fmtShellNum(b.maxAmmo) + '</td></tr>';
    }
    h += '</tbody></table></details>';
  }
  return h;
}

function alternativeFireHtml(s) {
  const alt = s.specialAbilities && s.specialAbilities.alternativeFireMode;
  if (!alt) return '<p class="muted small">（无替代射击）</p>';
  let html = kvGrid([
    ['component', alt.component], ['shotsCount（每轮齐射次数）', alt.shotsCount],
    ['burstReloadTime s（连射间隔）', alt.burstReloadTime], ['fullReloadTime s（整轮装填）', alt.fullReloadTime],
    ['secondaryAmmo', (alt.secondaryAmmo || []).map(x => x.name + (x.limit == null ? '' : (x.limit === -1 ? ' ×∞' : ' ×' + x.limit))).join(', ') || null]
  ]);
  html += altAmmoHtml(s, alt);
  html += '<div class="muted small">modifiers（该模式下生效）</div><pre class="json">' + esc(JSON.stringify(alt.modifiers, null, 2)) + '</pre>';
  return html;
}

function renderAbilitiesTab(s) {
  const sa = s.specialAbilities;
  if (!sa) return '<p class="muted">（无特殊能力）</p>';
  let html = '';
  if (sa.combatInstructions) html += '<h3 class="sec">战斗指令 Combat Instructions</h3>' + combatInstructionsHtml(s);
  if (sa.alternativeFireMode) html += '<h3 class="sec">备选射击模式 Alternative Fire Mode</h3>' + alternativeFireHtml(s);
  return html;
}


function prioritySectorHtml(s) {
  const ps = s.prioritySector;
  if (!ps) return '<p class="muted small">（该船无防空优先扇区 prioritySector：没有 prioritySectorPhases，或没有 AA aura）</p>';
  return kvGrid([
    ['instantDamage（激活瞬间伤害，% 编队血量）', ps.instantDamage],
    ['strength（扇区内峰值伤害倍率）', ps.strength],
    ['duration s（相位总时长）', ps.duration],
    ['cooldown s（冷却）', ps.cooldown]
  ]) + '<p class="muted small">数据来自 hull airDefense 组件的 prioritySectorPhases / prioritySectorCooldown（wowsunpack anti_air::priority_sector 同公式）。</p>';
}

function renderAntiAirTab(s) {
  return '<h3 class="sec">防空优先扇区 Priority Sector</h3>' + prioritySectorHtml(s);
}

function renderPane() {
  const s = state.ship;
  const st = (s.stats && s.stats.stock) || { rows: [], derived: [] };
  let html = '';
  if (GROUPS.includes(state.tab)) {
    html = renderGroupTab(s, state.tab);
  } else if (state.tab === 'data') {
    html = renderDataSourceTab();
  } else if (state.tab === 'view') {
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
  } else if (state.tab === 'aircraftAll') {
    html = renderAircraftTab(s);
  } else if (state.tab === 'abilities') {
    html = renderAbilitiesTab(s);
  } else if (state.tab === 'antiAirSector') {
    html = renderAntiAirTab(s);
  } else if (state.tab === 'blueprint') {
    html = '<pre class="json">' + esc(JSON.stringify(s.blueprint, null, 2)) + '</pre>';
  } else if (state.tab === 'modules') {
    html = '<pre class="json">' + esc(JSON.stringify({ modules: s.modules, extras: s.extras, cost: s.cost, nextShips: s.nextShips }, null, 2)) + '</pre>';
  } else if (state.tab === 'raw') {
    html = '<pre class="json">' + esc(JSON.stringify(s, null, 2)) + '</pre>';
  }
  $('pane').innerHTML = html;
  $('pane').querySelectorAll('[data-legacy]').forEach(b => b.addEventListener('click', () => {
    state.tab = b.dataset.legacy;
    history.replaceState(null, '', '#ship=' + state.shipId + '&tab=' + state.tab);
    renderShip();
  }));
}

// ── 分组视图：船体 → 主炮 → 鱼雷 → 飞机 → 副炮 → 空袭 → 防空 → 声纳 → 消耗品 ────────────

function viewSec(s, key) {
  return ((s.view && s.view.sections) || []).find(x => x.key === key) || null;
}

function renderViewSec(sec) {
  if (!sec) return '';
  let h = '';
  for (const blk of sec.blocks) {
    h += '<h4 class="blk">' + esc(tr('blocks', blk.titleKey, blk.titleKey)) +
      ' <span class="muted small mono">' + esc(sec.key + ' / ' + blk.key) + '</span></h4>';
    h += '<table class="dt"><thead><tr><th>键 key</th><th>标签</th><th>限定</th><th>值</th><th>格式</th><th>单位</th><th>越大越好</th></tr></thead><tbody>';
    for (const r of blk.rows) {
      const q = r.labelArgs && r.labelArgs.qualifier;
      const pos = r.positive === true ? '<span class="pos-true">true</span>' : r.positive === false ? '<span class="pos-false">false</span>' : '<span class="muted">—</span>';
      h += '<tr><td class="mono">' + esc(r.key) + '</td>' +
        '<td>' + esc(zhLabel(r.labelKey)) + '<div class="muted small mono">' + esc(r.labelKey) + '</div></td>' +
        '<td class="qual">' + esc(q ?? '') + '</td>' +
        '<td class="num" title="' + esc(JSON.stringify(r.value)) + '">' + fmtVal(r.value) + '</td>' +
        '<td class="mono">' + esc(r.format) + '</td>' +
        '<td class="mono" title="' + esc(r.unit ?? '') + '">' + esc(zhUnit(r.unit)) + '</td><td>' + pos + '</td></tr>';
    }
    h += '</tbody></table>';
  }
  return h;
}

function renderDerivedTable(rows) {
  if (!rows.length) return '<p class="muted small">（无）</p>';
  let h = '<table class="dt"><thead><tr><th>派生项</th><th>限定 qualifier</th><th>值 value</th><th>单位</th><th>消耗品 consumable</th></tr></thead><tbody>';
  for (const r of rows) {
    h += '<tr><td>' + esc(statLabel(r.stat)) + '<div class="muted small mono">' + esc(r.stat) + '</div></td>' +
      '<td class="qual">' + esc(r.qualifier ?? '') + '</td>' +
      '<td class="num" title="' + esc(JSON.stringify(r.value)) + '">' + fmtVal(r.value) + '</td>' +
      '<td class="mono">' + esc(zhUnit(r.unit)) + '</td><td class="mono">' + esc(r.consumable ?? '') + '</td></tr>';
  }
  return h + '</tbody></table>';
}

function strikePlaneSet(s) {
  const set = new Set();
  const st = (s.aircraft && s.aircraft.airStrikes) || [];
  for (const x of st) for (const p of (x.planes || [])) set.add(p);
  return set;
}

/** 派生行 → 所属分组（船体 / 主炮 / 鱼雷 / 飞机 / 副炮 / 空袭 / 防空 / 消耗品）。 */
function derivedGroupOf(r, s) {
  const n = r.stat;
  if (n === 'FiresPerMinuteAircraft' || n === 'AircraftFireChance') {
    return strikePlaneSet(s).has(r.qualifier) ? 'airstrike' : 'aircraft';
  }
  if (n.startsWith('MainBattery') || n.startsWith('FiresPerMinuteMainBattery')) return 'mainGun';
  if (n === 'FiresPerMinuteTotalAllMounts' || n === 'FiresPerMinuteTotal') return 'mainGun';
  if (n.startsWith('Secondary') || n === 'FiresPerMinuteSecondaryAllMounts' || n === 'FiresPerMinuteSecondary' || n === 'FiresPerMinuteSecondaryGroup') return 'secondaries';
  if (n.startsWith('Torpedo')) return 'torpedoes';
  if (n.startsWith('Aa')) return 'antiAir';
  if (n.startsWith('Consumable')) return 'consumables';
  return 'hull';
}

function consumableZhName(c) {
  if (!c) return '';
  const raw = c.name || '';
  if (!raw) return c.key || c.type || '';
  const key = raw.startsWith('@') ? raw.slice(1) : raw;
  return state.idNames[key] || raw;
}

function consumableCardsHtml(s) {
  const cards = (s.blueprint && s.blueprint.consumables) || [];
  if (!cards.length) return '<p class="muted small">（无消耗品）</p>';
  let h = '';
  for (const c of cards) {
    h += '<div class="plane"><div class="plane-title"><b>' + esc(consumableZhName(c)) + '</b> ' +
      '<span class="pill">' + esc(c.type || '') + '</span>' +
      (c.charges === -1 ? ' <span class="pill">∞ 无限</span>' : '') + '</div>' +
      kvGrid([
        ['key', c.key], ['name', c.name], ['type', c.type],
        ['装填 reloadTime s', c.reloadTime], ['持续 workTime s', c.workTime],
        ['准备 preparationTime s', c.preparationTime], ['次数 charges', c.charges],
        ['最大容量 maxCapacity', c.maxCapacity], ['最短持续 minWorkTime', c.minWorkTime],
        ['容量回复 capacityRegen', c.capacityRegen], ['探测距离 detectionRadius (m)', c.detectionRadius],
        ['回复速度 regenerationHpSpeed', c.regenerationHpSpeed], ['烟雾半径 smokeRadius', c.smokeRadius],
        ['烟雾持续 smokeLifetime', c.smokeLifetime], ['战斗机数 fightersCount', c.fightersCount],
        ['呼叫战斗机半径 callFightersRadius', c.callFightersRadius],
        ['呼叫延迟 callFightersTimeDelay', c.callFightersTimeDelay],
        ['降临时间 callFightersTimeFromHeaven', c.callFightersTimeFromHeaven],
        ['飞机回复 planeRegenerationRate', c.planeRegenerationRate]
      ]) + '</div>';
  }
  return h;
}

function renderGroupTab(s, g) {
  const st = (s.stats && s.stats.stock) || { rows: [], derived: [] };
  const dg = (st.derived || []).filter(r => derivedGroupOf(r, s) === g);
  let h = '<div class="statline">分组：' + GROUP_NAMES[g] + '</div>';
  if (g === 'hull') {
    const ex = s.extras && s.extras.hull;
    if (ex) h += '<h4 class="blk">船体尺寸 extras.hull</h4>' + kvGrid([
      ['吨位 tonnage', ex.tonnage], ['长度 length', ex.length], ['宽度 width', ex.width], ['高度 height', ex.height]
    ]);
    for (const k of ['durability', 'mobility', 'underwaterMobility', 'armor', 'battery', 'visibility']) h += renderViewSec(viewSec(s, k));
    h += '<h4 class="blk">船体派生（起火 / 进水 / 电池）</h4>' + renderDerivedTable(dg);
    return h;
  }
  if (g === 'mainGun') {
    h += renderViewSec(viewSec(s, 'artillery'));
    if (s.specialAbilities && s.specialAbilities.alternativeFireMode) {
      h += '<p class="muted small">该舰有「替代射击」——会改变主炮 AP/HE 等参数 → 见「特殊指令」tab。</p>';
    }
    h += '<h4 class="blk">主炮派生</h4>' + renderDerivedTable(dg);
    return h;
  }
  if (g === 'torpedoes') {
    h += renderViewSec(viewSec(s, 'torpedoes'));
    h += '<h4 class="blk">鱼雷派生</h4>' + renderDerivedTable(dg);
    return h;
  }
  if (g === 'aircraft') {
    const sqs = (s.aircraft && s.aircraft.squadrons) || [];
    h += '<h4 class="blk">机组 squadrons <span class="muted small">' + sqs.length + ' 组</span></h4>';
    if (!sqs.length) h += '<p class="muted small">（无机队）</p>';
    for (const sq of sqs) {
      h += '<h4 class="blk">' + esc(sq.slot) + ' · ' + esc(sq.upgrade) + ' ' +
        (sq.stock ? '<span class="pill">stock</span>' : '<span class="pill warn">升级</span>') + '</h4>';
      for (const p of (sq.planes || [])) h += planeCard(p);
    }
    h += '<h4 class="blk">飞机派生（起火）</h4>' + renderDerivedTable(dg);
    return h;
  }
  if (g === 'secondaries') {
    h += renderViewSec(viewSec(s, 'secondaries'));
    h += '<h4 class="blk">副炮派生</h4>' + renderDerivedTable(dg);
    return h;
  }
  if (g === 'airstrike') {
    const sts = (s.aircraft && s.aircraft.airStrikes) || [];
    const dc = s.aircraft && s.aircraft.depthCharges;
    h += '<h4 class="blk">空袭 airStrikes <span class="muted small">' + sts.length + ' 个（含反潜空袭）</span></h4>';
    if (!sts.length) h += '<p class="muted small">（无空袭）</p>';
    for (const x of sts) {
      const asw = (x.planes || []).some(p => /ASW/i.test(p));
      h += '<h4 class="blk">' + (asw ? '反潜空袭' : '空袭') + ' <span class="muted small mono">airSupport</span></h4>';
      h += kvGrid([
        ['飞机', (x.planes || []).join(', ')], ['charges', x.charges], ['reloadTime s', x.reloadTime],
        ['maxDist m', x.maxDist], ['minDist m', x.minDist]
      ]);
      for (const p of (x.aircraft || [])) h += planeCard(p);
    }
    if (dc) {
      h += '<h4 class="blk">深弹 depthCharges <span class="muted small">反潜</span></h4>';
      h += kvGrid([['maxPacks', dc.maxPacks], ['reloadTime s', dc.reloadTime], ['numShots', dc.numShots]]);
      h += '<table class="dt"><thead><tr><th>hardpoint</th><th>numBombs</th><th>ammoList</th></tr></thead><tbody>';
      for (const l of (dc.launchers || [])) {
        h += '<tr><td class="mono">' + esc(l.hardpoint) + '</td><td>' + esc(l.numBombs) + '</td><td class="mono">' + esc((l.ammo || []).join(', ')) + '</td></tr>';
      }
      h += '</tbody></table>';
    }
    h += '<h4 class="blk">空袭 / 深弹派生（起火）</h4>' + renderDerivedTable(dg);
    return h;
  }
  if (g === 'antiAir') {
    h += renderViewSec(viewSec(s, 'antiAir'));
    h += '<h4 class="blk">防空派生</h4>' + renderDerivedTable(dg);
    h += '<h4 class="blk">防空优先扇区 prioritySector</h4>' + prioritySectorHtml(s);
    return h;
  }
  if (g === 'sonar') {
    const cards = ((s.blueprint && s.blueprint.consumables) || []).filter(c => SONAR_TYPES.includes(c.type));
    h += '<h4 class="blk">声纳 / 水听 / 雷达 / 反潜探测（探测类消耗品）</h4>';
    if (!cards.length) h += '<p class="muted small">（该船无声纳类消耗品）</p>';
    for (const c of cards) {
      h += '<div class="plane"><div class="plane-title"><b>' + esc(consumableZhName(c)) + '</b> ' +
        '<span class="pill">' + esc(SONAR_TYPE_ZH[c.type] || c.type) + '</span></div>' +
        kvGrid([
          ['key', c.key], ['type', c.type],
          ['探测距离 detectionRadius', c.detectionRadius != null ? (c.detectionRadius + ' m = ' + (c.detectionRadius / 1000) + ' km') : null],
          ['持续 workTime s', c.workTime], ['装填 reloadTime s', c.reloadTime],
          ['次数 charges', c.charges], ['准备 preparationTime s', c.preparationTime]
        ]) + '</div>';
    }
    const cv = viewSec(s, 'consumables');
    if (cv) {
      const rows = cv.blocks.flatMap(b => b.rows).filter(r =>
        /DetectionRadius/i.test(r.key) && SONAR_TYPES.includes(r.labelArgs && r.labelArgs.qualifier));
      if (rows.length) {
        h += '<h4 class="blk">view 行 · ConsumableDetectionRadius</h4><table class="dt"><thead><tr><th>key</th><th>限定</th><th>值</th><th>单位</th></tr></thead><tbody>';
        for (const r of rows) h += '<tr><td class="mono">' + esc(r.key) + '</td><td class="qual">' + esc(r.labelArgs && r.labelArgs.qualifier || '') + '</td><td class="num">' + fmtVal(r.value) + '</td><td class="mono">' + esc(zhUnit(r.unit)) + '</td></tr>';
        h += '</tbody></table>';
      }
    }
    h += '<h4 class="blk">声纳类消耗品派生</h4>' + renderDerivedTable((st.derived || []).filter(r => SONAR_TYPES.includes(r.qualifier)));
    return h;
  }
  if (g === 'consumables') {
    h += renderViewSec(viewSec(s, 'consumables'));
    h += '<h4 class="blk">消耗品卡 blueprint.consumables</h4>' + consumableCardsHtml(s);
    if (s.specialAbilities) h += '<p class="muted small">该舰有替代射击 / 作战指令 → 见「特殊指令」tab。</p>';
    h += '<h4 class="blk">消耗品派生</h4>' + renderDerivedTable(dg);
    return h;
  }
  if (g === 'special') {
    const sa = s.specialAbilities;
    if (!sa) return h + '<p class="muted">（该船无特殊指令）</p>';
    h += '<h4 class="blk">替代射击 · Alternative Fire Mode</h4>' + alternativeFireHtml(s);
    h += '<h4 class="blk">作战指令 · Combat Instructions</h4>' + combatInstructionsHtml(s);
    return h;
  }
  return h;
}

function renderDataSourceTab() {
  const items = LEGACY_TABS.map(k => [k, LEGACY_NAMES[k] || k]);
  let h = '<p class="muted">按数据源查看原始结构（旧视图）。主界面已按 <b>船体 → 主炮 → 鱼雷 → 飞机 → 副炮 → 空袭 → 防空 → 声纳 → 消耗品</b> 分组。</p>';
  h += '<div class="datalinks">' + items.map(([k, label]) =>
    '<button class="dlink" data-legacy="' + k + '">' + esc(label) + '</button>').join('') + '</div>';
  return h;
}

init();
