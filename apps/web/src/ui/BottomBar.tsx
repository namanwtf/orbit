import { useState } from 'react';
import { formatClock, formatDistance, formatDuration } from '../nav/progress';

interface Props {
  remainingM: number;
  remainingS: number;
  etaMs: number;
  rate: number;
  paused: boolean;
  batterySaver: boolean;
  onRate: (r: number) => void;
  onPause: (p: boolean) => void;
  onBatterySaver: (v: boolean) => void;
  onEnd: () => void;
}

const RATES = [1, 4, 10];

/**
 * Floating trip pill: end button, km and minutes left, arrival time. The
 * handle (or the options button) expands it into a small sheet with the
 * simulation controls and battery saver.
 */
export function BottomBar(props: Props) {
  const { remainingM, remainingS, etaMs, rate, paused, batterySaver, onRate, onPause, onBatterySaver, onEnd } = props;
  const [open, setOpen] = useState(false);
  const d = formatDistance(remainingM);
  return (
    <footer className={`trip-pill ${open ? 'open' : ''}`}>
      <button className="pill-handle" onClick={() => setOpen(!open)} aria-expanded={open} aria-label="Trip options">
        <span />
      </button>
      {open && (
        <div className="pill-sheet">
          <button onClick={() => onPause(!paused)}>
            <span className="ps-icon" aria-hidden="true">
              {paused ? '▶' : '❚❚'}
            </span>
            {paused ? 'Resume' : 'Pause'}
          </button>
          <button onClick={() => onRate(RATES[(RATES.indexOf(rate) + 1) % RATES.length]!)}>
            <span className="ps-icon" aria-hidden="true">
              {rate}×
            </span>
            Sim speed
          </button>
          <button className={batterySaver ? 'on' : ''} onClick={() => onBatterySaver(!batterySaver)} aria-pressed={batterySaver}>
            <span className="ps-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" width="20" height="20">
                <rect x="3" y="7" width="16" height="10" rx="2" stroke="currentColor" strokeWidth="1.8" fill="none" />
                <rect x="5.5" y="9.5" width={batterySaver ? 5 : 11} height="5" rx="1" fill="currentColor" />
                <path d="M21 10.5v3" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" />
              </svg>
            </span>
            Saver {batterySaver ? 'on' : 'off'}
          </button>
        </div>
      )}
      <div className="pill-row">
        <button className="end-btn" onClick={onEnd} aria-label="End navigation">
          <svg viewBox="0 0 24 24" width="26" height="26" aria-hidden="true">
            <path d="M6 6 L18 18 M18 6 L6 18" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" />
          </svg>
        </button>
        <div className="trip-summary">
          <div className="trip-primary">
            <span>
              {d.value}
              <small>{d.unit}</small>
            </span>
            <span>{formatDuration(remainingS)}</span>
          </div>
          <div className="trip-secondary">
            Arrive <b>{formatClock(new Date(etaMs))}</b>
            {paused && <span className="paused-tag">Paused</span>}
          </div>
        </div>
        <button className="opt-btn" onClick={() => setOpen(!open)} aria-label="Trip options" aria-expanded={open}>
          <svg viewBox="0 0 24 24" width="26" height="26" aria-hidden="true">
            <path d="M4 7h11a3 3 0 0 1 0 6H9a3 3 0 0 0 0 6h11M17 16l3 3-3 3" stroke="currentColor" strokeWidth="2" fill="none" strokeLinecap="round" strokeLinejoin="round" transform="translate(0 -2)" />
          </svg>
        </button>
      </div>
    </footer>
  );
}
