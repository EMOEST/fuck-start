// GLSL ES 3.00 ports of the AGSL runtime shaders in Kyant0/AndroidLiquidGlass (Backdrop).
// Kept 1:1 where possible: rounded-rect SDF, gradient SDF, circleMap refraction with
// optional 7-tap chromatic dispersion, directional specular + ambient rim highlights.

export const VERT = `#version 300 es
precision highp float;
in vec2 aPos;
uniform vec4 uQuad;        // device px: x, y, w, h of the drawn quad
uniform vec2 uResolution;  // canvas size in device px
uniform float uFlipY;      // +1: present to screen (NDC up) · -1: render into FBO (texel row 0 = screen top)
out vec2 vCoord;           // global pixel coordinate (device px, top-left origin)
void main() {
  vec2 p = uQuad.xy + aPos * uQuad.zw;
  vCoord = p;
  float nx = (p.x / uResolution.x) * 2.0 - 1.0;
  float ny = 1.0 - (p.y / uResolution.y) * 2.0;
  gl_Position = vec4(nx, uFlipY * ny, 0.0, 1.0);
}`;

export const SCENE_FRAG = `#version 300 es
precision highp float;
in vec2 vCoord;
uniform vec2 uResolution;
uniform float uTime;
uniform sampler2D uWallpaper;
uniform float uHasWallpaper;
uniform vec2 uImageSize;
uniform float uDim;
out vec4 outColor;

vec3 aurora(vec2 uv, float t) {
  float aspect = uResolution.x / uResolution.y;
  vec2 p = vec2(uv.x * aspect, uv.y);
  vec3 col = vec3(0.022, 0.027, 0.045);
  vec2 c1 = vec2(0.26 * aspect + 0.10 * sin(t * 0.21), 0.34 + 0.12 * cos(t * 0.17));
  vec2 c2 = vec2(0.72 * aspect + 0.12 * cos(t * 0.16 + 1.0), 0.30 + 0.10 * sin(t * 0.23 + 2.0));
  vec2 c3 = vec2(0.52 * aspect + 0.14 * sin(t * 0.13 + 4.0), 0.80 + 0.10 * cos(t * 0.19 + 1.0));
  vec2 c4 = vec2(0.12 * aspect + 0.10 * cos(t * 0.18 + 2.0), 0.86 + 0.08 * sin(t * 0.15));
  vec2 c5 = vec2(0.90 * aspect + 0.08 * sin(t * 0.20 + 3.0), 0.70 + 0.09 * cos(t * 0.14));
  float d1 = length(p - c1); col += vec3(0.14, 0.34, 0.95) * exp(-d1 * d1 * 5.0) * 1.05;
  float d2 = length(p - c2); col += vec3(0.86, 0.24, 0.62) * exp(-d2 * d2 * 6.0) * 0.80;
  float d3 = length(p - c3); col += vec3(0.08, 0.74, 0.70) * exp(-d3 * d3 * 6.0) * 0.72;
  float d4 = length(p - c4); col += vec3(0.95, 0.55, 0.16) * exp(-d4 * d4 * 7.0) * 0.65;
  float d5 = length(p - c5); col += vec3(0.46, 0.30, 0.96) * exp(-d5 * d5 * 7.0) * 0.62;
  return col;
}

vec3 wallpaper(vec2 uv) {
  float canvasAspect = uResolution.x / uResolution.y;
  float imgAspect = max(uImageSize.x, 1.0) / max(uImageSize.y, 1.0);
  vec2 s = vec2(1.0);
  if (imgAspect > canvasAspect) s.x = canvasAspect / imgAspect;
  else s.y = imgAspect / canvasAspect;
  vec2 t = (uv - 0.5) / s + 0.5;
  return texture(uWallpaper, t).rgb;
}

void main() {
  vec2 uv = vCoord / uResolution;
  vec3 col;
  if (uHasWallpaper > 0.5) {
    col = wallpaper(uv);
    col *= uDim;
    col = mix(col, col * col * 1.12, 0.22);
  } else {
    col = aurora(uv, uTime);
  }
  // slow drifting light so the glass always has something live behind it
  float aspect = uResolution.x / uResolution.y;
  vec2 p = vec2(uv.x * aspect, uv.y);
  float sweep = sin((p.x * 0.8 + p.y * 0.6) * 2.1 - uTime * 0.20);
  col += vec3(0.035, 0.045, 0.07) * smoothstep(0.15, 1.0, sweep);
  vec2 vc = uv - 0.5;
  col *= 1.0 - dot(vc, vc) * 0.5;
  outColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}`;

