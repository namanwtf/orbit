import { formatDistance } from '../nav/progress';

interface Props {
  speedKmh: number;
  limit?: number;
  drivenM: number;
  elapsedS: number;
}

function clock(s: number): string {
  const t = Math.max(0, Math.floor(s));
  const h = Math.floor(t / 3600);
  const m = Math.floor((t % 3600) / 60);
  const sec = t % 60;
  const mm = String(m).padStart(2, '0');
  const ss = String(sec).padStart(2, '0');
  return h ? `${h}:${mm}:${ss}` : `${mm}:${ss}`;
}

/**
 * Pill under the turn card: current speed in a ring (red when over the posted
 * limit), the limit sign from OSM maxspeed, distance driven and elapsed time.
 */
export function TripStats({ speedKmh, limit, drivenM, elapsedS }: Props) {
  const v = Math.round(speedKmh);
  const over = limit !== undefined && v > limit + 2;
  const ratio = Math.min(1, v / Math.max(limit ?? 80, 20));
  const C = 2 * Math.PI * 26;
  const d = formatDistance(drivenM);
  return (
    <div className={`trip-stats ${over ? 'over' : ''}`}>
      <div className="speed-ring" aria-label={`Speed ${v} kilometres per hour`}>
        <svg viewBox="0 0 60 60" width="60" height="60" aria-hidden="true">
          <circle cx="30" cy="30" r="26" className="ring-bg" />
          <circle
            cx="30"
            cy="30"
            r="26"
            className="ring-fg"
            strokeDasharray={`${C * ratio} ${C}`}
            transform="rotate(-90 30 30)"
          />
        </svg>
        <span className="speed-value">{v}</span>
        <span className="speed-unit">km/h</span>
      </div>
      {limit !== undefined ? (
        <div className="speed-limit" aria-label={`Speed limit ${limit}`}>
          {limit}
        </div>
      ) : (
        <div className="speed-limit unknown" title="No speed limit in OpenStreetMap for this road">
          –
        </div>
      )}
      <div className="stat">
        <b>
          {d.value}
          <small>{d.unit}</small>
        </b>
        <span>Driven</span>
      </div>
      <div className="stat">
        <b>{clock(elapsedS)}</b>
        <span>Elapsed</span>
      </div>
    </div>
  );
}
