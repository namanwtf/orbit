import { describe, expect, it } from 'vitest';
import { normalize, scoreEntry } from './placeIndex';

function entry(name: string) {
  const norm = normalize(name);
  return { norm, words: norm.split(' ') };
}

function score(name: string, query: string): number {
  const q = normalize(query);
  return scoreEntry(entry(name), q, q.split(' '));
}

describe('place search normalize', () => {
  it('drops Latin accents', () => {
    expect(normalize('Café')).toBe('cafe');
    expect(normalize('São Paulo')).toBe('sao paulo');
    expect(score('Café Roma', 'cafe')).toBe(3);
    expect(score('Cafe Roma', 'Café')).toBe(3);
  });

  it('ignores punctuation and emoji, including their variation selectors', () => {
    expect(normalize('Café 🍕 Roma')).toBe('cafe roma');
    expect(normalize('Café 🍕️ Roma')).toBe('cafe roma');
    expect(normalize('Ristorante (Roma)')).toBe('ristorante roma');
  });

  it('keeps Devanagari vowel signs and viramas', () => {
    expect(normalize('दिल्ली गेट')).toBe('दिल्ली गेट');
    expect(normalize('दिल्ली गेट')).not.toBe(normalize('दाल'));
    expect(entry('दिल्ली गेट').words).toEqual(['दिल्ली', 'गेट']);
    expect(score('दिल्ली गेट', 'दिल')).toBe(3);
    expect(score('दाल मंडी', 'दिल')).toBe(0);
  });

  it('keeps Japanese kana with voicing marks whole', () => {
    expect(normalize('パン屋')).toBe('パン屋');
    expect(entry('パン屋').words).toEqual(['パン屋']);
    expect(normalize('パン屋')).not.toBe(normalize('ハン'));
    expect(score('パン屋', 'ハン')).toBe(0);
    expect(score('バス停', 'バス')).toBe(3);
    expect(score('ハス停', 'バス')).toBe(0);
  });

  it('keeps Thai vowel and tone marks', () => {
    expect(normalize('ถนนสุขุมวิท')).toBe('ถนนสุขุมวิท');
    expect(score('ถนนสุขุมวิท', 'สุขุม')).toBe(1);
  });

  it('still folds Greek accents', () => {
    expect(normalize('Αθήνα')).toBe('αθηνα');
  });
});
