/**
 * 3D car puck for driving — Orbit's own low-poly model, shown as a sprite.
 *
 * Technique: the model is rendered with three.js into a small transparent
 * offscreen canvas through an orthographic camera tilted like the map, and the
 * image is shown in a MapLibre marker that stands up toward the viewer. It is
 * re-rendered only when the map pitch crosses a 5° step, so driving costs no
 * per-frame 3D work at all (docs/battery.md). The arrow remains the walking
 * puck and the fallback.
 *
 * Look: chunky, slightly toy-like proportions (wide and low), flat-shaded
 * facets, a saturated cobalt body, pale-blue glass, near-black tyres for
 * contrast on light maps, and emissive head/tail lights so the direction reads
 * at a glance. Geometry is built here from a few hundred triangles; there is no
 * model file to host or license.
 */
import {
  ACESFilmicToneMapping,
  AmbientLight,
  BoxGeometry,
  BufferGeometry,
  CanvasTexture,
  CylinderGeometry,
  DirectionalLight,
  Float32BufferAttribute,
  Group,
  HemisphereLight,
  type Material,
  Mesh,
  MeshBasicMaterial,
  MeshStandardMaterial,
  OrthographicCamera,
  PlaneGeometry,
  SRGBColorSpace,
  Scene,
  Vector3,
  WebGLRenderer,
} from 'three';

/** CSS size of the sprite square; the car spans roughly 70% of it. */
export const CAR_SPRITE_CSS_PX = 96;
const PIXEL_RATIO = Math.min(2, globalThis.devicePixelRatio || 1);
/** Half extent of the orthographic view in model units (car length = 1.87). */
const VIEW_HALF = 1.1;

type XY = [number, number];

/** Rectangle with chamfered corners (front and rear chamfers can differ), CCW. */
function chamferRect(halfW: number, yMin: number, yMax: number, cFront: number, cRear: number): XY[] {
  return [
    [-halfW + cRear, yMin],
    [halfW - cRear, yMin],
    [halfW, yMin + cRear],
    [halfW, yMax - cFront],
    [halfW - cFront, yMax],
    [-halfW + cFront, yMax],
    [-halfW, yMax - cFront],
    [-halfW, yMin + cRear],
  ];
}

/**
 * Solid between a bottom outline at z0 and a top outline at z1 (same vertex
 * count, convex, CCW). Non-indexed so every face gets its own flat normal.
 */
function frustum(bottom: XY[], top: XY[], z0: number, z1: number): { sides: BufferGeometry; cap: BufferGeometry } {
  const side: number[] = [];
  const n = bottom.length;
  for (let i = 0; i < n; i++) {
    const j = (i + 1) % n;
    const a = [bottom[i]![0], bottom[i]![1], z0];
    const b = [bottom[j]![0], bottom[j]![1], z0];
    const c = [top[j]![0], top[j]![1], z1];
    const d = [top[i]![0], top[i]![1], z1];
    side.push(...a, ...b, ...c, ...a, ...c, ...d);
  }
  const cap: number[] = [];
  for (let i = 1; i < n - 1; i++) {
    cap.push(top[0]![0], top[0]![1], z1, top[i]![0], top[i]![1], z1, top[i + 1]![0], top[i + 1]![1], z1);
  }
  const mk = (arr: number[]) => {
    const g = new BufferGeometry();
    g.setAttribute('position', new Float32BufferAttribute(arr, 3));
    g.computeVertexNormals();
    return g;
  };
  return { sides: mk(side), cap: mk(cap) };
}

const inset = (pts: XY[], d: number): XY[] => pts.map(([x, y]) => [x - Math.sign(x) * d, y - Math.sign(y) * d]);

