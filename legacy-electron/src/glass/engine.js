// LiquidGlass engine — a WebGL2 port of the Kyant0/AndroidLiquidGlass (Backdrop) pipeline.
//
//   scene (wallpaper / aurora) ──► layer 0 + mip chain
//        └─ per glass element (DOM order), ping-pong between two layers:
//             dst ← blit(src); draw surface into dst sampling src (scene + earlier surfaces)
//             sample backdrop @ blur lod ─► vibrancy/colour controls
//             ─► rounded-rect SDF lens refraction (+ optional 7-tap dispersion)
//             ─► surface tint ─► inner shadow ─► specular/ambient rim ─► drop shadow
//             ─► generateMipmap(dst) so later surfaces can refract this one
//        └─ composite final layer to the canvas inside a rounded window mask
//
// Declare a surface with `data-glass` (preset name or JSON) + optional data-* attrs.
// Shape comes from the element's computed border-radius, position from its DOM rect.

import { VERT, SCENE_FRAG, COMPOSITE_FRAG, GLASS_FRAG } from './shaders.js';
import { parseElement, parseColorCached } from './params.js';

const SPRING_K = 420;
const SPRING_C = 34;
const ATTR_FILTER = [
  'data-glass', 'data-blur', 'data-refraction', 'data-refraction-height', 'data-depth',
  'data-dispersion', 'data-saturation', 'data-brightness', 'data-contrast', 'data-tint',
  'data-spec', 'data-ambient', 'data-highlight-width', 'data-highlight-falloff',
  'data-highlight-angle', 'data-inner-shadow', 'data-inner-shadow-radius', 'data-inner-shadow-x',
  'data-inner-shadow-y', 'data-shadow', 'data-shadow-radius', 'data-shadow-x', 'data-shadow-y',
  'data-opacity', 'data-interactive'
];

export class GlassEngine {
  constructor(canvas, opts = {}) {
    this.canvas = canvas;
    this.dprCap = opts.dprCap ?? 2;
    this.root = opts.root || document;

    const gl = canvas.getContext('webgl2', {
      alpha: true,
      premultipliedAlpha: false,
      antialias: false,
      depth: false,
      stencil: false,
      powerPreference: 'high-performance'
    });
    if (!gl) throw new Error('当前环境不支持 WebGL2，无法启用液态玻璃渲染');
    this.gl = gl;

    this.programs = {
      scene: this._createProgram(VERT, SCENE_FRAG),
      composite: this._createProgram(VERT, COMPOSITE_FRAG),
      glass: this._createProgram(VERT, GLASS_FRAG)
    };
    this._initQuad();

    this.W = 0;
    this.H = 0;
    this.dpr = 1;
    this.cssW = 0;
    this.cssH = 0;
    this.maxLod = 10;

    this.meta = new WeakMap();
    this.overrides = new WeakMap();
    this.pressStates = new Map();

    this.sceneMode = 'aurora';
    this.wallpaper = null;
    this.wallTex = null;
    this.windowRadius = 18;

    this._running = false;
    this._raf = 0;
    this._last = performance.now();
    this._time0 = performance.now();
    this._frame = this._frame.bind(this);

    this._resizeObs = new ResizeObserver(() => this.resize());
    this._resizeObs.observe(canvas);
    this.resize();

    this._mutObs = new MutationObserver((muts) => {
      for (const m of muts) {
        const el = m.target;
        if (el && el.nodeType === 1 && el.hasAttribute('data-glass')) this.refreshElement(el);
      }
    });
    this._mutObs.observe(document.documentElement, { subtree: true, attributes: true, attributeFilter: ATTR_FILTER });

    this._onPointerDown = (e) => {
      const el = e.target instanceof Element ? e.target.closest('[data-glass]') : null;
      if (!el) return;
      const params = this._baseParams(el);
      if (!params.interactive) return;
      let st = this.pressStates.get(el);
      if (!st) {
        st = { p: 0, vel: 0, target: 0, pressed: false };
        this.pressStates.set(el, st);
      }
      st.pressed = true;
      st.target = 1;
    };
    this._onPointerUp = () => {
      for (const st of this.pressStates.values()) {
        st.pressed = false;
        st.target = 0;
      }
    };
    window.addEventListener('pointerdown', this._onPointerDown, true);
    window.addEventListener('pointerup', this._onPointerUp, true);
    window.addEventListener('pointercancel', this._onPointerUp, true);
    window.addEventListener('blur', this._onPointerUp);
  }

