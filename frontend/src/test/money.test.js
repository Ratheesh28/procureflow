import { describe, expect, it } from 'vitest';
import { MANAGER_LIMIT_MINOR, formatInr, minorToApiNumber, parseMoneyInput, percentOf, toMinor } from '../utils/money.js';

describe('money', () => {
  it('parses typed amounts into exact paise', () => {
    expect(parseMoneyInput('1,250.5')).toBe(125050n);
    expect(parseMoneyInput('0.10')).toBe(10n);
    expect(parseMoneyInput('10')).toBe(1000n);
  });
  it('rejects more than two decimals, negatives, letters and empty text', () => {
    for (const bad of ['1.234', '-5', 'abc', '', '  ', '1e5', '1.']) expect(parseMoneyInput(bad)).toBeNull();
  });
  it('does not drift like floating point: 0.1 + 0.2 style sums stay exact', () => {
    expect(parseMoneyInput('0.1') + parseMoneyInput('0.2')).toBe(parseMoneyInput('0.3'));
  });
  it('formats rupees with Indian grouping', () => {
    expect(formatInr(1234567.8)).toBe('₹12,34,567.80');
    expect(formatInr(0)).toBe('₹0.00');
    expect(formatInr(-500)).toBe('-₹500.00');
  });
  it('converts paise to the number the API expects', () => {
    expect(minorToApiNumber(1999n)).toBe(19.99);
    expect(minorToApiNumber(1000000n)).toBe(10000);
  });
  it('handles zero allocation in percentages', () => {
    expect(percentOf(0, 0)).toBe(0);
    expect(percentOf(250, 1000)).toBe(25);
    expect(percentOf(5000, 1000)).toBe(100);
  });
  it('knows the manager-only limit is INR 10,000.00', () => {
    expect(MANAGER_LIMIT_MINOR).toBe(toMinor(10000));
  });
});

describe('exact amounts from the API', () => {
  it('reads decimal text exactly, including values a double cannot hold', async () => {
    const { toMinor: read, formatInr: show } = await import('../utils/money.js');
    expect(read('12345678901234567.89')).toBe(1234567890123456789n);
    expect(show('12345678901234567.89')).toBe('₹12,34,56,78,90,12,34,567.89');
    expect(read('10000.0')).toBe(1000000n);
    expect(read('0.5')).toBe(50n);
    expect(read('-12.30')).toBe(-1230n);
  });
  it('refuses typed amounts beyond what a JSON number carries exactly', () => {
    expect(parseMoneyInput('9999999999999.99')).toBe(999999999999999n);
    expect(parseMoneyInput('10000000000000')).toBeNull();
  });
});
