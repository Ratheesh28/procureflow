import { MANAGER_LIMIT_MINOR, minorToPlain, parseMoneyInput, toMinor } from './money.js';

// The backend refuses totals above this (PurchaseRequestService.MAX_AMOUNT = 99999999999999999.99).
export const MAX_TOTAL_MINOR = 9999999999999999999n;

// Limits mirror PurchaseRequestInput / ItemInput on the backend. The server stays the authority.
export const LIMITS = { title: 150, justification: 2000, itemName: 150, maxItems: 50, maxQuantity: 2147483647 };

let nextKey = 1;
export const newItem = (partial = {}) => ({ key: nextKey++, itemName: '', quantity: '1', unitPrice: '', ...partial });

export function formFromRequest(request) {
  return {
    title: request.title,
    justification: request.justification,
    items: request.items.map((item) =>
      newItem({ itemName: item.itemName, quantity: String(item.quantity), unitPrice: minorToPlain(toMinor(item.unitPrice)) })),
  };
}

export function parseQuantity(text) {
  const t = String(text ?? '').trim();
  if (!/^\d{1,10}$/.test(t)) return null;
  const n = Number(t);
  return n >= 1 && n <= LIMITS.maxQuantity ? n : null;
}

/** Line total in paise, or null while the row is incomplete or invalid. */
export function lineTotalMinor(item) {
  const quantity = parseQuantity(item.quantity);
  const price = parseMoneyInput(item.unitPrice);
  if (quantity === null || price === null || price <= 0n) return null;
  return BigInt(quantity) * price;
}

export function grandTotalMinor(items) {
  return items.reduce((sum, item) => sum + (lineTotalMinor(item) ?? 0n), 0n);
}

export const needsFinance = (totalMinor) => totalMinor > MANAGER_LIMIT_MINOR;

/**
 * Returns { title, justification, items: [{itemName, quantity, unitPrice}], general } of messages.
 * Empty drafts are allowed by the backend; `forSubmit` additionally requires at least one item.
 */
export function validateForm(form, { forSubmit = false } = {}) {
  const errors = { items: {} };
  const title = form.title.trim();
  if (!title) errors.title = 'Enter a title.';
  else if (title.length > LIMITS.title) errors.title = `Keep the title within ${LIMITS.title} characters.`;
  const justification = form.justification.trim();
  if (!justification) errors.justification = 'Explain why this purchase is needed.';
  else if (justification.length > LIMITS.justification) errors.justification = `Keep this within ${LIMITS.justification} characters.`;

  if (form.items.length > LIMITS.maxItems) errors.general = `A request can have at most ${LIMITS.maxItems} items.`;
  if (forSubmit && form.items.length === 0) errors.general = 'Add at least one item before submitting.';

  if (!errors.general && grandTotalMinor(form.items) > MAX_TOTAL_MINOR) errors.general = 'The total is too large for one request.';

  form.items.forEach((item) => {
    const rowErrors = {};
    const name = item.itemName.trim();
    if (!name) rowErrors.itemName = 'Name the item.';
    else if (name.length > LIMITS.itemName) rowErrors.itemName = `At most ${LIMITS.itemName} characters.`;
    if (parseQuantity(item.quantity) === null) rowErrors.quantity = 'Whole number, 1 or more.';
    const price = parseMoneyInput(item.unitPrice);
    if (price === null) rowErrors.unitPrice = 'Amount with up to 2 decimals (max 13 digits).';
    else if (price <= 0n) rowErrors.unitPrice = 'Must be above zero.';
    if (Object.keys(rowErrors).length) errors.items[item.key] = rowErrors;
  });
  return errors;
}

export function hasErrors(errors) {
  return Boolean(errors.title || errors.justification || errors.general || Object.keys(errors.items).length);
}

/** The body for POST/PUT: only what a client may choose. No owner, department, status or total. */
export function toPayload(form) {
  return {
    title: form.title.trim(),
    justification: form.justification.trim(),
    items: form.items.map((item) => ({
      itemName: item.itemName.trim(),
      quantity: parseQuantity(item.quantity),
      unitPrice: Number(
        (() => {
          const minor = parseMoneyInput(item.unitPrice);
          return `${minor / 100n}.${String(minor % 100n).padStart(2, '0')}`;
        })(),
      ),
    })),
  };
}
