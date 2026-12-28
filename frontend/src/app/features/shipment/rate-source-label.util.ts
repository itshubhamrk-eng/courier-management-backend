import { FreightCalculationResponse } from '@core/models/district-level-freight.model';

/** The booking preview's note when a District CP's home district rate priced the freight;
 *  null for every other source, which keeps the screen's own text. */
export function districtRateLabel(
  f: Pick<FreightCalculationResponse, 'rateSource' | 'fromDistrictName' | 'districtName' | 'stateName'>
): string | null {
  switch (f.rateSource) {
    case 'DISTRICT_DISTRICT': return `District rate: ${f.fromDistrictName} → ${f.districtName}`;
    case 'DISTRICT_STATE': return `District rate: ${f.fromDistrictName} → ${f.stateName} (state)`;
    default: return null;
  }
}

/** "3 box(es) × ₹300" for a per-box freight — a per-box TBB customer's (CUSTOMER_BOX) or a per-box
 *  CP's walk-in booking (CP_BOX) — which has no Rate/KG; null for every other source. */
export function boxRateLabel(
  f: Pick<FreightCalculationResponse, 'rateSource' | 'boxes' | 'ratePerBox'>
): string | null {
  return f.rateSource === 'CUSTOMER_BOX' || f.rateSource === 'CP_BOX' ? `${f.boxes} box(es) × ₹${f.ratePerBox}` : null;
}
