import { addProtocol, LngLatBounds, Map as MLMap, setWorkerUrl } from 'maplibre-gl';
// MapLibre 6 finds its worker next to its own module; Vite's dependency
// pre-bundling moves the module, so let Vite bundle the worker and pass its URL.
import maplibreWorkerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url';
import { Protocol } from 'pmtiles';
import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { config } from './config';
import { NavController, addRouteLayers, removeRouteLayers, type HudSnapshot } from './map/navController';
import { basemapAvailable, navStyle } from './map/style';
import { formatDistance, formatDuration } from './nav/progress';
import { SPEED_COLORS } from './nav/roadColors';
import type { NavRoute } from './nav/route';
import { getRoute, PRESETS, type Preset } from './nav/valhalla';
import { BottomBar } from './ui/BottomBar';
import { ProgressRail } from './ui/ProgressRail';
import { RoadLevelToggle } from './ui/RoadLevelToggle';
import { SpeedBubble } from './ui/SpeedBubble';
import { TurnCard } from './ui/TurnCard';

setWorkerUrl(maplibreWorkerUrl);
addProtocol('pmtiles', new Protocol().tile);

type Phase =
  | { kind: 'home' }
  | { kind: 'loading'; preset: Preset }
  | { kind: 'preview'; route: NavRoute }
  | { kind: 'nav'; route: NavRoute }
  | { kind: 'error'; message: string };

const [W, S, E, N] = config.regionBounds;

export default function App() {
  const container = useRef<HTMLDivElement>(null);
  const [map, setMap] = useState<MLMap | null>(null);
  const [basemap, setBasemap] = useState<boolean | null>(null);
  const [phase, setPhase] = useState<Phase>({ kind: 'home' });
  const [batterySaver, setBatterySaver] = useState(false);

  // Create the map once. Options chosen for low GPU/battery use (docs/battery.md).
  useEffect(() => {
    let disposed = false;
    let created: MLMap | undefined;
    basemapAvailable().then((ok) => {
      if (disposed || !container.current) return;
      setBasemap(ok);
      const m = new MLMap({
        container: container.current,
        style: navStyle(ok),
        bounds: [
          [77.1, 28.52],
          [77.35, 28.66],
        ],
        // Tiles only cover Delhi NCR; keeping the camera inside also guarantees
        // no international boundary is ever on screen (docs/data-sources.md).
        maxBounds: [
          [W - 0.3, S - 0.25],
          [E + 0.3, N + 0.25],
        ],
        minZoom: 8,
        maxZoom: 19,
        maxPitch: 65,
        pixelRatio: Math.min(window.devicePixelRatio, 2),
        fadeDuration: 0,
        // Prefer the integrated GPU (MapLibre defaults to 'high-performance'); no MSAA.
        canvasContextAttributes: { antialias: false, powerPreference: 'low-power' },
        refreshExpiredTiles: false,
        attributionControl: { compact: true },
      });
      created = m;
      m.on('load', () => !disposed && setMap(m));
    });
    return () => {
      disposed = true;
      created?.remove();
    };
  }, []);

  const choose = useCallback(
    async (preset: Preset) => {
      setPhase({ kind: 'loading', preset });
      try {
        const route = await getRoute(preset);
        setPhase({ kind: 'preview', route });
      } catch (err) {
        setPhase({ kind: 'error', message: String(err) });
      }
    },
    [],
  );

  // Preview: draw the route and fit it in view.
  useEffect(() => {
    if (!map || phase.kind !== 'preview') return;
    const r = phase.route;
    addRouteLayers(map, r);
    const b = new LngLatBounds(r.line[0], r.line[0]);
    for (const p of r.line) b.extend(p);
    map.fitBounds(b, { padding: { top: 90, bottom: 260, left: 40, right: 40 }, bearing: 0, pitch: 0, duration: 800 });
    return () => removeRouteLayers(map);
  }, [map, phase]);

  const start = useCallback(() => {
    if (phase.kind === 'preview') setPhase({ kind: 'nav', route: phase.route });
  }, [phase]);

  const end = useCallback(() => {
    map?.easeTo({ pitch: 0, bearing: 0, zoom: 12, duration: 600 });
    setPhase({ kind: 'home' });
  }, [map]);

  return (
    <div className={`app ${phase.kind === 'nav' ? 'navigating' : 'browsing'}`}>
      <div ref={container} className="map" />
      {basemap === false && phase.kind !== 'nav' && (
        <div className="banner">
          Basemap tiles not found — run <code>infra/scripts/build-all.sh</code>. Showing the route only.
        </div>
      )}
      {phase.kind === 'nav' && map ? (
        <NavScreen map={map} route={phase.route} batterySaver={batterySaver} onEnd={end} />
      ) : (
        <HomeSheet
          phase={phase}
          onChoose={choose}
          onStart={start}
          onBack={() => setPhase({ kind: 'home' })}
          batterySaver={batterySaver}
          setBatterySaver={setBatterySaver}
          mapReady={!!map}
        />
      )}
    </div>
  );
}

interface NavScreenProps {
  map: MLMap;
  route: NavRoute;
  batterySaver: boolean;
  onEnd: () => void;
}

/**
 * Owns the NavController. It is created in an effect so it runs after the
 * preview's cleanup has removed the preview route layers.
 */
