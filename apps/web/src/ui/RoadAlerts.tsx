import { formatDistance } from '../nav/progress';
import type { RouteFeature, RouteFeatures } from '../nav/roadFeatures';

const KIND: Record<string, { icon: string; label: string }> = {
  toll: { icon: '₹', label: 'Toll' },
  exit: { icon: '↗', label: 'Exit' },
  services: { icon: '☕', label: 'Services' },
  rest_area: { icon: 'P', label: 'Rest area' },
};

const dist = (m: number) => {
  const d = formatDistance(m);
  return `${d.value} ${d.unit}`;
};

/** Speed camera ahead (OSM highway=speed_camera); red when over the limit. */
export function CameraChip({ distance, limit, sign, speeding }: { distance: number; limit?: number; sign?: string; speeding: boolean }) {
  return (
    <div className={`camera-chip ${speeding ? 'speeding' : ''}`} role="status">
      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
        <rect x="3" y="7" width="13" height="10" rx="2" fill="currentColor" />
        <path d="M16 10l5-3v10l-5-3z" fill="currentColor" />
      </svg>
      <span>
        Camera <b>{dist(distance)}</b>
        {sign ? ` · ${sign}` : limit ? ` · ${limit} km/h` : ''}
      </span>
    </div>
  );
}

/** Next tolls / exits / services while on a motorway or trunk road. */
export function HighwayPanel({ items }: { items: { feature: RouteFeature; distance: number }[] }) {
  return (
    <div className="highway-panel" aria-label="Ahead on this highway">
      {items.map(({ feature, distance }) => {
        const k = KIND[feature.kind] ?? { icon: '•', label: feature.kind };
        const ref = feature.extra.replace(/^exit\s*/i, '');
        const name =
          feature.kind === 'exit'
            ? [ref && `Exit ${ref}`, feature.label && !feature.label.toLowerCase().includes(ref.toLowerCase() || '\u0000') ? feature.label : '']
                .filter(Boolean)
                .join(' · ')
            : feature.label;
        return (
          <div key={`${feature.kind}-${feature.at}`} className={`hw-row k-${feature.kind}`}>
            <span className="hw-icon" aria-hidden="true">
              {k.icon}
            </span>
            <span className="hw-name">{name || k.label}</span>
            <span className="hw-dist">{dist(distance)}</span>
          </div>
        );
      })}
    </div>
  );
}

/** Car parks near the destination (OSM amenity=parking), on the final approach. */
export function ParkingCard({ options }: { options: RouteFeatures['parking'] }) {
  return (
    <div className="parking-card" aria-label="Parking near your destination">
      <div className="pk-title">
        <span className="pk-badge">P</span> Parking near destination
      </div>
      {options.map((o) => (
        <div key={`${o.position[0]},${o.position[1]}`} className="pk-row">
          <span className="pk-name">{o.label || 'Car park'}</span>
          <span className="pk-tags">
            {o.extra
              .split(',')
              .filter((t) => t && !t.startsWith('capacity'))
              .map((t) => (
                <i key={t}>{t === 'fee' ? 'Paid' : t === 'free' ? 'Free' : t === 'underground' ? 'Underground' : t === 'multi-storey' ? 'Multi-storey' : t}</i>
              ))}
          </span>
          <span className="pk-dist">{dist(o.distanceM)}</span>
        </div>
      ))}
    </div>
  );
}
