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
