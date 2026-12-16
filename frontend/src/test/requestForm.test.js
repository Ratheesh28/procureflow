import { describe, expect, it } from 'vitest';
import { grandTotalMinor, hasErrors, lineTotalMinor, needsFinance, newItem, toPayload, validateForm } from '../utils/requestForm.js';

const item = (itemName, quantity, unitPrice) => newItem({ itemName, quantity, unitPrice });

describe('line items', () => {
  it('calculates line and grand totals exactly', () => {
    const items = [item('Laptop', '2', '45000.50'), item('Mouse', '3', '0.10')];
    expect(lineTotalMinor(items[0])).toBe(9000100n);
    expect(grandTotalMinor(items)).toBe(9000100n + 30n);
  });
  it('ignores incomplete rows in the total', () => {
    expect(grandTotalMinor([item('A', '1', '10'), item('B', '', '5'), item('C', '2', 'x')])).toBe(1000n);
  });
  it('requires Finance only strictly above 10,000.00', () => {
    expect(needsFinance(1000000n)).toBe(false);
    expect(needsFinance(1000001n)).toBe(true);
  });
});

describe('validation', () => {
  const ok = { title: 'T', justification: 'J', items: [item('Pen', '1', '5')] };
  it('accepts a complete request', () => expect(hasErrors(validateForm(ok, { forSubmit: true }))).toBe(false));
  it('allows an empty draft but not an empty submission', () => {
    const empty = { ...ok, items: [] };
    expect(hasErrors(validateForm(empty))).toBe(false);
    expect(validateForm(empty, { forSubmit: true }).general).toMatch(/at least one item/i);
  });
  it('requires title and justification, within limits', () => {
    expect(validateForm({ ...ok, title: '  ' }).title).toBeTruthy();
    expect(validateForm({ ...ok, justification: '' }).justification).toBeTruthy();
    expect(validateForm({ ...ok, title: 'x'.repeat(151) }).title).toBeTruthy();
  });
  it('rejects bad quantities and prices per row', () => {
    const bad = item('Pen', '0', '1.234');
    const errors = validateForm({ ...ok, items: [bad] });
    expect(errors.items[bad.key].quantity).toBeTruthy();
    expect(errors.items[bad.key].unitPrice).toBeTruthy();
    const zero = item('Pen', '1', '0');
    expect(validateForm({ ...ok, items: [zero] }).items[zero.key].unitPrice).toBeTruthy();
    const frac = item('Pen', '1.5', '1');
    expect(validateForm({ ...ok, items: [frac] }).items[frac.key].quantity).toBeTruthy();
  });
  it('limits a request to 50 items', () => {
    const many = Array.from({ length: 51 }, () => item('Pen', '1', '1'));
    expect(validateForm({ ...ok, items: many }).general).toMatch(/50/);
  });
});

describe('payload', () => {
  it('sends only title, justification and items - never owner, department, status or total', () => {
    const payload = toPayload({ title: ' T ', justification: ' J ', items: [item(' Pen ', '2', '19.99')] });
    expect(Object.keys(payload).sort()).toEqual(['items', 'justification', 'title']);
    expect(payload.items[0]).toEqual({ itemName: 'Pen', quantity: 2, unitPrice: 19.99 });
    expect(payload.title).toBe('T');
  });
});
