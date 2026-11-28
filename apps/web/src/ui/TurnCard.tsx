import { formatDistance, type TripProgress } from '../nav/progress';
import { LaneStrip } from './LaneStrip';
import { ManeuverIcon } from './ManeuverIcon';

/** Top card: distance + maneuver icon + street, lane strip, and a "then" hint. */
export function TurnCard({ p, destination }: { p: TripProgress; destination: string }) {
  if (p.arrived || !p.next) {
    return (
      <section className="turn-card arrived" aria-live="polite">
        <ManeuverIcon type="arrive" size={52} className="turn-icon" />
        <div className="turn-main">
          <div className="turn-arrived">You have arrived</div>
          <div className="turn-street">{destination}</div>
        </div>
      </section>
    );
  }
  const n = p.next;
  const dist = formatDistance(p.distanceToNext);
  const street = n.type === 'arrive' ? destination : n.banner || n.name || n.ref || 'Continue';
  const exit = n.exit && (n.type.includes('rotary') || n.type.includes('roundabout')) ? `Exit ${n.exit} · ` : '';
  return (
    <section className="turn-card" aria-live="polite">
      <div className="turn-row">
        <ManeuverIcon type={n.type} modifier={n.modifier} drivingSide={n.drivingSide} size={60} className="turn-icon" />
        <div className="turn-main">
          <div className="turn-distance">
            {dist.value}
            <span className="unit">{dist.unit}</span>
          </div>
          <div className="turn-street">
            {exit}
            {street}
          </div>
        </div>
      </div>
      {p.lanes && <LaneStrip lanes={p.lanes} distance={p.distanceToLanes} />}
      {p.then && (
        <div className="turn-then">
          Then
          <ManeuverIcon type={p.then.type} modifier={p.then.modifier} drivingSide={p.then.drivingSide} size={22} />
        </div>
      )}
    </section>
  );
}
