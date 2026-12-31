/** TBB (To Be Billed) is the credit-customer payment mode. Its amounts are hidden everywhere
 *  (booking summary, receipts, shipment views, reports) except the business billing invoice. */
export const isTbbLabel = (label: string | null | undefined): boolean => {
  const l = (label ?? '').toUpperCase();
  return l.endsWith('(TBB)') || l === 'TBB' || l.includes('TO BE BILLED');
};

/** The note shown where the server left a TBB amount out for this user. */
export const TBB_HIDDEN_NOTE = 'Credit customer (TBB) — amounts are shown to Company Admin only.';

/**
 * True when the server took this TBB row's money out for the signed-in user (owner's rule
 * 2026-12-31: only Company Admin sees TBB charges). Its amounts are then null — show them as
 * hidden, never as 0.
 */
export const ZERO_CHARGE_BREAKUP = {
  freight: 0, fuelCharge: 0, handlingCharge: 0, odaCharge: 0, insuranceCharge: 0, applicableCharges: 0,
  applicableChargeLines: [], gstAmount: 0, discount: 0, roundOff: 0, netAmount: 0
};

export const chargesHidden = (x: { chargesHidden?: boolean | null } | null | undefined): boolean => !!x?.chargesHidden;
