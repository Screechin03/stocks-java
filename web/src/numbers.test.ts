import { describe, expect, it } from 'vitest';
import { amount, ms, niceCeil } from './numbers';

describe('numbers for people', () => {
  it('shows as many digits as matter', () => {
    expect([17, 1_240, 48_300, 1_769_471].map(ms)).toEqual(['0.02 ms', '1.2 ms', '48 ms', '1.8 s']);
  });
  it('says millions', () => expect(amount(16_681_016)).toBe('16.7 million'));
  it('finds a round top for an axis', () => {
    expect([0, 0.3, 1, 3, 12, 21, 500, 501].map(niceCeil)).toEqual([1, 0.3, 1, 3, 20, 30, 500, 600]);
  });
});
