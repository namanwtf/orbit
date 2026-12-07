/** The device's dark-mode setting (prefers-color-scheme), read and watched. */

export const DARK_QUERY = '(prefers-color-scheme: dark)';

/** The subset of MediaQueryList used here. */
export interface DarkQuery {
  readonly matches: boolean;
  addEventListener(type: 'change', fn: (e: { matches: boolean }) => void): void;
  removeEventListener(type: 'change', fn: (e: { matches: boolean }) => void): void;
}

export function darkQuery(): DarkQuery | undefined {
  return globalThis.matchMedia?.(DARK_QUERY);
}

/** Calls `onChange` whenever the setting changes; returns the function that stops listening. */
export function watchSystemDark(mq: DarkQuery | undefined, onChange: (dark: boolean) => void): () => void {
  if (!mq) return () => {};
  const listener = (e: { matches: boolean }) => onChange(e.matches);
  mq.addEventListener('change', listener);
  return () => mq.removeEventListener('change', listener);
}
