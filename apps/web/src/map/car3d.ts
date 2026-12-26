/**
 * 3D car puck for driving — Orbit's own model, shown as a sprite.
 *
 * Technique: the model is rendered with three.js into a small transparent
 * offscreen canvas through an orthographic camera tilted like the map, and the
 * image is shown in a MapLibre marker that stands up toward the viewer. It is
 * re-rendered only when the map pitch crosses a 5° step, so driving costs no
 * per-frame 3D work at all (docs/battery.md). The arrow remains the walking
 * puck and the fallback.
 *
 * Look: a sleek, low sedan in glossy pearl white (clear-coat paint) seen from
 * behind and above: a fastback roofline with deep blue-grey glass (a soft sky
 * gradient and reflection streak, painted C-pillars and roof panel between
 * the panes) falling to a short boot lid with a small spoiler lip, pronounced
 * rear haunches, dark tyres with a lighter rim edge standing a little proud of
 * the arch flares, a dark sill and diffuser, two wrap-round tail-lamp clusters
 * joined by a thin glowing LED bar, a thin dark rim round the silhouette and a
 * contact shadow with darker patches under the tyres. The body is lofted from
 * smooth cross-sections, so the paint shades without facets; a small studio
 * environment (soft boxes over a grey-to-dark dome) gives it soft reflections,
 * and baked shading keeps the up-facing panels bright while the flanks and
 * lower body fall off into grey, so it reads on both the day and night maps.
 * It is a generic sedan: no badges, text or any real model's styling. Built in
 * code — no model file to host or license.
 */
import {
  AdditiveBlending,
  BackSide,
  BoxGeometry,
  BufferAttribute,
  BufferGeometry,
  CanvasTexture,
  Color,
  CylinderGeometry,
  DirectionalLight,
  DoubleSide,
  Float32BufferAttribute,
  Group,
  HemisphereLight,
  type Material,
  Mesh,
  MeshBasicMaterial,
  MeshPhysicalMaterial,
  MeshStandardMaterial,
  NeutralToneMapping,
  OrthographicCamera,
  PlaneGeometry,
  PMREMGenerator,
  SphereGeometry,
  SRGBColorSpace,
  Scene,
  Vector3,
  WebGLRenderer,
} from 'three';

/** CSS size of the sprite square. The car is ~50 px long seen from above. */
export const CAR_SPRITE_CSS_PX = 64;
const PIXEL_RATIO = Math.min(3, Math.max(2, globalThis.devicePixelRatio || 1));
/** Half extent of the orthographic view in model units at pitch 0 (car length ≈ 2.0). */
const VIEW_HALF_FLAT = 1.2;
/** …and at pitch 60, where the tilted car is short and the view can come closer. */
const VIEW_HALF_TILTED = 1.02;

// Car frame: +y is forward, +x right, +z up; the rear bumper is at y = −1.
const Y_REAR = -1;
const Y_FRONT = 1;

type Knots = ReadonlyArray<readonly [number, number]>;

/** Smooth interpolation (cardinal spline, flat ends) through (t, value) knots. */
function spline(knots: Knots): (t: number) => number {
  const n = knots.length;
  const m = knots.map((_, i) => {
    if (i === 0 || i === n - 1) return 0;
    const a = knots[i - 1]!;
    const b = knots[i + 1]!;
    return (b[1] - a[1]) / (b[0] - a[0]);
  });
  return (t) => {
    if (t <= knots[0]![0]) return knots[0]![1];
    if (t >= knots[n - 1]![0]) return knots[n - 1]![1];
    let i = 0;
    while (knots[i + 1]![0] < t) i++;
    const [t0, v0] = knots[i]!;
    const [t1, v1] = knots[i + 1]!;
    const h = t1 - t0;
    const s = (t - t0) / h;
    const s2 = s * s;
    const s3 = s2 * s;
    return (
      (2 * s3 - 3 * s2 + 1) * v0 +
      (s3 - 2 * s2 + s) * h * m[i]! +
      (-2 * s3 + 3 * s2) * v1 +
      (s3 - s2) * h * m[i + 1]!
    );
  };
}

/** Rounded corner in plan or elevation: 0 at the very end → 1 once `r` away. */
function rounded(d: number, r: number): number {
  if (d >= r) return 1;
  const k = (r - Math.max(0, d)) / r;
  return Math.sqrt(Math.max(0, 1 - k * k));
}

/** Superellipse coordinate: sign(c)·|c|^(2/n). */
const sp = (c: number, e: number) => Math.sign(c) * Math.abs(c) ** e;

