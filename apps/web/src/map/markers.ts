/**
 * Car puck = two MapLibre markers at the same position:
 *  - a compass ring (N/E/S/W) with rotationAlignment "map", so it stays locked
 *    to true north and therefore turns against the heading-up map;
 *  - the car arrow, rotated to the travel direction, so it points up on screen.
 * Both lie flat on the map (pitchAlignment "map") when the camera tilts.
 */
import { Marker } from 'maplibre-gl';

const RING_SVG = `
<svg viewBox="0 0 120 120" width="120" height="120" aria-hidden="true">
  <circle cx="60" cy="60" r="50" fill="rgba(59,130,246,0.10)" stroke="rgba(147,197,253,0.55)" stroke-width="2"/>
  <circle cx="60" cy="60" r="38" fill="none" stroke="rgba(147,197,253,0.18)" stroke-width="1"/>
  ${[0, 90, 180, 270]
    .map((a) => `<line x1="60" y1="12" x2="60" y2="18" stroke="rgba(191,219,254,0.7)" stroke-width="2" transform="rotate(${a} 60 60)"/>`)
    .join('')}
  <text x="60" y="9" text-anchor="middle" dominant-baseline="middle" class="ring-n">N</text>
  <text x="112" y="61" text-anchor="middle" dominant-baseline="middle" class="ring-l">E</text>
  <text x="60" y="113" text-anchor="middle" dominant-baseline="middle" class="ring-l">S</text>
  <text x="8" y="61" text-anchor="middle" dominant-baseline="middle" class="ring-l">W</text>
</svg>`;

const ARROW_SVG = `
<svg viewBox="0 0 48 48" width="48" height="48" aria-hidden="true">
  <defs>
    <linearGradient id="orbit-car" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#93c5fd"/><stop offset="1" stop-color="#2563eb"/>
    </linearGradient>
  </defs>
  <path d="M24 4 L40 42 L24 34 L8 42 Z" fill="url(#orbit-car)" stroke="#ffffff" stroke-width="3" stroke-linejoin="round"/>
</svg>`;

export function createCarPuck(): { ring: Marker; arrow: Marker } {
  const ringEl = document.createElement('div');
  ringEl.className = 'orbit-ring';
  ringEl.innerHTML = RING_SVG;
  const arrowEl = document.createElement('div');
  arrowEl.className = 'orbit-car';
  arrowEl.innerHTML = ARROW_SVG;
  return {
    ring: new Marker({ element: ringEl, rotationAlignment: 'map', pitchAlignment: 'map' }),
    arrow: new Marker({ element: arrowEl, rotationAlignment: 'map', pitchAlignment: 'map' }),
  };
}

export function createDestinationFlag(): Marker {
  const el = document.createElement('div');
  el.className = 'orbit-flag';
  el.innerHTML = `<svg viewBox="0 0 32 40" width="32" height="40" aria-hidden="true">
    <path d="M6 38 V4" stroke="#e5e7eb" stroke-width="3" stroke-linecap="round"/>
    <path d="M7 5 H27 L22 11 L27 17 H7 Z" fill="#ef4444"/></svg>`;
  return new Marker({ element: el, anchor: 'bottom-left', offset: [-6, 0] });
}
