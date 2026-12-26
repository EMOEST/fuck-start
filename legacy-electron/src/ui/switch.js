// LiquidSwitch — port of the reference LiquidToggle: a frosted white knob on a coloured
// track that melts into clear, dispersive liquid glass while pressed / dragged.

const TRACK_OFF = [120, 120, 128];  // trackColor (dark theme), alpha 0.36
const ACCENT = [0x30, 0xd1, 0x58];  // #30D158
const PRESS_K = 520, PRESS_C = 30;
const FRAC_K = 320, FRAC_C = 26;

const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const clamp01 = (v) => clamp(v, 0, 1);

export function createSwitch(engine, opts = {}) {
  let checked = !!opts.checked;

  const el = document.createElement('button');
  el.type = 'button';
  el.className = 'lgs';
  el.setAttribute('role', 'switch');
  el.setAttribute('aria-checked', checked ? 'true' : 'false');
  if (opts.label) el.setAttribute('aria-label', opts.label);
  el.innerHTML = '<span class="lgs-track" data-glass="none"></span><span class="lgs-knob" data-glass="none"></span>';

  const trackEl = el.querySelector('.lgs-track');
  const knobEl = el.querySelector('.lgs-knob');

  const st = {
    frac: checked ? 1 : 0,
    fracVel: 0,
    fracTarget: checked ? 1 : 0,
    press: 0,
    pressVel: 0,
    pressTarget: 0,
    dragging: false,
    didDrag: false,
    startX: 0,
    startFrac: 0,
    raf: 0,
    last: 0
  };

  function geometry() {
    const trackW = el.clientWidth || 72;
    const trackH = el.clientHeight || 32;
    const knobW = knobEl.offsetWidth || 46;
    const knobH = knobEl.offsetHeight || 26;
    const pad = 3;
    return { trackW, trackH, knobW, knobH, pad, travel: Math.max(1, trackW - knobW - pad * 2) };
  }

  function update() {
    const g = geometry();
    const f = clamp01(st.frac);
    const p = clamp(st.press, 0, 1.15);

    knobEl.style.transform = `translate3d(${(g.pad + f * g.travel).toFixed(2)}px, ${g.pad}px, 0)`;

    const tr = Math.round(TRACK_OFF[0] + (ACCENT[0] - TRACK_OFF[0]) * f);
    const tg = Math.round(TRACK_OFF[1] + (ACCENT[1] - TRACK_OFF[1]) * f);
    const tb = Math.round(TRACK_OFF[2] + (ACCENT[2] - TRACK_OFF[2]) * f);
    const ta = 0.36 + (1 - 0.36) * f;
    // track is a tinted glass capsule rendered on the canvas (under the knob glass, above DOM)
    engine.setParams(trackEl, {
      blur: 8,
      refractionHeight: 0,
      refraction: 0,
      depth: false,
      dispersion: false,
      saturation: 1.5,
      brightness: 0,
      contrast: 1,
      tint: `rgba(${tr},${tg},${tb},${ta.toFixed(3)})`,
      spec: 0,
      ambient: 0,
      innerShadow: 0.16,
      innerShadowRadius: 3,
      innerShadowX: 0,
      innerShadowY: 1.5,
      shadow: 0
    });

    // knob = frosted white at rest → clear liquid glass lens while pressed.
    // The engine composites in layers, so the lens refracts the track beneath it.
    engine.setParams(knobEl, {
      blur: 8 * (1 - p),
      refractionHeight: 5 * p,
      refraction: 10 * p,
      dispersion: p > 0.12,
      saturation: 1.5,
      tint: `rgba(255,255,255,${(0.94 * (1 - p)).toFixed(3)})`,
      spec: 0.45 * p,
      ambient: 0.55 * p,
      highlightWidth: 1,
      highlightFalloff: 1.2,
      innerShadow: 0.14 * p,
      innerShadowRadius: 6 * p + 0.01,
      innerShadowY: 3 * p,
      shadow: 0.14,
      shadowRadius: 4,
      shadowY: 1.5
    });
  }

  function tick(now) {
    st.raf = 0;
    const dt = Math.min(0.05, Math.max(0.001, (now - st.last) / 1000));
    st.last = now;
    let active = false;

    {
      const a = -PRESS_K * (st.press - st.pressTarget) - PRESS_C * st.pressVel;
      st.pressVel += a * dt;
      st.press += st.pressVel * dt;
      if (Math.abs(st.press - st.pressTarget) < 0.0008 && Math.abs(st.pressVel) < 0.002) {
        st.press = st.pressTarget;
        st.pressVel = 0;
      } else active = true;
    }

    if (!st.dragging) {
      const a = -FRAC_K * (st.frac - st.fracTarget) - FRAC_C * st.fracVel;
      st.fracVel += a * dt;
      st.frac += st.fracVel * dt;
      if (Math.abs(st.frac - st.fracTarget) < 0.0008 && Math.abs(st.fracVel) < 0.002) {
        st.frac = st.fracTarget;
        st.fracVel = 0;
      } else active = true;
    } else {
      active = true;
    }

    update();
    if (active) st.raf = requestAnimationFrame(tick);
  }

  function ensureLoop() {
    if (st.raf) return;
    st.last = performance.now();
    st.raf = requestAnimationFrame(tick);
  }

  function setChecked(next, animate = true, silent = false) {
    checked = !!next;
    el.setAttribute('aria-checked', checked ? 'true' : 'false');
    st.fracTarget = checked ? 1 : 0;
    if (!animate) {
      st.frac = st.fracTarget;
      st.fracVel = 0;
    }
    ensureLoop();
    update();
    if (!silent && opts.onChange) opts.onChange(checked);
  }

  el.addEventListener('pointerdown', (e) => {
    if (e.button !== 0) return;
    e.preventDefault();
    try { el.setPointerCapture(e.pointerId); } catch (_) {}
    st.dragging = true;
    st.didDrag = false;
    st.startX = e.clientX;
    st.startFrac = st.frac;
    st.pressTarget = 1;
    ensureLoop();
  });

  el.addEventListener('pointermove', (e) => {
    if (!st.dragging) return;
    const dx = e.clientX - st.startX;
    if (Math.abs(dx) > 3) st.didDrag = true;
    if (st.didDrag) {
      const g = geometry();
      st.frac = clamp01(st.startFrac + dx / g.travel);
      st.fracVel = 0;
      update();
    }
  });

  const release = (commit) => {
    if (!st.dragging) return;
    st.dragging = false;
    st.pressTarget = 0;
    if (!commit) {
      st.fracTarget = checked ? 1 : 0;
      ensureLoop();
      return;
    }
    const next = st.didDrag ? st.frac >= 0.5 : !checked;
    setChecked(next, true);
  };
  el.addEventListener('pointerup', () => release(true));
  el.addEventListener('pointercancel', () => release(false));

  el.addEventListener('keydown', (e) => {
    if (e.key === ' ' || e.key === 'Enter') {
      e.preventDefault();
      setChecked(!checked, true);
    }
  });
  el.addEventListener('click', (e) => e.preventDefault());

  update();

  return {
    el,
    setChecked,
    get checked() { return checked; },
    destroy() {
      if (st.raf) cancelAnimationFrame(st.raf);
      st.raf = 0;
    }
  };
}
