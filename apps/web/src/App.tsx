import { addProtocol, LngLatBounds, Map as MLMap, setWorkerUrl } from 'maplibre-gl';
// MapLibre 6 finds its worker next to its own module; Vite's dependency
// pre-bundling moves the module, so let Vite bundle the worker and pass its URL.
import maplibreWorkerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url';
import { Protocol } from 'pmtiles';
import { useCallback, useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { config } from './config';
import {
  NavController,
  addRouteLayers,
  removeAlternateRoutes,
  removeRouteLayers,
  setAlternateRoutes,
  type HudSnapshot,
} from './map/navController';
import { applyTheme, basemapAvailable, navStyle, type ThemeId } from './map/style';
import { isNight } from './theme/sun';
import { formatDistance, formatDuration } from './nav/progress';
import { SPEED_COLORS } from './nav/roadColors';
import type { NavRoute } from './nav/route';
import { getRoutes, PRESETS, routeHasToll, routeTags, type Preset } from './nav/valhalla';
import { BottomBar } from './ui/BottomBar';
import { SearchBox } from './ui/SearchBox';
import { KIND_LABEL } from './search/placeIndex';
import { ProgressRail } from './ui/ProgressRail';
import { RoadLevelToggle } from './ui/RoadLevelToggle';
import { GnssPanel } from './ui/GnssPanel';
import { TripStats } from './ui/TripStats';
import { CameraChip, HighwayPanel, ParkingCard } from './ui/RoadAlerts';
import { simulatedSky } from './gnss/simulatedSky';
import type { GnssSnapshot } from './gnss/types';
import { TurnCard } from './ui/TurnCard';

setWorkerUrl(maplibreWorkerUrl);
addProtocol('pmtiles', new Protocol().tile);

type Phase =
  | { kind: 'home' }
  | { kind: 'loading'; preset: Preset }
  | { kind: 'preview'; routes: NavRoute[]; selected: number }
  | { kind: 'nav'; route: NavRoute }
  | { kind: 'error'; message: string };

const [W, S, E, N] = config.regionBounds;

export default function App() {
  const container = useRef<HTMLDivElement>(null);
  const [map, setMap] = useState<MLMap | null>(null);
  const [basemap, setBasemap] = useState<boolean | null>(null);
  const [phase, setPhase] = useState<Phase>({ kind: 'home' });
  const [batterySaver, setBatterySaver] = useState(false);
  const [themeMode, setThemeMode] = useThemeMode();
  const theme = useEffectiveTheme(themeMode);
  const themeRef = useRef(theme);

  // Create the map once. Options chosen for low GPU/battery use (docs/battery.md).
  useEffect(() => {
    let disposed = false;
    let created: MLMap | undefined;
    basemapAvailable().then((ok) => {
      if (disposed || !container.current) return;
      setBasemap(ok);
      const m = new MLMap({
        container: container.current,
        style: navStyle(ok, themeRef.current),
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

  // Re-colour in place when the theme changes (keeps route/car layers).
  useEffect(() => {
    themeRef.current = theme;
    if (map && basemap !== null) applyTheme(map, basemap, theme);
  }, [map, basemap, theme]);

  const choose = useCallback(
    async (preset: Preset) => {
      setPhase({ kind: 'loading', preset });
      try {
        const routes = await getRoutes(preset);
        setPhase({ kind: 'preview', routes, selected: 0 });
      } catch (err) {
        setPhase({ kind: 'error', message: String(err) });
      }
    },
    [],
  );

  // Preview: draw the route and fit it in view.
  useEffect(() => {
    if (!map || phase.kind !== 'preview') return;
    const r = phase.routes[phase.selected]!;
    addRouteLayers(map, r);
    setAlternateRoutes(
      map,
      phase.routes.filter((_, i) => i !== phase.selected),
    );
    const b = new LngLatBounds(r.line[0], r.line[0]);
    for (const p of r.line) b.extend(p);
    map.fitBounds(b, { padding: { top: 90, bottom: 260, left: 40, right: 40 }, bearing: 0, pitch: 0, duration: 800 });
    return () => {
      removeRouteLayers(map);
      removeAlternateRoutes(map);
    };
  }, [map, phase]);

  const start = useCallback(() => {
    if (phase.kind === 'preview') setPhase({ kind: 'nav', route: phase.routes[phase.selected]! });
  }, [phase]);

  const end = useCallback(() => {
    map?.easeTo({ pitch: 0, bearing: 0, zoom: 12, duration: 600 });
    setPhase({ kind: 'home' });
  }, [map]);

  return (
    <div className={`app ${phase.kind === 'nav' ? 'navigating' : 'browsing'} ${batterySaver ? 'saver' : ''}`} data-theme={theme}>
      <div ref={container} className="map" />
      {basemap === false && phase.kind !== 'nav' && (
        <div className="banner">
          Basemap tiles not found — run <code>infra/scripts/build-all.sh</code>. Showing the route only.
        </div>
      )}
      {phase.kind === 'nav' && map ? (
        <NavScreen map={map} route={phase.route} batterySaver={batterySaver} setBatterySaver={setBatterySaver} onEnd={end} />
      ) : (
        <HomeSheet
          phase={phase}
          onChoose={choose}
          onStart={start}
          onSelect={(i) => phase.kind === 'preview' && setPhase({ ...phase, selected: i })}
          onBack={() => setPhase({ kind: 'home' })}
          batterySaver={batterySaver}
          setBatterySaver={setBatterySaver}
          themeMode={themeMode}
          setThemeMode={setThemeMode}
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
  setBatterySaver: (v: boolean) => void;
  onEnd: () => void;
}

/**
 * Owns the NavController. It is created in an effect so it runs after the
 * preview's cleanup has removed the preview route layers.
 */
function NavScreen({ map, route, batterySaver, setBatterySaver, onEnd }: NavScreenProps) {
  const [controller, setController] = useState<NavController | null>(null);
  const saver = useRef(batterySaver);
  useEffect(() => {
    const c = new NavController(map, route, {
      rate: config.initialRate,
      startAt: config.seekMeters,
      batterySaver: saver.current,
      // The 3D car is waiting for a proper (CC0) model; arrow until then.
      puck: config.car3d ? 'car' : 'arrow',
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
  return (
    <NavHud controller={controller} route={route} batterySaver={batterySaver} setBatterySaver={setBatterySaver} onEnd={onEnd} />
  );
}

interface NavHudProps {
  controller: NavController;
  route: NavRoute;
  batterySaver: boolean;
  setBatterySaver: (v: boolean) => void;
  onEnd: () => void;
}

function NavHud({ controller, route, batterySaver, setBatterySaver, onEnd }: NavHudProps) {
  const hud: HudSnapshot = useSyncExternalStore(controller.subscribe, controller.getSnapshot);
  const p = hud.progress;
  // GNSS panel: opens by itself at departure (closes after 10 s), or on demand.
  const [gnss, setGnss] = useState<'auto' | 'open' | 'closed'>('auto');
  const sky = useGnss(p.position, gnss !== 'closed');
  const closeGnss = useCallback(() => setGnss('closed'), []);
  const limit = hud.camera?.limit ?? p.segment.speedLimit;
  const speedingAtCamera = !!hud.camera && limit !== undefined && hud.speedKmh > limit + 2;
  return (
    // Three rows: top (turn card, GNSS panel, trip stats) / middle (side
    // controls, trip rail) / bottom (road name, trip pill). The rail lives only
    // in the middle row, so it never overlaps the top or bottom, however tall
    // the top gets (lanes, "then" hint, satellite panel).
    <div className={`hud ${speedingAtCamera ? 'camera-alert' : ''}`}>
      <div className="hud-top">
        <TurnCard
          p={p}
          destination={route.destinationName}
          satellitesInUse={sky.satellites.filter((x) => x.usedInFix).length}
          gnssOpen={gnss !== 'closed'}
          onToggleGnss={() => setGnss(gnss === 'closed' ? 'open' : 'closed')}
        />
        {gnss !== 'closed' && <GnssPanel snapshot={sky} autoClose={gnss === 'auto'} onClose={closeGnss} />}
        <TripStats speedKmh={hud.speedKmh} limit={limit} drivenM={hud.drivenM} elapsedS={hud.elapsedS} />
        {hud.camera && <CameraChip distance={hud.camera.distance} limit={hud.camera.limit} speeding={speedingAtCamera} />}
        {hud.highway && gnss === 'closed' && <HighwayPanel items={hud.highway} />}
        {hud.parking && <ParkingCard options={hud.parking} />}
        {route.source === 'sample' && <div className="source-chip">{route.sourceNote}</div>}
      </div>
      <div className="hud-middle">
        <div className="side-controls">
          <RoadLevelToggle onBridge={p.segment.bridge} />
          <button
            className={`round-btn overview-btn ${hud.overview ? 'on' : ''}`}
            onClick={() => controller.setOverview(!hud.overview)}
            aria-pressed={hud.overview}
            aria-label={hud.overview ? 'Back to navigation view' : 'Show the whole route'}
          >
            <svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
              <path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5" stroke="currentColor" strokeWidth="2" fill="none" strokeLinecap="round" />
            </svg>
            <span className="btn-cap">{hud.overview ? 'Back' : 'Overview'}</span>
          </button>
          <button
            className={`round-btn ${hud.muted ? '' : 'on'}`}
            onClick={() => controller.setMuted(!hud.muted)}
            aria-pressed={!hud.muted}
            aria-label={hud.muted ? 'Unmute voice guidance' : 'Mute voice guidance'}
          >
            <svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true">
              <path d="M4 9h4l5-4v14l-5-4H4z" fill="currentColor" />
              {hud.muted ? (
                <path d="M16 9l5 6M21 9l-5 6" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
              ) : (
                <path d="M16 8.5a5 5 0 0 1 0 7M18.5 6a8.5 8.5 0 0 1 0 12" stroke="currentColor" strokeWidth="2" fill="none" strokeLinecap="round" />
              )}
            </svg>
            <span className="btn-cap">{hud.muted ? 'Muted' : 'Voice'}</span>
          </button>
        </div>
        <ProgressRail route={route} travelled={p.travelled} />
        {config.debug && <DebugOverlay controller={controller} parked={hud.parked} />}
      </div>
      <div className="hud-bottom">
        <div className="hud-bottom-row">{p.road && !p.arrived && <div className="road-chip">{p.road}</div>}</div>
        <BottomBar
          remainingM={p.remaining}
          remainingS={p.remainingTime}
          etaMs={hud.etaMs}
          rate={hud.rate}
          paused={hud.paused}
          batterySaver={batterySaver}
          onRate={(r) => controller.setRate(r)}
          onPause={(x) => controller.setPaused(x)}
          onBatterySaver={setBatterySaver}
          onEnd={onEnd}
        />
      </div>
    </div>
  );
}

/** Satellite snapshot, refreshed once a second while the panel is visible. */
function useGnss(position: [number, number], live: boolean): GnssSnapshot {
  const pos = useRef(position);
  useEffect(() => {
    pos.current = position;
  });
  const [snap, setSnap] = useState(() => simulatedSky(position, Date.now()));
  useEffect(() => {
    if (!live) return;
    const t = setInterval(() => setSnap(simulatedSky(pos.current, Date.now())), 1000);
    return () => clearInterval(t);
  }, [live]);
  return snap;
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
  onSelect: (i: number) => void;
  onBack: () => void;
  batterySaver: boolean;
  setBatterySaver: (v: boolean) => void;
  themeMode: ThemeMode;
  setThemeMode: (m: ThemeMode) => void;
  mapReady: boolean;
}

function HomeSheet({ phase, onChoose, onStart, onSelect, onBack, batterySaver, setBatterySaver, themeMode, setThemeMode, mapReady }: HomeProps) {
  const [originId, setOriginId] = useState(PRESETS[0]!.id);
  const origin = (PRESETS.find((p) => p.id === originId) ?? PRESETS[0]!).from;
  const near = useMemo<[number, number]>(() => [origin.lon, origin.lat], [origin]);
  if (phase.kind === 'preview') {
    const r = phase.routes[phase.selected]!;
    const tags = routeTags(phase.routes);
    return (
      <section className="sheet">
        <h2>{r.label}</h2>
        <div className="route-options" role="radiogroup" aria-label="Route options">
          {phase.routes.map((opt, i) => {
            const d = formatDistance(opt.length);
            return (
              <button
                key={opt.id}
                role="radio"
                aria-checked={i === phase.selected}
                className={`route-opt ${i === phase.selected ? 'on' : ''}`}
                onClick={() => onSelect(i)}
              >
                <span className="ro-tags">
                  {(tags[i]!.length ? tags[i]! : [{ label: phase.routes.length > 1 ? 'Alternative' : 'Route', kind: 'none' }]).map((t) => (
                    <i key={t.label} className={`ro-tag t-${t.kind}`}>
                      {t.label}
                    </i>
                  ))}
                </span>
                <b className="ro-time">{formatDuration(opt.duration)}</b>
                <span className="ro-km">
                  {d.value} {d.unit}
                </span>
                <span className="ro-meta">
                  <span title="Traffic lights (OpenStreetMap)">🚦 {opt.signals.length}</span>
                  {routeHasToll(opt) && <span className="ro-toll">Toll</span>}
                </span>
                {opt.summary && <span className="ro-via">via {opt.summary}</span>}
              </button>
            );
          })}
        </div>
        <p className="sheet-meta">
          {r.steps.length - 1} maneuvers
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
      <p className="sheet-meta">Search a destination or pick a demo trip. Drives are simulated on real Valhalla routes.</p>
      <SearchBox
        near={near}
        disabled={!mapReady || phase.kind === 'loading'}
        onPick={(h) =>
          onChoose({
            id: `search-${h.lon},${h.lat}`,
            label: `${origin.name} → ${h.name}`,
            via: KIND_LABEL[h.kind] ?? h.kind,
            from: origin,
            to: { name: h.name, lon: h.lon, lat: h.lat },
          })
        }
      />
      <label className="origin">
        From
        <select value={originId} onChange={(e) => setOriginId(e.target.value)}>
          {PRESETS.map((p) => (
            <option key={p.id} value={p.id}>
              {p.from.name}
            </option>
          ))}
        </select>
      </label>
      <div className="sheet-sub">Demo trips</div>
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
      <div className="theme-picker" role="radiogroup" aria-label="Map theme">
        {(['auto', 'day', 'night'] as ThemeMode[]).map((m) => (
          <button
            key={m}
            role="radio"
            aria-checked={themeMode === m}
            className={themeMode === m ? 'on' : ''}
            onClick={() => setThemeMode(m)}
            title={m === 'auto' ? 'Dark after sunset or when your device is in dark mode' : undefined}
          >
            {m === 'night' ? 'Night' : m === 'day' ? 'Day' : 'Auto'}
          </button>
        ))}
      </div>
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

type ThemeMode = ThemeId | 'auto';
const THEME_KEY = 'orbit.theme';

/** "auto" unless the user picked Day or Night (remembered per browser). */
function useThemeMode(): [ThemeMode, (m: ThemeMode) => void] {
  const [mode, setMode] = useState<ThemeMode>(() => {
    try {
      const v = localStorage.getItem(THEME_KEY);
      if (v === 'night' || v === 'day' || v === 'auto') return v;
    } catch {
      /* storage unavailable */
    }
    return 'auto';
  });
  const set = useCallback((m: ThemeMode) => {
    setMode(m);
    try {
      localStorage.setItem(THEME_KEY, m);
    } catch {
      /* storage unavailable */
    }
  }, []);
  return [mode, set];
}

/**
 * "auto": dark when it is actually dark outside (sunset → sunrise at the map's
 * region) or when the device is in dark mode; light otherwise. Re-checked every
 * minute and whenever the device setting changes.
 */
function useEffectiveTheme(mode: ThemeMode): ThemeId {
  const [, tick] = useState(0);
  const [systemDark, setSystemDark] = useState(() => globalThis.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false);
  useEffect(() => {
    if (mode !== 'auto') return;
    const mq = globalThis.matchMedia?.('(prefers-color-scheme: dark)');
    const onChange = () => setSystemDark(!!mq?.matches);
    mq?.addEventListener('change', onChange);
    const t = setInterval(() => tick((x) => x + 1), 60_000);
    return () => {
      clearInterval(t);
      mq?.removeEventListener('change', onChange);
    };
  }, [mode]);
  if (mode !== 'auto') return mode;
  const [w, s, e, n] = config.regionBounds;
  return systemDark || isNight(new Date(), (s + n) / 2, (w + e) / 2) ? 'night' : 'day';
}
