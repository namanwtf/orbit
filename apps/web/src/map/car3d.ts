/**
 * 3D car puck for driving, drawn with three.js inside a MapLibre custom layer.
 *
 * - Rendered as part of MapLibre's own frame: no extra render loop, and it
 *   only draws when the map draws (see docs/battery.md).
 * - The model is built in code from a few hundred triangles (an extruded side
 *   profile, glass, wheels, lights, a soft ground shadow), so there is no model
 *   file to host or license.
 * - Kept at a constant on-screen size, like navigation apps do; real scale
 *   would be a few pixels at driving zooms.
 *
 * This module is loaded lazily (dynamic import) so three.js doesn't weigh on
 * startup; the 2D arrow is shown until it is ready. The arrow stays the puck
 * for walking.
 */
import type { CustomLayerInterface, CustomRenderMethodInput, Map as MLMap } from 'maplibre-gl';
import { MercatorCoordinate } from 'maplibre-gl';
import {
  AmbientLight,
  BoxGeometry,
  CanvasTexture,
  Camera,
  CylinderGeometry,
  DirectionalLight,
  ExtrudeGeometry,
  Group,
  HemisphereLight,
  Matrix4,
  Mesh,
  MeshBasicMaterial,
  MeshStandardMaterial,
  PlaneGeometry,
  Scene,
  Shape,
  Vector3,
  WebGLRenderer,
} from 'three';
import type { LngLat } from '../nav/geo';

/** Car length on screen, in CSS pixels. */
const SCREEN_LENGTH_PX = 58;
/** Model length in model units (≈ metres). */
const MODEL_LENGTH = 4.4;

/** Side silhouette (y forward, z up) → extruded across the car's width. */
function extrudeProfile(points: [number, number][], width: number, bevel = 0.08) {
  const shape = new Shape();
  shape.moveTo(points[0]![0], points[0]![1]);
  for (const [y, z] of points.slice(1)) shape.lineTo(y, z);
  shape.closePath();
  const geo = new ExtrudeGeometry(shape, {
    depth: width - 2 * bevel,
    bevelEnabled: true,
    bevelThickness: bevel,
    bevelSize: bevel,
    bevelSegments: 2,
    curveSegments: 4,
  });
  // shape X → model Y (forward), shape Y → model Z (up), extrusion → model X (right)
  geo.applyMatrix4(new Matrix4().set(0, 0, 1, -(width - 2 * bevel) / 2, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1));
  return geo;
}

function buildCar(): Group {
  const car = new Group();
  const paint = new MeshStandardMaterial({ color: 0xe3eaf6, metalness: 0.3, roughness: 0.4 });
  const glass = new MeshStandardMaterial({ color: 0x0b1424, metalness: 0.5, roughness: 0.12 });
  const dark = new MeshStandardMaterial({ color: 0x1b2230, roughness: 0.8 });
  const accent = new MeshStandardMaterial({ color: 0x2563eb, metalness: 0.4, roughness: 0.35 });

  // Lower body up to the belt line, rear (−y) to front (+y).
  const body = extrudeProfile(
    [
      [-2.2, 0.32],
      [-2.2, 0.86],
      [-1.95, 1.0],
      [-1.25, 1.06],
      [1.1, 1.06],
      [1.98, 0.9],
      [2.2, 0.66],
      [2.2, 0.32],
    ],
    1.8,
  );
  car.add(new Mesh(body, paint));

  // Dark glasshouse (rear window, side windows, windshield) inset from the
  // body sides, with a body-coloured roof panel on top.
  const greenhouse = extrudeProfile(
    [
      [-1.2, 1.04],
      [-0.8, 1.42],
      [0.45, 1.44],
      [1.05, 1.04],
    ],
    1.6,
    0.04,
  );
  car.add(new Mesh(greenhouse, glass));
  const roof = new Mesh(new BoxGeometry(1.42, 1.05, 0.07), paint);
  roof.position.set(0, -0.16, 1.47);
  car.add(roof);

  // Accent stripe along the sides.
  const stripe = new Mesh(new BoxGeometry(1.86, 3.6, 0.07), accent);
  stripe.position.set(0, 0.02, 0.7);
  car.add(stripe);

  // Wheels.
  const wheelGeo = new CylinderGeometry(0.34, 0.34, 0.26, 16);
  wheelGeo.rotateZ(Math.PI / 2);
  for (const x of [-0.84, 0.84]) {
    for (const y of [-1.38, 1.36]) {
      const w = new Mesh(wheelGeo, dark);
      w.position.set(x, y, 0.34);
      car.add(w);
    }
  }

  // Lights: emissive-looking basic materials so they read in the dark style.
  const tail = new MeshBasicMaterial({ color: 0xff3b3b });
  const head = new MeshBasicMaterial({ color: 0xfff7d6 });
  for (const x of [-0.62, 0.62]) {
    const t = new Mesh(new BoxGeometry(0.42, 0.06, 0.12), tail);
    t.position.set(x, -2.24, 0.82);
    car.add(t);
    const h = new Mesh(new BoxGeometry(0.4, 0.06, 0.1), head);
    h.position.set(x, 2.24, 0.62);
    car.add(h);
  }

  // Soft ground shadow.
  const c = document.createElement('canvas');
  c.width = c.height = 64;
  const ctx = c.getContext('2d')!;
  const g = ctx.createRadialGradient(32, 32, 4, 32, 32, 32);
  g.addColorStop(0, 'rgba(0,0,0,0.55)');
  g.addColorStop(1, 'rgba(0,0,0,0)');
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, 64, 64);
  const shadow = new Mesh(
    new PlaneGeometry(2.8, 5.4),
    new MeshBasicMaterial({ map: new CanvasTexture(c), transparent: true, depthWrite: false }),
  );
  shadow.position.z = 0.02;
  car.add(shadow);
  return car;
}

