/**
 * Drives the map during navigation: route layers, the car puck, the camera and
 * the battery-aware frame loop. React only receives throttled HUD snapshots
 * (≤ 5 per second), so the per-frame work never touches React.
 */
import { Marker, type ExpressionSpecification, type GeoJSONSource, type Map as MLMap } from 'maplibre-gl';
import type { CarSprite } from './car3d';
import { CameraSmoother, targetPose } from '../nav/camera';
import { angleDelta, bearing, pointAlong, sliceLine } from '../nav/geo';
import { maneuverTarget, maneuverVerb } from '../nav/phrases';
import { progressAt, type TripProgress } from '../nav/progress';
import { colorRuns, SPEED_COLORS } from '../nav/roadColors';
import type { NavRoute } from '../nav/route';
import { DriveSimulator } from '../nav/simulator';
import { FIRST_LABEL_LAYER } from './style';
import { FrameLoop, type FrameStats, type TickResult } from './frameLoop';
import { createCarPuck, createDestinationFlag, createManeuverCallout } from './markers';
import { ensureRouteImages } from './routeImages';
import { VoiceGuide } from './voice';

export interface HudSnapshot {
  progress: TripProgress;
  speedKmh: number;
  paused: boolean;
  rate: number;
  parked: boolean;
  etaMs: number;
  /** Simulated seconds since departure. */
  elapsedS: number;
  drivenM: number;
  muted: boolean;
}

export interface NavOptions {
  rate: number;
  /** Puck style: 3D car for driving (default), 2D arrow (walking, or fallback). */
  puck?: 'car' | 'arrow';
  startAt?: number;
  batterySaver: boolean;
}

const HUD_INTERVAL_MS = 200;
const GRADIENT_INTERVAL_MS = 500;

export const ROUTE_SOURCE = 'orbit-route';
const MANEUVER_SOURCE = 'orbit-maneuver';
const SIGNAL_SOURCE = 'orbit-signals';
/** Show the on-map maneuver callout this close to the turn. */
const CALLOUT_RANGE_M = 600;

export class NavController {
  private sim: DriveSimulator;
  private loop: FrameLoop;
  private camera = new CameraSmoother();
  private listeners = new Set<() => void>();
  private snapshot: HudSnapshot;
  private lastHud = 0;
  private lastGradient = 0;
  private lastStep = -1;
  private rate: number;
  private paused = false;
  private puck = createCarPuck();
  private flag: Marker;
  private callout = createManeuverCallout();
  private calloutStep = -1;
  private calloutShown = false;
  private destBearing = NaN;
  private voice: VoiceGuide;
  private startAt: number;
  private carSprite?: CarSprite;
  private carMarker?: Marker;
  private carImg?: HTMLImageElement;
  private carPitchStep = NaN;
  /** Sprite re-renders so far (exposed for tests / the debug overlay). */
  carRenders = 0;
  private destroyed = false;
  /** Smoothed heading for the puck (route bearing jumps at polyline vertices). */
  private heading = NaN;
  renders = 0;

  constructor(
    private map: MLMap,
    private route: NavRoute,
    opts: NavOptions,
  ) {
    this.rate = opts.rate;
    this.sim = new DriveSimulator(route, opts.startAt);
    this.startAt = this.sim.state.d;
    this.voice = new VoiceGuide(route.voice, this.startAt);
    this.loop = new FrameLoop({ maxFps: opts.batterySaver ? 15 : 30, minFps: 8, tick: this.tick });
    this.snapshot = this.makeSnapshot(progressAt(route, this.sim.state.d));
    addRouteLayers(map, route);
    this.puck.ring.setLngLat(route.line[0]!).addTo(map);
    this.puck.arrow.setLngLat(route.line[0]!).addTo(map);
    this.flag = createDestinationFlag().setLngLat(route.line[route.line.length - 1]!).addTo(map);
    map.on('render', this.onRender);
    exposeDebug(this);
    if ((opts.puck ?? 'car') === 'car') this.loadCar();
  }

