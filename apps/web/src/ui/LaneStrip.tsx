import type { Lane } from '../nav/route';
import { LaneArrow } from './ManeuverIcon';

/**
 * Lane guidance from Valhalla (OSM turn:lanes). Lanes you can take are bright,
 * the preferred ones get the accent background; others are dimmed.
 * For each lane we draw the indication that matches the route when there is
 * one, else the lane's first indication.
 */
export function LaneStrip({ lanes, distance }: { lanes: Lane[]; distance?: number }) {
  return (
    <div className="lane-strip" role="img" aria-label={describe(lanes)}>
      {lanes.map((lane, i) => {
        const ind = lane.valid ? (lane.validIndication ?? lane.indications[0] ?? 'straight') : (lane.indications[0] ?? 'straight');
        const cls = lane.active ? 'lane active' : lane.valid ? 'lane valid' : 'lane';
        return (
          <div key={i} className={cls}>
            {lane.indications.length === 0 && !lane.valid ? <span className="lane-none" /> : <LaneArrow indication={ind} />}
          </div>
        );
      })}
      {distance !== undefined && distance > 60 && <div className="lane-distance">in {Math.round(distance / 10) * 10} m</div>}
    </div>
  );
}

function describe(lanes: Lane[]): string {
  const use = lanes.map((l, i) => (l.valid ? i + 1 : null)).filter((x) => x !== null);
  return `Lane guidance: ${lanes.length} lanes, use lane${use.length > 1 ? 's' : ''} ${use.join(', ')} (counted from the left)`;
}
