'use strict';

const { execFile } = require('node:child_process');
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');

let electronShell = null;
try {
  electronShell = require('electron').shell;
} catch (_) {}

const PS_SCRIPT = path.join(__dirname, 'startup.ps1');

const SOURCES = {
  'hkcu-run': { label: '注册表 Run · 当前用户', short: 'HKCU Run', hive: 'HKEY_CURRENT_USER', scope: 'user' },
  'hklm-run': { label: '注册表 Run · 本机', short: 'HKLM Run', hive: 'HKEY_LOCAL_MACHINE', scope: 'machine' },
  'hklm-run32': { label: '注册表 Run · 本机 (32 位)', short: 'HKLM Run32', hive: 'HKEY_LOCAL_MACHINE', scope: 'machine' }
};

const RUN_SUBKEY = 'Software\\Microsoft\\Windows\\CurrentVersion\\Run';
const DISPLAY_PATH = {
  'hkcu-run': 'HKEY_CURRENT_USER\\' + RUN_SUBKEY,
  'hklm-run': 'HKEY_LOCAL_MACHINE\\' + RUN_SUBKEY,
  'hklm-run32': 'HKEY_LOCAL_MACHINE\\Software\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Run'
};
const STORE_DISPLAY = 'HKEY_CURRENT_USER\\Software\\LiquidGlassStartup\\Disabled';