  /** Swap the 2D arrow for the 3D car sprite once three.js has loaded. */
  private loadCar(): void {
    import('./car3d')
      .then(({ CarSprite, CAR_SPRITE_CSS_PX }) => {
        if (this.destroyed) return;
        const sprite = new CarSprite();
        const el = document.createElement('div');
        el.className = 'orbit-car3d';
        const img = document.createElement('img');
        img.alt = '';
        img.width = img.height = CAR_SPRITE_CSS_PX;
        el.append(img);
        const p = progressAt(this.route, this.sim.state.d);
        this.carSprite = sprite;
        this.carImg = img;
        this.updateCarSprite(this.map.getPitch());
        // Stands up toward the viewer (the image is already drawn tilted) and
        // turns with the travel direction; added after the ring so it sits on top.
        this.carMarker = new Marker({ element: el, rotationAlignment: 'map', pitchAlignment: 'viewport' })
          .setLngLat(p.position)
          .setRotation(Number.isNaN(this.heading) ? p.routeBearing : this.heading)
          .addTo(this.map);
        this.puck.arrow.remove();
      })
      .catch((err) => console.warn('[orbit] 3D car unavailable, keeping the arrow:', err));
  }

  /** Re-render the sprite only when the pitch crosses a 5° step. */
  private updateCarSprite(pitch: number): void {
    const step = Math.round(pitch / 5) * 5;
    if (!this.carSprite || !this.carImg || step === this.carPitchStep) return;
    this.carPitchStep = step;
    this.carImg.src = this.carSprite.render(step);
    this.carRenders++;
  }

  get puckKind(): 'car' | 'arrow' {
    return this.carMarker ? 'car' : 'arrow';
  }

  start(): void {
    this.map.setPadding({ top: Math.round(this.map.getContainer().clientHeight * 0.42), bottom: 0, left: 0, right: 0 });
    this.loop.start();
  }

  get frameStats(): FrameStats {
    return this.loop.stats;
  }

  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };

  getSnapshot = (): HudSnapshot => this.snapshot;

  setRate(rate: number): void {
    this.rate = rate;
    this.loop.wake();
    this.emit(true);
  }

  setPaused(paused: boolean): void {
    this.paused = paused;
    this.loop.setPaused(paused);
    this.emit(true);
  }

  setBatterySaver(on: boolean): void {
    this.loop.setMaxFps(on ? 15 : 30);
  }

  setMuted(muted: boolean): void {
    this.voice.setMuted(muted);
    this.emit(true);
  }

  destroy(): void {
    this.destroyed = true;
    this.loop.destroy();
    this.map.off('render', this.onRender);
    this.carMarker?.remove();
    this.carSprite?.dispose();
    this.puck.ring.remove();
    this.puck.arrow.remove();
    this.flag.remove();
    this.callout.marker.remove();
    this.voice.destroy();
    removeRouteLayers(this.map);
    this.map.setPadding({ top: 0, bottom: 0, left: 0, right: 0 });
    this.listeners.clear();
  }

  private onRender = () => {
    this.renders++;
  };

  private tick = (dt: number): TickResult => {
    const s = this.sim.step(dt * this.rate);
    const progress = progressAt(this.route, s.d);
    const target = targetPose({
      route: this.route,
      d: s.d,
      speed: s.v,
      distanceToManeuver: progress.next ? progress.distanceToNext : Infinity,
    });
    const pose = this.camera.update(target, dt);
    this.heading = Number.isNaN(this.heading)
      ? progress.routeBearing
      : (this.heading + angleDelta(this.heading, progress.routeBearing) * (1 - Math.exp(-dt / 0.25)) + 360) % 360;

    this.map.jumpTo({ center: pose.center, bearing: pose.bearing, zoom: pose.zoom, pitch: pose.pitch });
    this.puck.ring.setLngLat(progress.position);
    this.puck.setMapBearing(pose.bearing);
    this.puck.arrow.setLngLat(progress.position).setRotation(this.heading);
    if (this.carMarker) {
      this.carMarker.setLngLat(progress.position).setRotation(this.heading);
      this.updateCarSprite(pose.pitch);
    }
    // The ring is north-locked, so the destination line rotates by the absolute bearing.
    const db = bearing(progress.position, this.route.line[this.route.line.length - 1]!);
    if (!(Math.abs(angleDelta(this.destBearing, db)) < 0.5)) {
      this.destBearing = db;
      this.puck.destLine.style.transform = `rotate(${db.toFixed(1)}deg)`;
    }
    this.updateCallout(progress);
    this.voice.update(s.d);

    const now = performance.now();
    if (progress.current.index !== this.lastStep) {
      this.lastStep = progress.current.index;
      updateManeuverArrow(this.map, this.route, progress);
    }
    if (now - this.lastGradient > GRADIENT_INTERVAL_MS || s.done) {
      this.lastGradient = now;
      setRouteGradient(this.map, this.route, s.d);
    }
    this.snapshot = this.makeSnapshot(progress);
    this.emit(false);

    const parkedSim = this.sim.parkedFor();
    if (parkedSim > 0 && this.camera.settled(target)) {
      this.emit(true);
      return { kind: 'parked', ms: (parkedSim / this.rate) * 1000 };
    }
    const lat = (pose.center[1] * Math.PI) / 180;
    const metersPerPx = (40_075_016.686 * Math.cos(lat)) / (512 * 2 ** pose.zoom);
    // While the camera still turns/zooms, keep a modest frame rate even if the car is still.
    const px = (s.v * this.rate) / metersPerPx;
    return { kind: 'moving', pxPerSecond: this.camera.settled(target) ? px : Math.max(px, 30) };
  };

  /** On-map bubble at the next maneuver, only when it is close. */
  private updateCallout(p: TripProgress): void {
    const n = p.next;
    const show = !!n && n.type !== 'arrive' && p.distanceToNext < CALLOUT_RANGE_M;
    if (show && n.index !== this.calloutStep) {
      this.calloutStep = n.index;
      this.callout.setContent(n, maneuverVerb(n), maneuverTarget(n, this.route.destinationName));
      this.callout.marker.setLngLat(pointAlong(this.route.line, this.route.cum, n.at).point);
    }
    if (show !== this.calloutShown) {
      this.calloutShown = show;
      if (show) this.callout.marker.addTo(this.map);
      else this.callout.marker.remove();
    }
  }

  private makeSnapshot(progress: TripProgress): HudSnapshot {
    return {
      progress,
      speedKmh: this.sim.state.v * 3.6,
      paused: this.paused,
      rate: this.rate,
      parked: this.sim.parkedFor() > 0,
      etaMs: Date.now() + progress.remainingTime * 1000,
      elapsedS: this.sim.state.t,
      drivenM: Math.max(0, progress.travelled - this.startAt),
      muted: this.voice?.muted ?? false,
    };
  }

  private emit(force: boolean): void {
    const now = performance.now();
    if (!force && now - this.lastHud < HUD_INTERVAL_MS) return;
    this.lastHud = now;
    if (force) {
      this.snapshot = {
        ...this.snapshot,
        paused: this.paused,
        rate: this.rate,
        parked: this.sim.parkedFor() > 0,
        muted: this.voice.muted,
      };
    }
    for (const fn of this.listeners) fn();
  }
}

