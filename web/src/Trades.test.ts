import { expect, test } from 'vitest';
import type { Trade } from './api';
import { merge } from './Trades';

const trade = (n: number, at: string, side: 'BUY' | 'SELL' = 'BUY'): Trade =>
  ({ tradeId: `TCS-${n}`, orderId: n, symbol: 'TCS', side, quantity: 1, pricePaise: 100, at });

test('a trade known to both sources appears once, newest first', () => {
  // the ledger answers in microseconds, the history in milliseconds
  const live = [trade(10, '2026-12-18T10:00:00.123456Z'), trade(9, '2026-12-18T10:00:00.123Z')];
  const older = [trade(9, '2026-12-18T10:00:00.123Z'), trade(2, '2025-01-01T00:00:00Z')];
  expect(merge(live, older).map((t) => t.tradeId)).toEqual(['TCS-10', 'TCS-9', 'TCS-2']);
});

test('both sides of a trade with yourself are kept', () => {
  expect(merge([trade(1, '2026-12-18T10:00:00Z', 'BUY'), trade(1, '2026-12-18T10:00:00Z', 'SELL')])).toHaveLength(2);
});
