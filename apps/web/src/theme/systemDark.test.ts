import { describe, expect, it } from 'vitest';
import { watchSystemDark, type DarkQuery } from './systemDark';

function fakeQuery(initial: boolean) {
  const listeners = new Set<(e: { matches: boolean }) => void>();
  const mq: DarkQuery & { set(dark: boolean): void; listeners: typeof listeners } = {
    matches: initial,
    listeners,
    addEventListener: (_type, fn) => listeners.add(fn),
    removeEventListener: (_type, fn) => listeners.delete(fn),
    set(dark) {
      (this as { matches: boolean }).matches = dark;
      for (const fn of listeners) fn({ matches: dark });
    },
  };
  return mq;
}

describe('system dark mode', () => {
  it('reports every change of the device setting and stops on cleanup', () => {
    const mq = fakeQuery(true);
    const seen: boolean[] = [];
    const stop = watchSystemDark(mq, (d) => seen.push(d));
    mq.set(false);
    mq.set(true);
    expect(seen).toEqual([false, true]);
    stop();
    expect(mq.listeners.size).toBe(0);
    mq.set(false);
    expect(seen).toEqual([false, true]);
  });

  it('is a no-op without matchMedia', () => {
    const stop = watchSystemDark(undefined, () => {
      throw new Error('never called');
    });
    expect(() => stop()).not.toThrow();
  });
});