/** Plan outline: half width at y (rounded corners at both ends, haunches, tapered nose). */
const bodyHalfWidth = (() => {
  const mid = spline([
    [-1, 0.47],
    [-0.8, 0.488],
    [-0.5, 0.476],
    [-0.1, 0.462],
    [0.4, 0.468],
    [0.75, 0.44],
    [1, 0.4],
  ]);
  return (y: number) => {
    const w = mid(y);
    const rear = rounded(y - Y_REAR, 0.2);
    const front = rounded(Y_FRONT - y, 0.36);
    const rr = 0.2;
    const rf = 0.36;
    const rearW = y - Y_REAR < rr ? (w - rr + rr * rear) / w : 1;
    const frontW = Y_FRONT - y < rf ? (w - rf + rf * front) / w : 1;
    return w * rearW * frontW;
  };
})();

/** Top of the body shell (deck, shoulder, bonnet) before the ends round off. */
const bodyTop = spline([
  [-1, 0.385],
  [-0.9, 0.402],
  [-0.6, 0.402],
  [-0.2, 0.412],
  [0.2, 0.416],
  [0.5, 0.418],
  [0.8, 0.395],
  [1, 0.362],
]);
const Z_BOTTOM = 0.115;

type Section = (y: number) => { half: number; z0: number; z1: number } | null;

interface LoftOptions {
  /** Station positions along y, first to last. */
  stations: number[];
  section: Section;
  /** Superellipse exponent of the cross-section. */
  n: number;
  /** Angular samples around the section. */
  steps: number;
  /** Full ring (closed body) or just the upper half (glasshouse). */
  closed: boolean;
  /** x scale of the upper part (tumblehome): 1 − k·max(0, v)^1.5 at height fraction v. */
  tumble?: number;
  /** Raise the top toward the centre line by this much (a gently crowned panel). */
  crown?: number;
  /** Optional patch: only stations in [y0, y1] and angles thetaFrom…thetaTo, pushed out by `offset`. */
  patch?: { y0: number; y1: number; thetaFrom: number; thetaTo: number; offset: number };
}

/** Loft a smooth surface through superellipse cross-sections along y. */
function loft(o: LoftOptions): BufferGeometry {
  const pos: number[] = [];
  const idx: number[] = [];
  const rows: number[][] = [];
  const t1 = o.closed ? Math.PI * 2 : Math.PI;
  const stations = o.patch ? o.stations.filter((y) => y >= o.patch!.y0 && y <= o.patch!.y1) : o.stations;
  const ringStart = o.patch ? o.patch.thetaFrom : 0;
  const ringEnd = o.patch ? o.patch.thetaTo : t1;
  const e = 2 / o.n;
  for (const y of stations) {
    const s = o.section(y)!;
    const zc = (s.z0 + s.z1) / 2;
    const h = (s.z1 - s.z0) / 2;
    const row: number[] = [];
    const count = o.closed && !o.patch ? o.steps : o.steps + 1;
    for (let i = 0; i < count; i++) {
      const th = ringStart + ((ringEnd - ringStart) * i) / (o.closed && !o.patch ? o.steps : o.steps);
      const u = Math.cos(th);
      const v = Math.sin(th);
      const vz = sp(v, e);
      let x = s.half * sp(u, e);
      if (o.tumble) x *= 1 - o.tumble * Math.max(0, vz) ** 1.5;
      if (o.closed) x *= 1 - 0.2 * Math.min(0, vz) ** 2; // inset below the waist
      const crown = o.crown && vz > 0 ? o.crown * vz * (1 - (x / s.half) ** 2) : 0;
      row.push(pos.length / 3);
      pos.push(x, y, (o.closed ? zc + h * vz : s.z0 + 2 * h * Math.max(0, vz)) + crown);
    }
    rows.push(row);
  }
  const wrap = o.closed && !o.patch;
  for (let r = 0; r + 1 < rows.length; r++) {
    const a = rows[r]!;
    const b = rows[r + 1]!;
    const n = wrap ? a.length : a.length - 1;
    for (let i = 0; i < n; i++) {
      const j = (i + 1) % a.length;
      // counter-clockwise seen from outside (+y runs rear→front)
      idx.push(a[i]!, b[i]!, a[j]!, a[j]!, b[i]!, b[j]!);
    }
  }
  const g = new BufferGeometry();
  g.setAttribute('position', new Float32BufferAttribute(pos, 3));
  g.setIndex(idx);
  g.computeVertexNormals();
  if (o.patch && o.patch.offset) {
    const p = g.attributes.position as BufferAttribute;
    const nrm = g.attributes.normal as BufferAttribute;
    for (let i = 0; i < p.count; i++) {
      p.setXYZ(i, p.getX(i) + nrm.getX(i) * o.patch.offset, p.getY(i) + nrm.getY(i) * o.patch.offset, p.getZ(i) + nrm.getZ(i) * o.patch.offset);
    }
  }
  return g;
}

/**
 * Bake soft form shading into the paint: surfaces that face up stay full
 * white, flanks and the lower body fall off into light grey (a studio-style
 * gradient), so the shape reads even where the reflections are flat.
 */