// ---- Route layers -------------------------------------------------------------

export function addRouteLayers(map: MLMap, route: NavRoute): void {
  removeRouteLayers(map);
  map.addSource(ROUTE_SOURCE, {
    type: 'geojson',
    lineMetrics: true,
    data: { type: 'Feature', properties: {}, geometry: { type: 'LineString', coordinates: route.line } },
  });
  map.addSource(MANEUVER_SOURCE, {
    type: 'geojson',
    data: { type: 'FeatureCollection', features: [] },
  });
  map.addSource(SIGNAL_SOURCE, {
    type: 'geojson',
    data: {
      type: 'FeatureCollection',
      features: route.signals.map((d) => ({
        type: 'Feature',
        properties: {},
        geometry: { type: 'Point', coordinates: pointAlong(route.line, route.cum, d).point },
      })),
    },
  });
  ensureRouteImages(map);
  const before = map.getLayer(FIRST_LABEL_LAYER) ? FIRST_LABEL_LAYER : undefined;
  const w = (a: number, b: number, c: number): ExpressionSpecification => [
    'interpolate',
    ['exponential', 1.5],
    ['zoom'],
    10,
    a,
    15,
    b,
    18,
    c,
  ];
  map.addLayer(
    {
      id: 'orbit-route-casing',
      type: 'line',
      source: ROUTE_SOURCE,
      layout: { 'line-join': 'round', 'line-cap': 'round' },
      // Always wider than the widest road below it (motorway is 28 px at z18).
      paint: { 'line-color': '#06090f', 'line-width': w(6, 16, 38) },
    },
    before,
  );
  map.addLayer(
    {
      id: 'orbit-route',
      type: 'line',
      source: ROUTE_SOURCE,
      layout: { 'line-join': 'round', 'line-cap': 'round' },
      paint: { 'line-width': w(4, 12, 31), 'line-gradient': routeGradient(route, 0) },
    },
    before,
  );
  // Direction chevrons along the route. Symbols with overlap allowed skip
  // collision work, so they cost little per frame.
  map.addLayer(
    {
      id: 'orbit-route-chevrons',
      type: 'symbol',
      source: ROUTE_SOURCE,
      minzoom: 12,
      layout: {
        'symbol-placement': 'line',
        'symbol-spacing': 70,
        'icon-image': 'orbit-chevron',
        'icon-size': ['interpolate', ['linear'], ['zoom'], 12, 0.45, 16, 0.75, 18, 1],
        'icon-rotation-alignment': 'map',
        'icon-pitch-alignment': 'map',
        'icon-allow-overlap': true,
        'icon-ignore-placement': true,
      },
      paint: { 'icon-opacity': 0.85 },
    },
    before,
  );
  map.addLayer(
    {
      id: 'orbit-maneuver',
      type: 'line',
      source: MANEUVER_SOURCE,
      layout: { 'line-join': 'round', 'line-cap': 'round' },
      paint: { 'line-color': '#ffffff', 'line-width': w(1.5, 4, 9), 'line-opacity': 0.95 },
    },
    before,
  );
  // Traffic lights on the route (OSM highway=traffic_signals via Valhalla).
  map.addLayer({
    id: 'orbit-signals',
    type: 'symbol',
    source: SIGNAL_SOURCE,
    minzoom: 13,
    layout: {
      'icon-image': 'orbit-signal',
      'icon-size': ['interpolate', ['linear'], ['zoom'], 13, 0.6, 17, 1],
      'icon-allow-overlap': true,
      'icon-ignore-placement': true,
      'icon-rotation-alignment': 'viewport',
      'icon-pitch-alignment': 'viewport',
    },
  });
}

