/**
 * Sunrise / sunset (NOAA's simplified solar position equations), used by the
 * "Auto" theme: night style from dusk to dawn. Accurate to a few minutes,
 * which is plenty for switching a map palette.
 */
const RAD = Math.PI / 180;

/** UTC times (ms) of sunrise and sunset on the UTC day of `date`, or null in polar day/night. */
export function sunTimes(date: Date, lat: number, lon: number): { sunrise: number; sunset: number } | null {
  const day0 = Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate());
  const n = Math.round((day0 - Date.UTC(2000, 0, 1, 12)) / 86_400_000) + 0.0008;
  const jStar = n - lon / 360; // mean solar noon
  const M = (357.5291 + 0.98560028 * jStar) % 360; // solar mean anomaly
  const C = 1.9148 * Math.sin(M * RAD) + 0.02 * Math.sin(2 * M * RAD) + 0.0003 * Math.sin(3 * M * RAD);
  const lambda = (M + C + 180 + 102.9372) % 360; // ecliptic longitude
  const jTransit = 2451545 + jStar + 0.0053 * Math.sin(M * RAD) - 0.0069 * Math.sin(2 * lambda * RAD);
  const decl = Math.asin(Math.sin(lambda * RAD) * Math.sin(23.4397 * RAD));
  const cosW = (Math.sin(-0.833 * RAD) - Math.sin(lat * RAD) * Math.sin(decl)) / (Math.cos(lat * RAD) * Math.cos(decl));
  if (cosW < -1 || cosW > 1) return null;
  const w = Math.acos(cosW) / RAD / 360;
  const toMs = (jd: number) => (jd - 2440587.5) * 86_400_000;
  return { sunrise: toMs(jTransit - w), sunset: toMs(jTransit + w) };
}

/** Is it dark (between sunset and sunrise) at this time and place? */
export function isNight(date: Date, lat: number, lon: number): boolean {
  const t = sunTimes(date, lat, lon);
  if (!t) return false;
  const now = date.getTime();
  return now < t.sunrise || now > t.sunset;
}