function bakeShading(g: BufferGeometry, side: number, low: number): BufferGeometry {
  const p = g.attributes.position as BufferAttribute;
  const n = g.attributes.normal as BufferAttribute;
  const col: number[] = [];
  const smooth = (a: number, b: number, v: number) => {
    const t = Math.min(1, Math.max(0, (v - a) / (b - a)));
    return t * t * (3 - 2 * t);
  };
  for (let i = 0; i < p.count; i++) {
    const flank = smooth(0.2, 0.95, Math.abs(n.getX(i)));
    const down = 1 - smooth(-0.2, 0.9, n.getZ(i));
    const l = 1 - side * flank - 0.2 * down - low * (1 - smooth(0.12, 0.3, p.getZ(i)));
    col.push(l, l, l * 1.01);
  }
  g.setAttribute('color', new Float32BufferAttribute(col, 3));
  return g;
}

/**
 * Deep blue-grey tinted glass with a soft sky reflection: lighter toward the
 * top of each pane, darker at its base, plus a faint diagonal streak, so the
 * rear window reads as glass rather than a black hole.
 */
function tintGlass(g: BufferGeometry): BufferGeometry {
  const p = g.attributes.position as BufferAttribute;
  let z0 = Infinity;
  let z1 = -Infinity;
  for (let i = 0; i < p.count; i++) {
    z0 = Math.min(z0, p.getZ(i));
    z1 = Math.max(z1, p.getZ(i));
  }
  const dark = [0.03, 0.05, 0.085];
  const light = [0.16, 0.22, 0.32];
  const col: number[] = [];
  for (let i = 0; i < p.count; i++) {
    const t = Math.min(1, Math.max(0, (p.getZ(i) - z0) / Math.max(1e-6, z1 - z0))) ** 1.4;
    const d = p.getX(i) + 0.1 - 0.35 * (t - 0.5);
    const streak = 0.09 * Math.exp(-(d * d) / 0.004);
    for (let k = 0; k < 3; k++) col.push(dark[k]! + (light[k]! - dark[k]!) * t + streak);
  }
  g.setAttribute('color', new Float32BufferAttribute(col, 3));
  return g;
}

/**
 * A thin dark rim round the silhouette (an inverted shell pushed out along
 * the normals), so the white car keeps a crisp edge on a white road.
 */
function outlineShell(g: BufferGeometry, width: number, material: Material): Mesh {
  const o = g.clone();
  const p = o.attributes.position as BufferAttribute;
  const n = o.attributes.normal as BufferAttribute;
  for (let i = 0; i < p.count; i++) {
    p.setXYZ(i, p.getX(i) + n.getX(i) * width, p.getY(i) + n.getY(i) * width, p.getZ(i) + n.getZ(i) * width);
  }
  o.deleteAttribute('color');
  return new Mesh(o, material);
}

/** Cosine-spaced stations: dense at the ends where the surface curves most. */
function stationsBetween(a: number, b: number, count: number): number[] {
  return Array.from({ length: count }, (_, i) => a + (b - a) * (0.5 - 0.5 * Math.cos((Math.PI * i) / (count - 1))));
}

/** Flat end plate closing the body ring at y, facing outward. */
function endCap(g: BufferGeometry, atRear: boolean): BufferGeometry {
  // The last/first ring of the loft: find vertices at that y.
  const p = g.attributes.position as BufferAttribute;
  const y = atRear ? Y_REAR : Y_FRONT;
  const ring: number[] = [];
  for (let i = 0; i < p.count; i++) if (Math.abs(p.getY(i) - y) < 1e-6) ring.push(i);
  const pts: number[] = [];
  let cx = 0;
  let cz = 0;
  for (const i of ring) {
    cx += p.getX(i);
    cz += p.getZ(i);
  }
  cx /= ring.length;
  cz /= ring.length;
  pts.push(cx, y, cz);
  for (const i of ring) pts.push(p.getX(i), y, p.getZ(i));
  const idx: number[] = [];
  for (let i = 0; i < ring.length; i++) {
    const a = 1 + i;
    const b = 1 + ((i + 1) % ring.length);
    if (atRear) idx.push(0, b, a);
    else idx.push(0, a, b);
  }
  const cap = new BufferGeometry();
  cap.setAttribute('position', new Float32BufferAttribute(pts, 3));
  cap.setIndex(idx);
  cap.computeVertexNormals();
  return cap;
}

