/**
 * Maneuver glyphs drawn as SVG (no icon font, no image requests).
 * Valhalla's OSRM output gives a type + modifier; driving side matters for
 * roundabouts and U-turns (India drives on the left → clockwise roundabouts).
 */
interface Props {
  type: string;
  modifier?: string;
  drivingSide?: 'left' | 'right';
  size?: number;
  className?: string;
  /** Draw a faint junction (the roads around the turn) behind the arrow. */
  junction?: boolean;
}

/** Turn angle in degrees (negative = left) for a modifier. */
function angleFor(modifier: string | undefined): number {
  switch (modifier) {
    case 'sharp left':
      return -135;
    case 'left':
      return -90;
    case 'slight left':
      return -40;
    case 'slight right':
      return 40;
    case 'right':
      return 90;
    case 'sharp right':
      return 135;
    default:
      return 0;
  }
}

/** Arrow that goes straight up from the bottom and then bends by `angle`. */
function bentArrow(angle: number): { path: string; head: string } {
  const sx = 24;
  const sy = 42;
  const kx = 24;
  const ky = 24;
  const rad = (angle * Math.PI) / 180;
  const len = 14;
  const ex = kx + Math.sin(rad) * len;
  const ey = ky - Math.cos(rad) * len;
  const path = `M${sx} ${sy} L${kx} ${ky} L${ex.toFixed(1)} ${ey.toFixed(1)}`;
  const h = 7;
  const a1 = rad + Math.PI * 0.8;
  const a2 = rad - Math.PI * 0.8;
  const head = `M${(ex + Math.sin(a1) * h).toFixed(1)} ${(ey - Math.cos(a1) * h).toFixed(1)} L${ex.toFixed(1)} ${ey.toFixed(1)} L${(ex + Math.sin(a2) * h).toFixed(1)} ${(ey - Math.cos(a2) * h).toFixed(1)}`;
  return { path, head };
}

export function ManeuverIcon({ type, modifier, drivingSide = 'left', size = 56, className, junction = false }: Props) {
  const stroke = { fill: 'none', stroke: 'currentColor', strokeWidth: 4.5, strokeLinecap: 'round' as const, strokeLinejoin: 'round' as const };
  let body: React.ReactNode;

  if (type === 'arrive') {
    body = (
      <>
        <path d="M14 42 V8" {...stroke} />
        <path d="M15 9 H36 L31 16 L36 23 H15 Z" fill="currentColor" />
      </>
    );
  } else if (type === 'depart') {
    body = (
      <>
        <circle cx="24" cy="38" r="5" fill="currentColor" />
        <path d="M24 32 V10 M16 18 L24 10 L32 18" {...stroke} />
      </>
    );
  } else if (type.includes('rotary') || type.includes('roundabout')) {
    // Clockwise in left-hand traffic, counter-clockwise otherwise.
    const cw = drivingSide === 'left';
    const exitAngle = angleFor(modifier) || (cw ? -90 : 90);
    const r = 9;
    const ex = 24 + Math.sin((exitAngle * Math.PI) / 180) * r;
    const ey = 22 - Math.cos((exitAngle * Math.PI) / 180) * r;
    const ox = 24 + Math.sin((exitAngle * Math.PI) / 180) * 21;
    const oy = 22 - Math.cos((exitAngle * Math.PI) / 180) * 21;
    body = (
      <>
        <circle cx="24" cy="22" r={r} {...stroke} strokeWidth={3} opacity={0.5} />
        <path d={`M24 44 V31`} {...stroke} />
        <path
          d={`M24 31 A${r} ${r} 0 ${exitAngle * (cw ? -1 : 1) > 0 ? 0 : 1} ${cw ? 1 : 0} ${ex.toFixed(1)} ${ey.toFixed(1)} L${ox.toFixed(1)} ${oy.toFixed(1)}`}
          {...stroke}
        />
      </>
    );
  } else if (modifier === 'uturn') {
    const left = drivingSide === 'left' ? false : true; // U-turn towards the centre of the road
    const d = left ? 'M30 42 V20 A8 8 0 0 0 14 20 V30' : 'M18 42 V20 A8 8 0 0 1 34 20 V30';
    const head = left ? 'M8 24 L14 31 L20 24' : 'M28 24 L34 31 L40 24';
    body = (
      <>
        <path d={d} {...stroke} />
        <path d={head} {...stroke} />
      </>
    );
  } else {
    let angle = angleFor(modifier);
    if (type === 'fork' || type === 'off ramp' || type === 'on ramp' || type === 'merge') {
      angle = Math.sign(angle) * Math.min(Math.abs(angle) || 0, 40);
    }
    const { path, head } = bentArrow(angle);
    body = (
      <>
        {type === 'fork' && <path d="M24 24 L24 8" {...stroke} opacity={0.35} />}
        <path d={path} {...stroke} />
        <path d={head} {...stroke} />
      </>
    );
  }

  const showJunction = junction && type !== 'arrive' && type !== 'depart' && !type.includes('rotary') && !type.includes('roundabout');
  return (
    <svg viewBox="0 0 48 48" width={size} height={size} className={className} aria-hidden="true">
      {showJunction && (
        <path d="M24 47 V1 M1 24 H47" stroke="currentColor" strokeOpacity={0.16} strokeWidth={10} strokeLinecap="butt" fill="none" />
      )}
      {body}
    </svg>
  );
}

/** Small arrow for a single lane indication ("left", "slight right", "straight", "merge_to_left"…). */
export function LaneArrow({ indication, size = 26 }: { indication: string; size?: number }) {
  const ind = indication.replace(/_/g, ' ');
  if (ind === 'uturn' || ind === 'reverse') return <ManeuverIcon type="turn" modifier="uturn" size={size} />;
  if (ind === 'none' || ind === '' || ind === 'straight' || ind === 'through') {
    return <ManeuverIcon type="continue" modifier="straight" size={size} />;
  }
  if (ind.startsWith('merge to')) {
    return <ManeuverIcon type="merge" modifier={ind.endsWith('left') ? 'slight left' : 'slight right'} size={size} />;
  }
  return <ManeuverIcon type="turn" modifier={ind} size={size} />;
}
