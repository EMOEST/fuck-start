'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('lg', {
  window: {
    minimize: () => ipcRenderer.send('win:minimize'),
    toggleMaximize: () => ipcRenderer.send('win:toggleMaximize'),
    close: () => ipcRenderer.send('win:close'),
    getState: () => ipcRenderer.invoke('win:state'),
    onState: (cb) => {
      ipcRenderer.on('win:state', (_e, s) => cb(s));
    }
  },
  scene: {
    getWallpaper: () => ipcRenderer.invoke('scene:wallpaper'),
    pickImage: () => ipcRenderer.invoke('scene:pick')
  },
  startup: {
    list: () => ipcRenderer.invoke('startup:list'),
    setEnabled: (id, enabled) => ipcRenderer.invoke('startup:setEnabled', id, enabled),
    remove: (id) => ipcRenderer.invoke('startup:remove', id),
    add: (item) => ipcRenderer.invoke('startup:add', item),
    openLocation: (id) => ipcRenderer.invoke('startup:openLocation', id),
    icon: (target) => ipcRenderer.invoke('icon:get', target)
  },
  system: {
    info: () => ipcRenderer.invoke('system:info')
  },
  shell: {
    openExternal: (url) => ipcRenderer.invoke('shell:openExternal', url)
  }
});