export const COMPOSITE_FRAG = `#version 300 es
precision highp float;
in vec2 vCoord;
uniform sampler2D uScene;
uniform vec2 uResolution;
uniform float uWindowRadius; // device px
out vec4 outColor;

float sdRoundRect(vec2 p, vec2 b, float r) {
  vec2 q = abs(p) - b + r;
  return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

void main() {
  vec2 uv = vCoord / uResolution;
  vec2 c = vCoord - uResolution * 0.5;
  float sd = sdRoundRect(c, uResolution * 0.5, max(uWindowRadius, 0.0));
  float a = clamp(0.5 - sd, 0.0, 1.0);
  if (a <= 0.0) discard;
  vec3 col = textureLod(uScene, uv, 0.0).rgb;
  outColor = vec4(col, a);
}`;

export const GLASS_FRAG = `#version 300 es
precision highp float;
in vec2 vCoord;
uniform sampler2D uScene;
uniform vec2 uResolution;
uniform vec4 uRect;           // device px: x, y, w, h
uniform vec4 uRadii;          // css px: tl, tr, br, bl
uniform float uDpr;
uniform float uMaxLod;
uniform float uOpacity;

uniform float uBlur;          // css px
uniform float uRefractionH;   // css px
uniform float uRefractionA;   // css px
uniform float uDepth;         // 0..1
uniform float uDispersion;    // 0..1
uniform float uSaturation;
uniform float uBrightness;
uniform float uContrast;
uniform vec4 uTint;

uniform vec4 uHighlight;      // rgb + alpha, additive specular
uniform float uHighlightW;    // css px
uniform float uHighlightBlur; // css px
uniform float uHighlightFalloff;
uniform float uHighlightAngle; // radians
uniform float uAmbient;       // 0..1 ambient rim

uniform float uInnerShadow;
uniform float uInnerShadowR;
uniform vec2 uInnerShadowOffset;

uniform vec4 uShadow;
uniform float uShadowR;
uniform vec2 uShadowOffset;

out vec4 outColor;

float radiusAt(vec2 p, vec4 r) {
  if (p.x >= 0.0) {
    if (p.y <= 0.0) return r.y;
    else return r.z;
  } else {
    if (p.y <= 0.0) return r.x;
    else return r.w;
  }
}

float sdRoundedRect(vec2 p, vec2 b, float r) {
  vec2 q = abs(p) - (b - r);
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

vec2 gradSdRoundedRect(vec2 p, vec2 b, float r) {
  vec2 q = abs(p) - (b - r);
  if (q.x >= 0.0 || q.y >= 0.0) {
    vec2 m = max(q, 0.0);
    float l = length(m);
    return l > 1e-5 ? sign(p) * (m / l) : vec2(0.0);
  }
  float gx = step(q.y, q.x);
  return sign(p) * vec2(gx, 1.0 - gx);
}

float circleMap(float x) {
  return 1.0 - sqrt(max(1.0 - x * x, 0.0));
}

vec3 sampleScene(vec2 cssPos) {
  vec2 uv = clamp(cssPos * uDpr / uResolution, vec2(0.0), vec2(1.0));
  if (uBlur <= 0.01) return textureLod(uScene, uv, 0.0).rgb;
  float lod = clamp(log2(uBlur * uDpr * 1.45), 0.0, uMaxLod);
  vec2 px = exp2(lod) / uResolution;
  vec3 c = textureLod(uScene, uv, lod).rgb * 2.0;
  c += textureLod(uScene, clamp(uv + px * vec2( 0.95,  0.45), 0.0, 1.0), lod).rgb;
  c += textureLod(uScene, clamp(uv + px * vec2(-0.95, -0.45), 0.0, 1.0), lod).rgb;
  c += textureLod(uScene, clamp(uv + px * vec2(-0.45,  0.95), 0.0, 1.0), lod).rgb;
  c += textureLod(uScene, clamp(uv + px * vec2( 0.45, -0.95), 0.0, 1.0), lod).rgb;
  return c / 6.0;
}

void main() {
  vec2 css = vCoord / uDpr;
  vec2 size = uRect.zw / uDpr;
  vec2 halfSize = size * 0.5;
  vec2 origin = uRect.xy / uDpr + halfSize;
  vec2 centered = css - origin;
  float radius = radiusAt(centered, uRadii);
  float sd = sdRoundedRect(centered, halfSize, radius);

  // ---- outer drop shadow
  if (sd > 0.0) {
    if (uShadow.a <= 0.001) discard;
    vec2 cs = centered - uShadowOffset;
    float sdS = sdRoundedRect(cs, halfSize, radius);
    if (sdS <= 0.0) discard;
    float r = max(uShadowR, 0.001);
    float a = exp(-(sdS * sdS) / (r * r * 0.30));
    a *= a * uShadow.a * uOpacity;
    if (a < 0.002) discard;
    outColor = vec4(uShadow.rgb, a);
    return;
  }

  // ---- refraction (Backdrop: lens(refractionHeight, refractionAmount, depthEffect, chromaticAberration))
  float insideDist = -sd;
  float refrH = max(uRefractionH, 0.0001);
  vec3 col;

  if (insideDist < refrH && uRefractionA > 0.001) {
    float d = circleMap(1.0 - insideDist / refrH) * uRefractionA;
    float gradR = min(radius * 1.5, min(halfSize.x, halfSize.y));
    vec2 grad = gradSdRoundedRect(centered, halfSize, gradR) + uDepth * normalize(centered + vec2(1e-4));
    grad = normalize(grad + vec2(1e-6));
    vec2 base = css - d * grad;

    if (uDispersion > 0.5) {
      // 7-tap dispersion, channel weights copied from RoundedRectRefractionWithDispersionShaderString
      float dispI = (centered.x * centered.y) / max(halfSize.x * halfSize.y, 1e-4);
      vec2 dis = d * grad * dispI;
      col = vec3(0.0);
      vec3 red = sampleScene(base + dis);
      col.r += red.r / 3.5;
      vec3 orange = sampleScene(base + dis * (2.0 / 3.0));
      col.r += orange.r / 3.5; col.g += orange.g / 7.0;
      vec3 yellow = sampleScene(base + dis * (1.0 / 3.0));
      col.r += yellow.r / 3.5; col.g += yellow.g / 3.5;
      vec3 green = sampleScene(base);
      col.g += green.g / 3.5;
      vec3 cyan = sampleScene(base - dis * (1.0 / 3.0));
      col.g += cyan.g / 3.5; col.b += cyan.b / 3.0;
      vec3 blue = sampleScene(base - dis * (2.0 / 3.0));
      col.b += blue.b / 3.0;
      vec3 purple = sampleScene(base - dis);
      col.r += purple.r / 7.0; col.b += purple.b / 3.0;
    } else {
      col = sampleScene(base);
    }
  } else {
    col = sampleScene(css);
  }

  // ---- vibrancy + color controls (Backdrop: colorControls / vibrancy)
  float luma = dot(col, vec3(0.213, 0.715, 0.072));
  col = mix(vec3(luma), col, uSaturation);
  col = (col - 0.5) * uContrast + 0.5 + uBrightness;

  // ---- surface tint (Backdrop: onDrawSurface { drawRect(surfaceColor) })
  col = mix(col, uTint.rgb, uTint.a);

  // ---- inner shadow
  if (uInnerShadow > 0.001) {
    vec2 c2 = centered - uInnerShadowOffset;
    float sd2 = sdRoundedRect(c2, halfSize, radius);
    float r = max(uInnerShadowR, 0.001);
    float a = smoothstep(0.0, r, sd2);
    a = a * a * (3.0 - 2.0 * a);
    col = mix(col, vec3(0.0), clamp(a * uInnerShadow, 0.0, 1.0));
  }

  // ---- highlight rim (Backdrop: HighlightStyle.Default + Ambient)
  float gradR = min(radius * 1.5, min(halfSize.x, halfSize.y));
  vec2 hgrad = gradSdRoundedRect(centered, halfSize, gradR);
  vec2 nrm = vec2(cos(uHighlightAngle), sin(uHighlightAngle));
  float ddot = dot(hgrad, nrm);
  float hw = max(uHighlightW, 0.0);
  float hb = max(uHighlightBlur, 0.001);
  float cov = 1.0 - smoothstep(hw - hb, hw + hb, insideDist);
  if (cov > 0.001) {
    float inten = pow(abs(ddot), uHighlightFalloff);
    col += uHighlight.rgb * (uHighlight.a * inten * cov);          // Plus blend
    float amb = pow(abs(ddot), uHighlightFalloff) * step(0.0, ddot) * cov * uAmbient;
    col = mix(col, vec3(1.0), clamp(amb, 0.0, 1.0));               // SrcOver white
  }

  float edge = clamp(0.5 - sd * uDpr, 0.0, 1.0);
  outColor = vec4(clamp(col, 0.0, 1.0), edge * uOpacity);
}`;
