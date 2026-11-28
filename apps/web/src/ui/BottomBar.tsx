import { formatClock, formatDistance, formatDuration } from '../nav/progress';

interface Props {
  remainingM: number;
  remainingS: number;
  etaMs: number;
  rate: number;
  paused: boolean;
  onRate: (r: number) => void;
  onPause: (p: boolean) => void;
  onEnd: () => void;
}

const RATES = [1, 4, 10];

export function BottomBar({ remainingM, remainingS, etaMs, rate, paused, onRate, onPause, onEnd }: Props) {
  const d = formatDistance(remainingM);
  return (
    <footer className="bottom-bar">
      <button className="end-btn" onClick={onEnd} aria-label="End navigation">
        <svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
          <path d="M6 6 L18 18 M18 6 L6 18" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round" />
        </svg>
      </button>
      <div className="trip-summary">
        <div className="trip-primary">
          <span>
            {d.value}
            <small>{d.unit}</small>
          </span>
          <span className="dot">·</span>
          <span>{formatDuration(remainingS)}</span>
        </div>
        <div className="trip-secondary">Arrive {formatClock(new Date(etaMs))}</div>
      </div>
      <div className="sim-controls" aria-label="Simulation controls">
        <button onClick={() => onPause(!paused)} aria-label={paused ? 'Resume simulation' : 'Pause simulation'}>
          {paused ? '▶' : '❚❚'}
        </button>
        <button
          onClick={() => onRate(RATES[(RATES.indexOf(rate) + 1) % RATES.length]!)}
          aria-label={`Playback speed ${rate}x`}
        >
          {rate}×
        </button>
      </div>
    </footer>
  );
}
