import { describe, expect, it } from 'vitest';
import { boxRateLabel, districtRateLabel } from './rate-source-label.util';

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

describe('boxRateLabel', () => {
  it('CUSTOMER_BOX gives "3 box(es) × ₹300"', () => {
    expect(boxRateLabel({ rateSource: 'CUSTOMER_BOX', boxes: 3, ratePerBox: 300 })).toBe('3 box(es) × ₹300');
  });

  it('CP_BOX gives the same label as CUSTOMER_BOX', () => {
    expect(boxRateLabel({ rateSource: 'CP_BOX', boxes: 3, ratePerBox: 150 })).toBe('3 box(es) × ₹150');
  });

  it('is null for every other source', () => {
    for (const rateSource of ['STATION_DISTRICT', 'DISTRICT_STATE', 'CUSTOMER_ZONE', 'MANUAL', undefined] as const) {
      expect(boxRateLabel({ rateSource })).toBeNull();
    }
  });
});
