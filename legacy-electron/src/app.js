import { GlassEngine } from './glass/engine.js';
import { createSwitch } from './ui/switch.js';
import { openModal } from './ui/modal.js';

const api = window.lg;
const $ = (sel, root = document) => root.querySelector(sel);

const svg = (paths, size = 16) =>
  `<svg viewBox="0 0 24 24" width="${size}" height="${size}" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${paths}</svg>`;

const ICON_PATHS = {
  layers: '<path d="M12 3 3 8l9 5 9-5-9-5Z"/><path d="m3 13 9 5 9-5"/>',
  checkCircle: '<circle cx="12" cy="12" r="9"/><path d="m8.5 12.2 2.4 2.4 4.6-4.8"/>',
  pauseCircle: '<circle cx="12" cy="12" r="9"/><path d="M10 9v6M14 9v6"/>',
  register: '<rect x="4" y="4" width="16" height="16" rx="3.5"/><path d="M8 9h8M8 12.5h8M8 16h5"/>',
  folder: '<path d="M3 7.5A2.5 2.5 0 0 1 5.5 5h3.2l2 2.2h7.8A2.5 2.5 0 0 1 21 9.7v7.8a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5v-10Z"/>',
  external: '<path d="M14 5h5v5"/><path d="M19 5 10.5 13.5"/><path d="M9 7H7a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2v-2"/>',
  trash: '<path d="M4 7h16"/><path d="M9 7V5a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2"/><path d="M6.5 7l.8 11.2A2 2 0 0 0 9.3 20h5.4a2 2 0 0 0 2-1.8L17.5 7"/>',
  inbox: '<path d="M4 13.5 6 5h12l2 8.5"/><path d="M4 13.5V18a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-4.5h-5.2a2.8 2.8 0 0 1-5.6 0H4Z"/>'
};
const ICONS = Object.fromEntries(Object.entries(ICON_PATHS).map(([k, p]) => [k, svg(p, 16)]));

const FILTER_TITLES = {
  all: '全部启动项',
  enabled: '已启用',
  disabled: '已禁用',
  'hkcu-run': '注册表 Run · 当前用户',
  'hklm-run': '注册表 Run · 本机',
  'hklm-run32': '注册表 Run · 本机 32 位',
  'startup-user': '启动文件夹 · 当前用户',
  'startup-common': '启动文件夹 · 所有用户'
};
const SOURCE_NAV = [
  ['hkcu-run', '注册表 Run · 当前用户', 'register'],
  ['hklm-run', '注册表 Run · 本机', 'register'],
  ['hklm-run32', '注册表 Run · 本机 32 位', 'register'],
  ['startup-user', '启动文件夹 · 当前用户', 'folder'],
  ['startup-common', '启动文件夹 · 所有用户', 'folder']
];

const state = {
  items: [],
  errors: [],
  filter: 'all',
  search: '',
  selectedId: null,
  ready: false
};

let engine = null;
let currentSwitch = null;
let refreshing = false;
let defaultWallpaper = null;
const iconPromises = new Map();

// ------------------------------------------------------------------ helpers

function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

function hashHue(str) {
  let h = 0;
  for (const ch of String(str)) h = (h * 31 + ch.codePointAt(0)) >>> 0;
  return h % 360;
}

function letterOf(name) {
  const t = String(name || '').trim();
  return (t[0] || '?').toUpperCase();
}

function tileStyle(name) {
  const hue = hashHue(name);
  return `background:linear-gradient(145deg,hsl(${hue} 52% 50%),hsl(${(hue + 42) % 360} 58% 36%))`;
}

function toast(msg, type = 'ok') {
  const host = $('#toast-host');
  const el = document.createElement('div');
  el.className = 'toast' + (type === 'error' ? ' is-error' : '');
  el.textContent = msg;
  host.appendChild(el);
  setTimeout(() => {
    el.classList.add('is-out');
    setTimeout(() => el.remove(), 240);
  }, type === 'error' ? 4200 : 2400);
}

function iconPromise(target) {
  let p = iconPromises.get(target);
  if (!p) {
    p = api.startup.icon(target).then((r) => (r && r.ok ? r.data : null)).catch(() => null);
    iconPromises.set(target, p);
  }
  return p;
}

