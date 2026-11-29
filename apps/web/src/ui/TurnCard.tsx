import { maneuverTarget, maneuverVerb } from '../nav/phrases';
import { formatDistance, type TripProgress } from '../nav/progress';
import { LaneStrip } from './LaneStrip';
import { ManeuverIcon } from './ManeuverIcon';

interface Props {
  p: TripProgress;
  destination: string;
  satellitesInUse: number;
  gnssOpen: boolean;
  onToggleGnss: () => void;
}

/**
 * Top card: junction-style maneuver icon, big distance, "Turn right" and the
 * road you turn onto, lanes when OSM has them, and a "then" hint. The
 * satellite button opens the GNSS panel.
 */
export function TurnCard({ p, destination, satellitesInUse, gnssOpen, onToggleGnss }: Props) {
  const gnssButton = (
    <button
      className={`sat-btn ${gnssOpen ? 'on' : ''}`}
      onClick={onToggleGnss}
      aria-pressed={gnssOpen}
      aria-label={`Satellites: ${satellitesInUse} in use`}
      title="Satellite status"
    >
      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
        <path
          d="M6.5 9.5l4-4 3 3-4 4zM12 4l2-2 3 3-2 2M4 12l-2 2 3 3 2-2M11.5 13.5l2.5 2.5M15 21a6 6 0 0 0 6-6M15 17.5A2.5 2.5 0 0 0 17.5 15"
          stroke="currentColor"
          strokeWidth="1.7"
          fill="none"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
      <span>{satellitesInUse}</span>
    </button>
  );

  if (p.arrived || !p.next) {
    return (
      <section className="turn-card arrived" aria-live="polite">
        <ManeuverIcon type="arrive" size={52} className="turn-icon" />
        <div className="turn-main">
          <div className="turn-arrived">You have arrived</div>
          <div className="turn-street">{destination}</div>
        </div>
        {gnssButton}
      </section>
    );
  }
  const n = p.next;
  const dist = formatDistance(p.distanceToNext);
  const target = maneuverTarget(n, destination);
  return (
    <section className="turn-card" aria-live="polite">
      <div className="turn-row">
        <ManeuverIcon type={n.type} modifier={n.modifier} drivingSide={n.drivingSide} size={64} junction className="turn-icon" />
        <div className="turn-main">
          <div className="turn-line1">
            <span className="turn-distance">
              {dist.value}
              <span className="unit">{dist.unit}</span>
            </span>
            <span className="turn-verb">{maneuverVerb(n)}</span>
          </div>
          {target && <div className="turn-street">{target}</div>}
        </div>
        {gnssButton}
      </div>
      {p.lanes && <LaneStrip lanes={p.lanes} distance={p.distanceToLanes} />}
      {p.then && (
        <div className="turn-then">
          Then
          <ManeuverIcon type={p.then.type} modifier={p.then.modifier} drivingSide={p.then.drivingSide} size={20} />
          <span>{maneuverVerb(p.then)}</span>
        </div>
      )}
    </section>
  );
}