  // ------------------------------------------------------------------ setup

  _createProgram(vsSrc, fsSrc) {
    const gl = this.gl;
    const compile = (type, src) => {
      const sh = gl.createShader(type);
      gl.shaderSource(sh, src);
      gl.compileShader(sh);
      if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) {
        const log = gl.getShaderInfoLog(sh);
        gl.deleteShader(sh);
        throw new Error('着色器编译失败: ' + log);
      }
      return sh;
    };
    const prog = gl.createProgram();
    const vs = compile(gl.VERTEX_SHADER, vsSrc);
    const fs = compile(gl.FRAGMENT_SHADER, fsSrc);
    gl.attachShader(prog, vs);
    gl.attachShader(prog, fs);
    gl.bindAttribLocation(prog, 0, 'aPos');
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) {
      throw new Error('着色器链接失败: ' + gl.getProgramInfoLog(prog));
    }
    gl.deleteShader(vs);
    gl.deleteShader(fs);
    const u = {};
    const count = gl.getProgramParameter(prog, gl.ACTIVE_UNIFORMS);
    for (let i = 0; i < count; i++) {
      const info = gl.getActiveUniform(prog, i);
      u[info.name] = gl.getUniformLocation(prog, info.name);
    }
    return { prog, u };
  }

  _initQuad() {
    const gl = this.gl;
    const vao = gl.createVertexArray();
    gl.bindVertexArray(vao);
    const buf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, buf);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([0, 0, 1, 0, 0, 1, 0, 1, 1, 0, 1, 1]), gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0);
    gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
    gl.bindVertexArray(null);
    this._vao = vao;
  }

  resize() {
    const c = this.canvas;
    const cw = c.clientWidth || window.innerWidth;
    const ch = c.clientHeight || window.innerHeight;
    const dpr = Math.min(window.devicePixelRatio || 1, this.dprCap);
    const W = Math.max(2, Math.round(cw * dpr));
    const H = Math.max(2, Math.round(ch * dpr));
    this.cssW = cw;
    this.cssH = ch;
    if (W === this.W && H === this.H && dpr === this.dpr) return;
    this.W = W;
    this.H = H;
    this.dpr = dpr;
    c.width = W;
    c.height = H;
    this._createTargets(W, H);
  }

  // two ping-pong composite layers: every glass surface samples the layer built so
  // far (scene + earlier surfaces), like Backdrop's CombinedBackdrop / LayerBackdrop.
  _createTargets(W, H) {
    const gl = this.gl;
    if (this.layers) {
      for (const t of this.layers) {
        gl.deleteTexture(t.tex);
        gl.deleteFramebuffer(t.fbo);
      }
    }
    this.maxLod = Math.max(1, Math.floor(Math.log2(Math.max(W, H))));
    this.layers = [this._createTarget(W, H), this._createTarget(W, H)];
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
  }

  _createTarget(W, H) {
    const gl = this.gl;
    const tex = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, tex);
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, W, H, 0, gl.RGBA, gl.UNSIGNED_BYTE, null);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    const fbo = gl.createFramebuffer();
    gl.bindFramebuffer(gl.FRAMEBUFFER, fbo);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0);
    const status = gl.checkFramebufferStatus(gl.FRAMEBUFFER);
    if (status !== gl.FRAMEBUFFER_COMPLETE) console.warn('[glass] layer FBO incomplete:', status);
    return { tex, fbo };
  }

  // ------------------------------------------------------------------ scene

  setSceneMode(mode) {
    this.sceneMode = mode === 'wallpaper' && this.wallpaper ? 'wallpaper' : 'aurora';
  }

  setWallpaper(src) {
    if (!src) {
      this.wallpaper = null;
      return Promise.resolve(false);
    }
    return new Promise((resolve) => {
      const img = new Image();
      img.onload = () => {
        const gl = this.gl;
        if (this.wallTex) gl.deleteTexture(this.wallTex);
        const tex = gl.createTexture();
        gl.bindTexture(gl.TEXTURE_2D, tex);
        gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false);
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, gl.RGBA, gl.UNSIGNED_BYTE, img);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
        this.wallTex = tex;
        this.wallpaper = { w: img.naturalWidth, h: img.naturalHeight };
        this.sceneMode = 'wallpaper';
        resolve(true);
      };
      img.onerror = () => resolve(false);
      img.src = src;
    });
  }

  setWindowRadius(cssPx) {
    this.windowRadius = cssPx;
  }

  // ------------------------------------------------------------------ elements

  _baseParams(el) {
    let m = this.meta.get(el);
    if (!m) {
      m = { params: parseElement(el) };
      this.meta.set(el, m);
      const ro = new ResizeObserver(() => this.refreshElement(el));
      ro.observe(el);
      m.ro = ro;
    }
    return m.params;
  }

  refreshElement(el) {
    const m = this.meta.get(el);
    if (!m) return;
    m.params = parseElement(el);
  }

  refresh() {
    this.root.querySelectorAll('[data-glass]').forEach((el) => this.refreshElement(el));
  }

  setParams(el, patch) {
    const cur = this.overrides.get(el) || {};
    this.overrides.set(el, { ...cur, ...patch });
  }

  clearParams(el) {
    this.overrides.delete(el);
  }

  _resolveParams(el) {
    const base = this._baseParams(el);
    const ov = this.overrides.get(el);
    let params = ov ? { ...base, ...ov } : base;
    if (params.interactive) params = this._applyPress(el, params);
    return params;
  }

  _stepPress(dt) {
    for (const [el, st] of this.pressStates) {
      if (!el.isConnected) {
        this.pressStates.delete(el);
        continue;
      }
      const a = -SPRING_K * (st.p - st.target) - SPRING_C * st.vel;
      st.vel += a * dt;
      st.p += st.vel * dt;
      if (Math.abs(st.p - st.target) < 0.0008 && Math.abs(st.vel) < 0.001) {
        st.p = st.target;
        st.vel = 0;
      }
    }
  }

  _applyPress(el, params) {
    const st = this.pressStates.get(el);
    if (!st) return params;
    const p = Math.max(0, Math.min(1.2, st.p));
    if (p <= 0.001) return params;
    return {
      ...params,
      refraction: params.refraction * (1 + 0.55 * p),
      refractionHeight: params.refractionHeight * (1 + 0.3 * p),
      blur: params.blur * Math.max(0, 1 - 0.65 * p),
      dispersion: p > 0.1 ? true : params.dispersion,
      spec: params.spec * (1 + 0.8 * p),
      ambient: Math.min(1, params.ambient + 0.25 * p),
      innerShadow: Math.min(1, params.innerShadow + 0.14 * p),
      innerShadowRadius: Math.max(params.innerShadowRadius, 10),
      innerShadowY: Math.max(params.innerShadowY, 5)
    };
  }

  _readRadii(el, rect) {
    const cs = getComputedStyle(el);
    const toPx = (v) => {
      if (!v) return 0;
      if (v.endsWith('%')) return (parseFloat(v) / 100) * Math.min(rect.width, rect.height);
      const n = parseFloat(v);
      return Number.isFinite(n) ? n : 0;
    };
    const max = Math.min(rect.width, rect.height) / 2;
    return [
      toPx(cs.borderTopLeftRadius),
      toPx(cs.borderTopRightRadius),
      toPx(cs.borderBottomRightRadius),
      toPx(cs.borderBottomLeftRadius)
    ].map((x) => Math.max(0, Math.min(x, max)));
  }

  // ------------------------------------------------------------------ loop

  start() {
    if (this._running) return;
    this._running = true;
    this._last = performance.now();
    this._raf = requestAnimationFrame(this._frame);
  }

  stop() {
    this._running = false;
    cancelAnimationFrame(this._raf);
  }

  destroy() {
    this.stop();
    this._resizeObs.disconnect();
    this._mutObs.disconnect();
    window.removeEventListener('pointerdown', this._onPointerDown, true);
    window.removeEventListener('pointerup', this._onPointerUp, true);
    window.removeEventListener('pointercancel', this._onPointerUp, true);
    window.removeEventListener('blur', this._onPointerUp);
  }

  _frame(now) {
    if (!this._running) return;
    this._raf = requestAnimationFrame(this._frame);
    try {
      this.render(now);
    } catch (e) {
      console.error('[glass]', e);
    }
  }

  render(now) {
    const gl = this.gl;
    if (!this.W) this.resize();
    const dt = Math.min(0.05, Math.max(0.001, (now - this._last) / 1000));
    this._last = now;
    const t = (now - this._time0) / 1000;
    const { W, H, dpr } = this;

    this._stepPress(dt);

    gl.bindVertexArray(this._vao);
    gl.disable(gl.SCISSOR_TEST);
    gl.disable(gl.DEPTH_TEST);
    gl.disable(gl.CULL_FACE);

    // ---- 1. scene → layer 0 (+ mip chain for blur / refraction)
    const layers = this.layers;
    let cur = 0;
    const sp = this.programs.scene;
    gl.bindFramebuffer(gl.FRAMEBUFFER, layers[0].fbo);
    gl.viewport(0, 0, W, H);
    gl.disable(gl.BLEND);
    gl.useProgram(sp.prog);
    gl.uniform4f(sp.u.uQuad, 0, 0, W, H);
    gl.uniform2f(sp.u.uResolution, W, H);
    gl.uniform1f(sp.u.uFlipY, -1);
    gl.uniform1f(sp.u.uTime, t);
    const hasWall = this.sceneMode === 'wallpaper' && !!this.wallpaper;
    gl.uniform1f(sp.u.uHasWallpaper, hasWall ? 1 : 0);
    gl.activeTexture(gl.TEXTURE0);
    gl.bindTexture(gl.TEXTURE_2D, hasWall ? this.wallTex : null);
    if (hasWall) {
      gl.uniform1i(sp.u.uWallpaper, 0);
      gl.uniform2f(sp.u.uImageSize, this.wallpaper.w, this.wallpaper.h);
      gl.uniform1f(sp.u.uDim, 0.78);
    }
    gl.drawArrays(gl.TRIANGLES, 0, 6);
    gl.bindTexture(gl.TEXTURE_2D, layers[0].tex);
    gl.generateMipmap(gl.TEXTURE_2D);

    // ---- 2. glass surfaces in DOM order; each one samples the composite built so far
    const gp = this.programs.glass;
    const u = gp.u;
    gl.useProgram(gp.prog);
    gl.uniform1i(u.uScene, 0);
    gl.uniform2f(u.uResolution, W, H);
    gl.uniform1f(u.uFlipY, -1);
    gl.uniform1f(u.uDpr, dpr);
    gl.uniform1f(u.uMaxLod, this.maxLod);
    gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ONE, gl.ONE_MINUS_SRC_ALPHA);

    const els = this.root.querySelectorAll('[data-glass]');
    for (const el of els) {
      const rect = el.getBoundingClientRect();
      if (rect.width < 1 || rect.height < 1) continue;
      if (rect.right <= 0 || rect.bottom <= 0 || rect.left >= this.cssW || rect.top >= this.cssH) continue;

      const params = this._resolveParams(el);
      const op = params.opacity;
      if (!(op > 0.001)) continue;

      const radii = this._readRadii(el, rect);

      let padL = 0;
      let padT = 0;
      let padR = 0;
      let padB = 0;
      if (params.shadow > 0.001 && params.shadowRadius > 0) {
        const ext = params.shadowRadius + Math.max(Math.abs(params.shadowX), Math.abs(params.shadowY));
        padL = padT = padR = padB = ext;
      }
      const qx = (rect.left - padL) * dpr;
      const qy = (rect.top - padT) * dpr;
      const qw = (rect.width + padL + padR) * dpr;
      const qh = (rect.height + padT + padB) * dpr;

      const src = layers[cur];
      const dst = layers[1 - cur];

      // dst ← copy of the composite so far
      gl.disable(gl.BLEND);
      gl.bindFramebuffer(gl.READ_FRAMEBUFFER, src.fbo);
      gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, dst.fbo);
      gl.blitFramebuffer(0, 0, W, H, 0, 0, W, H, gl.COLOR_BUFFER_BIT, gl.NEAREST);
      gl.bindFramebuffer(gl.READ_FRAMEBUFFER, null);

      // draw the surface into dst, sampling src (scene + earlier glass surfaces)
      gl.enable(gl.BLEND);
      gl.activeTexture(gl.TEXTURE0);
      gl.bindTexture(gl.TEXTURE_2D, src.tex);

      gl.uniform4f(u.uQuad, qx, qy, qw, qh);
      gl.uniform4f(u.uRect, rect.left * dpr, rect.top * dpr, rect.width * dpr, rect.height * dpr);
      gl.uniform4f(u.uRadii, radii[0], radii[1], radii[2], radii[3]);
      gl.uniform1f(u.uOpacity, op);

      gl.uniform1f(u.uBlur, params.blur);
      gl.uniform1f(u.uRefractionH, params.refractionHeight);
      gl.uniform1f(u.uRefractionA, params.refraction);
      gl.uniform1f(u.uDepth, params.depth ? 1 : 0);
      gl.uniform1f(u.uDispersion, params.dispersion ? 1 : 0);
      gl.uniform1f(u.uSaturation, params.saturation);
      gl.uniform1f(u.uBrightness, params.brightness);
      gl.uniform1f(u.uContrast, params.contrast);

      const tint = parseColorCached(params.tint);
      gl.uniform4f(u.uTint, tint[0], tint[1], tint[2], tint[3]);
      gl.uniform4f(u.uHighlight, 1, 1, 1, params.spec);
      gl.uniform1f(u.uHighlightW, params.highlightWidth);
      gl.uniform1f(u.uHighlightBlur, Math.max(0.35, params.highlightWidth * 0.5));
      gl.uniform1f(u.uHighlightFalloff, params.highlightFalloff);
      gl.uniform1f(u.uHighlightAngle, params.highlightAngle * Math.PI / 180);
      gl.uniform1f(u.uAmbient, params.ambient);

      gl.uniform1f(u.uInnerShadow, params.innerShadow);
      gl.uniform1f(u.uInnerShadowR, params.innerShadowRadius);
      gl.uniform2f(u.uInnerShadowOffset, params.innerShadowX, params.innerShadowY);

      gl.uniform4f(u.uShadow, 0, 0, 0, params.shadow);
      gl.uniform1f(u.uShadowR, params.shadowRadius);
      gl.uniform2f(u.uShadowOffset, params.shadowX, params.shadowY);

      gl.drawArrays(gl.TRIANGLES, 0, 6);

      // mip chain so later surfaces can blur / refract this one
      gl.disable(gl.BLEND);
      gl.bindTexture(gl.TEXTURE_2D, dst.tex);
      gl.generateMipmap(gl.TEXTURE_2D);
      cur = 1 - cur;
    }

    // ---- 3. present the final composite on the canvas (rounded window mask)
    const cp = this.programs.composite;
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    gl.viewport(0, 0, W, H);
    gl.disable(gl.BLEND);
    gl.clearColor(0, 0, 0, 0);
    gl.clear(gl.COLOR_BUFFER_BIT);
    gl.useProgram(cp.prog);
    gl.activeTexture(gl.TEXTURE0);
    gl.bindTexture(gl.TEXTURE_2D, layers[cur].tex);
    gl.uniform1i(cp.u.uScene, 0);
    gl.uniform4f(cp.u.uQuad, 0, 0, W, H);
    gl.uniform2f(cp.u.uResolution, W, H);
    gl.uniform1f(cp.u.uFlipY, 1);
    gl.uniform1f(cp.u.uWindowRadius, this.windowRadius * dpr);
    gl.drawArrays(gl.TRIANGLES, 0, 6);

    gl.bindVertexArray(null);
  }
}
