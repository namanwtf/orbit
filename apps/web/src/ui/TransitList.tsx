import { formatClock, formatDuration } from '../nav/progress';
import type { TransitItinerary, TransitLeg } from '../transit/motis';

const MODE_ICON: Record<string, string> = {
  BUS: '🚌',
  COACH: '🚌',
  TRAM: '🚋',
  SUBWAY: 'Ⓜ',
  METRO: 'Ⓜ',
  SUBURBAN: '🚆',
  RAIL: '🚆',
  REGIONAL_RAIL: '🚆',
  REGIONAL_FAST_RAIL: '🚆',
  HIGHSPEED_RAIL: '🚄',
  LONG_DISTANCE: '🚄',
  NIGHT_RAIL: '🚆',
  FERRY: '⛴',
  AIRPLANE: '✈',
  CABLE_CAR: '🚡',
  AREAL_LIFT: '🚡',
  FUNICULAR: '🚞',
};

function LegChip({ leg }: { leg: TransitLeg }) {
  if (leg.isWalk) {
    return (
      <span className="leg-walk" title={`Walk ${Math.round(leg.durationS / 60)} min`}>
        🚶 {Math.max(1, Math.round(leg.durationS / 60))}
      </span>
    );
  }
  return (
    <span className="leg-line" style={{ background: leg.color, color: leg.textColor }} title={`${leg.line ?? leg.mode} → ${leg.headsign ?? leg.to.name}`}>
      <span aria-hidden="true">{MODE_ICON[leg.mode] ?? '•'}</span> {leg.line ?? leg.mode.toLowerCase()}
    </span>
  );
}

interface Props {
  status: 'loading' | 'ok' | 'error';
  items: TransitItinerary[];
  hidden: number;
  selected: number;
  onSelect: (i: number) => void;
  error?: string;
}

/** Public-transport itineraries (MOTIS): time window, duration, changes, line badges, steps. */
export function TransitList({ status, items, hidden, selected, onSelect, error }: Props) {
  if (status === 'loading') return <p className="sheet-meta">Finding public transport…</p>;
  if (status === 'error') return <p className="error">Transit routing unavailable: {error}</p>;
  if (!items.length) {
    return (
      <div className="transit-empty">
        <b>No good public-transport options here yet.</b>
        <span>
          {hidden > 0 ? `${hidden} long-distance option${hidden > 1 ? 's were' : ' was'} hidden. ` : ''}
          Timetables for this area are missing from the open transit data. Orbit uses open GTFS feeds — adding the local feed fixes it for everyone.
        </span>
      </div>
    );
  }
  const it = items[selected]!;
  return (
    <>
      <div className="transit-options" role="radiogroup" aria-label="Public transport options">
        {items.map((x, i) => (
          <button key={i} role="radio" aria-checked={i === selected} className={`transit-opt ${i === selected ? 'on' : ''}`} onClick={() => onSelect(i)}>
            <span className="to-head">
              <b>{formatDuration(x.durationS)}</b>
              <span>
                {formatClock(x.start)} – {formatClock(x.end)}
              </span>
            </span>
            <span className="to-legs">
              {x.legs.map((l, k) => (
                <LegChip key={k} leg={l} />
              ))}
            </span>
            <span className="to-meta">
              {x.transfers === 0 ? 'Direct' : `${x.transfers} change${x.transfers > 1 ? 's' : ''}`} · walk {Math.round(x.walkS / 60)} min
            </span>
          </button>
        ))}
      </div>
      <ol className="transit-steps">
        {it.legs.map((l, k) => (
          <li key={k} className={l.isWalk ? 'walk' : 'ride'} style={{ ['--leg' as string]: l.color }}>
            <span className="ts-time">{formatClock(l.start)}</span>
            <span className="ts-body">
              {l.isWalk ? (
                <>
                  Walk {Math.max(1, Math.round(l.durationS / 60))} min{l.distanceM ? ` (${Math.round(l.distanceM)} m)` : ''} to <b>{l.to.name}</b>
                </>
              ) : (
                <>
                  <LegChip leg={l} /> towards {l.headsign ?? l.to.name}
                  <small>
                    {l.from.name}
                    {l.from.track ? ` · platform ${l.from.track}` : ''} → {l.to.name} · {l.stops} stop{l.stops === 1 ? '' : 's'}
                    {l.realTime ? ' · live' : ''}
                    {l.agency ? ` · ${l.agency}` : ''}
                  </small>
                </>
              )}
            </span>
          </li>
        ))}
      </ol>
      <p className="transit-attr">Public transport: Transitous (MOTIS) · timetables © their publishers (open GTFS)</p>
    </>
  );
}
