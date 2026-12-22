import { describe as group, expect, it } from 'vitest';
import { allowed, describe, ruleAt, RULES } from './rules';

group('rules', () => {
  it('keeps the short average shorter, by moving the OTHER number', () => {
    expect(RULES.CROSSOVER.xs[13]).toBe(28);
    expect(allowed('CROSSOVER', { x: 13, y: 0 }, 'x')).toEqual({ x: 13, y: 2 }); // 28 and 30
    expect(allowed('CROSSOVER', { x: 13, y: 0 }, 'y')).toEqual({ x: 3, y: 0 });  // 8 and 10
    expect(allowed('BREAKOUT', { x: 13, y: 0 })).toEqual({ x: 13, y: 0 });
  });
  it('turns a spot into a rule and a rule into words', () => {
    expect(ruleAt('DIP', { x: 3, y: 3 })).toEqual({ type: 'DIP', average: 20, percent: 2 });
    expect(describe(ruleAt('CROSSOVER', { x: 4, y: 4 }))).toBe('Two averages, 10 and 50');
  });
});
