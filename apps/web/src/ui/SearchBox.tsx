import { useEffect, useId, useRef, useState } from 'react';
import { formatDistance } from '../nav/progress';
import type { LngLat } from '../nav/geo';
import { KIND_LABEL, preloadPlaces, searchPlaces, type PlaceHit } from '../search/placeIndex';

interface Props {
  regionName: string;
  near: LngLat;
  disabled?: boolean;
  onPick: (hit: PlaceHit) => void;
}

/** Search field with instant suggestions (keyboard: ↑/↓, Enter, Esc). */
export function SearchBox({ regionName, near, disabled, onPick }: Props) {
  const [q, setQ] = useState('');
  const [hits, setHits] = useState<PlaceHit[]>([]);
  const [active, setActive] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const listId = useId();
  const seq = useRef(0);

  useEffect(() => {
    const my = ++seq.current;
    const t = setTimeout(() => {
      searchPlaces(q, near)
        .then((h) => {
          if (my !== seq.current) return;
          setHits(h);
          setActive(0);
          setError(null);
        })
        .catch(() => my === seq.current && setError('Search index not built — run infra/scripts/build-search-index.sh'));
    }, 80);
    return () => clearTimeout(t);
  }, [q, near]);

  const pick = (h: PlaceHit) => {
    setQ('');
    setHits([]);
    onPick(h);
  };

  return (
    <div className="search">
      <div className="search-field">
        <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
          <circle cx="11" cy="11" r="6.5" stroke="currentColor" strokeWidth="2" fill="none" />
          <path d="M16 16l4.5 4.5" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
        </svg>
        <input
          type="search"
          value={q}
          disabled={disabled}
          placeholder={`Search places in ${regionName}`}
          aria-label="Search places"
          role="combobox"
          aria-expanded={hits.length > 0}
          aria-controls={listId}
          aria-activedescendant={hits.length ? `${listId}-${active}` : undefined}
          onFocus={preloadPlaces}
          onChange={(e) => setQ(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'ArrowDown') {
              e.preventDefault();
              setActive((a) => Math.min(hits.length - 1, a + 1));
            } else if (e.key === 'ArrowUp') {
              e.preventDefault();
              setActive((a) => Math.max(0, a - 1));
            } else if (e.key === 'Enter' && hits[active]) {
              pick(hits[active]);
            } else if (e.key === 'Escape') {
              setQ('');
            }
          }}
        />
      </div>
      {error && q.length >= 2 && <p className="search-error">{error}</p>}
      {hits.length > 0 && (
        <ul className="search-hits" id={listId} role="listbox">
          {hits.map((h, i) => {
            const d = formatDistance(h.distanceM);
            return (
              <li
                key={`${h.name}-${h.kind}-${h.lon}`}
                id={`${listId}-${i}`}
                role="option"
                aria-selected={i === active}
                className={i === active ? 'on' : ''}
                onMouseDown={(e) => {
                  e.preventDefault();
                  pick(h);
                }}
              >
                <span className={`hit-kind k-${h.kind}`} aria-hidden="true" />
                <span className="hit-text">
                  <b>{h.name}</b>
                  <small>{KIND_LABEL[h.kind] ?? h.kind}</small>
                </span>
                <span className="hit-dist">
                  {d.value} {d.unit}
                </span>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