function paintIcon(id, url) {
  document.querySelectorAll('[data-icon-id]').forEach((el) => {
    if (el.dataset.iconId !== id) return;
    const img = document.createElement('img');
    img.draggable = false;
    img.alt = '';
    img.src = url;
    el.classList.add('has-img');
    el.replaceChildren(img);
  });
}

function hydrateIcon(item) {
  if (!item.exePath) return;
  iconPromise(item.exePath).then((url) => {
    if (url) paintIcon(item.id, url);
  });
}

// ------------------------------------------------------------------ data

async function refresh({ initial = false, manual = false } = {}) {
  if (refreshing) return;
  refreshing = true;
  if (!state.ready) updateStatus('正在读取启动项…');
  try {
    const res = await api.startup.list();
    if (!res.ok) throw new Error(res.error);
    state.items = res.data.items || [];
    state.errors = res.data.errors || [];
    state.ready = true;
    if (state.selectedId && !state.items.some((i) => i.id === state.selectedId)) state.selectedId = null;
    if (!state.selectedId && state.items.length) state.selectedId = state.items[0].id;
    renderAll();
    if (manual) toast(`已刷新，共 ${state.items.length} 个启动项`);
    if (state.errors.length && initial) toast('部分启动项读取失败：' + state.errors[0], 'error');
  } catch (e) {
    state.ready = true;
    toast('读取启动项失败：' + (e.message || e), 'error');
    updateStatus('读取失败');
  } finally {
    refreshing = false;
  }
}

function counts() {
  const n = state.items.length;
  let en = 0;
  const bySource = {};
  for (const it of state.items) {
    if (it.enabled) en++;
    bySource[it.source] = (bySource[it.source] || 0) + 1;
  }
  return { n, en, dis: n - en, bySource };
}

function filteredItems() {
  const q = state.search.trim().toLowerCase();
  return state.items.filter((it) => {
    if (state.filter === 'enabled' && !it.enabled) return false;
    if (state.filter === 'disabled' && it.enabled) return false;
    if (state.filter !== 'all' && state.filter !== 'enabled' && state.filter !== 'disabled' && it.source !== state.filter) return false;
    if (q) {
      const hay = `${it.name} ${it.command} ${it.location} ${it.sourceLabel}`.toLowerCase();
      if (!hay.includes(q)) return false;
    }
    return true;
  });
}

// ------------------------------------------------------------------ render

function updateStatus(text) {
  const el = $('#status-text');
  if (text) {
    el.textContent = text;
    return;
  }
  const c = counts();
  el.textContent = `共 ${c.n} 项 · 已启用 ${c.en} · 已禁用 ${c.dis}`;
}

function renderAll() {
  renderSidebar();
  renderList();
  renderDetail();
  updateStatus();
}

function navItemHTML({ id, label, icon, count }) {
  return `<button type="button" class="nav-item ${state.filter === id ? 'is-active' : ''}" data-filter="${id}">
    <span class="nav-ico">${ICONS[icon]}</span>
    <span class="nav-label">${esc(label)}</span>
    <span class="nav-count">${count}</span>
  </button>`;
}

function renderSidebar() {
  const c = counts();
  $('#nav-filters').innerHTML = [
    { id: 'all', label: '全部启动项', icon: 'layers', count: c.n },
    { id: 'enabled', label: '已启用', icon: 'checkCircle', count: c.en },
    { id: 'disabled', label: '已禁用', icon: 'pauseCircle', count: c.dis }
  ].map(navItemHTML).join('');
  $('#nav-sources').innerHTML = SOURCE_NAV.map(([id, label, icon]) => navItemHTML({ id, label, icon, count: c.bySource[id] || 0 })).join('');
}

function itemRowHTML(it) {
  const sel = it.id === state.selectedId ? ' is-selected' : '';
  const dis = it.enabled ? '' : ' is-disabled';
  return `<div class="item${sel}${dis}" data-id="${esc(it.id)}" role="button" tabindex="0">
    <div class="item-icon" data-icon-id="${esc(it.id)}" style="${tileStyle(it.name)}">${esc(letterOf(it.name))}</div>
    <div class="item-main">
      <div class="item-name">${esc(it.name)}</div>
      <div class="item-cmd">${esc(it.command)}</div>
      <div class="item-meta"><span class="dot"></span><span>${esc(it.sourceShort)}</span><span>·</span><span>${it.enabled ? '已启用' : '已禁用'}</span></div>
    </div>
  </div>`;
}

