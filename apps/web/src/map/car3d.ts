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
 * Look: a compact, rounded hatchback in pearl white with a clear-coat finish,
 * dark tinted glass, a slim LED tail-light bar and headlights. The body and
 * cabin are bevelled extrusions of a top-view outline, so edges are soft and
 * shading is smooth; a small room environment gives the paint real
 * reflections. Built in code — no model file to host or license.
 */
import {
  ACESFilmicToneMapping,
  BoxGeometry,
  CanvasTexture,
  CylinderGeometry,
  DirectionalLight,
  ExtrudeGeometry,
  Group,
  HemisphereLight,
  type Material,
  Mesh,
  MeshBasicMaterial,
  MeshPhysicalMaterial,
  MeshStandardMaterial,
  OrthographicCamera,
  PlaneGeometry,
  PMREMGenerator,
  SRGBColorSpace,
  Scene,
  Shape,
  Vector3,
  WebGLRenderer,
} from 'three';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';

/** CSS size of the sprite square. The car is ~50 px long seen from above. */
export const CAR_SPRITE_CSS_PX = 64;
const PIXEL_RATIO = Math.min(3, Math.max(2, globalThis.devicePixelRatio || 1));
/** Half extent of the orthographic view in model units (car length ≈ 1.9). */
const VIEW_HALF = 1.2;

/** Top-view outline: rounded rectangle, slightly narrower at the nose. */
function planShape(halfW: number, yRear: number, yFront: number, rRear: number, rFront: number, noseTaper = 0.06): Shape {
  const s = new Shape();
  const fw = halfW - noseTaper;
  s.moveTo(-halfW + rRear, yRear);
  s.lineTo(halfW - rRear, yRear);
  s.quadraticCurveTo(halfW, yRear, halfW, yRear + rRear);
  s.lineTo(fw, yFront - rFront);
  s.quadraticCurveTo(fw, yFront, fw - rFront, yFront);
  s.lineTo(-fw + rFront, yFront);
  s.quadraticCurveTo(-fw, yFront, -fw, yFront - rFront);
  s.lineTo(-halfW, yRear + rRear);
  s.quadraticCurveTo(-halfW, yRear, -halfW + rRear, yRear);
  return s;
}

/**
 * Taper an extruded solid toward its top (a car's glasshouse): x shrinks by
 * `side`, the front (+y) pulls back by `front`, the rear by `rear` at the top.
 */
function taper(g: ExtrudeGeometry, z0: number, z1: number, side: number, front: number, rear: number, yc: number): ExtrudeGeometry {
  const pos = g.attributes.position!;
  for (let i = 0; i < pos.count; i++) {
    const t = Math.min(1, Math.max(0, (pos.getZ(i) - z0) / (z1 - z0)));
    pos.setX(i, pos.getX(i) * (1 - side * t));
    const y = pos.getY(i);
    pos.setY(i, yc + (y - yc) * (1 - (y > yc ? front : rear) * t));
  }
  g.computeVertexNormals();
  return g;
}

/** Extrude a plan outline upward (+z) with rounded (bevelled) edges. */
function slab(shape: Shape, z: number, height: number, bevel: number): ExtrudeGeometry {
  const g = new ExtrudeGeometry(shape, {
    depth: Math.max(0.001, height - 2 * bevel),
    bevelEnabled: true,
    bevelThickness: bevel,
    bevelSize: bevel,
    bevelSegments: 5,
    curveSegments: 10,
  });
  g.translate(0, 0, z + bevel);
  return g;
}

