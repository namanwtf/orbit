import { describe, expect, it } from 'vitest';
import { parseRate } from './config';

describe('?rate= playback speed', () => {
  it('uses the default when missing or not a positive number', () => {
    for (const raw of [null, '', ' ', '0', '-4', '-0.5', 'abc', 'NaN', 'Infinity', '-Infinity', '1e999']) {
      expect(parseRate(raw), String(raw)).toBe(4);
    }
  });

  it('accepts positive values and clamps them to 0.25..100', () => {
    expect(parseRate('10')).toBe(10);
    expect(parseRate('1.5')).toBe(1.5);
    expect(parseRate('0.0001')).toBe(0.25);
    expect(parseRate('5000')).toBe(100);
  });
});
