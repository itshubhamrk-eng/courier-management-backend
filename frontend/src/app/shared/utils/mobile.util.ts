/** Mobile numbers are entered as exactly the 10 digits (no +91, spaces or dashes). */
export const MOBILE_DIGITS = 10;

/** Keeps only digits and stops at 10 — what a mobile field accepts as it is typed or pasted.
 *  A pasted "+91 98765 43210" or "098765 43210" loses its country / trunk prefix first. */
export function cleanMobile(raw: string | null | undefined): string {
  let d = (raw ?? '').replace(/\D/g, '');
  if (d.length === 12 && d.startsWith('91')) d = d.slice(2);
  else if (d.length === 11 && d.startsWith('0')) d = d.slice(1);
  return d.slice(0, MOBILE_DIGITS);
}
