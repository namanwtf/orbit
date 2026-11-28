/**
 * Simulated GNSS sky for the web prototype.
 *
 * Not random numbers: satellites move on circular orbits with each system's
 * real altitude, inclination, period and plane layout, and the Earth rotates
 * under them, so what's visible from Delhi (counts, elevations, NavIC sitting
 * low in the south-east and south-west) is realistic. Exact positions are not —
 * these are idealised constellations, not broadcast ephemerides — and the UI
 * labels the panel "Simulated".
 *
 * NavIC (IRNSS) uses its nominal slots: geostationary at 32.5°E, 83°E and
 * 129.5°E, and geosynchronous orbits inclined 29° crossing the equator at
 * 55°E and 111.75°E (figure-of-eight ground tracks). Which spacecraft are
 * currently healthy is not modelled.
 */
import type { LngLat } from '../nav/geo';
import type { Constellation, GnssSnapshot, SatelliteInfo } from './types';

const DEG = Math.PI / 180;
const R_EARTH = 6371; // km
const SIDEREAL_DAY = 86164.0905; // s
const OMEGA_E = (2 * Math.PI) / SIDEREAL_DAY;
const ELEVATION_MASK = 5;

type Vec3 = [number, number, number];

interface Orbit {
  constellation: Constellation;
  svid: number;
  carrierMHz: number;
  /** Earth-fixed position (km) at time t (s since epoch). */
  position: (t: number) => Vec3;
}

/** Circular orbit in ECI, rotated into ECEF. */
function circular(radiusKm: number, periodS: number, inclDeg: number, raanDeg: number, phaseDeg: number) {
  const i = inclDeg * DEG;
  const raan = raanDeg * DEG;
  const n = (2 * Math.PI) / periodS;
  return (t: number): Vec3 => {
    const u = phaseDeg * DEG + n * t;
    // Position in orbital plane → ECI
    const xp = radiusKm * Math.cos(u);
    const yp = radiusKm * Math.sin(u);
    const x = xp * Math.cos(raan) - yp * Math.cos(i) * Math.sin(raan);
    const y = xp * Math.sin(raan) + yp * Math.cos(i) * Math.cos(raan);
    const z = yp * Math.sin(i);
    // ECI → ECEF (rotate by Earth angle)
    const th = OMEGA_E * t;
    return [x * Math.cos(th) + y * Math.sin(th), -x * Math.sin(th) + y * Math.cos(th), z];
  };
}

/** Geosynchronous satellite fixed over (or swinging around) a longitude. */
function geoSync(lonDeg: number, inclDeg: number, phaseDeg: number) {
  const r = 42164;
  return (t: number): Vec3 => {
    const u = phaseDeg * DEG + OMEGA_E * t;
    const i = inclDeg * DEG;
    const lat = Math.asin(Math.sin(i) * Math.sin(u));
    // Figure-of-eight: longitude oscillates at twice the orbital rate.
    const lon = lonDeg * DEG + ((i * i) / 4) * Math.sin(2 * u);
    return [r * Math.cos(lat) * Math.cos(lon), r * Math.cos(lat) * Math.sin(lon), r * Math.sin(lat)];
  };
}

function walker(
  constellation: Constellation,
  radiusKm: number,
  periodS: number,
  inclDeg: number,
  planes: number,
  perPlane: number,
  carrier: (k: number) => number,
  phasing = 1,
): Orbit[] {
  const out: Orbit[] = [];
  for (let p = 0; p < planes; p++) {
    for (let s = 0; s < perPlane; s++) {
      const k = p * perPlane + s;
      out.push({
        constellation,
        svid: k + 1,
        carrierMHz: carrier(k),
        position: circular(radiusKm, periodS, inclDeg, (360 / planes) * p, (360 / perPlane) * s + (360 / (planes * perPlane)) * phasing * p),
      });
    }
  }
  return out;
}

const NAVIC_L5 = 1176.45;

