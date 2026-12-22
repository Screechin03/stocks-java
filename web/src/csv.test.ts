import { describe, expect, it } from 'vitest';
import { rupees, toCsv } from './csv';

describe('CSV', () => {
  it('quotes what would break a row and leaves numbers alone', () => {
    expect(toCsv([['a', 'b,c'], [1.5, 'say "hi"'], ['two\nlines', null]])).toBe('a,"b,c"\r\n1.5,"say ""hi"""\r\n"two\nlines",\r\n');
  });
  it('writes nothing for numbers that are not numbers', () => {
    expect(toCsv([[NaN, Infinity, undefined, 0]])).toBe(',,,0\r\n');
  });
  it('never lets a cell become a formula', () => {
    expect(toCsv([['=HYPERLINK("x")', '@SUM(A1)', '+2.5%', -3]])).toBe(`"'=HYPERLINK(""x"")",'@SUM(A1),+2.5%,-3\r\n`);
  });
  it('turns paise into rupees', () => {
    expect([rupees(123456), rupees(null), rupees(5)]).toEqual(['1234.56', null, '0.05']);
  });
});
