/**
 * "Rate Not Setup": a TBB (credit) customer with no rate on the booked lane. The server books the
 * shipment with zero charges, flags it `rateNotSet`, and prices it on its own once the rate is
 * added. Any other payment mode still cannot be booked without a rate.
 */
export const RATE_NOT_SET_NOTE =
  'No rate set for this customer on this route — it will be booked as Rate Not Setup and priced automatically once the rate is added.';

/** Shown instead when the booking is not TBB: the booking stays blocked, as before. */
export const RATE_NOT_SET_BLOCKED =
  'No rate set for this customer on this route. Add the rate, or book it as TBB (credit).';

/** Label for the badge on shipment lists and views. */
export const RATE_NOT_SET_LABEL = 'Rate Not Setup';

type Flagged = { rateNotSet?: boolean | null } | null | undefined;

/** `'note'` = TBB, book it as Rate Not Setup; `'blocked'` = other modes, cannot book; null = priced. */
export function rateNotSetState(isTbb: boolean, ...responses: Flagged[]): 'note' | 'blocked' | null {
  if (!responses.some((r) => !!r?.rateNotSet)) return null;
  return isTbb ? 'note' : 'blocked';
}