function buildCar(): Group {
  const car = new Group();
  const paint = new MeshPhysicalMaterial({
    color: 0xe4e9f2,
    metalness: 0.2,
    roughness: 0.38,
    clearcoat: 1,
    clearcoatRoughness: 0.12,
  });
  const glass = new MeshPhysicalMaterial({
    color: 0x0c1322,
    metalness: 0.4,
    roughness: 0.06,
    clearcoat: 1,
    clearcoatRoughness: 0.05,
  });
  const tyre = new MeshStandardMaterial({ color: 0x0b0e14, roughness: 0.9 });
  const trim = new MeshStandardMaterial({ color: 0x1b2230, roughness: 0.6 });

  // Outer extents after bevels: x ±0.52, y −0.99…+1.0.
  // Lower body (rounded slab) over a dark bumper/rocker band.
  car.add(new Mesh(slab(planShape(0.44, -0.92, 0.93, 0.2, 0.28), 0.13, 0.27, 0.075), paint));
  car.add(new Mesh(slab(planShape(0.43, -0.9, 0.9, 0.18, 0.26), 0.07, 0.1, 0.03), trim));

  // Glasshouse: tapered — raked windshield, sloped rear glass, inward side windows.
  const gz0 = 0.37;
  const gz1 = 0.6;
  car.add(new Mesh(taper(slab(planShape(0.42, -0.62, 0.36, 0.14, 0.18, 0.03), gz0, gz1 - gz0, 0.03), gz0, gz1, 0.2, 0.5, 0.28, -0.13), glass));
  // Roof panel on top of the glasshouse.
  car.add(new Mesh(slab(planShape(0.3, -0.45, 0.1, 0.1, 0.1, 0.0), gz1 - 0.012, 0.025, 0.012), paint));

  // Wheels: just proud of the body sides.
  const wheel = new CylinderGeometry(0.14, 0.14, 0.1, 20);
  wheel.rotateZ(Math.PI / 2);
  for (const x of [-0.5, 0.5]) {
    for (const y of [-0.6, 0.62]) {
      const w = new Mesh(wheel, tyre);
      w.position.set(x, y, 0.135);
      car.add(w);
    }
  }

  // Lights: a full-width LED bar at the rear, two slim headlights.
  const tail = new MeshBasicMaterial({ color: 0xff2a3a });
  const head = new MeshBasicMaterial({ color: 0xf8fbff });
  const bar = new Mesh(new BoxGeometry(0.72, 0.03, 0.04), tail);
  bar.position.set(0, -1.0, 0.33);
  car.add(bar);
  for (const x of [-0.28, 0.28]) {
    const h = new Mesh(new BoxGeometry(0.2, 0.03, 0.035), head);
    h.position.set(x, 1.0, 0.3);
    car.add(h);
  }

  // Soft contact shadow, part of the sprite so the car sits on any map.
  const c = document.createElement('canvas');
  c.width = c.height = 64;
  const ctx = c.getContext('2d')!;
  const g = ctx.createRadialGradient(32, 32, 4, 32, 32, 32);
  g.addColorStop(0, 'rgba(0,0,0,0.55)');
  g.addColorStop(0.6, 'rgba(0,0,0,0.25)');
  g.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, 64, 64);
  const shadow = new Mesh(
    new PlaneGeometry(1.3, 2.3),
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
    this.renderer.toneMappingExposure = 0.85;
    this.renderer.outputColorSpace = SRGBColorSpace;
    // Reflections for the clear-coat paint and glass (generated once, small).
    const pmrem = new PMREMGenerator(this.renderer);
    this.scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
    pmrem.dispose();
    this.scene.add(this.car);
    this.scene.add(new HemisphereLight(0xffffff, 0x223047, 0.6));
    const key = new DirectionalLight(0xffffff, 1.6);
    key.position.set(-2, -3, 6);
    this.scene.add(key);
  }

  /**
   * Render the car as seen by a map camera with this pitch (0 = top-down),
   * looking along the car's direction of travel. Returns a PNG data URL.
   */
  render(pitchDeg: number): string {
    // Show the car a little more from behind than the map's own tilt, as
    // navigation apps do, so its rear and roof both read.
    const tilt = Math.min(70, Math.max(0, pitchDeg + 8));
    const elevation = ((90 - tilt) * Math.PI) / 180;
    const d = 8;
    this.camera.position.set(0, -d * Math.cos(elevation), d * Math.sin(elevation));
    this.camera.up.copy(tilt < 3 ? new Vector3(0, 1, 0) : new Vector3(0, 0, 1));
    this.camera.lookAt(0, 0, 0.2);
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
