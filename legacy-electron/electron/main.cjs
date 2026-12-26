'use strict';

const { app, BrowserWindow, ipcMain, shell, dialog } = require('electron');
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');
const { execFile } = require('node:child_process');
const startup = require('./startup.cjs');

let win = null;

function dlog(...parts) {
  const line = parts.map((p) => (typeof p === 'string' ? p : JSON.stringify(p))).join(' ');
  console.log(line);
  if (process.env.LG_LOG) {
    try { fs.appendFileSync(process.env.LG_LOG, line + '\n'); } catch (_) {}
  }
}

function readFileAsDataUrl(filePath) {
  try {
    if (!filePath) return null;
    const p = String(filePath).trim().replace(/^"|"$/g, '');
    if (!p) return null;
    const buf = fs.readFileSync(p);
    if (buf.length < 64) return null;
    let mime = 'image/jpeg';
    if (buf[0] === 0x89 && buf[1] === 0x50) mime = 'image/png';
    else if (buf[0] === 0x42 && buf[1] === 0x4d) mime = 'image/bmp';
    else if (buf.slice(0, 4).toString() === 'RIFF' && buf.slice(8, 12).toString() === 'WEBP') mime = 'image/webp';
    return `data:${mime};base64,${buf.toString('base64')}`;
  } catch (_) {
    return null;
  }
}

function queryDesktopWallpaperPath() {
  return new Promise((resolve) => {
    const script = "[Console]::OutputEncoding=[Text.Encoding]::UTF8; (Get-ItemProperty -Path 'HKCU:\\Control Panel\\Desktop' -ErrorAction SilentlyContinue).Wallpaper";
    execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', script], { encoding: 'utf8', windowsHide: true, timeout: 8000 }, (err, stdout) => {
      if (err) return resolve('');
      resolve(String(stdout || '').trim());
    });
  });
}

async function readDesktopWallpaper() {
  if (process.platform !== 'win32') return null;
  const fromReg = await queryDesktopWallpaperPath();
  let data = readFileAsDataUrl(fromReg);
  if (data) return data;
  const transcoded = path.join(app.getPath('appData'), 'Microsoft', 'Windows', 'Themes', 'TranscodedWallpaper');
  data = readFileAsDataUrl(transcoded);
  return data || null;
}

const iconCache = new Map();

async function getIcon(target) {
  if (!target) return null;
  if (iconCache.has(target)) return iconCache.get(target);
  let url = null;
  try {
    if (fs.existsSync(target)) {
      const img = await app.getFileIcon(target, { size: 'large' });
      if (img && !img.isEmpty()) url = img.toDataURL();
    }
  } catch (_) {}
  iconCache.set(target, url);
  return url;
}

function safe(handler) {
  return async (...args) => {
    try {
      return { ok: true, data: await handler(...args) };
    } catch (e) {
      return { ok: false, error: (e && e.message) ? e.message : String(e) };
    }
  };
}

function createWindow() {
  win = new BrowserWindow({
    width: 1500,
    height: 940,
    minWidth: 1120,
    minHeight: 700,
    frame: false,
    transparent: true,
    backgroundColor: '#00000000',
    hasShadow: false,
    show: false,
    title: '启动项',
    webPreferences: {
      preload: path.join(__dirname, 'preload.cjs'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
      backgroundThrottling: false
    }
  });

  win.once('ready-to-show', () => win.show());
  win.loadFile(path.join(__dirname, '..', 'src', 'index.html'));

  if (process.env.LG_DEBUG) {
    win.webContents.on('console-message', (...args) => {
      const first = args[0];
      const msg = first && typeof first === 'object' && 'message' in first
        ? `[${first.level}] ${first.message} (${first.sourceId || ''}:${first.lineNumber || ''})`
        : `[${args[1]}] ${args[2]} (${args[4] || ''}:${args[3] || ''})`;
      dlog('[renderer]', msg);
    });
    win.webContents.on('did-fail-load', (_e, code, desc) => dlog('[renderer] did-fail-load', String(code), desc));
    win.webContents.on('render-process-gone', (_e, details) => dlog('[renderer] gone', details));
  }

  win.on('maximize', () => win.webContents.send('win:state', { maximized: true }));
  win.on('unmaximize', () => win.webContents.send('win:state', { maximized: false }));

  if (process.env.LG_SHOT) {
    win.webContents.once('did-finish-load', () => {
      setTimeout(async () => {
        try {
          if (process.env.LG_SHOT_JS) {
            await win.webContents.executeJavaScript(process.env.LG_SHOT_JS, true);
            await new Promise((r) => setTimeout(r, Number(process.env.LG_SHOT_WAIT || 1500)));
          }
          const img = await win.webContents.capturePage();
          fs.writeFileSync(process.env.LG_SHOT, img.toPNG());
          dlog('[LG_SHOT] saved', process.env.LG_SHOT);
        } catch (e) {
          dlog('[LG_SHOT] error', String(e && e.stack || e));
        }
        app.quit();
      }, Number(process.env.LG_SHOT_DELAY || 3000));
    });
  }
}

app.whenReady().then(() => {
  createWindow();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});

app.on('window-all-closed', () => app.quit());

ipcMain.on('win:minimize', () => win && win.minimize());
ipcMain.on('win:toggleMaximize', () => {
  if (!win) return;
  if (win.isMaximized()) win.unmaximize();
  else win.maximize();
});
ipcMain.on('win:close', () => win && win.close());
ipcMain.handle('win:state', () => ({ maximized: !!(win && win.isMaximized()) }));

ipcMain.handle('scene:wallpaper', safe(() => readDesktopWallpaper()));
ipcMain.handle('scene:pick', safe(async () => {
  const res = await dialog.showOpenDialog(win, {
    title: '选择背景图片',
    properties: ['openFile'],
    filters: [{ name: '图片', extensions: ['jpg', 'jpeg', 'png', 'webp', 'bmp'] }]
  });
  if (res.canceled || !res.filePaths.length) return null;
  const data = readFileAsDataUrl(res.filePaths[0]);
  if (!data) throw new Error('无法读取所选图片');
  return { dataUrl: data, filePath: res.filePaths[0] };
}));

ipcMain.handle('startup:list', safe(() => startup.list()));
ipcMain.handle('startup:setEnabled', safe((_e, id, enabled) => startup.setEnabled(id, enabled)));
ipcMain.handle('startup:remove', safe((_e, id) => startup.remove(id)));
ipcMain.handle('startup:add', safe((_e, payload) => startup.add(payload)));
ipcMain.handle('startup:openLocation', safe((_e, id) => startup.openLocation(id)));
ipcMain.handle('icon:get', safe((_e, target) => getIcon(target)));

ipcMain.handle('system:info', safe(() => ({
  username: os.userInfo().username,
  hostname: os.hostname(),
  release: os.release(),
  platform: process.platform
})));

ipcMain.handle('shell:openExternal', safe((_e, url) => {
  if (/^https?:\/\//i.test(String(url))) return shell.openExternal(url);
  throw new Error('仅支持 http/https 链接');
}));