function NavScreen({ map, route, batterySaver, onEnd }: NavScreenProps) {
  const [controller, setController] = useState<NavController | null>(null);
  const saver = useRef(batterySaver);
  useEffect(() => {
    const c = new NavController(map, route, {
      rate: config.initialRate,
      startAt: config.seekMeters,
      batterySaver: saver.current,
    });
    c.start();
    setController(c);
    return () => c.destroy();
  }, [map, route]);
  useEffect(() => {
    saver.current = batterySaver;
    controller?.setBatterySaver(batterySaver);
  }, [controller, batterySaver]);
  if (!controller) return null;
  return <NavHud controller={controller} route={route} onEnd={onEnd} />;
}

function NavHud({ controller, route, onEnd }: { controller: NavController; route: NavRoute; onEnd: () => void }) {
  const hud: HudSnapshot = useSyncExternalStore(controller.subscribe, controller.getSnapshot);
  const p = hud.progress;
  return (
    <>
      <TurnCard p={p} destination={route.destinationName} />
      <ProgressRail route={route} travelled={p.travelled} />
      <RoadLevelToggle onBridge={p.segment.bridge} />
      {p.road && !p.arrived && <div className="road-chip">{p.road}</div>}
      <SpeedBubble speedKmh={hud.speedKmh} limit={p.segment.speedLimit} />
      {route.source === 'sample' && <div className="source-chip">{route.sourceNote}</div>}
      <BottomBar
        remainingM={p.remaining}
        remainingS={p.remainingTime}
        etaMs={hud.etaMs}
        rate={hud.rate}
        paused={hud.paused}
        onRate={(r) => controller.setRate(r)}
        onPause={(x) => controller.setPaused(x)}
        onEnd={onEnd}
      />
      {config.debug && <DebugOverlay controller={controller} parked={hud.parked} />}
    </>
  );
}

function DebugOverlay({ controller, parked }: { controller: NavController; parked: boolean }) {
  const [, force] = useState(0);
  useEffect(() => {
    const t = setInterval(() => force((x) => x + 1), 1000);
    return () => clearInterval(t);
  }, []);
  const s = controller.frameStats;
  return (
    <pre className="debug">
      {`loop ${s.state}${parked ? ' (car stopped)' : ''}\nfps cap ${s.fpsCap}\nticks ${s.ticks}\nmap renders ${controller.renders}\nparked ${(s.parkedMs / 1000).toFixed(1)} s`}
    </pre>
  );
}

interface HomeProps {
  phase: Phase;
  onChoose: (p: Preset) => void;
  onStart: () => void;
  onBack: () => void;
  batterySaver: boolean;
  setBatterySaver: (v: boolean) => void;
  mapReady: boolean;
}

function HomeSheet({ phase, onChoose, onStart, onBack, batterySaver, setBatterySaver, mapReady }: HomeProps) {
  if (phase.kind === 'preview') {
    const r = phase.route;
    const d = formatDistance(r.length);
    return (
      <section className="sheet">
        <h2>{r.label}</h2>
        <p className="sheet-meta">
          {d.value} {d.unit} · {formatDuration(r.duration)} · {r.steps.length - 1} maneuvers
          {r.lanePoints.length > 0 && ` · lane guidance at ${r.lanePoints.length} junctions`}
        </p>
        <p className={`sheet-source ${r.source}`}>{r.sourceNote}</p>
        <Legend />
        <div className="sheet-actions">
          <button className="secondary" onClick={onBack}>
            Back
          </button>
          <button className="primary" onClick={onStart}>
            Simulate drive
          </button>
        </div>
      </section>
    );
  }
  return (
    <section className="sheet">
      <h1>
        Orbit <span className="tag">Delhi NCR preview</span>
      </h1>
      <p className="sheet-meta">Pick a trip to play a simulated drive on a real Valhalla route.</p>
      <ul className="presets">
        {PRESETS.map((p) => (
          <li key={p.id}>
            <button disabled={!mapReady || phase.kind === 'loading'} onClick={() => onChoose(p)}>
              <span className="preset-label">{p.label}</span>
              <span className="preset-via">{phase.kind === 'loading' && phase.preset.id === p.id ? 'Routing…' : p.via}</span>
            </button>
          </li>
        ))}
      </ul>
      {phase.kind === 'error' && <p className="error">{phase.message}</p>}
      <label className="toggle">
        <input type="checkbox" checked={batterySaver} onChange={(e) => setBatterySaver(e.target.checked)} />
        Battery saver (15 fps cap)
      </label>
    </section>
  );
}

function Legend() {
  const items: [string, string][] = [
    [SPEED_COLORS.fast, '60+'],
    [SPEED_COLORS.good, '40–60'],
    [SPEED_COLORS.slow, '25–40'],
    [SPEED_COLORS.crawl, '<25 km/h'],
  ];
  return (
    <div className="legend" title="No live traffic yet: colors show the road's expected speed (speed limit or road class).">
      <span className="legend-title">Route colors = road speed (placeholder, not live traffic)</span>
      <span className="legend-items">
        {items.map(([c, l]) => (
          <span key={l}>
            <i style={{ background: c }} />
            {l}
          </span>
        ))}
      </span>
    </div>
  );
}