/** The body shell: one smooth closed loft with rounded nose and tail. */
function bodyGeometry(): BufferGeometry {
  return loft({
    stations: stationsBetween(Y_REAR, Y_FRONT, 72),
    n: 3.8,
    steps: 48,
    closed: true,
    tumble: 0.1,
    crown: 0.045,
    section: (y) => {
      const dr = y - Y_REAR;
      const df = Y_FRONT - y;
      const topDrop = (1 - rounded(dr, 0.075)) * 0.075 + (1 - rounded(df, 0.1)) * 0.1;
      const botLift = (1 - rounded(dr, 0.05)) * 0.05 + (1 - rounded(df, 0.06)) * 0.06 + Math.max(0, -0.82 - y) * 0.12;
      return { half: bodyHalfWidth(y), z0: Z_BOTTOM + botLift, z1: bodyTop(y) - topDrop };
    },
  });
}

/** Glasshouse roof line (fastback): height of the cabin top at y. */
const roofLine = spline([
  [-0.76, 0.396],
  [-0.66, 0.445],
  [-0.5, 0.545],
  [-0.3, 0.612],
  [-0.08, 0.648],
  [0.1, 0.638],
  [0.26, 0.585],
  [0.38, 0.49],
  [0.44, 0.42],
]);
const cabinHalf = spline([
  [-0.76, 0.2],
  [-0.62, 0.3],
  [-0.4, 0.37],
  [-0.1, 0.395],
  [0.2, 0.39],
  [0.38, 0.4],
  [0.44, 0.4],
]);
const CABIN_Y0 = -0.76;
const CABIN_Y1 = 0.44;

const cabinSection: Section = (y) => {
  const base = bodyTop(y) - 0.03;
  const top = Math.max(base + 0.012, roofLine(y));
  const ends = Math.min(rounded(y - CABIN_Y0, 0.22), rounded(CABIN_Y1 - y, 0.1));
  return { half: cabinHalf(y) * (0.45 + 0.55 * ends), z0: base, z1: base + (top - base) * (0.25 + 0.75 * ends) };
};

function cabinGeometry(): BufferGeometry {
  return loft({ stations: stationsBetween(CABIN_Y0, CABIN_Y1, 56), n: 2.5, steps: 32, closed: false, tumble: 0.1, section: cabinSection });
}

/** Dark glass: rear window, windscreen and a belt of side window as thin patches over the cabin. */
function glassGeometries(): BufferGeometry[] {
  const stations = stationsBetween(CABIN_Y0, CABIN_Y1, 56);
  const mk = (y0: number, y1: number, from: number, to: number) =>
    loft({
      stations,
      n: 2.5,
      steps: 20,
      closed: false,
      tumble: 0.1,
      section: cabinSection,
      patch: { y0, y1, thetaFrom: from, thetaTo: to, offset: 0.006 },
    });
  const top = (a: number) => [Math.PI / 2 - a, Math.PI / 2 + a] as const;
  // The rear window and the side glass stop short of each other, leaving a
  // painted C-pillar between them, and a painted roof panel separates the rear
  // window from the windscreen.
  const rear = top(0.78);
  const front = top(0.98);
  return [
    mk(-0.69, -0.2, rear[0], rear[1]),
    mk(0.12, 0.4, front[0], front[1]),
    // side glass, both sides
    mk(-0.42, 0.3, 0.26, 0.6),
    mk(-0.42, 0.3, Math.PI - 0.6, Math.PI - 0.26),
  ].map(tintGlass);
}

/**
 * A thin ribbon hugging the body's plan outline round the tail (or nose): from
 * x = −reach to +reach, at heights z0…z1, standing just proud of the paint.
 */
function ribbon(rear: boolean, reach: number, z0: number, z1: number, lift = 0.006): BufferGeometry {
  const pos: number[] = [];
  const idx: number[] = [];
  const steps = 40;
  const sign = rear ? -1 : 1;
  // Walk the outline by y along both sides, joined across the flat end.
  const pts: Array<[number, number]> = [];
  const yEnd = rear ? Y_REAR : Y_FRONT;
  const flat = bodyHalfWidth(yEnd);
  for (let i = 0; i <= steps; i++) {
    const x = -reach + (2 * reach * i) / steps;
    const ax = Math.abs(x);
    let y = yEnd;
    if (ax > flat) {
      // beyond the flat end: follow the corner arc inward in y
      let lo = 0;
      let hi = 0.5;
      for (let k = 0; k < 24; k++) {
        const mid = (lo + hi) / 2;
        const yy = yEnd - sign * mid;
        if (bodyHalfWidth(yy) < ax) lo = mid;
        else hi = mid;
      }
      y = yEnd - sign * lo;
    }
    pts.push([x, y + sign * lift]);
  }
  for (const [x, y] of pts) {
    pos.push(x, y, z0, x, y, z1);
  }
  for (let i = 0; i < steps; i++) {
    const a = i * 2;
    if (rear) idx.push(a, a + 2, a + 1, a + 1, a + 2, a + 3);
    else idx.push(a, a + 1, a + 2, a + 1, a + 3, a + 2);
  }
  const g = new BufferGeometry();
  g.setAttribute('position', new Float32BufferAttribute(pos, 3));
  g.setIndex(idx);
  g.computeVertexNormals();
  return g;
}

