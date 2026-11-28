/**
 * "Simulate drive": moves a virtual car along a NavRoute with a plausible
 * speed profile — road-class speed caps, the posted limit when known, braking
 * before turns and short stops at some junctions (stand-ins for red lights, so
 * the zero-render "parked" path gets exercised).
 */
import { segmentAt, type NavRoute, type NavStep, type RoadClass } from './route';

/** Simulation caps in km/h: well below free-flow on purpose (Delhi traffic). */
const CLASS_CAP: Record<RoadClass, number> = {
  motorway: 80,
  trunk: 65,
  primary: 50,
  secondary: 42,
  tertiary: 35,
  unclassified: 30,
  residential: 22,
  service_other: 15,
};

const ACCEL = 1.6; // m/s²
const DECEL = 2.4; // m/s²
const STOP_SECONDS = 6;

/** Speed (km/h) the car should have *at* a maneuver of this kind. */
export function maneuverSpeed(step: NavStep): number {
  const m = step.modifier ?? '';
  switch (step.type) {
    case 'arrive':
      return 0;
    case 'rotary':
    case 'roundabout':
    case 'exit rotary':
    case 'exit roundabout':
      return 22;
    case 'continue':
    case 'new name':
    case 'notification':
      return m.includes('slight') || m === 'straight' || !m ? 70 : 30;
    case 'fork':
    case 'on ramp':
    case 'off ramp':
    case 'merge':
      return 45;
  }
  if (m === 'uturn') return 10;
  if (m.startsWith('sharp')) return 12;
  if (m.startsWith('slight')) return 38;
  if (m === 'straight') return 70;
  return 18; // left / right
}

/** Deterministic "red light": stop at every third plain left/right turn. */
function isSignalStop(step: NavStep): boolean {
  return step.type === 'turn' && (step.modifier === 'left' || step.modifier === 'right') && step.index % 3 === 1;
}

export interface SimState {
  /** Distance along route (m). */
  d: number;
  /** Speed (m/s). */
  v: number;
  /** Simulation clock (s since start). */
  t: number;
  /** Sim time until which the car stays stopped. */
  holdUntil: number;
  done: boolean;
}

export class DriveSimulator {
  state: SimState = { d: 0, v: 0, t: 0, holdUntil: 2, done: false };
  private stoppedAt = new Set<number>();

  constructor(
    private readonly route: NavRoute,
    startAt = 0,
  ) {
    this.state.d = Math.min(Math.max(0, startAt), route.length);
    // Don't replay red lights we've skipped past.
    for (const s of route.steps) if (s.at < this.state.d) this.stoppedAt.add(s.index);
  }

  /** Cruise target at distance d, km/h. */
  private cruise(d: number): number {
    const { segment } = segmentAt(this.route, d);
    let cap = CLASS_CAP[segment.roadClass];
    if (segment.use === 'ramp' || segment.use === 'turn_channel') cap = Math.min(cap, 40);
    if (segment.speedLimit) cap = Math.min(cap, segment.speedLimit);
    return Math.min(cap, segment.speed);
  }

  /** Highest speed (m/s) allowed at d given the maneuvers ahead (braking curve). */
  private allowed(d: number): number {
    let vmax = this.cruise(d) / 3.6;
    for (const step of this.route.steps) {
      if (step.at <= d + 0.5) continue;
      const dist = step.at - d;
      if (dist > 400) break;
      const vTurn = (isSignalStop(step) && !this.stoppedAt.has(step.index) ? 0 : maneuverSpeed(step)) / 3.6;
      vmax = Math.min(vmax, Math.sqrt(vTurn * vTurn + 2 * DECEL * Math.max(0, dist - 2)));
    }
    return vmax;
  }

  /** Advance by dt simulated seconds. */
  step(dt: number): SimState {
    const s = this.state;
    if (s.done) return s;
    s.t += dt;
    if (s.t < s.holdUntil) {
      s.v = 0;
      return s;
    }
    const target = this.allowed(s.d);
    s.v = s.v < target ? Math.min(target, s.v + ACCEL * dt) : Math.max(target, s.v - DECEL * dt);
    // Creep forward when the braking curve has brought us to ~0 short of a stop line.
    const v = Math.max(s.v, 1.2);
    s.d = Math.min(this.route.length, s.d + v * dt);

    // Red light: stop when we reach a signal maneuver we haven't stopped at yet.
    for (const step of this.route.steps) {
      if (step.at > s.d) break;
      if (isSignalStop(step) && !this.stoppedAt.has(step.index) && s.d - step.at < 15) {
        this.stoppedAt.add(step.index);
        s.d = step.at;
        s.v = 0;
        s.holdUntil = s.t + STOP_SECONDS;
        return s;
      }
    }
    if (s.d >= this.route.length - 0.5) {
      s.d = this.route.length;
      s.v = 0;
      s.done = true;
    }
    return s;
  }

  /** Is the car parked, and if so for how many more simulated seconds? */
  parkedFor(): number {
    const s = this.state;
    if (s.done) return Infinity;
    return s.t < s.holdUntil ? s.holdUntil - s.t : 0;
  }
}