const FOLDERS = {
  'startup-user': {
    label: '启动文件夹 · 当前用户',
    short: '用户启动文件夹',
    scope: 'user',
    dir: path.join(process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming'), 'Microsoft', 'Windows', 'Start Menu', 'Programs', 'Startup')
  },
  'startup-common': {
    label: '启动文件夹 · 所有用户',
    short: '公共启动文件夹',
    scope: 'machine',
    dir: path.join(process.env.ProgramData || 'C:\\ProgramData', 'Microsoft', 'Windows', 'Start Menu', 'Programs', 'Startup')
  }
};

const BACKUP_DIR = path.join(process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming'), 'LiquidGlassStartup', 'Disabled');

function b64url(str) {
  return Buffer.from(str, 'utf8').toString('base64url');
}

function fromB64url(str) {
  return Buffer.from(str, 'base64url').toString('utf8');
}

function friendlyError(message) {
  const msg = String(message || '未知错误');
  if (/not allowed|denied|拒绝|权限|UnauthorizedAccess/i.test(msg)) {
    return '需要管理员权限才能修改此项（系统级 HKLM 注册表项或公共启动文件夹）';
  }
  if (/^exists:/.test(msg)) return '同名启动项已存在';
  if (/not found/i.test(msg)) return '启动项已不存在，可能被其他程序修改，请刷新列表';
  return msg.replace(/^Exception: /, '');
}

function runPs(action, payload) {
  return new Promise((resolve, reject) => {
    const b64 = Buffer.from(JSON.stringify(payload || {}), 'utf8').toString('base64');
    const args = ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', PS_SCRIPT, '-Action', action, '-Payload', b64];
    execFile('powershell.exe', args, { encoding: 'utf8', windowsHide: true, timeout: 20000, maxBuffer: 8 * 1024 * 1024 }, (err, stdout, stderr) => {
      const lines = String(stdout || '').split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
      const last = lines[lines.length - 1];
      if (!last) {
        return reject(new Error(friendlyError(err ? err.message : (stderr || 'PowerShell 无输出'))));
      }
      let json;
      try {
        json = JSON.parse(last);
      } catch (_) {
        return reject(new Error(friendlyError(last.slice(0, 300))));
      }
      if (json && json.ok === false) return reject(new Error(friendlyError(json.error)));
      resolve(json);
    });
  });
}

function expandEnv(value) {
  return String(value || '').replace(/%([^%]+)%/g, (match, name) => {
    const key = Object.keys(process.env).find((k) => k.toLowerCase() === name.toLowerCase());
    return key ? process.env[key] : match;
  });
}

function extractExe(command) {
  const cmd = expandEnv(command).trim();
  if (!cmd) return '';
  if (cmd.startsWith('"')) {
    const end = cmd.indexOf('"', 1);
    return end > 1 ? cmd.slice(1, end) : cmd.slice(1);
  }
  const m = cmd.match(/^(.+?\.(?:exe|com|bat|cmd|vbs|ps1|lnk|url|msi|dll))(?=\s|$|,)/i);
  if (m) return m[1];
  return cmd.split(/\s+/)[0];
}

function makeRegItem(sourceId, name, value, kind, enabled, token) {
  const info = SOURCES[sourceId];
  const expanded = expandEnv(value);
  return {
    id: `reg|${sourceId}|${b64url(name)}`,
    kind: 'registry',
    source: sourceId,
    sourceLabel: info.label,
    sourceShort: info.short,
    scope: info.scope,
    name,
    command: expanded,
    rawCommand: value,
    regKind: kind,
    location: enabled ? DISPLAY_PATH[sourceId] : `${STORE_DISPLAY}（原位置 ${DISPLAY_PATH[sourceId]}）`,
    exePath: extractExe(expanded),
    token: token || null,
    enabled
  };
}

function listFolder(dir, folderId, enabled) {
  const out = [];
  let names = [];
  try {
    names = fs.readdirSync(dir, { withFileTypes: true });
  } catch (_) {
    return out;
  }
  const prefix = folderId + '__';
  for (const ent of names) {
    if (!ent.isFile()) continue;
    const rawName = ent.name;
    if (/^desktop\.ini$/i.test(rawName)) continue;
    let fileName = rawName;
    if (!enabled) {
      if (!rawName.startsWith(prefix)) continue;
      fileName = rawName.slice(prefix.length);
    }
    const fullPath = path.join(dir, rawName);
    const info = FOLDERS[folderId];
    out.push({
      id: `dir|${folderId}|${b64url(fileName)}`,
      kind: 'folder',
      source: folderId,
      sourceLabel: info.label,
      sourceShort: info.short,
      scope: info.scope,
      name: fileName.replace(/\.(lnk|url)$/i, ''),
      command: fullPath,
      rawCommand: fullPath,
      location: enabled ? info.dir : `${dir}（原位置 ${info.dir}）`,
      exePath: fullPath,
      token: enabled ? null : rawName,
      enabled
    });
  }
  return out;
}

async function list() {
  const items = [];
  const errors = [];

  if (process.platform === 'win32') {
    try {
      const reg = await runPs('list', {});
      const sources = reg.sources || {};
      for (const sourceId of Object.keys(SOURCES)) {
        for (const e of sources[sourceId] || []) {
          items.push(makeRegItem(sourceId, e.name, e.value, e.kind, true));
        }
      }
      for (const d of reg.disabled || []) {
        let meta;
        try {
          meta = JSON.parse(fromB64url(d.name));
        } catch (_) {
          continue;
        }
        if (!meta || !SOURCES[meta.sourceId]) continue;
        if (items.some((it) => it.id === `reg|${meta.sourceId}|${b64url(meta.name)}`)) continue;
        items.push(makeRegItem(meta.sourceId, meta.name, d.value, meta.kind || 'String', false, d.name));
      }
    } catch (e) {
      errors.push(e.message);
    }
  }

  for (const folderId of Object.keys(FOLDERS)) {
    items.push(...listFolder(FOLDERS[folderId].dir, folderId, true));
    items.push(...listFolder(BACKUP_DIR, folderId, false));
  }

  items.sort((a, b) => {
    if (a.enabled !== b.enabled) return a.enabled ? -1 : 1;
    return a.name.localeCompare(b.name, 'zh-Hans-CN');
  });

  return { items, errors };
}

function parseId(id) {
  const parts = String(id).split('|');
  if (parts[0] === 'reg' && parts.length >= 3) {
    return { kind: 'registry', sourceId: parts[1], name: fromB64url(parts[2]) };
  }
  if (parts[0] === 'dir' && parts.length >= 3) {
    return { kind: 'folder', folderId: parts[1], fileName: fromB64url(parts[2]) };
  }
  throw new Error('无效的启动项 ID');
}

async function setEnabled(id, enabled) {
  const p = parseId(id);
  if (p.kind === 'registry') {
    if (!SOURCES[p.sourceId]) throw new Error('未知的注册表来源');
    if (!enabled) {
      const token = (await runPs('disable', { sourceId: p.sourceId, name: p.name })).token;
      return { token };
    }
    const reg = await runPs('list', {});
    const entry = (reg.disabled || []).find((d) => {
      try {
        const meta = JSON.parse(fromB64url(d.name));
        return meta.sourceId === p.sourceId && meta.name === p.name;
      } catch (_) {
        return false;
      }
    });
    if (!entry) throw new Error('未找到对应的已禁用记录');
    await runPs('enable', { token: entry.name });
    return {};
  }

  const folder = FOLDERS[p.folderId];
  if (!folder) throw new Error('未知的启动文件夹');
  const enabledPath = path.join(folder.dir, p.fileName);
  const backupName = `${p.folderId}__${p.fileName}`;
  const backupPath = path.join(BACKUP_DIR, backupName);
  if (!enabled) {
    if (!fs.existsSync(enabledPath)) throw new Error('启动文件夹中的项目已不存在');
    fs.mkdirSync(BACKUP_DIR, { recursive: true });
    fs.renameSync(enabledPath, backupPath);
  } else {
    if (!fs.existsSync(backupPath)) throw new Error('未找到已禁用的备份文件');
    fs.mkdirSync(folder.dir, { recursive: true });
    fs.renameSync(backupPath, enabledPath);
  }
  return {};
}

async function remove(id) {
  const p = parseId(id);
  if (p.kind === 'registry') {
    if (!SOURCES[p.sourceId]) throw new Error('未知的注册表来源');
    const reg = await runPs('list', {});
    const inSource = ((reg.sources || {})[p.sourceId] || []).some((e) => e.name === p.name);
    if (inSource) {
      await runPs('delete', { sourceId: p.sourceId, name: p.name });
      return {};
    }
    const entry = (reg.disabled || []).find((d) => {
      try {
        const meta = JSON.parse(fromB64url(d.name));
        return meta.sourceId === p.sourceId && meta.name === p.name;
      } catch (_) {
        return false;
      }
    });
    if (!entry) throw new Error('启动项已不存在');
    await runPs('deleteDisabled', { token: entry.name });
    return {};
  }

  const folder = FOLDERS[p.folderId];
  if (!folder) throw new Error('未知的启动文件夹');
  const enabledPath = path.join(folder.dir, p.fileName);
  const backupPath = path.join(BACKUP_DIR, `${p.folderId}__${p.fileName}`);
  const target = fs.existsSync(enabledPath) ? enabledPath : (fs.existsSync(backupPath) ? backupPath : null);
  if (!target) throw new Error('启动项文件已不存在');
  if (electronShell && electronShell.trashItem) {
    await electronShell.trashItem(target);
  } else {
    fs.unlinkSync(target);
  }
  return {};
}

async function add({ name, command }) {
  const n = String(name || '').trim();
  const c = String(command || '').trim();
  if (!n) throw new Error('请输入启动项名称');
  if (!c) throw new Error('请输入要执行的命令或程序路径');
  await runPs('add', { name: n, value: c });
  return { id: `reg|hkcu-run|${b64url(n)}` };
}

async function openLocation(id) {
  const p = parseId(id);
  let target = '';
  if (p.kind === 'registry') {
    const reg = await runPs('list', {});
    let entry = ((reg.sources || {})[p.sourceId] || []).find((e) => e.name === p.name);
    if (!entry) {
      const dis = (reg.disabled || []).find((d) => {
        try {
          const meta = JSON.parse(fromB64url(d.name));
          return meta.sourceId === p.sourceId && meta.name === p.name;
        } catch (_) {
          return false;
        }
      });
      if (dis) entry = { value: dis.value };
    }
    if (entry) target = extractExe(expandEnv(entry.value));
  } else {
    const folder = FOLDERS[p.folderId];
    const enabledPath = path.join(folder.dir, p.fileName);
    const backupPath = path.join(BACKUP_DIR, `${p.folderId}__${p.fileName}`);
    target = fs.existsSync(enabledPath) ? enabledPath : backupPath;
  }
  if (!target || !fs.existsSync(target)) throw new Error('找不到对应的文件，可能已被移动或卸载');
  if (electronShell && electronShell.showItemInFolder) {
    electronShell.showItemInFolder(target);
    return {};
  }
  return {};
}

module.exports = { list, setEnabled, remove, add, openLocation, SOURCES, FOLDERS };
