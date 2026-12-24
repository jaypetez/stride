import { describe, expect, it } from 'vitest';
import { formatFixed } from './format';

describe('formatFixed (#1031)', () => {
  it.each([
    [-0.3, 0, '0'],
    [-0, 0, '0'],
    [-0.04, 1, '0.0'],
    [-0.06, 1, '-0.1'],
    [-0.6, 0, '-1'],
    [-12.4, 0, '-12'],
    [7.6, 0, '8'],
  ])('%d with %d decimals is %s', (n, decimals, text) => {
    expect(formatFixed(n, decimals)).toBe(text);
  });
});
