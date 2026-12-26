// Parameter model for liquid-glass surfaces. Every value maps 1:1 onto the
// Backdrop pipeline: blur() · lens() · vibrancy()/colorControls() · surface tint ·
// Highlight · InnerShadow · Shadow.

export const DEFAULTS = {
  blur: 8,              // backdrop blur radius (css px)
  refractionHeight: 12, // lens edge band height (css px)
  refraction: 22,       // lens displacement amount at the edge (css px)
  depth: false,         // depthEffect: pull samples toward the centre
  dispersion: false,    // chromaticAberration: 7-tap prism split
  saturation: 1.5,      // vibrancy()
  brightness: 0,
  contrast: 1,
  tint: 'rgba(0,0,0,0)', // surfaceColor drawn on top of the refracted backdrop
  spec: 0.5,            // HighlightStyle.Default alpha (additive rim)
  ambient: 0.25,        // HighlightStyle.Ambient alpha (soft white rim)
  highlightWidth: 1.2,
  highlightFalloff: 1.5,
  highlightAngle: 45,   // degrees
  innerShadow: 0,       // InnerShadow alpha
  innerShadowRadius: 12,
  innerShadowX: 0,
  innerShadowY: 12,
  shadow: 0.22,         // Shadow alpha
  shadowRadius: 18,
  shadowX: 0,
  shadowY: 6,
  opacity: 1,
  interactive: false    // press spring: dispersion + lens swell
};

export const PRESETS = {
  panel: {
    blur: 14, refractionHeight: 18, refraction: 30, saturation: 1.5,
    tint: 'rgba(24,24,29,0.56)', spec: 0.55, ambient: 0.26,
    highlightWidth: 1.2, highlightFalloff: 1.6,
    innerShadow: 0.10, innerShadowRadius: 18, innerShadowY: 10,
    shadow: 0.34, shadowRadius: 40, shadowY: 14
  },
  pill: {
    blur: 10, refractionHeight: 12, refraction: 24,
    tint: 'rgba(28,28,33,0.44)', spec: 0.5, ambient: 0.3,
    highlightWidth: 1.1, highlightFalloff: 1.4,
    innerShadow: 0.06, innerShadowRadius: 10, innerShadowY: 5,
    shadow: 0.26, shadowRadius: 18, shadowY: 6
  },
  button: {
    blur: 2, refractionHeight: 12, refraction: 24,
    tint: 'rgba(255,255,255,0.10)', spec: 0.55, ambient: 0.18,
    highlightWidth: 1.1, highlightFalloff: 1.3,
    innerShadow: 0.05, innerShadowRadius: 8, innerShadowY: 4,
    shadow: 0.24, shadowRadius: 14, shadowY: 4
  },
  clear: {
    blur: 0, refractionHeight: 16, refraction: 34, depth: true,
    tint: 'rgba(255,255,255,0.015)', spec: 0.65, ambient: 0.34,
    highlightWidth: 1.4, highlightFalloff: 1.2,
    innerShadow: 0.12, innerShadowRadius: 16, innerShadowY: 8,
    shadow: 0.22, shadowRadius: 18, shadowY: 5
  },
  none: {
    blur: 0, refractionHeight: 0, refraction: 0, saturation: 1,
    tint: 'rgba(0,0,0,0)', spec: 0, ambient: 0, shadow: 0, innerShadow: 0
  }
};

const ATTR_MAP = {
  blur: ['blur', 'num'],
  refraction: ['refraction', 'num'],
  refractionHeight: ['refractionHeight', 'num'],
  depth: ['depth', 'bool'],
  dispersion: ['dispersion', 'bool'],
  saturation: ['saturation', 'num'],
  brightness: ['brightness', 'num'],
  contrast: ['contrast', 'num'],
  tint: ['tint', 'color'],
  spec: ['spec', 'num'],
  ambient: ['ambient', 'num'],
  highlightWidth: ['highlightWidth', 'num'],
  highlightFalloff: ['highlightFalloff', 'num'],
  highlightAngle: ['highlightAngle', 'num'],
  innerShadow: ['innerShadow', 'num'],
  innerShadowRadius: ['innerShadowRadius', 'num'],
  innerShadowX: ['innerShadowX', 'num'],
  innerShadowY: ['innerShadowY', 'num'],
  shadow: ['shadow', 'num'],
  shadowRadius: ['shadowRadius', 'num'],
  shadowX: ['shadowX', 'num'],
  shadowY: ['shadowY', 'num'],
  opacity: ['opacity', 'num'],
  interactive: ['interactive', 'bool']
};

function readAttr(ds, key, type) {
  if (!(key in ds)) return undefined;
  const raw = ds[key];
  if (type === 'bool') return !(raw === 'false' || raw === '0');
  if (type === 'num') {
    const n = Number(raw);
    return Number.isFinite(n) ? n : undefined;
  }
  return raw;
}

export function parseElement(el) {
  const p = { ...DEFAULTS };
  const ds = el.dataset;
  const g = (ds.glass || '').trim();
  if (g) {
    if (g.startsWith('{')) {
      try { Object.assign(p, JSON.parse(g)); } catch (_) {}
    } else if (PRESETS[g]) {
      Object.assign(p, PRESETS[g]);
    }
  }
  for (const key of Object.keys(ATTR_MAP)) {
    const [name, type] = ATTR_MAP[key];
    const v = readAttr(ds, name, type);
    if (v !== undefined) p[name] = v;
  }
  return p;
}

let colorCtx = null;

export function parseColor(str) {
  if (Array.isArray(str)) return str.length === 4 ? str : [str[0], str[1], str[2], 1];
  if (typeof str !== 'string' || !str) return [0, 0, 0, 0];
  if (!colorCtx) {
    const c = document.createElement('canvas');
    c.width = 1;
    c.height = 1;
    colorCtx = c.getContext('2d', { willReadFrequently: true });
  }
  colorCtx.clearRect(0, 0, 1, 1);
  colorCtx.fillStyle = '#000';
  colorCtx.fillStyle = str;
  colorCtx.fillRect(0, 0, 1, 1);
  const d = colorCtx.getImageData(0, 0, 1, 1).data;
  return [d[0] / 255, d[1] / 255, d[2] / 255, d[3] / 255];
}

const colorCache = new Map();
export function parseColorCached(str) {
  if (typeof str !== 'string') return parseColor(str);
  let c = colorCache.get(str);
  if (!c) {
    c = parseColor(str);
    if (colorCache.size > 512) colorCache.clear();
    colorCache.set(str, c);
  }
  return c;
}
