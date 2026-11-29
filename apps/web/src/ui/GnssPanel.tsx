import { useEffect, useMemo, useState } from 'react';
import { CONSTELLATION_COLORS, CONSTELLATION_ORDER, type GnssSnapshot, type SatelliteInfo } from '../gnss/types';

const AUTO_CLOSE_S = 10;
const TABLE_ROWS = 6;

interface Props {
  snapshot: GnssSnapshot;
  onClose: () => void;
  /** Start the auto-close countdown (when opened automatically at departure). */
  autoClose: boolean;
}

/**
 * Satellite status panel shown under the turn card: a skyplot, the strongest
 * satellites in a table, and a summary line. Opens at departure and closes
 * itself after 10 s, or on demand from the satellite button on the turn card.
 */
export function GnssPanel({ snapshot, onClose, autoClose }: Props) {
  const [left, setLeft] = useState(AUTO_CLOSE_S);
  useEffect(() => {
    if (!autoClose) return;
    const t = setInterval(() => setLeft((s) => s - 1), 1000);
    return () => clearInterval(t);
  }, [autoClose]);
  useEffect(() => {
    if (autoClose && left <= 0) onClose();
  }, [autoClose, left, onClose]);

  const sats = snapshot.satellites;
  const used = sats.filter((s) => s.usedInFix);
  const counts = useMemo(() => {
    const c = new Map<string, { used: number; seen: number }>();
    for (const s of sats) {
      const x = c.get(s.constellation) ?? { used: 0, seen: 0 };
      x.seen++;
      if (s.usedInFix) x.used++;
      c.set(s.constellation, x);
    }
    return c;
  }, [sats]);
  const rows = useMemo(
    () =>
      [...sats]
        // Satellites in use first, India's NavIC ahead of the rest, then by signal.
        .sort(
          (a, b) =>
            Number(b.usedInFix) - Number(a.usedInFix) ||
            Number(b.constellation === 'NavIC') - Number(a.constellation === 'NavIC') ||
            b.cn0DbHz - a.cn0DbHz,
        )
        .slice(0, TABLE_ROWS),
    [sats],
  );
  const navic = counts.get('NavIC');

  return (
    <section className="gnss" aria-label="Satellite status">
      <header className="gnss-head">
        <div>
          <div className="gnss-title">Satellite positioning</div>
          <div className="gnss-sub">
            NavIC · GPS · Galileo · BeiDou · GLONASS
            {snapshot.source === 'simulated' && (
              <span className="gnss-sim" title="Browsers don't expose satellite data. The Android app reads it from GnssStatus.">
                Simulated
              </span>
            )}
          </div>
        </div>
        <button className="gnss-close" onClick={onClose}>
          Close{autoClose ? ` (${Math.max(0, left)}s)` : ''}
        </button>
      </header>
      <div className="gnss-body">
        <SkyPlot sats={sats} />
        <table className="gnss-table">
          <thead>
            <tr>
              <th>System</th>
              <th>ID</th>
              <th>Az</th>
              <th>Elev</th>
              <th>MHz</th>
              <th>Fix</th>
              <th>Signal</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((s) => (
              <tr key={`${s.constellation}-${s.svid}`}>
                <td>
                  <i className="gnss-dot" style={{ background: CONSTELLATION_COLORS[s.constellation] }} />
                  {s.constellation}
                </td>
                <td>{s.svid}</td>
                <td>{s.azimuthDeg.toFixed(0)}°</td>
                <td>{s.elevationDeg.toFixed(0)}°</td>
                <td>{s.carrierMHz.toFixed(1)}</td>
                <td>{s.usedInFix ? 'Yes' : '—'}</td>
                <td>
                  <span className="gnss-bar" aria-label={`${s.cn0DbHz} dB-Hz`}>
                    <span style={{ width: `${Math.min(100, Math.max(5, ((s.cn0DbHz - 10) / 38) * 100))}%` }} />
                  </span>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <footer className="gnss-foot">
        <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
          <path d="M5 12l7-7 3 3-7 7zM14 3l7 7M3 14l7 7M16 16a4 4 0 0 0 4-4" stroke="currentColor" strokeWidth="1.8" fill="none" strokeLinecap="round" />
        </svg>
        <span>
          Using <b>{used.length}</b> of {sats.length} satellites
          {navic ? (
            <>
              {' '}
              · <b className="navic">{navic.used}</b> NavIC
            </>
          ) : null}
        </span>
        <span className="gnss-legend">
          {CONSTELLATION_ORDER.filter((c) => counts.has(c)).map((c) => (
            <span key={c}>
              <i className="gnss-dot" style={{ background: CONSTELLATION_COLORS[c] }} />
              {counts.get(c)!.used}
            </span>
          ))}
        </span>
      </footer>
    </section>
  );
}

/** Polar sky view: centre = straight up, rings at 60° and 30° elevation, north up. */
function SkyPlot({ sats }: { sats: SatelliteInfo[] }) {
  const R = 52;
  const c = 60;
  const pos = (s: SatelliteInfo) => {
    const r = ((90 - s.elevationDeg) / 90) * R;
    const a = (s.azimuthDeg * Math.PI) / 180;
    return { x: c + r * Math.sin(a), y: c - r * Math.cos(a) };
  };
  return (
    <svg className="skyplot" viewBox="0 0 120 120" role="img" aria-label="Sky plot of visible satellites">
      <circle cx={c} cy={c} r={R} className="sky-ring" />
      <circle cx={c} cy={c} r={(R * 2) / 3} className="sky-ring faint" />
      <circle cx={c} cy={c} r={R / 3} className="sky-ring faint" />
      <line x1={c} y1={c - R} x2={c} y2={c + R} className="sky-ring faint" />
      <line x1={c - R} y1={c} x2={c + R} y2={c} className="sky-ring faint" />
      <text x={c} y={6} className="sky-n">N</text>
      {sats.map((s) => {
        const p = pos(s);
        const col = CONSTELLATION_COLORS[s.constellation];
        return (
          <circle
            key={`${s.constellation}-${s.svid}`}
            cx={p.x}
            cy={p.y}
            r={s.constellation === 'NavIC' ? 3.6 : 3}
            fill={s.usedInFix ? col : 'transparent'}
            stroke={col}
            strokeWidth={1.2}
          />
        );
      })}
    </svg>
  );
}
