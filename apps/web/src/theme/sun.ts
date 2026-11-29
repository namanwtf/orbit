/**
 * Sunrise / sunset (NOAA's simplified solar position equations), used by the
 * "Auto" theme: night style from dusk to dawn. Accurate to a few minutes,
 * which is plenty for switching a map palette. Same maths as the Android
 * app's theme/Sun.kt.
 */
const RAD = Math.PI / 180;
const DAY_MS = 86_400_000;
const J2000_MS = Date.UTC(2000, 0, 1, 12);

/**
 * Solar position for the solar day whose local noon is nearest to `date`
 * (not the UTC day), so far-east and far-west longitudes are right: in Tokyo
 * the sun rises around 21:30 UTC of the previous UTC day.
 */
function solar(date: Date, lat: number, lon: number): { jTransit: number; cosW: number } {
  const n = Math.round((date.getTime() - J2000_MS) / DAY_MS + lon / 360) + 0.0008;
  const jStar = n - lon / 360; // mean solar noon
  const M = (357.5291 + 0.98560028 * jStar) % 360; // solar mean anomaly
  const C = 1.9148 * Math.sin(M * RAD) + 0.02 * Math.sin(2 * M * RAD) + 0.0003 * Math.sin(3 * M * RAD);
  const lambda = (M + C + 180 + 102.9372) % 360; // ecliptic longitude
  const jTransit = 2451545 + jStar + 0.0053 * Math.sin(M * RAD) - 0.0069 * Math.sin(2 * lambda * RAD);
  const decl = Math.asin(Math.sin(lambda * RAD) * Math.sin(23.4397 * RAD));
  const cosW = (Math.sin(-0.833 * RAD) - Math.sin(lat * RAD) * Math.sin(decl)) / (Math.cos(lat * RAD) * Math.cos(decl));
  return { jTransit, cosW };
}

/** UTC times (ms) of sunrise and sunset of the local solar day around `date`, or null in polar day/night. */
export function sunTimes(date: Date, lat: number, lon: number): { sunrise: number; sunset: number } | null {
  const { jTransit, cosW } = solar(date, lat, lon);
  if (cosW < -1 || cosW > 1) return null;
  const w = Math.acos(cosW) / RAD / 360;
  const toMs = (jd: number) => (jd - 2440587.5) * DAY_MS;
  return { sunrise: toMs(jTransit - w), sunset: toMs(jTransit + w) };
}

/** Is it dark (between sunset and sunrise, or polar night) at this time and place? */
export function isNight(date: Date, lat: number, lon: number): boolean {
  const { cosW } = solar(date, lat, lon);
  if (cosW > 1) return true; // the sun never rises today
  if (cosW < -1) return false; // midnight sun
  const t = sunTimes(date, lat, lon)!;
  const now = date.getTime();
  return now < t.sunrise || now > t.sunset;
}
