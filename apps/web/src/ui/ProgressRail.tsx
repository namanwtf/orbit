import { useMemo } from 'react';
import { colorRuns } from '../nav/roadColors';
import type { NavRoute } from '../nav/route';

/**
 * Vertical trip bar on the right edge: the whole route bottom→top as colored
 * runs, the driven part in grey, the car moving up toward the flag.
 * Positions are percentages + CSS transitions, so it updates at HUD rate (5 Hz)
 * and the compositor interpolates — no per-frame JS.
 */
export function ProgressRail({ route, travelled }: { route: NavRoute; travelled: number }) {
  const runs = useMemo(() => colorRuns(route.segments), [route]);
  const L = route.length || 1;
  const f = Math.min(1, travelled / L);
  return (
    <div className="rail" aria-label={`${Math.round(f * 100)}% of the trip driven`}>
      <div className="rail-flag" aria-hidden="true">
        <svg viewBox="0 0 20 22" width="18" height="20">
          <path d="M4 21 V2" stroke="#e5e7eb" strokeWidth="2.2" strokeLinecap="round" />
          <path d="M5 3 H17 L14 7 L17 11 H5 Z" fill="#ef4444" />
        </svg>
      </div>
      <div className="rail-track">
        {runs.map((r, i) => (
          <div
            key={i}
            className="rail-run"
            style={{ bottom: `${(r.start / L) * 100}%`, height: `${((r.end - r.start) / L) * 100}%`, background: r.color }}
          />
        ))}
        <div className="rail-done" style={{ height: `${f * 100}%` }} />
        <div className="rail-car" style={{ bottom: `${f * 100}%` }} aria-hidden="true">
          <svg viewBox="0 0 48 48" width="22" height="22">
            <path d="M24 4 L40 42 L24 34 L8 42 Z" fill="#3b82f6" stroke="#fff" strokeWidth="4" strokeLinejoin="round" />
          </svg>
        </div>
      </div>
    </div>
  );
}
