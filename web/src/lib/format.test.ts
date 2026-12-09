import { describe, expect, it } from 'vitest';
import { formatBytes, formatEta, formatPercent, formatRate } from './format';

describe('format helpers', () => {
  it('formats byte counts with binary units', () => {
    expect(formatBytes(0)).toBe('0 B');
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(1536)).toBe('1.50 KiB');
    expect(formatBytes(5 * 1024 * 1024 * 1024)).toBe('5.00 GiB');
    expect(formatBytes(-1)).toBe('—');
  });

  it('formats transfer rates and ETAs', () => {
    expect(formatRate(0)).toBe('—');
    expect(formatRate(2048)).toBe('2.00 KiB/s');
    expect(formatEta(45)).toBe('45s');
    expect(formatEta(125)).toBe('2m 5s');
    expect(formatEta(3 * 3600 + 20 * 60)).toBe('3h 20m');
  });

  it('clamps progress percentages', () => {
    expect(formatPercent(-0.5)).toBe('0%');
    expect(formatPercent(0.456)).toBe('46%');
    expect(formatPercent(1.5)).toBe('100%');
  });
});