export function removeRouteLayers(map: MLMap): void {
  for (const id of ['orbit-signals', 'orbit-maneuver', 'orbit-route-chevrons', 'orbit-route', 'orbit-route-casing']) {
    if (map.getLayer(id)) map.removeLayer(id);
  }
  for (const id of [SIGNAL_SOURCE, MANEUVER_SOURCE, ROUTE_SOURCE]) if (map.getSource(id)) map.removeSource(id);
}

/** Step expression over line-progress: grey behind the car, speed colors ahead. */
export function routeGradient(route: NavRoute, travelled: number): ExpressionSpecification {
  const L = route.length || 1;
  const f = Math.min(1, Math.max(0, travelled / L));
  const runs = colorRuns(route.segments);
  const stops: (string | number)[] = [];
  let first: string = SPEED_COLORS.travelled;
  if (f <= 0) first = runs[0]?.color ?? SPEED_COLORS.good;
  let last = -1;
  const push = (at: number, color: string) => {
    if (at <= last + 1e-6 || at <= 0 || at >= 1) return;
    stops.push(at, color);
    last = at;
  };
  if (f > 0) push(f, runs.find((r) => r.end / L > f)?.color ?? SPEED_COLORS.travelled);
  for (const r of runs) {
    const a = r.start / L;
    if (a > f) push(a, r.color);
  }
  if (stops.length === 0) return ['step', ['line-progress'], first, 0.999999, first];
  return ['step', ['line-progress'], first, ...stops] as ExpressionSpecification;
}

function setRouteGradient(map: MLMap, route: NavRoute, travelled: number): void {
  if (map.getLayer('orbit-route')) map.setPaintProperty('orbit-route', 'line-gradient', routeGradient(route, travelled));
}

/** White overlay on the route around the next maneuver, like a painted road arrow. */
function updateManeuverArrow(map: MLMap, route: NavRoute, p: TripProgress): void {
  const src = map.getSource(MANEUVER_SOURCE) as GeoJSONSource | undefined;
  if (!src) return;
  if (!p.next || p.next.type === 'arrive') {
    src.setData({ type: 'FeatureCollection', features: [] });
    return;
  }
  const at = p.next.at;
  const coords = sliceLine(route.line, route.cum, Math.max(0, at - 35), Math.min(route.length, at + 25));
  src.setData({ type: 'Feature', properties: {}, geometry: { type: 'LineString', coordinates: coords } });
}

function exposeDebug(c: NavController): void {
  (globalThis as unknown as { __orbit?: unknown }).__orbit = {
    get renders() {
      return c.renders;
    },
    get frames() {
      return { ...c.frameStats };
    },
    get hud() {
      return c.getSnapshot();
    },
    get puck() {
      return c.puckKind;
    },
    get carRenders() {
      return c.carRenders;
    },
  };
}