/** Soft rectangular glow texture (white, fading out in all directions). */
function glowTexture(w: number, h: number, rx: number, ry: number): CanvasTexture {
  const c = document.createElement('canvas');
  c.width = w;
  c.height = h;
  const ctx = c.getContext('2d')!;
  ctx.clearRect(0, 0, w, h);
  ctx.filter = `blur(${Math.round(h / 5)}px)`;
  ctx.fillStyle = '#fff';
  ctx.beginPath();
  ctx.roundRect(w / 2 - rx, h / 2 - ry, rx * 2, ry * 2, ry);
  ctx.fill();
  const t = new CanvasTexture(c);
  t.colorSpace = SRGBColorSpace;
  return t;
}

/**
 * Contact shadow: a soft elliptical pool under the body, darker under the
 * wheels. A radial gradient scaled to an ellipse gives a smoothly feathered
 * edge with no hard rim, so — baked into the sprite and lying on the road
 * point — the car reads as sitting on the ground at every map rotation and
 * tilt, not floating or standing on a wall (owner device feedback).
 */
function shadowTexture(): CanvasTexture {
  const w = 128;
  const h = 256;
  const c = document.createElement('canvas');
  c.width = w;
  c.height = h;
  const ctx = c.getContext('2d')!;
  ctx.clearRect(0, 0, w, h);
  // A soft pool a little wider and longer than the car's footprint: a radial
  // gradient (opaque core → transparent) scaled into an ellipse along the car.
  ctx.save();
  ctx.translate(w / 2, h / 2);
  ctx.scale(50, 100);
  const pool = ctx.createRadialGradient(0, 0, 0, 0, 0, 1);
  pool.addColorStop(0, 'rgba(0,0,0,0.52)');
  pool.addColorStop(0.45, 'rgba(0,0,0,0.42)');
  pool.addColorStop(0.72, 'rgba(0,0,0,0.2)');
  pool.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = pool;
  ctx.beginPath();
  ctx.arc(0, 0, 1, 0, Math.PI * 2);
  ctx.fill();
  ctx.restore();
  // Thin, dark contact patches under the four tyres.
  ctx.save();
  ctx.filter = 'blur(3px)';
  ctx.fillStyle = 'rgba(0,0,0,0.5)';
  for (const x of [23, 105]) {
    for (const y of [62, 191]) {
      ctx.beginPath();
      ctx.ellipse(x, y, 6, 13, 0, 0, Math.PI * 2);
      ctx.fill();
    }
  }
  ctx.restore();
  const t = new CanvasTexture(c);
  t.colorSpace = SRGBColorSpace;
  return t;
}

/** A soft studio: a grey-to-dark dome with a big overhead soft box and light strips. */
function studio(): Scene {
  const s = new Scene();
  const dome = new SphereGeometry(20, 32, 20);
  const col: number[] = [];
  const p = dome.attributes.position!;
  const stops: Array<[number, number]> = [
    [-1, 0.06],
    [-0.15, 0.16],
    [0.0, 0.42],
    [0.35, 0.78],
    [1, 1.0],
  ];
  for (let i = 0; i < p.count; i++) {
    const e = p.getY(i) / 20; // the sphere's pole axis is y; the dome is turned to world up below
    let k = 0;
    while (k < stops.length - 2 && e > stops[k + 1]![0]) k++;
    const [a, va] = stops[k]!;
    const [b, vb] = stops[k + 1]!;
    const v = va + (vb - va) * Math.min(1, Math.max(0, (e - a) / (b - a)));
    col.push(v * 0.97, v * 0.99, v * 1.03);
  }
  dome.setAttribute('color', new Float32BufferAttribute(col, 3));
  const domeMesh = new Mesh(dome, new MeshBasicMaterial({ vertexColors: true, side: BackSide }));
  domeMesh.rotation.x = Math.PI / 2;
  s.add(domeMesh);
  const panel = (w: number, h: number, intensity: number, at: [number, number, number]) => {
    const m = new Mesh(new PlaneGeometry(w, h), new MeshBasicMaterial({ color: new Color(intensity, intensity, intensity * 1.02), side: DoubleSide }));
    m.position.set(...at);
    m.lookAt(0, 0, 0);
    s.add(m);
  };
  panel(14, 9, 4.2, [0, 1.5, 12]); // overhead soft box, slightly ahead of the car
  panel(2.4, 12, 3.2, [-10, 2, 4]); // left strip
  panel(2.4, 12, 3.2, [10, 2, 4]); // right strip
  panel(10, 3, 2.6, [0, 14, 5]); // low box ahead: the long highlight on the roof and boot
  panel(12, 2.5, 1.2, [0, -13, 3]); // dim box behind: soft edge light on the tail
  return s;
}