function buildCar(): Group {
  const car = new Group();
  const body = new MeshStandardMaterial({ color: 0x1d5be0, metalness: 0.15, roughness: 0.45, flatShading: true });
  const roof = new MeshStandardMaterial({ color: 0x3b7bf6, metalness: 0.1, roughness: 0.4, flatShading: true });
  const glass = new MeshStandardMaterial({
    color: 0xb9d6ff,
    emissive: 0x23457c,
    metalness: 0.2,
    roughness: 0.2,
    flatShading: true,
  });
  const tyre = new MeshStandardMaterial({ color: 0x0a0d14, roughness: 0.85, flatShading: true });
  const trim = new MeshStandardMaterial({ color: 0x111827, roughness: 0.7, flatShading: true });

  // Chassis: chamfered slab with a slight bevel to the top deck.
  const deck = chamferRect(0.5, -0.935, 0.935, 0.16, 0.11);
  const lower = frustum(deck, inset(deck, 0.035), 0.1, 0.28);
  car.add(new Mesh(lower.sides, body), new Mesh(lower.cap, body));
  // Dark skirt under the body for a crisp silhouette.
  const skirt = frustum(inset(deck, 0.04), deck, 0.06, 0.1);
  car.add(new Mesh(skirt.sides, trim));

  // Cabin: tapered glasshouse with a roof cap.
  const cabinBottom = chamferRect(0.43, -0.6, 0.3, 0.08, 0.06);
  const cabinTop = chamferRect(0.33, -0.45, 0.08, 0.06, 0.05);
  const cabin = frustum(cabinBottom, cabinTop, 0.28, 0.5);
  car.add(new Mesh(cabin.sides, glass), new Mesh(cabin.cap, roof));

  // Wheels, slightly proud of the body sides.
  const wheel = new CylinderGeometry(0.135, 0.135, 0.11, 12);
  wheel.rotateZ(Math.PI / 2);
  for (const x of [-0.475, 0.475]) {
    for (const y of [-0.58, 0.6]) {
      const w = new Mesh(wheel, tyre);
      w.position.set(x, y, 0.135);
      car.add(w);
    }
  }

  // Emissive lights: white at the front, red at the back.
  const head = new MeshBasicMaterial({ color: 0xfff8dc });
  const tail = new MeshBasicMaterial({ color: 0xff2d2d });
  for (const x of [-0.29, 0.29]) {
    const h = new Mesh(new BoxGeometry(0.2, 0.04, 0.07), head);
    h.position.set(x, 0.93, 0.21);
    const t = new Mesh(new BoxGeometry(0.22, 0.04, 0.07), tail);
    t.position.set(x, -0.93, 0.22);
    car.add(h, t);
  }

  // Soft contact shadow, part of the sprite so it grounds the car on any map.
  const c = document.createElement('canvas');
  c.width = c.height = 64;
  const ctx = c.getContext('2d')!;
  const g = ctx.createRadialGradient(32, 32, 6, 32, 32, 32);
  g.addColorStop(0, 'rgba(0,0,0,0.5)');
  g.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, 64, 64);
  const shadow = new Mesh(
    new PlaneGeometry(1.45, 2.35),
    new MeshBasicMaterial({ map: new CanvasTexture(c), transparent: true, depthWrite: false }),
  );
  shadow.position.z = 0.005;
  car.add(shadow);
  return car;
}

export class CarSprite {
  private renderer: WebGLRenderer;
  private scene = new Scene();
  private camera = new OrthographicCamera(-VIEW_HALF, VIEW_HALF, VIEW_HALF, -VIEW_HALF, 0.1, 20);
  private car = buildCar();

  constructor() {
    const canvas = document.createElement('canvas');
    this.renderer = new WebGLRenderer({ canvas, alpha: true, antialias: true, preserveDrawingBuffer: true, powerPreference: 'low-power' });
    this.renderer.setPixelRatio(PIXEL_RATIO);
    this.renderer.setSize(CAR_SPRITE_CSS_PX, CAR_SPRITE_CSS_PX, false);
    this.renderer.setClearColor(0x000000, 0);
    this.renderer.toneMapping = ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = 1.15;
    this.renderer.outputColorSpace = SRGBColorSpace;
    this.scene.add(this.car);
    this.scene.add(new AmbientLight(0xffffff, 0.55));
    this.scene.add(new HemisphereLight(0xe6f0ff, 0x1a2236, 1.2));
    const key = new DirectionalLight(0xffffff, 2.6);
    key.position.set(-2, -3, 6); // from behind-left, above: lights roof + rear
    const rim = new DirectionalLight(0x9cc3ff, 1.0);
    rim.position.set(3, 4, 2);
    this.scene.add(key, rim);
  }

  /**
   * Render the car as seen by a map camera with this pitch (0 = top-down),
   * looking along the car's direction of travel. Returns a PNG data URL.
   */
  render(pitchDeg: number): string {
    // Show the car a little more from behind than the map's own tilt, as
    // navigation apps do, so its rear and roof both read.
    const tilt = Math.min(72, Math.max(0, pitchDeg + 10));
    const elevation = ((90 - tilt) * Math.PI) / 180;
    const d = 8;
    this.camera.position.set(0, -d * Math.cos(elevation), d * Math.sin(elevation));
    // Near top-down the "up" on screen is the car's nose (+y); otherwise world up (+z).
    this.camera.up.copy(tilt < 3 ? new Vector3(0, 1, 0) : new Vector3(0, 0, 1));
    this.camera.lookAt(0, 0, 0.15);
    this.renderer.render(this.scene, this.camera);
    return this.renderer.domElement.toDataURL('image/png');
  }

  dispose(): void {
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
