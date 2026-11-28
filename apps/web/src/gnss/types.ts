/**
 * Satellite status, shaped after Android's `android.location.GnssStatus` so the
 * mobile app (milestone 2) can feed the same UI with real receiver data:
 * getConstellationType → constellation, getSvid → svid,
 * getAzimuthDegrees / getElevationDegrees, getCn0DbHz,
 * getCarrierFrequencyHz (here in MHz), usedInFix.
 *
 * Browsers expose none of this (the Geolocation API only gives a position and
 * an accuracy radius), so the web app uses a simulated sky.
 */
export type Constellation = 'NavIC' | 'GPS' | 'Galileo' | 'BeiDou' | 'GLONASS';

export interface SatelliteInfo {
  constellation: Constellation;
  /** Satellite id within its constellation (PRN / slot). */
  svid: number;
  azimuthDeg: number;
  elevationDeg: number;
  /** Carrier-to-noise density, dB-Hz. ~20 weak … ~45 excellent. */
  cn0DbHz: number;
  carrierMHz: number;
  usedInFix: boolean;
}

export interface GnssSnapshot {
  source: 'simulated' | 'device';
  timeMs: number;
  satellites: SatelliteInfo[];
}

export const CONSTELLATION_COLORS: Record<Constellation, string> = {
  NavIC: '#f97316',
  GPS: '#60a5fa',
  Galileo: '#a78bfa',
  BeiDou: '#f87171',
  GLONASS: '#34d399',
};

/** Display order: India's own system first. */
export const CONSTELLATION_ORDER: Constellation[] = ['NavIC', 'GPS', 'Galileo', 'BeiDou', 'GLONASS'];