function buildCar(): Group {
  const car = new Group();
  const paint = new MeshPhysicalMaterial({
    color: 0xd4d9e3,
    metalness: 0.05,
    roughness: 0.28,
    clearcoat: 1,
    clearcoatRoughness: 0.05,
    sheen: 0.25,
    sheenRoughness: 0.5,
    sheenColor: new Color(0xdfe8ff),
    envMapIntensity: 1.25,
    vertexColors: true,
  });
  const glass = new MeshPhysicalMaterial({
    color: 0xffffff,
    vertexColors: true,
    metalness: 0.1,
    roughness: 0.12,
    clearcoat: 1,
    clearcoatRoughness: 0.04,
    envMapIntensity: 0.35,
  });
  const tyre = new MeshStandardMaterial({ color: 0x101319, roughness: 0.8, metalness: 0 });
  const tyreEdge = new MeshStandardMaterial({ color: 0xa3abb9, roughness: 0.4, metalness: 0.3 });
  const sill = new MeshStandardMaterial({ color: 0x3a4250, roughness: 0.4, metalness: 0.2 });
  const trim = new MeshStandardMaterial({ color: 0x151a24, roughness: 0.55, metalness: 0.1 });

  // Bright, up-facing roof, boot and bonnet; flanks and the lower body fall
  // off into a darker grey so the silhouette holds on a white road as well as
  // on the night map.
  const body = bodyGeometry();
  bakeShading(body, 0.5, 0.42);
  car.add(new Mesh(body, paint));
  car.add(new Mesh(bakeShading(endCap(body, true), 0.5, 0.42), paint));
  car.add(new Mesh(bakeShading(endCap(body, false), 0.5, 0.42), paint));
  const cabin = bakeShading(cabinGeometry(), 0.4, 0);
  car.add(new Mesh(cabin, paint));
  const rim = new MeshBasicMaterial({ color: 0x4a5262, side: BackSide });
  car.add(outlineShell(body, 0.012, rim));
  car.add(outlineShell(cabin, 0.01, rim));
  for (const g of glassGeometries()) car.add(new Mesh(g, glass));

  // Spoiler lip: a small upturned ledge along the back edge of the boot lid.
  const lip = new Mesh(new BoxGeometry(0.58, 0.05, 0.022), paint.clone());
  (lip.material as MeshPhysicalMaterial).vertexColors = false;
  (lip.material as MeshPhysicalMaterial).color.set(0xe2e6ee);
  lip.position.set(0, -0.915, bodyTop(-0.915) + 0.004);
  lip.rotation.x = -0.12;
  car.add(lip);

  // Tyres standing a little proud of the body, each with a lighter rim edge
  // on its outer shoulder and a painted arch flare over its inner half, so
  // they read from the chase camera.
  const wheel = new CylinderGeometry(0.17, 0.17, 0.12, 28);
  wheel.rotateZ(Math.PI / 2);
  const edge = new CylinderGeometry(0.173, 0.173, 0.018, 28);
  edge.rotateZ(Math.PI / 2);
  const arch = new CylinderGeometry(0.196, 0.196, 0.075, 28, 1, true, -1.05, 2.1);
  arch.rotateZ(Math.PI / 2);
  for (const side of [-1, 1]) {
    for (const [y, x] of [
      [-0.62, 0.462],
      [0.64, 0.438],
    ] as const) {
      const w = new Mesh(wheel, tyre);
      w.position.set(side * x, y, 0.17);
      car.add(w);
      const e = new Mesh(edge, tyreEdge);
      e.position.set(side * (x + 0.052), y, 0.17);
      car.add(e);
      const ag = arch.clone();
      ag.translate(side * (x - 0.025), y, 0.17);
      car.add(new Mesh(bakeShading(ag, 0.75, 0.42), paint));
    }
    // dark sill along the lower body between the wheels
    const s = new Mesh(new BoxGeometry(0.03, 0.88, 0.05), sill);
    s.position.set(side * 0.47, 0.01, 0.15);
    car.add(s);
  }
  // Rear: dark diffuser band under the bumper, lamp clusters and the LED bar.
  const diffuser = new Mesh(ribbon(true, 0.27, 0.135, 0.18, 0.004), trim);
  car.add(diffuser);
  // Two distinct lamp clusters wrapping round the rear corners (smoked
  // surround, red lens, bright core), joined by a thin glowing LED bar.
  const zLamp = 0.285;
  const outer = (reach: number, z0: number, z1: number, lift: number, side: number, from: number, to = 1) => {
    const g = ribbon(true, reach, z0, z1, lift);
    const p = g.attributes.position as BufferAttribute;
    const ix = g.index!;
    const keep: number[] = [];
    for (let i = 0; i < ix.count; i += 3) {
      const cx = (p.getX(ix.getX(i)) + p.getX(ix.getX(i + 1)) + p.getX(ix.getX(i + 2))) / 3;
      if (side * cx > from && side * cx < to) keep.push(ix.getX(i), ix.getX(i + 1), ix.getX(i + 2));
    }
    g.setIndex(keep);
    return g;
  };
  const smoke = new MeshBasicMaterial({ color: 0x1a0a0e });
  const lens = new MeshBasicMaterial({ color: 0xc3101f });
  const core = new MeshBasicMaterial({ color: 0xff7a82 });
  const bar = new MeshBasicMaterial({ color: 0xff3b4a });
  for (const side of [-1, 1]) {
    car.add(new Mesh(outer(0.45, zLamp - 0.022, zLamp + 0.08, 0.004, side, 0.215), smoke));
    car.add(new Mesh(outer(0.44, zLamp - 0.008, zLamp + 0.066, 0.006, side, 0.235), lens));
    car.add(new Mesh(outer(0.42, zLamp + 0.018, zLamp + 0.042, 0.008, side, 0.27, 0.41), core));
  }
  car.add(new Mesh(ribbon(true, 0.24, zLamp + 0.02, zLamp + 0.042, 0.007), bar));

  // Soft glow of the tail-lights: additive plates, one standing behind the tail and one on the road.
  const glowMat = (map: CanvasTexture, k: number) =>
    new MeshBasicMaterial({ map, color: new Color(1.0 * k, 0.1 * k, 0.14 * k), transparent: true, blending: AdditiveBlending, depthWrite: false, toneMapped: false });
  const halo = new Mesh(new PlaneGeometry(1.08, 0.3), glowMat(glowTexture(256, 64, 100, 8), 0.9));
  halo.rotation.x = Math.PI / 2;
  halo.position.set(0, Y_REAR - 0.02, zLamp + 0.04);
  halo.renderOrder = 5;
  car.add(halo);
  const road = new Mesh(new PlaneGeometry(1.0, 0.34), glowMat(glowTexture(256, 96, 96, 6), 0.3));
  road.position.set(0, Y_REAR - 0.12, 0.004);
  road.renderOrder = 4;
  car.add(road);

  // Front: a dark lower intake and a slim central grille slot across the nose,
  // with two headlight clusters (dark housing, cool bright lens and a brighter
  // core) wrapping the front corners, plus the door mirrors. The tail-lamps mark
  // the rear at a glance; these give the nose the same read, so a car seen
  // head-on (map orbited round to the front) reads unmistakably as the front of
  // a vehicle rather than a blank white wedge.
  const front = (reach: number, z0: number, z1: number, lift: number, side: number, from: number, to = 1) => {
    const g = ribbon(false, reach, z0, z1, lift);
    const p = g.attributes.position as BufferAttribute;
    const ix = g.index!;
    const keep: number[] = [];
    for (let i = 0; i < ix.count; i += 3) {
      const cx = (p.getX(ix.getX(i)) + p.getX(ix.getX(i + 1)) + p.getX(ix.getX(i + 2))) / 3;
      if (side * cx > from && side * cx < to) keep.push(ix.getX(i), ix.getX(i + 1), ix.getX(i + 2));
    }
    g.setIndex(keep);
    return g;
  };
  const headHousing = new MeshBasicMaterial({ color: 0x12161d });
  const headLens = new MeshBasicMaterial({ color: 0xe6f1ff });
  const headCore = new MeshBasicMaterial({ color: 0xbcd6f4 });
  // Dark lower bumper intake and a slim central grille slot above it.
  car.add(new Mesh(ribbon(false, 0.3, 0.125, 0.175, 0.004), trim));
  car.add(new Mesh(ribbon(false, 0.17, 0.195, 0.25, 0.006), trim));
  const zHead = 0.265;
  for (const side of [-1, 1]) {
    car.add(new Mesh(front(0.42, zHead - 0.022, zHead + 0.05, 0.004, side, 0.2), headHousing));
    car.add(new Mesh(front(0.41, zHead - 0.008, zHead + 0.036, 0.006, side, 0.22), headLens));
    car.add(new Mesh(front(0.4, zHead + 0.004, zHead + 0.028, 0.008, side, 0.25, 0.4), headCore));
    const mirror = new Mesh(new SphereGeometry(0.036, 12, 8), trim);
    mirror.scale.set(1.2, 1.7, 0.8);
    mirror.position.set(side * 0.445, 0.28, 0.45);
    car.add(mirror);
  }

  // Soft contact shadow, part of the sprite so the car sits on any map.
  const shadow = new Mesh(
    new PlaneGeometry(1.4, 2.5),
    new MeshBasicMaterial({ map: shadowTexture(), transparent: true, depthWrite: false }),
  );
  shadow.position.z = 0.003;
  shadow.renderOrder = 1;
  car.add(shadow);
  return car;
}