function renderList() {
  const items = filteredItems();
  const c = counts();
  $('#list-title').textContent = FILTER_TITLES[state.filter] || '启动项';
  $('#list-sub').textContent = state.ready
    ? `共 ${c.n} 项 · 已启用 ${c.en} · 已禁用 ${c.dis}`
    : '正在读取…';
  $('#list-badge').textContent = items.length === c.n ? String(c.n) : `${items.length} / ${c.n}`;

  const listEl = $('#item-list');
  if (!items.length) {
    listEl.innerHTML = `<div class="list-empty">${state.ready ? (state.search.trim() ? '没有匹配的启动项' : '这里还没有启动项') : '正在读取启动项…'}</div>`;
    return;
  }
  listEl.innerHTML = items.map(itemRowHTML).join('');
  items.forEach(hydrateIcon);
}

function renderDetail() {
  const el = $('#detail');
  if (currentSwitch) {
    currentSwitch.destroy();
    currentSwitch = null;
  }
  const item = state.items.find((i) => i.id === state.selectedId);
  if (!item) {
    const msg = !state.ready ? '正在读取启动项…' : (state.items.length ? '选择一个启动项查看详情' : '没有找到任何启动项');
    el.innerHTML = `<div class="detail-empty">${svg(ICON_PATHS.inbox, 44)}<div>${msg}</div></div>`;
    return;
  }

  const typeLabel = item.kind === 'registry' ? '注册表 Run 项' : '启动文件夹项';
  const kindLabel = { String: 'REG_SZ', ExpandString: 'REG_EXPAND_SZ', MultiString: 'REG_MULTI_SZ' }[item.regKind] || item.regKind || '';
  const scopeLabel = item.scope === 'machine' ? '所有用户' : '当前用户';

  el.innerHTML = `
    <div class="detail-scroll">
      <div class="detail-top">
        <div class="item-icon detail-icon" data-icon-id="${esc(item.id)}" style="${tileStyle(item.name)}">${esc(letterOf(item.name))}</div>
        <div class="detail-title">
          <h2 class="detail-name">${esc(item.name)}</h2>
          <div class="detail-sub">
            <span class="pill ${item.enabled ? 'pill-on' : 'pill-off'}">${item.enabled ? '已启用' : '已禁用'}</span>
            <span class="pill pill-type">${esc(typeLabel)}</span>
            <span>${esc(scopeLabel)}</span>
          </div>
        </div>
      </div>

      <div class="switch-row">
        <div>
          <div class="switch-row-title">开机时启动</div>
          <div class="switch-row-sub">${item.enabled ? '登录 Windows 时自动运行' : '已禁用，登录 Windows 时不会运行'}</div>
        </div>
        <div id="switch-slot"></div>
      </div>

      <div class="detail-actions">
        <button type="button" class="lg-btn btn-lg" data-glass="button" data-interactive data-act="location">${svg(ICON_PATHS.external, 15)}<span>打开文件位置</span></button>
        <button type="button" class="lg-btn btn-lg" data-glass="button" data-interactive data-tint="rgba(255,69,58,0.24)" data-act="remove">${svg(ICON_PATHS.trash, 15)}<span>移除</span></button>
      </div>

      <div class="detail-card">
        <div class="field"><div class="field-label">命令行</div><div class="field-value mono">${esc(item.command)}</div></div>
        ${item.exePath && item.exePath !== item.command ? `<div class="field"><div class="field-label">可执行文件</div><div class="field-value mono">${esc(item.exePath)}</div></div>` : ''}
        <div class="field"><div class="field-label">位置</div><div class="field-value mono">${esc(item.location)}</div></div>
        <div class="field"><div class="field-label">类型</div><div class="field-value">${esc(item.kind === 'registry' ? `注册表值 · ${kindLabel}` : '启动文件夹文件')}</div></div>
        <div class="field"><div class="field-label">范围</div><div class="field-value">${esc(item.scope === 'machine' ? '所有用户（修改需要管理员权限）' : '当前用户')}</div></div>
      </div>

      ${item.enabled ? '' : `<p class="detail-note">此项已被禁用：原条目已移入本程序的禁用区（<code>${esc(item.kind === 'registry' ? 'HKEY_CURRENT_USER\\Software\\LiquidGlassStartup\\Disabled' : '%APPDATA%\\LiquidGlassStartup\\Disabled')}</code>），重新打开开关即可恢复原位。</p>`}
    </div>`;

  currentSwitch = createSwitch(engine, {
    checked: item.enabled,
    label: `切换 ${item.name} 开机启动`,
    onChange: (v) => handleToggle(item, v)
  });
  $('#switch-slot').appendChild(currentSwitch.el);
  hydrateIcon(item);
}

