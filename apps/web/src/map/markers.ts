/**
 * Car puck = two MapLibre markers at the same position:
 *  - a compass ring with rotationAlignment "map": it stays locked to true north,
 *    so it turns against the heading-up map. N/E/S/W sit outside the ring, N in
 *    red. A thin red line inside it points at the destination.
 *  - the car: white disc, blue arrow and a soft heading beam, rotated to the
 *    travel direction so it points up on screen.
 * Both lie flat on the map (pitchAlignment "map") when the camera tilts.
 */
import { Marker } from 'maplibre-gl';
import type { NavStep } from '../nav/route';

const RING_SVG = `
<svg viewBox="0 0 160 160" width="160" height="160" aria-hidden="true">
  <defs>
    <radialGradient id="orbit-ring-fill" cx="50%" cy="50%" r="50%">
      <stop offset="0.55" stop-color="rgba(59,130,246,0)"/>
      <stop offset="1" stop-color="rgba(59,130,246,0.22)"/>
    </radialGradient>
  </defs>
  <circle cx="80" cy="80" r="50" fill="url(#orbit-ring-fill)" stroke="rgba(147,197,253,0.65)" stroke-width="1.6"/>
  ${[0, 90, 180, 270]
    .map((a) => `<line x1="80" y1="30" x2="80" y2="36" stroke="rgba(191,219,254,0.8)" stroke-width="2" transform="rotate(${a} 80 80)"/>`)
    .join('')}
  <text x="80" y="17" class="ring-n">N</text>
  <text x="146" y="81" class="ring-l">E</text>
  <text x="80" y="146" class="ring-l">S</text>
  <text x="14" y="81" class="ring-l">W</text>
</svg>`;

const CAR_SVG = `
<svg viewBox="0 0 120 120" width="120" height="120" aria-hidden="true">
  <defs>
    <radialGradient id="orbit-beam" cx="60" cy="60" r="56" gradientUnits="userSpaceOnUse">
      <stop offset="0.25" stop-color="rgba(96,165,250,0.55)"/>
      <stop offset="1" stop-color="rgba(96,165,250,0)"/>
    </radialGradient>
    <linearGradient id="orbit-arrow" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#60a5fa"/><stop offset="1" stop-color="#1d4ed8"/>
    </linearGradient>
  </defs>
  <path d="M60 60 L39 8 A56 56 0 0 1 81 8 Z" fill="url(#orbit-beam)"/>
  <circle cx="60" cy="60" r="19" fill="#ffffff"/>
  <path d="M60 46 L70 70 L60 65 L50 70 Z" fill="url(#orbit-arrow)" stroke="#1e40af" stroke-width="0.8" stroke-linejoin="round"/>
</svg>`;

export interface CarPuck {
  ring: Marker;
  arrow: Marker;
  /** Keep N/E/S/W upright on screen for the given map bearing. */
  setMapBearing: (bearing: number) => void;
  /** Rotate with `transform: rotate(<bearing>deg)` to point at the destination. */
  destLine: HTMLElement;
}

export function createCarPuck(): CarPuck {
  const ringEl = document.createElement('div');
  ringEl.className = 'orbit-ring';
  ringEl.innerHTML = RING_SVG;
  const destLine = document.createElement('div');
  destLine.className = 'orbit-dest-line';
  ringEl.prepend(destLine);
  const carEl = document.createElement('div');
  carEl.className = 'orbit-car';
  carEl.innerHTML = CAR_SVG;
  const letters = [...ringEl.querySelectorAll('text')];
  let last = NaN;
  return {
    ring: new Marker({ element: ringEl, rotationAlignment: 'map', pitchAlignment: 'map' }),
    arrow: new Marker({ element: carEl, rotationAlignment: 'map', pitchAlignment: 'map' }),
    destLine,
    setMapBearing: (bearing) => {
      if (Math.abs(bearing - last) < 1) return;
      last = bearing;
      // The ring turns by -bearing on screen; turn each letter back around its own centre.
      for (const t of letters) {
        t.setAttribute('transform', `rotate(${bearing.toFixed(0)} ${t.getAttribute('x')} ${t.getAttribute('y')})`);
      }
    },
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

/** Bubble pinned to the next maneuver on the map ("Turn right · Sikandra Road"). */
export function createManeuverCallout(): {
  marker: Marker;
  setContent: (step: NavStep, verb: string, target: string) => void;
} {
  const el = document.createElement('div');
  el.className = 'orbit-callout';
  const dot = document.createElement('i');
  dot.className = 'callout-dot';
  const bubble = document.createElement('div');
  bubble.className = 'callout-bubble';
  const verbEl = document.createElement('b');
  const targetEl = document.createElement('span');
  bubble.append(verbEl, targetEl);
  el.append(bubble, dot);
  return {
    marker: new Marker({ element: el, anchor: 'bottom-left', offset: [-7, 7] }),
    setContent: (_step, verb, target) => {
      verbEl.textContent = verb;
      targetEl.textContent = target.replace(/^onto |^towards /, '');
      targetEl.hidden = !target;
    },
  };
}