export class CarSprite {
  private renderer: WebGLRenderer;
  private scene = new Scene();
  private camera = new OrthographicCamera(-VIEW_HALF_FLAT, VIEW_HALF_FLAT, VIEW_HALF_FLAT, -VIEW_HALF_FLAT, 0.1, 20);
  private car = buildCar();

  constructor() {
    const canvas = document.createElement('canvas');
    this.renderer = new WebGLRenderer({ canvas, alpha: true, antialias: true, preserveDrawingBuffer: true, powerPreference: 'low-power' });
    this.renderer.setPixelRatio(PIXEL_RATIO);
    this.renderer.setSize(CAR_SPRITE_CSS_PX, CAR_SPRITE_CSS_PX, false);
    this.renderer.setClearColor(0x000000, 0);
    this.renderer.toneMapping = NeutralToneMapping;
    this.renderer.toneMappingExposure = 0.74;
    this.renderer.outputColorSpace = SRGBColorSpace;
    // Reflections for the clear-coat paint and glass (generated once, small).
    const pmrem = new PMREMGenerator(this.renderer);
    const env = pmrem.fromScene(studio(), 0.035).texture;
    this.scene.environment = env;
    this.scene.environmentIntensity = 0.5; // tyres and trim; paint and glass set their own below
    pmrem.dispose();
    this.car.traverse((o) => {
      if (o instanceof Mesh && o.material instanceof MeshPhysicalMaterial) o.material.envMap = env;
    });
    this.scene.add(this.car);
    this.scene.add(new HemisphereLight(0xffffff, 0x2a3446, 0.18));
    const key = new DirectionalLight(0xffffff, 1.0);
    key.position.set(-4, -2, 4.5);
    this.scene.add(key);
  }