function selectItem(id) {
  if (state.selectedId === id) return;
  state.selectedId = id;
  document.querySelectorAll('#item-list .item').forEach((row) => {
    row.classList.toggle('is-selected', row.dataset.id === id);
  });
  renderDetail();
}

// ------------------------------------------------------------------ actions

async function handleToggle(item, next) {
  const res = await api.startup.setEnabled(item.id, next);
  if (!res || !res.ok) {
    toast((res && res.error) || '操作失败', 'error');
    if (currentSwitch) currentSwitch.setChecked(!next, true, true);
    return;
  }
  item.enabled = next;
  toast(next ? `已启用「${item.name}」` : `已禁用「${item.name}」`);
  await refresh();
}

async function confirmRemove(item) {
  const action = await openModal({
    title: '移除启动项',
    bodyHTML: `<p class="modal-text">确定移除「<b>${esc(item.name)}</b>」吗？</p>
      <p class="form-hint">${item.kind === 'registry' ? '将从注册表中删除该启动项的值，此操作不可撤销。' : '启动文件夹中的文件会被移入回收站。'}</p>`,
    buttons: [
      { id: 'cancel', label: '取消' },
      { id: 'remove', label: '移除', kind: 'danger' }
    ]
  });
  if (action !== 'remove') return;
  const res = await api.startup.remove(item.id);
  if (!res || !res.ok) {
    toast((res && res.error) || '移除失败', 'error');
    return;
  }
  toast(`已移除「${item.name}」`);
  state.selectedId = null;
  await refresh();
}

async function openAddDialog() {
  const draft = { name: '', cmd: '' };
  const action = await openModal({
    title: '添加启动项',
    bodyHTML: `
      <div class="form-field">
        <label for="add-name">名称</label>
        <input id="add-name" placeholder="例如：MyTool" maxlength="120" spellcheck="false" autocomplete="off">
      </div>
      <div class="form-field">
        <label for="add-cmd">命令</label>
        <input id="add-cmd" placeholder='"C:\\Program Files\\App\\app.exe" --minimized' spellcheck="false" autocomplete="off">
      </div>
      <p class="form-hint">将写入 <code>HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Run</code>（当前用户）。</p>`,
    buttons: [
      { id: 'cancel', label: '取消' },
      { id: 'add', label: '添加', kind: 'primary' }
    ],
    onMount(panel, close) {
      const nameEl = panel.querySelector('#add-name');
      const cmdEl = panel.querySelector('#add-cmd');
      nameEl.addEventListener('input', () => { draft.name = nameEl.value; });
      cmdEl.addEventListener('input', () => { draft.cmd = cmdEl.value; });
      panel.addEventListener('keydown', (e) => {
        if (e.key === 'Enter') {
          e.preventDefault();
          close('add');
        }
      });
    }
  });
  if (action !== 'add') return;

  const name = draft.name.trim();
  const command = draft.cmd.trim();
  if (!name || !command) {
    toast('请填写名称和命令', 'error');
    return;
  }
  const res = await api.startup.add({ name, command });
  if (!res || !res.ok) {
    toast((res && res.error) || '添加失败', 'error');
    return;
  }
  toast(`已添加「${name}」`);
  state.filter = 'all';
  state.search = '';
  $('#search').value = '';
  await refresh();
  if (res.data && res.data.id) selectItem(res.data.id);
}

// ------------------------------------------------------------------ wiring

