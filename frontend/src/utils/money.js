// Money is handled in integer paise (minor units) as BigInt, never as floating point.
// The backend sends JSON numbers with two decimals; toMinor converts them once.

export const MANAGER_LIMIT_MINOR = 1000000n; // INR 10,000.00: above this, Finance must approve too.

export function toMinor(value) {
  if (typeof value === 'bigint') return value;
  if (value === null || value === undefined || value === '') return 0n;
  if (typeof value === 'string') return decimalStringToMinor(value);
  return BigInt(Math.round(Number(value) * 100));
}

/**
 * The API client keeps money fields as the exact text the server sent ("12345678901234567.89"), so
 * large amounts are never squeezed through a 64-bit float. This reads such text exactly.
 */
function decimalStringToMinor(text) {
  const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(text.trim());
  if (!match) return BigInt(Math.round(Number(text) * 100)); // e.g. exponent notation, never sent for DECIMAL(19,2)
  const [, sign, whole, fraction = ''] = match;
  const padded = fraction.padEnd(2, '0');
  let minor = BigInt(whole) * 100n + BigInt(padded.slice(0, 2));
  if (padded.length > 2 && padded.charCodeAt(2) >= 53) minor += 1n; // half-up; the database never holds more than 2 decimals
  return sign ? -minor : minor;
}

/** Paise as plain text for an input box: 1234.50 */
export function minorToPlain(minor) {
  const negative = minor < 0n;
  const abs = negative ? -minor : minor;
  return `${negative ? '-' : ''}${abs / 100n}.${String(abs % 100n).padStart(2, '0')}`;
}

/**
 * Parses text typed by a person ("1,250.5") into paise, or null when it is not a valid amount.
 * At most 13 whole digits: the API takes JSON numbers, which are exact only up to about 15 significant
 * digits, so larger amounts are refused here instead of being rounded silently.
 */
export function parseMoneyInput(text) {
  const cleaned = String(text ?? '').trim().replace(/,/g, '');
  if (!/^\d{1,13}(\.\d{1,2})?$/.test(cleaned)) return null;
  const [whole, fraction = ''] = cleaned.split('.');
  return BigInt(whole) * 100n + BigInt(fraction.padEnd(2, '0'));
}

/** Paise to the number the API expects (exactly two decimals at most). */
export function minorToApiNumber(minor) {
  const negative = minor < 0n;
  const abs = negative ? -minor : minor;
  const text = `${abs / 100n}.${String(abs % 100n).padStart(2, '0')}`;
  return Number(negative ? `-${text}` : text);
}

const wholeFormat = new Intl.NumberFormat('en-IN');
const compactFormat = new Intl.NumberFormat('en-IN', { notation: 'compact', maximumFractionDigits: 1 });

/** Indian rupee formatting with lakh/crore grouping, exact for any size: INR 12,34,567.80 */
export function formatInr(value) {
  const minor = toMinor(value);
  const negative = minor < 0n;
  const abs = negative ? -minor : minor;
  const fraction = String(abs % 100n).padStart(2, '0');
  return `${negative ? '-' : ''}₹${wholeFormat.format(abs / 100n)}.${fraction}`;
}

/** Short form for chart axes: 1.2L, 3Cr. */
export function formatInrCompact(value) {
  const rupees = Number(toMinor(value)) / 100;
  return `₹${compactFormat.format(rupees)}`;
}

/** Percentage of part/whole, 0 when whole is zero. */
export function percentOf(part, whole) {
  const p = toMinor(part);
  const w = toMinor(whole);
  if (w <= 0n) return 0;
  return Math.max(0, Math.min(100, Number((p * 10000n) / w) / 100));
}

export function sumMinor(values) {
  return values.reduce((total, v) => total + toMinor(v), 0n);
}
