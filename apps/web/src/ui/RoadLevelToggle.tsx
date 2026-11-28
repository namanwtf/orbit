import { useEffect, useState } from 'react';

/**
 * Upper road / lower road switch (flyover vs. road below, main vs. service
 * road). This is a UI stub: correcting the matched road level needs real GPS +
 * map matching against parallel edges, which lands with the mobile app
 * (milestone 2). The button reflects the simulated car's edge (bridge or not).
 */
export function RoadLevelToggle({ onBridge }: { onBridge: boolean }) {
  const [toast, setToast] = useState<string | null>(null);
  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => setToast(null), 2600);
    return () => clearTimeout(t);
  }, [toast]);
  const notYet = (which: string) =>
    setToast(`“${which}” will re-match your position to the parallel road. Needs GPS map-matching — coming with the mobile app.`);
  return (
    <div className="road-level">
      <button className={onBridge ? 'on' : ''} onClick={() => notYet('On flyover')} aria-pressed={onBridge}>
        <span className="rl-icon" aria-hidden="true">⤒</span>Flyover
      </button>
      <button className={!onBridge ? 'on' : ''} onClick={() => notYet('Road below')} aria-pressed={!onBridge}>
        <span className="rl-icon" aria-hidden="true">⤓</span>Below
      </button>
      {toast && (
        <div className="toast" role="status">
          {toast}
        </div>
      )}
    </div>
  );
}
