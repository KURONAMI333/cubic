/*
 * Cubic Voxel Preview — Official Blockbench Plugin (MIT License)
 * Copyright (c) KURONAMI333
 *
 * UMD single-file distribution: zero build step, zero external dependencies.
 * Architecture:
 *   1) Pure Computation Core (CubicCore): Bedrock .geo.json / .animation.json
 *      conversion, Molang & GeckoLib 4.8.4 easings, two-tier rigid/affine
 *      voxel rasterizer, Uint32Array(1024) Tile32 sparse grid, 3D greedy box
 *      merge, and BigInt unsigned 64-bit canonical geometryHash matching
 *      Cubic Lib core (Pure Java 17) bit-for-bit.
 *   2) Thin Blockbench Adapter: reads live Group.all / Cube.all / Timeline.time,
 *      renders a non-Undo Three.js voxel preview overlay, and disposes every
 *      BufferGeometry / Material / event listener on update, project switch,
 *      and plugin unload.
 */
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) {
    module.exports = api;
  }
  if (typeof root !== 'undefined') {
    root.CubicVoxelPreview = api;
  }
  if (typeof Plugin !== 'undefined' && typeof Plugin.register === 'function') {
    api.registerBlockbenchPlugin(api.defaultEnv());
  }
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  'use strict';

  const INV_16 = 1.0 / 16.0;
  const VISUAL_THIN_EPS = 1e-4;
  const SCALE_PRUNE_EPS = 1e-4;
  const DET_PRUNE_EPS = 1e-12;
  const MAX_VOXEL_COORD = 1_000_000.0;
  const MAX_BOX_AXIS_CELLS = 4096;
  const DEG_TO_RAD = Math.PI / 180.0;
  const RAD_TO_DEG = 180.0 / Math.PI;
  const HALF_PI = Math.PI * 0.5;

  const FNV_OFFSET_BASIS = 0xcbf29ce484222325n;
  const FNV_PRIME = 0x100000001b3n;
  const MASK64 = 0xffffffffffffffffn;

  const FILL_MODE = Object.freeze({
    THIN_SAFE_CENTER: 0,
    CENTER_SAMPLE: 1,
    CONSERVATIVE: 2
  });

  const PLACEMENTS = Object.freeze({
    ENTITY_ORIGIN:     { tx: 0.0, ty: 0.0, tz: 0.0, sw: 1.0, sh: 1.0, rx: 0.0,      ry: 0.0,           rz: 0.0, px: 0.0, py: 0.0,  pz: 0.0 },
    BLOCK_NORTH:       { tx: 0.5, ty: 0.0, tz: 0.5, sw: 1.0, sh: 1.0, rx: 0.0,      ry: 0.0,           rz: 0.0, px: 0.0, py: 0.0,  pz: 0.0 },
    BLOCK_SOUTH:       { tx: 0.5, ty: 0.0, tz: 0.5, sw: 1.0, sh: 1.0, rx: 0.0,      ry: Math.PI,       rz: 0.0, px: 0.0, py: 0.0,  pz: 0.0 },
    BLOCK_WEST:        { tx: 0.5, ty: 0.0, tz: 0.5, sw: 1.0, sh: 1.0, rx: 0.0,      ry: HALF_PI,       rz: 0.0, px: 0.0, py: 0.0,  pz: 0.0 },
    BLOCK_EAST:        { tx: 0.5, ty: 0.0, tz: 0.5, sw: 1.0, sh: 1.0, rx: 0.0,      ry: 3.0 * HALF_PI, rz: 0.0, px: 0.0, py: 0.0,  pz: 0.0 },
    GECKOLIB_BLOCK_UP: { tx: 0.5, ty: 0.0, tz: 0.5, sw: 1.0, sh: 1.0, rx: HALF_PI,  ry: 0.0,           rz: 0.0, px: 0.0, py: 0.0,  pz: 0.0 },
    GECKOLIB_BLOCK_DOWN: { tx: 0.5, ty: 0.0, tz: 0.5, sw: 1.0, sh: 1.0, rx: -HALF_PI, ry: 0.0,         rz: 0.0, px: 0.0, py: 0.0,  pz: 0.0 },
    BLOCK_CENTER_UP:   { tx: 0.5, ty: 0.5, tz: 0.5, sw: 1.0, sh: 1.0, rx: HALF_PI,  ry: 0.0,           rz: 0.0, px: 0.0, py: -0.5, pz: 0.0 },
    BLOCK_CENTER_DOWN: { tx: 0.5, ty: 0.5, tz: 0.5, sw: 1.0, sh: 1.0, rx: -HALF_PI, ry: 0.0,           rz: 0.0, px: 0.0, py: -0.5, pz: 0.0 }
  });

  // =========================================================================
  // 1. Pure Computation Core — Math, Easing, Molang, Rasterizer, Greedy Merge
  // =========================================================================

  function mixInt64(h, value) {
    const u32 = BigInt(value >>> 0);
    const x = BigInt.asUintN(64, (h ^ u32) * FNV_PRIME);
    return BigInt.asUintN(64, x ^ (x >> 29n));
  }

  function splitmix64(z) {
    z = BigInt.asUintN(64, z + 0x9e3779b97f4a7c15n);
    z = BigInt.asUintN(64, (z ^ (z >> 30n)) * 0xbf58476d1ce4e5b9n);
    z = BigInt.asUintN(64, (z ^ (z >> 27n)) * 0x94d049bb133111ebn);
    return BigInt.asUintN(64, z ^ (z >> 31n));
  }

  function eulerZYXToMat3(rx, ry, rz, out) {
    if (rx === 0 && ry === 0 && rz === 0) {
      out[0] = 1; out[1] = 0; out[2] = 0;
      out[3] = 0; out[4] = 1; out[5] = 0;
      out[6] = 0; out[7] = 0; out[8] = 1;
      return out;
    }
    const cx = Math.cos(rx), sx = Math.sin(rx);
    const cy = Math.cos(ry), sy = Math.sin(ry);
    const cz = Math.cos(rz), sz = Math.sin(rz);
    out[0] = cz * cy;
    out[1] = cz * sy * sx - sz * cx;
    out[2] = cz * sy * cx + sz * sx;
    out[3] = sz * cy;
    out[4] = sz * sy * sx + cz * cx;
    out[5] = sz * sy * cx - cz * sx;
    out[6] = -sy;
    out[7] = cy * sx;
    out[8] = cy * cx;
    return out;
  }

  function mulMat3(a, b, out) {
    const a00 = a[0], a01 = a[1], a02 = a[2];
    const a10 = a[3], a11 = a[4], a12 = a[5];
    const a20 = a[6], a21 = a[7], a22 = a[8];
    const b00 = b[0], b01 = b[1], b02 = b[2];
    const b10 = b[3], b11 = b[4], b12 = b[5];
    const b20 = b[6], b21 = b[7], b22 = b[8];
    out[0] = a00 * b00 + a01 * b10 + a02 * b20;
    out[1] = a00 * b01 + a01 * b11 + a02 * b21;
    out[2] = a00 * b02 + a01 * b12 + a02 * b22;
    out[3] = a10 * b00 + a11 * b10 + a12 * b20;
    out[4] = a10 * b01 + a11 * b11 + a12 * b21;
    out[5] = a10 * b02 + a11 * b12 + a12 * b22;
    out[6] = a20 * b00 + a21 * b10 + a22 * b20;
    out[7] = a20 * b01 + a21 * b11 + a22 * b21;
    out[8] = a20 * b02 + a21 * b12 + a22 * b22;
    return out;
  }

  function invertMat3(m, out) {
    const m00 = m[0], m01 = m[1], m02 = m[2];
    const m10 = m[3], m11 = m[4], m12 = m[5];
    const m20 = m[6], m21 = m[7], m22 = m[8];
    const c00 = m11 * m22 - m12 * m21;
    const c01 = m02 * m21 - m01 * m22;
    const c02 = m01 * m12 - m02 * m11;
    const det = m00 * c00 + m10 * c01 + m20 * c02;
    if (!Number.isFinite(det) || Math.abs(det) <= DET_PRUNE_EPS) {
      return false;
    }
    const invDet = 1.0 / det;
    if (!Number.isFinite(invDet)) return false;
    out[0] = c00 * invDet;
    out[1] = c01 * invDet;
    out[2] = c02 * invDet;
    out[3] = (m12 * m20 - m10 * m22) * invDet;
    out[4] = (m00 * m22 - m02 * m20) * invDet;
    out[5] = (m02 * m10 - m00 * m12) * invDet;
    out[6] = (m10 * m21 - m11 * m20) * invDet;
    out[7] = (m01 * m20 - m00 * m21) * invDet;
    out[8] = (m00 * m11 - m01 * m10) * invDet;
    return true;
  }

  // --- GeckoLib 4.8.4 Easing Functions ---
  function easeSine(t) { return 1.0 - Math.cos(t * HALF_PI); }
  function easePow4(t) { const u = t * t; return u * u; }
  function easePow5(t) { const u = t * t; return u * u * t; }
  function easeExpo(t) { return Math.pow(2.0, 10.0 * (t - 1.0)); }
  function easeCirc(t) { return 1.0 - Math.sqrt(Math.max(0.0, 1.0 - t * t)); }
  function easeBack(t, arg) {
    const c = (arg == null || !Number.isFinite(arg)) ? 1.70158 : arg * 1.70158;
    return t * t * ((c + 1.0) * t - c);
  }
  function easeElastic(t, arg) {
    const b = (arg == null || !Number.isFinite(arg)) ? 1.0 : arg;
    const c = Math.cos(t * HALF_PI);
    return 1.0 - (c * c * c) * Math.cos(t * b * Math.PI);
  }
  function easeBounce(t, arg) {
    const b = (arg == null || !Number.isFinite(arg)) ? 0.5 : arg;
    const b2 = b * b;
    const b3 = b2 * b;
    const p1 = (121.0 / 16.0) * t * t;
    const d2 = t - (6.0 / 11.0);
    const p2 = (121.0 / 4.0) * b * d2 * d2 + (1.0 - b);
    const d3 = t - (9.0 / 11.0);
    const p3 = 121.0 * b2 * d3 * d3 + (1.0 - b2);
    const d4 = t - (10.5 / 11.0);
    const p4 = 484.0 * b3 * d4 * d4 + (1.0 - b3);
    return Math.min(Math.min(p1, p2), Math.min(p3, p4));
  }
  function easeStep(t, arg) {
    const steps = (arg == null || !Number.isFinite(arg) || arg < 2.0) ? 2 : Math.floor(Math.min(10000.0, arg));
    if (t < 0.0) return 0.0;
    const stepLen = 1.0 / steps;
    const maxStep = (steps - 1) * stepLen;
    if (t > maxStep) return maxStep;
    let left = 0, right = steps - 1;
    while (right - left !== 1) {
      const mid = left + ((right - left) >> 1);
      if (t >= mid * stepLen) left = mid;
      else right = mid;
    }
    return left * stepLen;
  }

  function applyEase(name, t, arg) {
    const k = name ? String(name).trim().toLowerCase() : 'linear';
    switch (k) {
      case 'linear': case 'none': return t;
      case 'step': return easeStep(t, arg);
      case 'easeinsine': return easeSine(t);
      case 'easeoutsine': return 1.0 - easeSine(1.0 - t);
      case 'easeinoutsine': return t < 0.5 ? easeSine(t * 2.0) * 0.5 : 1.0 - easeSine((1.0 - t) * 2.0) * 0.5;
      case 'easeinquad': return t * t;
      case 'easeoutquad': { const u = 1.0 - t; return 1.0 - u * u; }
      case 'easeinoutquad': return t < 0.5 ? (t * 2.0) ** 2 * 0.5 : 1.0 - ((1.0 - t) * 2.0) ** 2 * 0.5;
      case 'easeincubic': return t * t * t;
      case 'easeoutcubic': { const u = 1.0 - t; return 1.0 - u * u * u; }
      case 'easeinoutcubic': return t < 0.5 ? (t * 2.0) ** 3 * 0.5 : 1.0 - ((1.0 - t) * 2.0) ** 3 * 0.5;
      case 'easeinquart': return easePow4(t);
      case 'easeoutquart': return 1.0 - easePow4(1.0 - t);
      case 'easeinoutquart': return t < 0.5 ? easePow4(t * 2.0) * 0.5 : 1.0 - easePow4((1.0 - t) * 2.0) * 0.5;
      case 'easeinquint': return easePow5(t);
      case 'easeoutquint': return 1.0 - easePow5(1.0 - t);
      case 'easeinoutquint': return t < 0.5 ? easePow5(t * 2.0) * 0.5 : 1.0 - easePow5((1.0 - t) * 2.0) * 0.5;
      case 'easeinexpo': return easeExpo(t);
      case 'easeoutexpo': return 1.0 - easeExpo(1.0 - t);
      case 'easeinoutexpo': return t < 0.5 ? easeExpo(t * 2.0) * 0.5 : 1.0 - easeExpo((1.0 - t) * 2.0) * 0.5;
      case 'easeincirc': return easeCirc(t);
      case 'easeoutcirc': return 1.0 - easeCirc(1.0 - t);
      case 'easeinoutcirc': return t < 0.5 ? easeCirc(t * 2.0) * 0.5 : 1.0 - easeCirc((1.0 - t) * 2.0) * 0.5;
      case 'easeinback': return easeBack(t, arg);
      case 'easeoutback': return 1.0 - easeBack(1.0 - t, arg);
      case 'easeinoutback': return t < 0.5 ? easeBack(t * 2.0, arg) * 0.5 : 1.0 - easeBack((1.0 - t) * 2.0, arg) * 0.5;
      case 'easeinelastic': return easeElastic(t, arg);
      case 'easeoutelastic': return 1.0 - easeElastic(1.0 - t, arg);
      case 'easeinoutelastic': return t < 0.5 ? easeElastic(t * 2.0, arg) * 0.5 : 1.0 - easeElastic((1.0 - t) * 2.0, arg) * 0.5;
      case 'easeinbounce': return easeBounce(t, arg);
      case 'easeoutbounce': return 1.0 - easeBounce(1.0 - t, arg);
      case 'easeinoutbounce': return t < 0.5 ? easeBounce(t * 2.0, arg) * 0.5 : 1.0 - easeBounce((1.0 - t) * 2.0, arg) * 0.5;
      default: return t;
    }
  }

  function catmullRom(t, p0, p1, p2, p3) {
    const t2 = t * t;
    const t3 = t2 * t;
    return 0.5 * (
      2.0 * p1 +
      (p2 - p0) * t +
      (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2 +
      (3.0 * p1 - p0 - 3.0 * p2 + p3) * t3
    );
  }

  // --- Degree-mode Molang Parser & Evaluator (matching Java MolangParser/MolangExpr) ---
  function canonicalizeVar(raw) {
    const lower = raw.toLowerCase();
    if (lower.startsWith('q.')) return 'query.' + lower.slice(2);
    if (lower.startsWith('v.')) return 'variable.' + lower.slice(2);
    if (lower.startsWith('t.')) return 'temp.' + lower.slice(2);
    if (lower.startsWith('c.')) return 'context.' + lower.slice(2);
    return lower;
  }

  function parseMolang(input) {
    if (typeof input === 'number') {
      const v = Number.isFinite(input) ? input : 0.0;
      return () => v;
    }
    if (typeof input !== 'string') return () => 0.0;
    const trimmed = input.trim();
    if (!trimmed) return () => 0.0;
    if (/^[+-]?(?:\d+\.?\d*|\.\d+)$/.test(trimmed)) {
      const v = Number(trimmed);
      return () => (Number.isFinite(v) ? v : 0.0);
    }

    const toks = [];
    let i = 0;
    const n = trimmed.length;
    while (i < n) {
      const c = trimmed[i];
      if (c === ' ' || c === '\t' || c === '\r' || c === '\n') { i++; continue; }
      if ((c >= '0' && c <= '9') || (c === '.' && i + 1 < n && trimmed[i + 1] >= '0' && trimmed[i + 1] <= '9')) {
        const s = i;
        while (i < n && trimmed[i] >= '0' && trimmed[i] <= '9') i++;
        if (i < n && trimmed[i] === '.') { i++; while (i < n && trimmed[i] >= '0' && trimmed[i] <= '9') i++; }
        if (i < n && (trimmed[i] === 'e' || trimmed[i] === 'E')) {
          i++;
          if (i < n && (trimmed[i] === '+' || trimmed[i] === '-')) i++;
          while (i < n && trimmed[i] >= '0' && trimmed[i] <= '9') i++;
        }
        const numStr = trimmed.slice(s, i);
        if (i < n && 'fFdD'.includes(trimmed[i])) i++;
        toks.push({ t: 'NUM', v: Number(numStr) || 0 });
        continue;
      }
      if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c === '_') {
        const s = i;
        i++;
        while (i < n && /[a-zA-Z0-9_.]/.test(trimmed[i])) i++;
        toks.push({ t: 'ID', v: trimmed.slice(s, i) });
        continue;
      }
      const two = trimmed.slice(i, i + 2);
      if (two === '<=' || two === '>=' || two === '==' || two === '!=' || two === '&&' || two === '||' || two === '??') {
        toks.push({ t: two, v: two });
        i += 2;
        continue;
      }
      toks.push({ t: c, v: c });
      i++;
    }
    toks.push({ t: 'EOF', v: '' });

    let idx = 0;
    const peek = () => toks[idx];
    const peekAt = (o) => toks[Math.min(idx + o, toks.length - 1)];
    const eat = () => toks[idx < toks.length - 1 ? idx++ : idx];

    function parseProg() {
      const stmts = [];
      while (peek().t !== 'EOF') {
        if (peek().t === ';') { eat(); continue; }
        stmts.push(parseStmt());
        if (peek().t === ';') eat(); else break;
      }
      if (stmts.length === 0) return () => 0;
      if (stmts.length === 1) return stmts[0];
      return (st) => {
        let last = 0;
        for (const fn of stmts) {
          if (++st.steps > 512) return 0;
          last = fn(st);
          if (st.ret) return st.retVal;
        }
        return last;
      };
    }

    function parseStmt() {
      if (peek().t === 'ID' && peek().v.toLowerCase() === 'return') {
        eat();
        const e = parseTernary();
        return (st) => { const v = e(st); st.ret = true; st.retVal = v; return v; };
      }
      if (peek().t === 'ID' && peekAt(1).t === '=') {
        const name = canonicalizeVar(eat().v);
        eat();
        const rhs = parseTernary();
        return (st) => { const v = rhs(st); st.locals[name] = v; return v; };
      }
      return parseTernary();
    }

    function parseTernary() {
      const e = parseCoalesce();
      if (peek().t === '?') {
        eat();
        const a = parseTernary();
        if (peek().t === ':') eat();
        const b = parseTernary();
        return (st) => (e(st) !== 0 ? a(st) : b(st));
      }
      return e;
    }

    function parseCoalesce() {
      let e = parseOr();
      while (peek().t === '??') { eat(); const r = parseOr(); const l = e; e = (st) => { const lv = l(st); return lv !== 0 ? lv : r(st); }; }
      return e;
    }

    function parseOr() {
      let e = parseAnd();
      while (peek().t === '||') { eat(); const r = parseAnd(); const l = e; e = (st) => (l(st) !== 0 || r(st) !== 0 ? 1 : 0); }
      return e;
    }

    function parseAnd() {
      let e = parseEq();
      while (peek().t === '&&') { eat(); const r = parseEq(); const l = e; e = (st) => (l(st) !== 0 && r(st) !== 0 ? 1 : 0); }
      return e;
    }

    function parseEq() {
      let e = parseRel();
      while (peek().t === '==' || peek().t === '!=') {
        const op = eat().t;
        const r = parseRel();
        const l = e;
        e = op === '==' ? (st) => (Math.abs(l(st) - r(st)) <= 1e-12 ? 1 : 0) : (st) => (Math.abs(l(st) - r(st)) > 1e-12 ? 1 : 0);
      }
      return e;
    }

    function parseRel() {
      let e = parseAdd();
      while (peek().t === '<' || peek().t === '<=' || peek().t === '>' || peek().t === '>=') {
        const op = eat().t;
        const r = parseAdd();
        const l = e;
        e = op === '<' ? (st) => (l(st) < r(st) ? 1 : 0)
          : op === '<=' ? (st) => (l(st) <= r(st) ? 1 : 0)
          : op === '>' ? (st) => (l(st) > r(st) ? 1 : 0)
          : (st) => (l(st) >= r(st) ? 1 : 0);
      }
      return e;
    }

    function parseAdd() {
      let e = parseMul();
      while (peek().t === '+' || peek().t === '-') {
        const op = eat().t;
        const r = parseMul();
        const l = e;
        e = op === '+' ? (st) => l(st) + r(st) : (st) => l(st) - r(st);
      }
      return e;
    }

    function parseMul() {
      let e = parseUnary();
      while (peek().t === '*' || peek().t === '/' || peek().t === '%') {
        const op = eat().t;
        const r = parseUnary();
        const l = e;
        e = op === '*' ? (st) => l(st) * r(st)
          : op === '/' ? (st) => { const lv = l(st), rv = r(st); return rv === 0 ? 0 : lv / rv; }
          : (st) => { const lv = l(st), rv = r(st); return rv === 0 ? 0 : lv % rv; };
      }
      return e;
    }

    function parseUnary() {
      if (peek().t === '+') { eat(); return parseUnary(); }
      if (peek().t === '-') { eat(); const e = parseUnary(); return (st) => -e(st); }
      if (peek().t === '!') { eat(); const e = parseUnary(); return (st) => (e(st) === 0 ? 1 : 0); }
      return parsePrimary();
    }

    function parsePrimary() {
      const tok = peek();
      if (tok.t === 'NUM') { eat(); return () => tok.v; }
      if (tok.t === '(') { eat(); const e = parseTernary(); if (peek().t === ')') eat(); return e; }
      if (tok.t === 'ID') {
        eat();
        const lower = tok.v.toLowerCase();
        if (lower === 'true') return () => 1;
        if (lower === 'false') return () => 0;
        if (lower === 'math.pi' || lower === 'pi') {
          if (peek().t === '(') { eat(); if (peek().t === ')') eat(); }
          return () => Math.PI;
        }
        if (peek().t === '(') {
          eat();
          const args = [];
          if (peek().t !== ')') {
            args.push(parseTernary());
            while (peek().t === ',') { eat(); args.push(parseTernary()); }
          }
          if (peek().t === ')') eat();
          if (lower.startsWith('math.')) {
            const fn = lower.slice(5);
            return (st) => {
              if (++st.steps > 512) return 0;
              const a0 = args.length > 0 ? args[0](st) : 0;
              const a1 = args.length > 1 ? args[1](st) : 0;
              const a2 = args.length > 2 ? args[2](st) : 0;
              switch (fn) {
                case 'abs': return Math.abs(a0);
                case 'acos': return Math.acos(Math.max(-1, Math.min(1, a0))) * RAD_TO_DEG;
                case 'asin': return Math.asin(Math.max(-1, Math.min(1, a0))) * RAD_TO_DEG;
                case 'atan': return Math.atan(a0) * RAD_TO_DEG;
                case 'atan2': return Math.atan2(a0, a1) * RAD_TO_DEG;
                case 'ceil': return Math.ceil(a0);
                case 'clamp': return Math.max(a1, Math.min(a2, a0));
                case 'cos': return Math.cos(a0 * DEG_TO_RAD);
                case 'die_roll': return a0 * (a1 + a2) * 0.5;
                case 'die_roll_integer': return Math.floor(a0 * (a1 + a2) * 0.5);
                case 'exp': return Math.exp(a0);
                case 'floor': return Math.floor(a0);
                case 'hermite_blend': { const u = Math.max(0, Math.min(1, a0)); return 3 * u * u - 2 * u * u * u; }
                case 'lerp': return a0 + (a1 - a0) * a2;
                case 'lerp_rotate': { const d = (((a1 - a0) % 360) + 540) % 360 - 180; return a0 + d * a2; }
                case 'ln': return a0 > 0 ? Math.log(a0) : 0;
                case 'max': return Math.max(a0, a1);
                case 'min': return Math.min(a0, a1);
                case 'min_angle': return (((a0 % 360) + 540) % 360) - 180;
                case 'mod': return a1 === 0 ? 0 : a0 % a1;
                case 'pi': return Math.PI;
                case 'pow': { const res = Math.pow(a0, a1); return Number.isFinite(res) ? res : 0; }
                case 'random': return (a0 + a1) * 0.5;
                case 'random_integer': return Math.floor((a0 + a1) * 0.5);
                case 'round': return Math.round(a0);
                case 'sign': return a0 > 0 ? 1 : (a0 < 0 ? -1 : 0);
                case 'sin': return Math.sin(a0 * DEG_TO_RAD);
                case 'sqrt': return a0 > 0 ? Math.sqrt(a0) : 0;
                case 'tan': return Math.tan(a0 * DEG_TO_RAD);
                case 'trunc': return Math.trunc(a0);
                default: return 0;
              }
            };
          }
          const cname = canonicalizeVar(tok.v);
          return (st) => st.resolve(cname);
        }
        const cname = canonicalizeVar(tok.v);
        return (st) => st.resolve(cname);
      }
      return () => 0;
    }

    const compiled = parseProg();
    return (animTimeSec, vars) => {
      const st = {
        steps: 0,
        ret: false,
        retVal: 0,
        locals: Object.create(null),
        resolve(name) {
          if (name in st.locals) return st.locals[name];
          if (vars && name in vars) return vars[name];
          if (name === 'query.anim_time' || name === 'anim_time') return animTimeSec;
          return 0;
        }
      };
      const out = compiled(st);
      const val = st.ret ? st.retVal : out;
      return Number.isFinite(val) ? val : 0;
    };
  }

  // --- Bedrock Geometry -> RigDef ---
  function classifyCube(sx, sy, sz, inf) {
    const ex = sx + 2 * inf, ey = sy + 2 * inf, ez = sz + 2 * inf;
    if (ex > 0 && ey > 0 && ez > 0) return 0; // NORMAL
    if (ex < 0 || ey < 0 || ez < 0) return 4; // DEGENERATE
    if (sx === 0 && ex === 0 && ey > 0 && ez > 0) return 1; // THIN_X
    if (sy === 0 && ey === 0 && ex > 0 && ez > 0) return 2; // THIN_Y
    if (sz === 0 && ez === 0 && ex > 0 && ey > 0) return 3; // THIN_Z
    return 4;
  }

  function buildRigFromGeoJson(geoRoot, placement, includeZeroThicknessPlates) {
    const pl = typeof placement === 'string'
      ? (PLACEMENTS[placement] || PLACEMENTS.ENTITY_ORIGIN)
      : (placement || PLACEMENTS.ENTITY_ORIGIN);
    let geoObj = null;
    if (Array.isArray(geoRoot['minecraft:geometry']) && geoRoot['minecraft:geometry'].length > 0) {
      geoObj = geoRoot['minecraft:geometry'][0];
    } else {
      for (const k of Object.keys(geoRoot)) {
        if (k.startsWith('geometry.') && geoRoot[k] && typeof geoRoot[k] === 'object') {
          geoObj = geoRoot[k];
          break;
        }
      }
    }
    if (!geoObj) throw new Error('No Bedrock geometry found');
    const rawBones = Array.isArray(geoObj.bones) ? geoObj.bones : [];
    const byName = new Map();
    const usedNames = new Set();
    const bones = [];
    for (const rb of rawBones) {
      if (!rb || !rb.name || usedNames.has(rb.name)) continue;
      usedNames.add(rb.name);
      const b = {
        name: rb.name,
        parent: rb.parent || null,
        pivot: Array.isArray(rb.pivot) ? rb.pivot : [0, 0, 0],
        rotation: Array.isArray(rb.rotation) ? rb.rotation : [0, 0, 0],
        inflate: typeof rb.inflate === 'number' ? rb.inflate : null,
        neverRender: rb.neverRender === true,
        cubes: Array.isArray(rb.cubes) ? rb.cubes : []
      };
      byName.set(b.name, b);
      bones.push(b);
    }

    const entries = new Map();
    for (const b of bones) {
      const gx = -b.pivot[0] * INV_16, gy = b.pivot[1] * INV_16, gz = b.pivot[2] * INV_16;
      const rrx = -b.rotation[0] * DEG_TO_RAD;
      const rry = -b.rotation[1] * DEG_TO_RAD;
      const rrz = b.rotation[2] * DEG_TO_RAD;
      const parent = b.parent && byName.has(b.parent) ? byName.get(b.parent) : null;
      const pvx = parent ? gx - (-parent.pivot[0] * INV_16) : gx;
      const pvy = parent ? gy - (parent.pivot[1] * INV_16) : gy;
      const pvz = parent ? gz - (parent.pivot[2] * INV_16) : gz;
      entries.set(b.name, { name: b.name, parent: parent ? parent.name : null, px: pvx, py: pvy, pz: pvz, rrx, rry, rrz, boxes: [] });
    }

    for (const b of bones) {
      if (b.neverRender) continue;
      const bgx = -b.pivot[0] * INV_16, bgy = b.pivot[1] * INV_16, bgz = b.pivot[2] * INV_16;
      for (let ci = 0; ci < b.cubes.length; ci++) {
        const c = b.cubes[ci];
        if (!c) continue;
        const orig = Array.isArray(c.origin) ? c.origin : [0, 0, 0];
        const sz = Array.isArray(c.size) ? c.size : [0, 0, 0];
        const inf = typeof c.inflate === 'number' ? c.inflate : (b.inflate !== null ? b.inflate : 0);
        const cls = classifyCube(sz[0], sz[1], sz[2], inf);
        if (cls === 4) continue;
        if (cls !== 0 && !includeZeroThicknessPlates) continue;

        const ex = sz[0] + 2 * inf, ey = sz[1] + 2 * inf, ez = sz[2] + 2 * inf;
        const gx0 = cls === 1 ? (-orig[0] * INV_16 - 0.5 * VISUAL_THIN_EPS) : (-(orig[0] + sz[0] + inf) * INV_16);
        const gxS = cls === 1 ? VISUAL_THIN_EPS : (ex * INV_16);
        const gy0 = cls === 2 ? (orig[1] * INV_16 - 0.5 * VISUAL_THIN_EPS) : ((orig[1] - inf) * INV_16);
        const gyS = cls === 2 ? VISUAL_THIN_EPS : (ey * INV_16);
        const gz0 = cls === 3 ? (orig[2] * INV_16 - 0.5 * VISUAL_THIN_EPS) : ((orig[2] - inf) * INV_16);
        const gzS = cls === 3 ? VISUAL_THIN_EPS : (ez * INV_16);

        const crot = Array.isArray(c.rotation) ? c.rotation : [0, 0, 0];
        if (crot[0] !== 0 || crot[1] !== 0 || crot[2] !== 0) {
          const cp = Array.isArray(c.pivot) ? c.pivot : null;
          const cgx = cp ? -cp[0] * INV_16 : bgx;
          const cgy = cp ? cp[1] * INV_16 : bgy;
          const cgz = cp ? cp[2] * INV_16 : bgz;
          let synth = b.name + '$cube$' + ci;
          let sfx = 1;
          while (usedNames.has(synth)) synth = b.name + '$cube$' + ci + '$' + (sfx++);
          usedNames.add(synth);
          const part = {
            name: synth, parent: b.name,
            px: cgx - bgx, py: cgy - bgy, pz: cgz - bgz,
            rrx: -crot[0] * DEG_TO_RAD, rry: -crot[1] * DEG_TO_RAD, rrz: crot[2] * DEG_TO_RAD,
            boxes: [{ ox: gx0 - cgx, oy: gy0 - cgy, oz: gz0 - cgz, sx: gxS, sy: gyS, sz: gzS }]
          };
          entries.set(synth, part);
        } else {
          entries.get(b.name).boxes.push({ ox: gx0 - bgx, oy: gy0 - bgy, oz: gz0 - bgz, sx: gxS, sy: gyS, sz: gzS });
        }
      }
    }

    return finalizeRigDef(entries, pl);
  }

  function finalizeRigDef(entries, pl) {
    const ordered = [];
    const state = new Map();
    function visit(entry) {
      const st = state.get(entry.name);
      if (st === 2) return;
      if (st === 1) throw new Error('Cycle in rig hierarchy: ' + entry.name);
      state.set(entry.name, 1);
      if (entry.parent && entries.has(entry.parent)) visit(entries.get(entry.parent));
      state.set(entry.name, 2);
      ordered.push(entry);
    }
    for (const e of entries.values()) visit(e);

    const idxMap = new Map();
    for (let i = 0; i < ordered.length; i++) idxMap.set(ordered[i].name, i);
    const parts = ordered.map((e) => ({
      name: e.name,
      parentIdx: e.parent && idxMap.has(e.parent) ? idxMap.get(e.parent) : -1,
      px: e.px, py: e.py, pz: e.pz,
      rrx: e.rrx, rry: e.rry, rrz: e.rrz,
      boxes: e.boxes
    }));

    // Effective root translation T + S * R * P_pre
    let effTx = pl.tx, effTy = pl.ty, effTz = pl.tz;
    if (pl.px || pl.py || pl.pz) {
      const r = eulerZYXToMat3(pl.rx, pl.ry, pl.rz, new Float64Array(9));
      effTx += pl.sw * (r[0] * pl.px + r[1] * pl.py + r[2] * pl.pz);
      effTy += pl.sh * (r[3] * pl.px + r[4] * pl.py + r[5] * pl.pz);
      effTz += pl.sw * (r[6] * pl.px + r[7] * pl.py + r[8] * pl.pz);
    }
    const hasRoot = effTx !== 0 || effTy !== 0 || effTz !== 0
      || pl.sw !== 1 || pl.sh !== 1 || pl.rx !== 0 || pl.ry !== 0 || pl.rz !== 0;

    return {
      parts,
      rootTx: effTx, rootTy: effTy, rootTz: effTz,
      rootSw: pl.sw, rootSh: pl.sh,
      rootRx: pl.rx, rootRy: pl.ry, rootRz: pl.rz,
      hasRoot,
      hasNonUnitRootScale: pl.sw !== 1 || pl.sh !== 1
    };
  }

  // --- Bedrock Animation Parser & Evaluator ---
  function parseVec3Exprs(val, defVal) {
    if (typeof val === 'number' || typeof val === 'string') {
      const fn = parseMolang(val);
      return [fn, fn, fn];
    }
    if (Array.isArray(val)) {
      return [
        val.length > 0 ? parseMolang(val[0]) : () => defVal,
        val.length > 1 ? parseMolang(val[1]) : () => defVal,
        val.length > 2 ? parseMolang(val[2]) : () => defVal
      ];
    }
    return [() => defVal, () => defVal, () => defVal];
  }

  function parseChannel(ch, defVal) {
    if (ch == null) return [];
    const frames = [];
    if (typeof ch === 'number' || typeof ch === 'string' || Array.isArray(ch)) {
      const v = parseVec3Exprs(ch, defVal);
      frames.push({ t: 0, x: v[0], y: v[1], z: v[2], easing: 'linear', arg: null, outCatmull: false });
      return frames;
    }
    if (typeof ch !== 'object') return [];
    function addObj(ts, obj) {
      const easingName = typeof obj.easing === 'string' ? obj.easing : (typeof obj.lerp_mode === 'string' ? obj.lerp_mode : 'linear');
      const outCatmull = typeof obj.lerp_mode === 'string' && obj.lerp_mode.toLowerCase() === 'catmullrom';
      let arg = null;
      if (Array.isArray(obj.easingArgs) && obj.easingArgs.length > 0) {
        const rawArg = obj.easingArgs[0];
        arg = typeof rawArg === 'number' ? rawArg : parseMolang(String(rawArg))(0, null);
      }
      if ('vector' in obj) {
        const v = parseVec3Exprs(obj.vector, defVal);
        frames.push({ t: ts, x: v[0], y: v[1], z: v[2], easing: easingName, arg, outCatmull });
        return;
      }
      if ('pre' in obj) {
        const preTs = ts === 0 ? 0 : ts - 0.001;
        const preVal = (obj.pre && typeof obj.pre === 'object' && !Array.isArray(obj.pre) && 'vector' in obj.pre) ? obj.pre.vector : obj.pre;
        const v = parseVec3Exprs(preVal, defVal);
        frames.push({ t: preTs, x: v[0], y: v[1], z: v[2], easing: 'linear', arg: null, outCatmull: false });
      }
      if ('post' in obj) {
        const postVal = (obj.post && typeof obj.post === 'object' && !Array.isArray(obj.post) && 'vector' in obj.post) ? obj.post.vector : obj.post;
        const v = parseVec3Exprs(postVal, defVal);
        frames.push({ t: ts, x: v[0], y: v[1], z: v[2], easing: easingName, arg, outCatmull });
      }
    }
    if ('vector' in ch || 'pre' in ch || 'post' in ch) {
      addObj(0, ch);
      return frames;
    }
    for (const [k, val] of Object.entries(ch)) {
      const ts = Number(k);
      if (!Number.isFinite(ts) || ts < 0) continue;
      if (val && typeof val === 'object' && !Array.isArray(val)) addObj(ts, val);
      else {
        const v = parseVec3Exprs(val, defVal);
        frames.push({ t: ts, x: v[0], y: v[1], z: v[2], easing: 'linear', arg: null, outCatmull: false });
      }
    }
    frames.sort((a, b) => a.t - b.t);
    return frames;
  }

  function parseAnimationsJson(animRoot) {
    const anims = animRoot && animRoot.animations ? animRoot.animations : {};
    const clips = {};
    for (const [name, c] of Object.entries(anims)) {
      if (!c || typeof c !== 'object') continue;
      let loopMode = 'PLAY_ONCE';
      if (c.loop === true || (typeof c.loop === 'string' && c.loop.toLowerCase() === 'loop')) loopMode = 'LOOP';
      else if (typeof c.loop === 'string' && c.loop.toLowerCase() === 'hold_on_last_frame') loopMode = 'HOLD_ON_LAST_FRAME';
      const tracks = {};
      let maxT = 0;
      const bonesObj = c.bones && typeof c.bones === 'object' ? c.bones : {};
      for (const [bname, bo] of Object.entries(bonesObj)) {
        if (!bo || typeof bo !== 'object') continue;
        const rot = parseChannel(bo.rotation, 0);
        const pos = parseChannel(bo.position, 0);
        const scl = parseChannel(bo.scale, 1);
        for (const arr of [rot, pos, scl]) {
          for (const kf of arr) if (kf.t > maxT) maxT = kf.t;
        }
        tracks[bname] = { rot, pos, scl };
      }
      const len = typeof c.animation_length === 'number' ? Math.max(0, c.animation_length) : maxT;
      clips[name] = { name, lengthSec: len, loopMode, tracks };
    }
    return clips;
  }

  function sampleChannel(frames, t, animTime, vars, defVal) {
    const n = frames.length;
    if (n === 0) return [defVal, defVal, defVal];
    if (n === 1 || t <= frames[0].t) {
      return [frames[0].x(animTime, vars), frames[0].y(animTime, vars), frames[0].z(animTime, vars)];
    }
    const last = frames[n - 1];
    if (t >= last.t) {
      return [last.x(animTime, vars), last.y(animTime, vars), last.z(animTime, vars)];
    }
    let lo = 0, hi = n - 1;
    while (lo + 1 < hi) {
      const mid = (lo + hi) >>> 1;
      if (frames[mid].t <= t) lo = mid; else hi = mid;
    }
    const k = lo;
    const k1 = frames[k], k2 = frames[k + 1];
    const dt = k2.t - k1.t;
    if (dt <= 0) return [k2.x(animTime, vars), k2.y(animTime, vars), k2.z(animTime, vars)];
    const alpha = (t - k1.t) / dt;
    const p1x = k1.x(animTime, vars), p1y = k1.y(animTime, vars), p1z = k1.z(animTime, vars);
    const p2x = k2.x(animTime, vars), p2y = k2.y(animTime, vars), p2z = k2.z(animTime, vars);
    const k2Ease = k2.easing ? k2.easing.toLowerCase() : 'linear';
    if (k2Ease === 'catmullrom' || (k2Ease === 'linear' && k1.outCatmull)) {
      const k0 = k > 0 ? frames[k - 1] : k1;
      const k3 = k + 2 < n ? frames[k + 2] : k2;
      return [
        catmullRom(alpha, k0.x(animTime, vars), p1x, p2x, k3.x(animTime, vars)),
        catmullRom(alpha, k0.y(animTime, vars), p1y, p2y, k3.y(animTime, vars)),
        catmullRom(alpha, k0.z(animTime, vars), p1z, p2z, k3.z(animTime, vars))
      ];
    }
    const e = applyEase(k2Ease, alpha, k2.arg);
    return [p1x + (p2x - p1x) * e, p1y + (p2y - p1y) * e, p1z + (p2z - p1z) * e];
  }

  function evaluateAnimation(clip, timeSec, vars) {
    let eff = 0;
    if (clip && clip.lengthSec > 0 && Number.isFinite(timeSec)) {
      if (clip.loopMode === 'LOOP') {
        const m = timeSec % clip.lengthSec;
        eff = m < 0 ? m + clip.lengthSec : m;
      } else {
        eff = Math.max(0, Math.min(clip.lengthSec, timeSec));
      }
    }
    const pose = { parts: Object.create(null), hasNonUnitScale: false };
    if (!clip) return pose;
    for (const [bone, tr] of Object.entries(clip.tracks)) {
      const p = { erx: 0, ery: 0, erz: 0, tx: 0, ty: 0, tz: 0, sx: 1, sy: 1, sz: 1 };
      let touched = false;
      if (tr.rot.length > 0) {
        const r = sampleChannel(tr.rot, eff, eff, vars, 0);
        p.erx = -r[0] * DEG_TO_RAD;
        p.ery = -r[1] * DEG_TO_RAD;
        p.erz = r[2] * DEG_TO_RAD;
        touched = true;
      }
      if (tr.pos.length > 0) {
        const t = sampleChannel(tr.pos, eff, eff, vars, 0);
        p.tx = -t[0] * INV_16;
        p.ty = t[1] * INV_16;
        p.tz = t[2] * INV_16;
        touched = true;
      }
      if (tr.scl.length > 0) {
        const s = sampleChannel(tr.scl, eff, eff, vars, 1);
        p.sx = s[0]; p.sy = s[1]; p.sz = s[2];
        if (s[0] !== 1 || s[1] !== 1 || s[2] !== 1) pose.hasNonUnitScale = true;
        touched = true;
      }
      if (touched) pose.parts[bone] = p;
    }
    return pose;
  }

  // --- Sparse 32x32x32 Tile Grid (Uint32Array(1024) per Tile32) ---
  class SparseVoxelGrid {
    constructor() {
      this.tiles = new Map();
      this.totalOccupied = 0;
      this.minVx = 2147483647; this.minVy = 2147483647; this.minVz = 2147483647;
      this.maxVx = -2147483648; this.maxVy = -2147483648; this.maxVz = -2147483648;
    }

    setVoxel(vx, vy, vz) {
      const tx = vx >> 5;
      const ty = vy >> 5;
      const tz = vz >> 5;
      const key = tx + ',' + ty + ',' + tz;
      let tile = this.tiles.get(key);
      if (!tile) {
        tile = { tileX: tx, tileY: ty, tileZ: tz, bits: new Uint32Array(1024), occupiedCount: 0 };
        this.tiles.set(key, tile);
      }
      const lx = vx & 31, ly = vy & 31, lz = vz & 31;
      const idx = (ly << 10) | (lz << 5) | lx;
      const word = idx >>> 6;
      const bit = idx & 63;
      const slot = (word << 1) + (bit >= 32 ? 1 : 0);
      const mask = (1 << (bit & 31)) >>> 0;
      if ((tile.bits[slot] & mask) === 0) {
        tile.bits[slot] = (tile.bits[slot] | mask) >>> 0;
        tile.occupiedCount++;
        this.totalOccupied++;
        if (vx < this.minVx) this.minVx = vx;
        if (vx > this.maxVx) this.maxVx = vx;
        if (vy < this.minVy) this.minVy = vy;
        if (vy > this.maxVy) this.maxVy = vy;
        if (vz < this.minVz) this.minVz = vz;
        if (vz > this.maxVz) this.maxVz = vz;
      }
    }

    getSortedTiles() {
      const arr = [];
      for (const t of this.tiles.values()) {
        if (t.occupiedCount > 0) arr.push(t);
      }
      arr.sort((a, b) => (a.tileX - b.tileX) || (a.tileY - b.tileY) || (a.tileZ - b.tileZ));
      return arr;
    }

    computeGeometryHashHex(cellsPerBlock, fillModeOrdinal) {
      if (this.totalOccupied === 0) return '0000000000000000';
      const sorted = this.getSortedTiles();
      let h = FNV_OFFSET_BASIS;
      h = mixInt64(h, cellsPerBlock);
      h = mixInt64(h, fillModeOrdinal);
      h = mixInt64(h, sorted.length);
      h = mixInt64(h, this.totalOccupied);
      for (let i = 0; i < sorted.length; i++) {
        const tile = sorted[i];
        h = mixInt64(h, tile.tileX);
        h = mixInt64(h, tile.tileY);
        h = mixInt64(h, tile.tileZ);
        h = mixInt64(h, tile.occupiedCount);
        const bits = tile.bits;
        for (let w = 0; w < 512; w++) {
          const lo = bits[w << 1];
          const hi = bits[(w << 1) | 1];
          if (lo === 0 && hi === 0) continue;
          h = mixInt64(h, w);
          h = mixInt64(h, lo);
          h = mixInt64(h, hi);
        }
      }
      h = splitmix64(h);
      return h.toString(16).padStart(16, '0');
    }
  }

  function computeAxisLimit(modeOrd, sizeInCells, half, l1Norm) {
    if (modeOrd === FILL_MODE.CENTER_SAMPLE) return half;
    if (modeOrd === FILL_MODE.CONSERVATIVE) return half + 0.5 * l1Norm - 1e-6;
    if (sizeInCells >= 2.0 - 1e-6) return half;
    return Math.max(half, 0.5 * l1Norm + 1e-4);
  }

  function rasterizeBoxRigid(cx, cy, cz, r, sizeX, sizeY, sizeZ, n, modeOrd, grid) {
    const r00 = r[0], r01 = r[1], r02 = r[2];
    const r10 = r[3], r11 = r[4], r12 = r[5];
    const r20 = r[6], r21 = r[7], r22 = r[8];
    const vxSize = sizeX * n, vySize = sizeY * n, vzSize = sizeZ * n;
    if (!Number.isFinite(vxSize) || vxSize > MAX_BOX_AXIS_CELLS || vySize > MAX_BOX_AXIS_CELLS || vzSize > MAX_BOX_AXIS_CELLS) return;
    const hx = vxSize * 0.5, hy = vySize * 0.5, hz = vzSize * 0.5;
    const colNorm0 = Math.abs(r00) + Math.abs(r10) + Math.abs(r20);
    const colNorm1 = Math.abs(r01) + Math.abs(r11) + Math.abs(r21);
    const colNorm2 = Math.abs(r02) + Math.abs(r12) + Math.abs(r22);
    const limX = computeAxisLimit(modeOrd, vxSize, hx, colNorm0);
    const limY = computeAxisLimit(modeOrd, vySize, hy, colNorm1);
    const limZ = computeAxisLimit(modeOrd, vzSize, hz, colNorm2);
    const vcx = cx * n, vcy = cy * n, vcz = cz * n;
    if (Math.abs(vcx) > MAX_VOXEL_COORD || Math.abs(vcy) > MAX_VOXEL_COORD || Math.abs(vcz) > MAX_VOXEL_COORD) return;
    const extX = Math.abs(r00) * limX + Math.abs(r01) * limY + Math.abs(r02) * limZ;
    const extY = Math.abs(r10) * limX + Math.abs(r11) * limY + Math.abs(r12) * limZ;
    const extZ = Math.abs(r20) * limX + Math.abs(r21) * limY + Math.abs(r22) * limZ;
    if (extX > MAX_BOX_AXIS_CELLS || extY > MAX_BOX_AXIS_CELLS || extZ > MAX_BOX_AXIS_CELLS) return;
    const minVx = Math.floor(vcx - extX - 0.5), maxVx = Math.ceil(vcx + extX - 0.5);
    const minVy = Math.floor(vcy - extY - 0.5), maxVy = Math.ceil(vcy + extY - 0.5);
    const minVz = Math.floor(vcz - extZ - 0.5), maxVz = Math.ceil(vcz + extZ - 0.5);
    for (let vy = minVy; vy <= maxVy; vy++) {
      const dy = (vy + 0.5) - vcy;
      const lxY = r10 * dy, lyY = r11 * dy, lzY = r12 * dy;
      for (let vz = minVz; vz <= maxVz; vz++) {
        const dz = (vz + 0.5) - vcz;
        const lxYZ = lxY + r20 * dz, lyYZ = lyY + r21 * dz, lzYZ = lzY + r22 * dz;
        for (let vx = minVx; vx <= maxVx; vx++) {
          const dx = (vx + 0.5) - vcx;
          if (Math.abs(r00 * dx + lxYZ) > limX) continue;
          if (Math.abs(r01 * dx + lyYZ) > limY) continue;
          if (Math.abs(r02 * dx + lzYZ) > limZ) continue;
          grid.setVoxel(vx, vy, vz);
        }
      }
    }
  }

  function rasterizeBoxAffine(cx, cy, cz, m, invM, sizeX, sizeY, sizeZ, n, modeOrd, grid) {
    const m00 = m[0], m01 = m[1], m02 = m[2];
    const m10 = m[3], m11 = m[4], m12 = m[5];
    const m20 = m[6], m21 = m[7], m22 = m[8];
    const i00 = invM[0], i01 = invM[1], i02 = invM[2];
    const i10 = invM[3], i11 = invM[4], i12 = invM[5];
    const i20 = invM[6], i21 = invM[7], i22 = invM[8];
    const vxSize = sizeX * n, vySize = sizeY * n, vzSize = sizeZ * n;
    const hx = vxSize * 0.5, hy = vySize * 0.5, hz = vzSize * 0.5;
    const rowL1_0 = Math.abs(i00) + Math.abs(i01) + Math.abs(i02);
    const rowL1_1 = Math.abs(i10) + Math.abs(i11) + Math.abs(i12);
    const rowL1_2 = Math.abs(i20) + Math.abs(i21) + Math.abs(i22);
    const rowL2_0 = Math.sqrt(i00 * i00 + i01 * i01 + i02 * i02);
    const rowL2_1 = Math.sqrt(i10 * i10 + i11 * i11 + i12 * i12);
    const rowL2_2 = Math.sqrt(i20 * i20 + i21 * i21 + i22 * i22);
    if (!(rowL2_0 > 0 && rowL2_1 > 0 && rowL2_2 > 0)) return;
    const limX = computeAxisLimit(modeOrd, vxSize / rowL2_0, hx, rowL1_0);
    const limY = computeAxisLimit(modeOrd, vySize / rowL2_1, hy, rowL1_1);
    const limZ = computeAxisLimit(modeOrd, vzSize / rowL2_2, hz, rowL1_2);
    const vcx = cx * n, vcy = cy * n, vcz = cz * n;
    if (Math.abs(vcx) > MAX_VOXEL_COORD || Math.abs(vcy) > MAX_VOXEL_COORD || Math.abs(vcz) > MAX_VOXEL_COORD) return;
    const extX = Math.abs(m00) * limX + Math.abs(m01) * limY + Math.abs(m02) * limZ;
    const extY = Math.abs(m10) * limX + Math.abs(m11) * limY + Math.abs(m12) * limZ;
    const extZ = Math.abs(m20) * limX + Math.abs(m21) * limY + Math.abs(m22) * limZ;
    if (extX > MAX_BOX_AXIS_CELLS || extY > MAX_BOX_AXIS_CELLS || extZ > MAX_BOX_AXIS_CELLS) return;
    const minVx = Math.floor(vcx - extX - 0.5), maxVx = Math.ceil(vcx + extX - 0.5);
    const minVy = Math.floor(vcy - extY - 0.5), maxVy = Math.ceil(vcy + extY - 0.5);
    const minVz = Math.floor(vcz - extZ - 0.5), maxVz = Math.ceil(vcz + extZ - 0.5);
    for (let vy = minVy; vy <= maxVy; vy++) {
      const dy = (vy + 0.5) - vcy;
      const lxY = i01 * dy, lyY = i11 * dy, lzY = i21 * dy;
      for (let vz = minVz; vz <= maxVz; vz++) {
        const dz = (vz + 0.5) - vcz;
        const lxYZ = lxY + i02 * dz, lyYZ = lyY + i12 * dz, lzYZ = lzY + i22 * dz;
        for (let vx = minVx; vx <= maxVx; vx++) {
          const dx = (vx + 0.5) - vcx;
          if (Math.abs(i00 * dx + lxYZ) > limX) continue;
          if (Math.abs(i10 * dx + lyYZ) > limY) continue;
          if (Math.abs(i20 * dx + lzYZ) > limZ) continue;
          grid.setVoxel(vx, vy, vz);
        }
      }
    }
  }

  function rasterizeRig(rigDef, pose, cellsPerBlock, fillModeOrd) {
    const grid = new SparseVoxelGrid();
    const parts = rigDef.parts;
    const count = parts.length;
    if (count === 0) return grid;

    const useAffine = rigDef.hasNonUnitRootScale || (pose && pose.hasNonUnitScale);
    const rootMat = new Float64Array(9);
    if (rigDef.hasRoot) {
      if (useAffine && (Math.abs(rigDef.rootSw) <= SCALE_PRUNE_EPS || Math.abs(rigDef.rootSh) <= SCALE_PRUNE_EPS)) {
        return grid;
      }
      eulerZYXToMat3(rigDef.rootRx, rigDef.rootRy, rigDef.rootRz, rootMat);
      if (useAffine) {
        rootMat[0] *= rigDef.rootSw; rootMat[1] *= rigDef.rootSw; rootMat[2] *= rigDef.rootSw;
        rootMat[3] *= rigDef.rootSh; rootMat[4] *= rigDef.rootSh; rootMat[5] *= rigDef.rootSh;
        rootMat[6] *= rigDef.rootSw; rootMat[7] *= rigDef.rootSw; rootMat[8] *= rigDef.rootSw;
      }
    }

    const worldPosX = new Float64Array(count);
    const worldPosY = new Float64Array(count);
    const worldPosZ = new Float64Array(count);
    const worldMats = new Array(count);
    const pruned = new Uint8Array(count);
    const localMat = new Float64Array(9);
    const invMat = new Float64Array(9);

    for (let i = 0; i < count; i++) {
      const part = parts[i];
      const parent = part.parentIdx;
      if (useAffine && parent >= 0 && pruned[parent]) {
        pruned[i] = 1;
        continue;
      }
      const pt = pose && pose.parts ? pose.parts[part.name] : null;
      const sx = pt ? pt.sx : 1.0, sy = pt ? pt.sy : 1.0, sz = pt ? pt.sz : 1.0;
      if (useAffine && (Math.abs(sx) <= SCALE_PRUNE_EPS || Math.abs(sy) <= SCALE_PRUNE_EPS || Math.abs(sz) <= SCALE_PRUNE_EPS)) {
        pruned[i] = 1;
        continue;
      }
      const lx = part.px + (pt ? pt.tx : 0.0);
      const ly = part.py + (pt ? pt.ty : 0.0);
      const lz = part.pz + (pt ? pt.tz : 0.0);
      eulerZYXToMat3(part.rrx + (pt ? pt.erx : 0.0), part.rry + (pt ? pt.ery : 0.0), part.rrz + (pt ? pt.erz : 0.0), localMat);
      if (useAffine) {
        localMat[0] *= sx; localMat[3] *= sx; localMat[6] *= sx;
        localMat[1] *= sy; localMat[4] *= sy; localMat[7] *= sy;
        localMat[2] *= sz; localMat[5] *= sz; localMat[8] *= sz;
      }

      const dst = new Float64Array(9);
      worldMats[i] = dst;
      if (parent < 0) {
        if (!rigDef.hasRoot) {
          worldPosX[i] = lx; worldPosY[i] = ly; worldPosZ[i] = lz;
          dst.set(localMat);
        } else {
          worldPosX[i] = rigDef.rootTx + rootMat[0] * lx + rootMat[1] * ly + rootMat[2] * lz;
          worldPosY[i] = rigDef.rootTy + rootMat[3] * lx + rootMat[4] * ly + rootMat[5] * lz;
          worldPosZ[i] = rigDef.rootTz + rootMat[6] * lx + rootMat[7] * ly + rootMat[8] * lz;
          mulMat3(rootMat, localMat, dst);
        }
      } else {
        const pm = worldMats[parent];
        worldPosX[i] = worldPosX[parent] + pm[0] * lx + pm[1] * ly + pm[2] * lz;
        worldPosY[i] = worldPosY[parent] + pm[3] * lx + pm[4] * ly + pm[5] * lz;
        worldPosZ[i] = worldPosZ[parent] + pm[6] * lx + pm[7] * ly + pm[8] * lz;
        mulMat3(pm, localMat, dst);
      }

      if (useAffine && !invertMat3(dst, invMat)) {
        pruned[i] = 1;
        continue;
      }

      const wpx = worldPosX[i], wpy = worldPosY[i], wpz = worldPosZ[i];
      for (let b = 0; b < part.boxes.length; b++) {
        const box = part.boxes[b];
        const bcx = box.ox + box.sx * 0.5;
        const bcy = box.oy + box.sy * 0.5;
        const bcz = box.oz + box.sz * 0.5;
        const cx = wpx + dst[0] * bcx + dst[1] * bcy + dst[2] * bcz;
        const cy = wpy + dst[3] * bcx + dst[4] * bcy + dst[5] * bcz;
        const cz = wpz + dst[6] * bcx + dst[7] * bcy + dst[8] * bcz;
        if (useAffine) {
          rasterizeBoxAffine(cx, cy, cz, dst, invMat, box.sx, box.sy, box.sz, cellsPerBlock, fillModeOrd, grid);
        } else {
          rasterizeBoxRigid(cx, cy, cz, dst, box.sx, box.sy, box.sz, cellsPerBlock, fillModeOrd, grid);
        }
      }
    }
    return grid;
  }

  // --- 3D Greedy Box Merge (matching VoxelColliderBuilder.java) ---
  function buildColliderSummary(grid, cellsPerBlock, fillModeOrd) {
    const geometryHash = grid.computeGeometryHashHex(cellsPerBlock, fillModeOrd);
    if (grid.totalOccupied === 0) {
      return { geometryHash, occupiedVoxelCount: 0, boxCount: 0, blockSliceCount: 0, bounds: [0, 0, 0, 0, 0, 0], boxes: [] };
    }
    const n = cellsPerBlock;
    const vol = n * n * n;
    const slices = new Map();
    const tiles = grid.getSortedTiles();

    for (const tile of tiles) {
      const baseVx = tile.tileX << 5;
      const baseVy = tile.tileY << 5;
      const baseVz = tile.tileZ << 5;
      const bits = tile.bits;
      for (let w = 0; w < 512; w++) {
        for (let half = 0; half < 2; half++) {
          let word = bits[(w << 1) | half];
          while (word !== 0) {
            const lsb = word & -word;
            const tz = 31 - Math.clz32(lsb);
            word = (word ^ lsb) >>> 0;
            const idx = (w << 6) + (half << 5) + tz;
            const vx = baseVx + (idx & 31);
            const vz = baseVz + ((idx >>> 5) & 31);
            const vy = baseVy + (idx >>> 10);
            const bx = Math.floor(vx / n), by = Math.floor(vy / n), bz = Math.floor(vz / n);
            const lx = vx - bx * n, ly = vy - by * n, lz = vz - bz * n;
            const sKey = bx + ',' + by + ',' + bz;
            let s = slices.get(sKey);
            if (!s) {
              s = { bx, by, bz, occ: new Uint8Array(vol), count: 0 };
              slices.set(sKey, s);
            }
            const bIdx = (ly * n + lz) * n + lx;
            if (s.occ[bIdx] === 0) {
              s.occ[bIdx] = 1;
              s.count++;
            }
          }
        }
      }
    }

    const sliceList = Array.from(slices.values());
    sliceList.sort((a, b) => (a.bx - b.bx) || (a.by - b.by) || (a.bz - b.bz));

    const worldBoxes = [];
    for (const s of sliceList) {
      const baseVx = s.bx * n, baseVy = s.by * n, baseVz = s.bz * n;
      if (s.count === vol) {
        worldBoxes.push({ minVx: baseVx, minVy: baseVy, minVz: baseVz, maxVx: baseVx + n - 1, maxVy: baseVy + n - 1, maxVz: baseVz + n - 1 });
        continue;
      }
      const rem = new Uint8Array(s.occ);
      for (let ly = 0; ly < n; ly++) {
        for (let lz = 0; lz < n; lz++) {
          const rowBase = (ly * n + lz) * n;
          for (let lx = 0; lx < n; ) {
            if (rem[rowBase + lx] === 0) { lx++; continue; }
            let w = 1;
            while (lx + w < n && rem[rowBase + lx + w] !== 0) w++;
            let d = 1;
            expandZ: while (lz + d < n) {
              const zBase = (ly * n + lz + d) * n + lx;
              for (let dx = 0; dx < w; dx++) if (rem[zBase + dx] === 0) break expandZ;
              d++;
            }
            let h = 1;
            expandY: while (ly + h < n) {
              const yPlane = (ly + h) * n;
              for (let dz = 0; dz < d; dz++) {
                const zBase = (yPlane + lz + dz) * n + lx;
                for (let dx = 0; dx < w; dx++) if (rem[zBase + dx] === 0) break expandY;
              }
              h++;
            }
            for (let dy = 0; dy < h; dy++) {
              const yPlane = (ly + dy) * n;
              for (let dz = 0; dz < d; dz++) {
                const zBase = (yPlane + lz + dz) * n + lx;
                for (let dx = 0; dx < w; dx++) rem[zBase + dx] = 0;
              }
            }
            worldBoxes.push({
              minVx: baseVx + lx, minVy: baseVy + ly, minVz: baseVz + lz,
              maxVx: baseVx + lx + w - 1, maxVy: baseVy + ly + h - 1, maxVz: baseVz + lz + d - 1
            });
            lx += w;
          }
        }
      }
    }

    const merged = mergeCrossBlock(worldBoxes);
    return {
      geometryHash,
      occupiedVoxelCount: grid.totalOccupied,
      boxCount: merged.length,
      blockSliceCount: sliceList.length,
      bounds: [grid.minVx, grid.minVy, grid.minVz, grid.maxVx, grid.maxVy, grid.maxVz],
      boxes: merged
    };
  }

  function mergeCrossBlock(boxes) {
    if (boxes.length <= 1) return boxes;
    // Merge along X
    boxes.sort((a, b) => (a.minVy - b.minVy) || (a.maxVy - b.maxVy) || (a.minVz - b.minVz) || (a.maxVz - b.maxVz) || (a.minVx - b.minVx));
    let out = [boxes[0]];
    for (let i = 1; i < boxes.length; i++) {
      const p = out[out.length - 1], c = boxes[i];
      if (p.minVy === c.minVy && p.maxVy === c.maxVy && p.minVz === c.minVz && p.maxVz === c.maxVz && p.maxVx + 1 === c.minVx) {
        p.maxVx = c.maxVx;
      } else out.push(c);
    }
    // Merge along Z
    out.sort((a, b) => (a.minVx - b.minVx) || (a.maxVx - b.maxVx) || (a.minVy - b.minVy) || (a.maxVy - b.maxVy) || (a.minVz - b.minVz));
    let outZ = [out[0]];
    for (let i = 1; i < out.length; i++) {
      const p = outZ[outZ.length - 1], c = out[i];
      if (p.minVx === c.minVx && p.maxVx === c.maxVx && p.minVy === c.minVy && p.maxVy === c.maxVy && p.maxVz + 1 === c.minVz) {
        p.maxVz = c.maxVz;
      } else outZ.push(c);
    }
    // Merge along Y
    outZ.sort((a, b) => (a.minVx - b.minVx) || (a.maxVx - b.maxVx) || (a.minVz - b.minVz) || (a.maxVz - b.maxVz) || (a.minVy - b.minVy));
    let outY = [outZ[0]];
    for (let i = 1; i < outZ.length; i++) {
      const p = outY[outY.length - 1], c = outZ[i];
      if (p.minVx === c.minVx && p.maxVx === c.maxVx && p.minVz === c.minVz && p.maxVz === c.maxVz && p.maxVy + 1 === c.minVy) {
        p.maxVy = c.maxVy;
      } else outY.push(c);
    }
    return outY;
  }

  // --- Convert live Blockbench Group.all / Cube.all into RigDef ---
  // Note Blockbench naming: cube.origin = pivot, cube.from/cube.to = box bounds, cube.inflate, cube.rotation, cube.visibility
  function buildRigFromBlockbenchScene(groups, cubes, placement, includeZeroThicknessPlates) {
    const pl = typeof placement === 'string'
      ? (PLACEMENTS[placement] || PLACEMENTS.ENTITY_ORIGIN)
      : (placement || PLACEMENTS.ENTITY_ORIGIN);
    const syntheticBones = [];
    const byUuid = new Map();
    const usedNames = new Set();

    function uniqueBoneName(base) {
      let name = base || 'bone';
      let n = 1;
      while (usedNames.has(name)) name = (base || 'bone') + '_' + (n++);
      usedNames.add(name);
      return name;
    }

    const rootBone = { name: uniqueBoneName('__root__'), parent: null, pivot: [0, 0, 0], rotation: [0, 0, 0], neverRender: false, cubes: [] };
    syntheticBones.push(rootBone);

    for (const g of (groups || [])) {
      if (!g) continue;
      const b = {
        name: uniqueBoneName(g.name || 'group'),
        parent: null,
        _parentRef: g.parent && g.parent !== 'root' ? g.parent : null,
        pivot: Array.isArray(g.origin) ? g.origin : [0, 0, 0],
        rotation: Array.isArray(g.rotation) ? g.rotation : [0, 0, 0],
        neverRender: g.visibility === false,
        cubes: []
      };
      byUuid.set(g.uuid || g, b);
      syntheticBones.push(b);
    }
    for (const b of syntheticBones) {
      if (b._parentRef) {
        const p = byUuid.get(b._parentRef.uuid || b._parentRef);
        if (p) b.parent = p.name;
      }
    }
    for (const c of (cubes || [])) {
      if (!c || c.visibility === false) continue;
      const from = Array.isArray(c.from) ? c.from : [0, 0, 0];
      const to = Array.isArray(c.to) ? c.to : [0, 0, 0];
      const parentBone = (c.parent && c.parent !== 'root' && byUuid.get(c.parent.uuid || c.parent)) || rootBone;
      parentBone.cubes.push({
        origin: [from[0], from[1], from[2]],
        size: [to[0] - from[0], to[1] - from[1], to[2] - from[2]],
        pivot: Array.isArray(c.origin) ? c.origin : parentBone.pivot,
        rotation: Array.isArray(c.rotation) ? c.rotation : [0, 0, 0],
        inflate: typeof c.inflate === 'number' ? c.inflate : 0
      });
    }
    return buildRigFromGeoJson({ 'minecraft:geometry': [{ bones: syntheticBones }] }, pl, includeZeroThicknessPlates);
  }

  // =========================================================================
  // 2. Thin Blockbench Adapter (non-Undo Three.js overlay, strict .dispose())
  // =========================================================================

  function defaultEnv() {
    return {
      Plugin: typeof Plugin !== 'undefined' ? Plugin : null,
      Action: typeof Action !== 'undefined' ? Action : null,
      MenuBar: typeof MenuBar !== 'undefined' ? MenuBar : null,
      Blockbench: typeof Blockbench !== 'undefined' ? Blockbench : null,
      Group: typeof Group !== 'undefined' ? Group : null,
      Cube: typeof Cube !== 'undefined' ? Cube : null,
      Timeline: typeof Timeline !== 'undefined' ? Timeline : null,
      Canvas: typeof Canvas !== 'undefined' ? Canvas : null,
      THREE: typeof THREE !== 'undefined' ? THREE : null
    };
  }

  function createPreviewController(env) {
    let enabled = false;
    let cellsPerBlock = 16;
    let fillMode = FILL_MODE.THIN_SAFE_CENTER;
    let placementKey = 'ENTITY_ORIGIN';
    let overlayGroup = null;
    const allocatedGeometries = [];
    const allocatedMaterials = [];
    const boundEvents = [];
    let toggleAction = null;

    function disposeOverlay() {
      if (overlayGroup && env.Canvas && env.Canvas.scene && typeof env.Canvas.scene.remove === 'function') {
        env.Canvas.scene.remove(overlayGroup);
      }
      for (const g of allocatedGeometries) {
        if (g && typeof g.dispose === 'function') g.dispose();
      }
      allocatedGeometries.length = 0;
      for (const m of allocatedMaterials) {
        if (m && typeof m.dispose === 'function') m.dispose();
      }
      allocatedMaterials.length = 0;
      overlayGroup = null;
    }

    function rebuildOverlay() {
      disposeOverlay();
      if (!enabled || !env.THREE || !env.Canvas || !env.Canvas.scene) return null;
      const groups = env.Group && Array.isArray(env.Group.all) ? env.Group.all : [];
      const cubes = env.Cube && Array.isArray(env.Cube.all) ? env.Cube.all : [];
      const rigDef = buildRigFromBlockbenchScene(groups, cubes, placementKey, false);
      const grid = rasterizeRig(rigDef, null, cellsPerBlock, fillMode);
      const summary = buildColliderSummary(grid, cellsPerBlock, fillMode);

      const grp = new env.THREE.Group();
      grp.name = 'cubic_voxel_preview_overlay';
      const mat = new env.THREE.MeshBasicMaterial({
        color: 0x33ccff,
        wireframe: true,
        transparent: true,
        opacity: 0.45,
        depthWrite: false
      });
      allocatedMaterials.push(mat);

      const scaleToBB = 16.0 / cellsPerBlock;
      for (const b of summary.boxes) {
        const sx = (b.maxVx - b.minVx + 1) * scaleToBB;
        const sy = (b.maxVy - b.minVy + 1) * scaleToBB;
        const sz = (b.maxVz - b.minVz + 1) * scaleToBB;
        const geom = new env.THREE.BoxGeometry(sx, sy, sz);
        allocatedGeometries.push(geom);
        const mesh = new env.THREE.Mesh(geom, mat);
        const cx = ((b.minVx + b.maxVx + 1) * 0.5) * scaleToBB;
        const cy = ((b.minVy + b.maxVy + 1) * 0.5) * scaleToBB;
        const cz = ((b.minVz + b.maxVz + 1) * 0.5) * scaleToBB;
        mesh.position.set(-cx, cy, cz);
        grp.add(mesh);
      }
      overlayGroup = grp;
      env.Canvas.scene.add(grp);
      return summary;
    }

    function on(eventName, handler) {
      if (env.Blockbench && typeof env.Blockbench.on === 'function') {
        env.Blockbench.on(eventName, handler);
        boundEvents.push([eventName, handler]);
      }
    }

    function registerListeners() {
      const refresh = () => { if (enabled) rebuildOverlay(); };
      const onProjectSwitch = () => { disposeOverlay(); if (enabled) rebuildOverlay(); };
      on('update_selection', refresh);
      on('finish_edit', refresh);
      on('set_timeline_time', refresh);
      on('select_project', onProjectSwitch);
      on('close_project', disposeOverlay);
    }

    function unload() {
      enabled = false;
      disposeOverlay();
      if (env.Blockbench && typeof env.Blockbench.removeListener === 'function') {
        for (const [ev, fn] of boundEvents) {
          env.Blockbench.removeListener(ev, fn);
        }
      }
      boundEvents.length = 0;
      if (toggleAction && typeof toggleAction.delete === 'function') {
        toggleAction.delete();
      }
      toggleAction = null;
    }

    function attachAction() {
      if (env.Action && typeof env.Action === 'function') {
        toggleAction = new env.Action('cubic_voxel_preview_toggle', {
          name: 'Toggle Cubic Voxel Preview',
          description: 'Preview Cubic Lib voxel collision grid without modifying project undo history',
          icon: 'view_in_ar',
          click() {
            enabled = !enabled;
            if (enabled) rebuildOverlay(); else disposeOverlay();
          }
        });
        if (env.MenuBar && typeof env.MenuBar.addAction === 'function') {
          env.MenuBar.addAction(toggleAction, 'view');
        }
      }
    }

    return {
      setEnabled(v) { enabled = !!v; return enabled ? rebuildOverlay() : (disposeOverlay(), null); },
      isEnabled() { return enabled; },
      setResolution(n) { cellsPerBlock = n; if (enabled) return rebuildOverlay(); return null; },
      setFillMode(m) { fillMode = m; if (enabled) return rebuildOverlay(); return null; },
      setPlacement(p) { placementKey = p; if (enabled) return rebuildOverlay(); return null; },
      rebuildOverlay,
      disposeOverlay,
      registerListeners,
      attachAction,
      unload,
      activeGeometryCount() { return allocatedGeometries.length; },
      activeMaterialCount() { return allocatedMaterials.length; },
      boundEventCount() { return boundEvents.length; }
    };
  }

  function registerBlockbenchPlugin(env) {
    if (!env || !env.Plugin || typeof env.Plugin.register !== 'function') return null;
    let controller = null;
    env.Plugin.register('cubic_voxel_preview', {
      title: 'Cubic Voxel Preview',
      author: 'KURONAMI333',
      description: 'Live voxel collision grid & 3D greedy box preview matching Cubic Lib v1.2.0',
      icon: 'view_in_ar',
      version: '1.2.0',
      variant: 'both',
      onload() {
        controller = createPreviewController(env);
        controller.registerListeners();
        controller.attachAction();
      },
      onunload() {
        if (controller) {
          controller.unload();
          controller = null;
        }
      }
    });
    return {
      getController() { return controller; }
    };
  }

  return {
    VERSION: '1.2.0',
    FILL_MODE,
    PLACEMENTS,
    buildRigFromGeoJson,
    buildRigFromBlockbenchScene,
    parseAnimationsJson,
    evaluateAnimation,
    rasterizeRig,
    buildColliderSummary,
    createPreviewController,
    registerBlockbenchPlugin
  };
});