export class Car3DLayer implements CustomLayerInterface {
  readonly id = 'orbit-car-3d';
  readonly type = 'custom' as const;
  readonly renderingMode = '3d' as const;

  private map?: MLMap;
  private renderer?: WebGLRenderer;
  private scene = new Scene();
  private camera = new Camera();
  private position: LngLat = [0, 0];
  private bearing = 0;

  constructor() {
    this.scene.add(buildCar());
    this.scene.add(new AmbientLight(0xffffff, 0.9));
    this.scene.add(new HemisphereLight(0xeef4ff, 0x1a2236, 1.6));
    const sun = new DirectionalLight(0xffffff, 2.4);
    sun.position.set(-3, -6, 10);
    const fill = new DirectionalLight(0xbfd7ff, 0.8);
    fill.position.set(4, 5, 3);
    this.scene.add(fill);
    this.scene.add(sun);
  }

  /** Set before the map renders (the nav controller calls this, then jumpTo). */
  setPose(position: LngLat, bearing: number): void {
    this.position = position;
    this.bearing = bearing;
  }

  onAdd(map: MLMap, gl: WebGL2RenderingContext): void {
    this.map = map;
    this.renderer = new WebGLRenderer({ canvas: map.getCanvas(), context: gl, antialias: false });
    this.renderer.autoClear = false;
  }

  onRemove(): void {
    this.renderer?.dispose();
    this.scene.traverse((o) => {
      if (o instanceof Mesh) {
        o.geometry.dispose();
        (Array.isArray(o.material) ? o.material : [o.material]).forEach((m) => m.dispose());
      }
    });
  }

  render(_gl: WebGL2RenderingContext, options: CustomRenderMethodInput): void {
    if (!this.map || !this.renderer) return;
    const mc = MercatorCoordinate.fromLngLat(this.position, 0);
    // Constant screen size: one mercator unit is 512·2^zoom CSS pixels.
    const s = SCREEN_LENGTH_PX / (512 * 2 ** this.map.getZoom()) / MODEL_LENGTH;
    const model = new Matrix4()
      .makeTranslation(mc.x, mc.y, mc.z)
      // Mercator y grows southwards: flip it so the model's +y points north.
      .scale(new Vector3(s, -s, s))
      // Model space is x east / y north; bearing is clockwise from north, i.e. a
      // negative (clockwise) rotation about z.
      .multiply(new Matrix4().makeRotationZ((-this.bearing * Math.PI) / 180));
    this.camera.projectionMatrix = new Matrix4().fromArray(options.defaultProjectionData.mainMatrix as ArrayLike<number> as number[]).multiply(model);
    this.renderer.resetState();
    this.renderer.render(this.scene, this.camera);
    // No triggerRepaint(): the nav loop decides when frames happen.
  }
}
