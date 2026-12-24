import { describe, expect, it } from 'vitest';
import { districtRateLabel } from './rate-source-label.util';

describe('districtRateLabel', () => {
  const base = { fromDistrictName: 'Pune', districtName: 'Nagpur', stateName: 'Maharashtra' };

  it('showsDistrictRateLabel', () => {
    expect(districtRateLabel({ ...base, rateSource: 'DISTRICT_DISTRICT' })).toBe('District rate: Pune → Nagpur');
  });

  it('names the state when the state-wide district rate priced it', () => {
    expect(districtRateLabel({ ...base, rateSource: 'DISTRICT_STATE' }))
      .toBe('District rate: Pune → Maharashtra (state)');
  });

  it('leaves every other source to the existing text', () => {
    for (const rateSource of ['STATION_DISTRICT', 'STATION_STATE', 'CUSTOMER_ZONE', 'MANUAL', undefined] as const) {
      expect(districtRateLabel({ ...base, rateSource })).toBeNull();
    }
  });
});
