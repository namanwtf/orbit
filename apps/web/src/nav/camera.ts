/**
 * Navigation camera: heading-up, zoom set by speed, extra tilt and zoom when a
 * maneuver is close. All targets are low-pass filtered with time constants so
 * the camera glides instead of jumping, independent of the frame rate.
 */
import { angleDelta, pointAlong, type LngLat } from './geo';
import type { NavRoute } from './route';

export interface CameraPose {
  center: LngLat;
  bearing: number;
  zoom: number;
  pitch: number;
}

export interface CameraInput {
  route: NavRoute;
  d: number;
  /** m/s */
  speed: number;
  distanceToManeuver: number;
}

const clamp = (x: number, a: number, b: number) => Math.min(b, Math.max(a, x));
const smooth = (dt: number, tau: number) => 1 - Math.exp(-dt / tau);

export function targetPose({ route, d, speed, distanceToManeuver }: CameraInput): CameraPose {
  const here = pointAlong(route.line, route.cum, d);
  // Look a little ahead for the heading so small kinks in the line don't wobble the map.
  const ahead = pointAlong(route.line, route.cum, Math.min(route.length, d + 30));
  const bearing = d + 30 <= route.length ? bearingBetween(here.point, ahead.point, here.bearing) : here.bearing;

  const kmh = speed * 3.6;
  // 18 when crawling → 15.6 at highway speed.
  let zoom = 18 - clamp((kmh - 15) / 65, 0, 1) * 2.4;
  let pitch = 45;
  if (distanceToManeuver < 250) {
    const k = 1 - distanceToManeuver / 250;
    zoom += 0.7 * k;
    pitch = 45 + 15 * k; // tilt up to 60° approaching the turn
  }
  return { center: here.point, bearing, zoom, pitch };
}

function bearingBetween(a: LngLat, b: LngLat, fallback: number): number {
  const dx = (b[0] - a[0]) * Math.cos((a[1] * Math.PI) / 180);
  const dy = b[1] - a[1];
  if (Math.abs(dx) + Math.abs(dy) < 1e-9) return fallback;
  return ((Math.atan2(dx, dy) * 180) / Math.PI + 360) % 360;
}

export class CameraSmoother {
  private pose: CameraPose | null = null;

  reset(): void {
    this.pose = null;
  }

  /** Move the current pose toward `target`; dt in real seconds. */
  update(target: CameraPose, dt: number, easeCenter = false): CameraPose {
    if (!this.pose) {
      this.pose = { ...target };
      return this.pose;
    }
    const p = this.pose;
    if (easeCenter) {
      // Overview in/out: glide the centre too (normally it is locked to the car).
      const kc = smooth(dt, 0.35);
      const lng = p.center[0] + (target.center[0] - p.center[0]) * kc;
      const lat = p.center[1] + (target.center[1] - p.center[1]) * kc;
      p.bearing = (p.bearing + angleDelta(p.bearing, target.bearing) * smooth(dt, 0.3) + 360) % 360;
      p.zoom += (target.zoom - p.zoom) * smooth(dt, 0.35);
      p.pitch += (target.pitch - p.pitch) * smooth(dt, 0.35);
      p.center = [lng, lat];
      return p;
    }
    const kb = smooth(dt, 0.45);
    const kz = smooth(dt, 1.2);
    p.center = target.center; // the car itself is never smoothed: it must sit on the line
    p.bearing = (p.bearing + angleDelta(p.bearing, target.bearing) * kb + 360) % 360;
    p.zoom += (target.zoom - p.zoom) * kz;
    p.pitch += (target.pitch - p.pitch) * kz;
    return p;
  }

  /** True when another frame would visibly change the camera. */
  settled(target: CameraPose): boolean {
    if (!this.pose) return false;
    return (
      Math.abs(angleDelta(this.pose.bearing, target.bearing)) < 0.2 &&
      Math.abs(this.pose.zoom - target.zoom) < 0.01 &&
      Math.abs(this.pose.pitch - target.pitch) < 0.2
    );
  }
}