function wireWindow() {
  $('#btn-close').addEventListener('click', () => api.window.close());
  $('#btn-min').addEventListener('click', () => api.window.minimize());
  $('#btn-max').addEventListener('click', () => api.window.toggleMaximize());
  api.window.onState((s) => engine.setWindowRadius(s && s.maximized ? 0 : 18));
  api.window.getState().then((s) => {
    if (s && s.maximized) engine.setWindowRadius(0);
  }).catch(() => {});
}

function wireToolbar() {
  $('#btn-add').addEventListener('click', openAddDialog);
  $('#btn-refresh').addEventListener('click', () => refresh({ manual: true }));
  $('#search').addEventListener('input', (e) => {
    state.search = e.target.value;
    renderList();
  });
}

function wireSidebar() {
  const onNav = (e) => {
    const btn = e.target.closest('.nav-item');
    if (!btn) return;
    state.filter = btn.dataset.filter;
    renderSidebar();
    renderList();
  };
  $('#nav-filters').addEventListener('click', onNav);
  $('#nav-sources').addEventListener('click', onNav);
}

function wireList() {
  const listEl = $('#item-list');
  listEl.addEventListener('click', (e) => {
    const row = e.target.closest('.item');
    if (row) selectItem(row.dataset.id);
  });
  listEl.addEventListener('keydown', (e) => {
    if (e.key !== 'Enter' && e.key !== ' ') return;
    const row = e.target.closest('.item');
    if (!row) return;
    e.preventDefault();
    selectItem(row.dataset.id);
  });
}

function wireDetail() {
  const el = $('#detail');
  el.addEventListener('click', async (e) => {
    const btn = e.target.closest('[data-act]');
    if (!btn) return;
    const item = state.items.find((i) => i.id === state.selectedId);
    if (!item) return;
    if (btn.dataset.act === 'remove') {
      await confirmRemove(item);
    } else if (btn.dataset.act === 'location') {
      const res = await api.startup.openLocation(item.id);
      if (!res || !res.ok) toast((res && res.error) || '打开失败', 'error');
    }
  });
}

function setSceneSeg(active) {
  document.querySelectorAll('#scene-seg button').forEach((b) => {
    b.classList.toggle('is-active', b.dataset.scene === active);
  });
}

async function loadDefaultWallpaper() {
  const res = await api.scene.getWallpaper();
  if (res && res.ok && res.data) {
    defaultWallpaper = res.data;
    const ok = await engine.setWallpaper(defaultWallpaper);
    return ok;
  }
  return false;
}

async function initScene() {
  const ok = await loadDefaultWallpaper();
  if (ok) {
    setSceneSeg('wallpaper');
  } else {
    engine.setSceneMode('aurora');
    setSceneSeg('aurora');
  }
}

function wireScene() {
  $('#scene-seg').addEventListener('click', async (e) => {
    const btn = e.target.closest('button');
    if (!btn) return;
    const mode = btn.dataset.scene;
    if (mode === 'wallpaper') {
      if (!engine.wallpaper) {
        const ok = await loadDefaultWallpaper();
        if (!ok) return toast('没有找到桌面壁纸，可点击「选图…」手动选择', 'error');
      } else {
        engine.setSceneMode('wallpaper');
      }
      setSceneSeg('wallpaper');
    } else if (mode === 'aurora') {
      engine.setSceneMode('aurora');
      setSceneSeg('aurora');
    } else if (mode === 'pick') {
      const res = await api.scene.pickImage();
      if (!res || !res.ok) {
        if (res && res.error) toast(res.error, 'error');
        return;
      }
      if (!res.data || !res.data.dataUrl) return;
      const ok = await engine.setWallpaper(res.data.dataUrl);
      if (ok) setSceneSeg('wallpaper');
      else toast('无法使用所选图片', 'error');
    }
  });
}

// ------------------------------------------------------------------ boot

function init() {
  engine = new GlassEngine($('#glass-canvas'), { dprCap: 2 });
  window.__liquidGlass = engine; // 调试与二次开发入口
  engine.start();

  wireWindow();
  wireToolbar();
  wireSidebar();
  wireList();
  wireDetail();
  wireScene();

  renderSidebar();
  renderList();
  renderDetail();

  initScene();
  refresh({ initial: true });
}

init();