  /**
   * Render the car as seen by a map camera with this pitch (0 = top-down),
   * looking along the car's direction of travel. Returns a PNG data URL.
   *
   * [yawDeg] turns the car about its vertical (z) axis before rendering, the
   * camera left as it is: it is the car's heading relative to the map camera.
   * yaw 0 is the rear 3/4 (the car pointing away from the viewer, exactly as
   * before); increasing yaw swings the nose clockwise on screen (to the right
   * at 90°, toward the viewer at 180°, to the left at 270°), so the map-puck
   * chase car can show the right facing at every map rotation (map/OrbitStyle
   * PUCK_CAR_CHASE_LAYER, nav/CarPuckLook). The follow-nav focal car always
   * points away, so it keeps calling render(pitch) with yaw 0 (ui/NavHud).
   */
  render(pitchDeg: number, yawDeg = 0): string {
    // Turn the car in the ground plane. A map bearing runs clockwise, but a
    // positive rotation about +z is counter-clockwise seen from above, so the
    // relative bearing is applied negated; yaw 0 leaves the rear 3/4 untouched.
    this.car.rotation.z = (-yawDeg * Math.PI) / 180;
    // Show the car a little more from behind than the map's own tilt, as
    // navigation apps do, so its rear and roof both read. When the car turns to
    // face the viewer (yaw toward 180°), drop the camera toward the horizon so
    // the windscreen, bonnet and nose are seen in elevation and read as a real
    // front — otherwise, at the shallow map pitches, a toward-camera car is seen
    // almost straight down and the sprite looks like a flat top-down plan
    // (owner: "still flat if we look at the car from the front"). The focal car
    // and the rear 3/4 (yaw 0) are untouched.
    const toward = (1 - Math.cos((yawDeg * Math.PI) / 180)) / 2; // 0 at the rear, 1 head-on
    const tilt = Math.min(72, Math.max(0, pitchDeg + 8 + 22 * toward));
    const elevation = ((90 - tilt) * Math.PI) / 180;
    const d = 8;
    this.camera.position.set(0, -d * Math.cos(elevation), d * Math.sin(elevation));
    this.camera.up.copy(tilt < 3 ? new Vector3(0, 1, 0) : new Vector3(0, 0, 1));
    this.camera.lookAt(0, 0, 0.2);
    // Come in a little as the camera tilts: the car is shorter on screen then.
    const half = VIEW_HALF_FLAT + (VIEW_HALF_TILTED - VIEW_HALF_FLAT) * Math.min(1, Math.max(0, pitchDeg / 60));
    this.camera.left = -half;
    this.camera.right = half;
    this.camera.top = half;
    this.camera.bottom = -half;
    this.camera.updateProjectionMatrix();
    this.renderer.render(this.scene, this.camera);
    return this.renderer.domElement.toDataURL('image/png');
  }

  dispose(): void {
    this.scene.environment?.dispose();
    this.scene.traverse((o) => {
      if (o instanceof Mesh) {
        o.geometry.dispose();
        (Array.isArray(o.material) ? o.material : [o.material]).forEach((m: Material) => m.dispose());
      }
    });
    this.renderer.dispose();
    this.renderer.forceContextLoss();
  }
}