const ORBITS: Orbit[] = [
  // NavIC — nominal slots
  { constellation: 'NavIC', svid: 3, carrierMHz: NAVIC_L5, position: geoSync(83, 0, 0) },
  { constellation: 'NavIC', svid: 6, carrierMHz: NAVIC_L5, position: geoSync(32.5, 0, 0) },
  { constellation: 'NavIC', svid: 10, carrierMHz: NAVIC_L5, position: geoSync(129.5, 0, 0) },
  { constellation: 'NavIC', svid: 2, carrierMHz: NAVIC_L5, position: geoSync(55, 29, 0) },
  { constellation: 'NavIC', svid: 9, carrierMHz: NAVIC_L5, position: geoSync(55, 29, 180) },
  { constellation: 'NavIC', svid: 4, carrierMHz: NAVIC_L5, position: geoSync(111.75, 29, 90) },
  { constellation: 'NavIC', svid: 5, carrierMHz: NAVIC_L5, position: geoSync(111.75, 29, 270) },
  // GPS: 6 planes × 4 (+ spares omitted), 55°, 20 200 km, half a sidereal day
  ...walker('GPS', 26560, SIDEREAL_DAY / 2, 55, 6, 5, () => 1575.42),
  // Galileo: Walker 24/3/1, 56°, 23 222 km
  ...walker('Galileo', 29600, 50680, 56, 3, 8, () => 1575.42),
  // BeiDou-3 MEO: Walker 24/3/1, 55°, 21 528 km; plus GEO over Asia
  ...walker('BeiDou', 27906, 46404, 55, 3, 8, () => 1561.098),
  { constellation: 'BeiDou', svid: 59, carrierMHz: 1561.098, position: geoSync(140, 0, 0) },
  { constellation: 'BeiDou', svid: 60, carrierMHz: 1561.098, position: geoSync(80, 0, 0) },
  { constellation: 'BeiDou', svid: 61, carrierMHz: 1561.098, position: geoSync(110.5, 0, 0) },
  // GLONASS: 3 planes × 8, 64.8°, 19 100 km; FDMA channels around 1602 MHz
  ...walker('GLONASS', 25510, 40544, 64.8, 3, 8, (k) => 1602 + ((k % 14) - 7) * 0.5625),
];

function lookAngles(obs: LngLat, sat: Vec3): { az: number; el: number } {
  const lat = obs[1] * DEG;
  const lon = obs[0] * DEG;
  const o: Vec3 = [R_EARTH * Math.cos(lat) * Math.cos(lon), R_EARTH * Math.cos(lat) * Math.sin(lon), R_EARTH * Math.sin(lat)];
  const dx = sat[0] - o[0];
  const dy = sat[1] - o[1];
  const dz = sat[2] - o[2];
  const e = -Math.sin(lon) * dx + Math.cos(lon) * dy;
  const n = -Math.sin(lat) * Math.cos(lon) * dx - Math.sin(lat) * Math.sin(lon) * dy + Math.cos(lat) * dz;
  const u = Math.cos(lat) * Math.cos(lon) * dx + Math.cos(lat) * Math.sin(lon) * dy + Math.sin(lat) * dz;
  return { az: (Math.atan2(e, n) / DEG + 360) % 360, el: Math.atan2(u, Math.hypot(e, n)) / DEG };
}

/** Small deterministic wobble so signal bars aren't perfectly static. */
function jitter(seed: number, t: number): number {
  return Math.sin(seed * 12.9898 + t * 0.7) * 1.5 + Math.sin(seed * 78.233 + t * 0.31) * 1.0;
}

export function simulatedSky(position: LngLat, timeMs: number): GnssSnapshot {
  const t = timeMs / 1000;
  const satellites: SatelliteInfo[] = [];
  ORBITS.forEach((o, idx) => {
    const { az, el } = lookAngles(position, o.position(t));
    if (el < ELEVATION_MASK) return;
    // Higher in the sky → stronger; city canyons hurt low satellites most.
    const cn0 = Math.max(12, Math.min(48, 18 + 26 * Math.sin(el * DEG) + jitter(idx, t)));
    satellites.push({
      constellation: o.constellation,
      svid: o.svid,
      azimuthDeg: Math.round(az * 10) / 10,
      elevationDeg: Math.round(el * 10) / 10,
      cn0DbHz: Math.round(cn0),
      carrierMHz: o.carrierMHz,
      usedInFix: el > 12 && cn0 > 26,
    });
  });
  return { source: 'simulated', timeMs, satellites };
}
