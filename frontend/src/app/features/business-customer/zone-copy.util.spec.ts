import { describe, expect, it } from 'vitest';
import { PricingZone } from '@core/models/pricing-zone.model';
import { addCopiedLocations, recentFirst, recentLocationIds, zoneCopyOptions } from './zone-copy.util';

const zone = (id: string, name: string, customer: string, locs: number, fallback = false): PricingZone => ({
  id, customerId: 'c-' + customer, customerName: customer, zoneName: name, fallbackScope: fallback ? 'REST_OF_STATE' : null,
  status: 'ACTIVE', hasRate: false, version: 0,
  locations: Array.from({ length: locs }, (_, i) => ({ id: `${id}-${i}`, districtId: 'd' + i, districtName: 'D' + i }))
});

describe('zone copy', () => {
  it('offers every other zone that has districts/cities, labelled with its customer and count', () => {
    const opts = zoneCopyOptions([zone('z1', 'Pune', 'Alpha', 3), zone('z2', 'Mumbai', 'Beta', 0),
      zone('z3', 'Rest', 'Beta', 0, true), zone('z4', 'Here', 'Beta', 2)], 'z4');
    expect(opts).toEqual([{ value: 'z1', label: 'Alpha — Pune (3)' }]);
  });
  it('puts copied locations on top of the pending list, skipping ones it already covers', () => {
    const pending = [{ districtId: 'd1', cityId: null, label: 'D1' }];
    const { list, added, skipped } = addCopiedLocations(pending, [
      { id: 'a', districtId: 'd1', districtName: 'D1', cityId: 'c1', cityName: 'C1' },
      { id: 'b', districtId: 'd2', districtName: 'D2', cityId: 'c2', cityName: 'C2' }
    ]);
    expect(added).toBe(1);
    expect(skipped).toBe(1);
    expect(list.map((p) => p.label)).toEqual(['C2, D2', 'D1']);
  });
  it('lists locations added on this visit first, newest on top, then the rest in server order', () => {
    const loc = (id: string) => ({ id, districtId: id, districtName: id });
    const start = [loc('Akola'), loc('Pune')];
    const afterFirst = [loc('Akola'), loc('Nagpur'), loc('Pune')];
    const afterSecond = [loc('Akola'), loc('Nagpur'), loc('Pune'), loc('Satara')];
    let recent = recentLocationIds(start, afterFirst, []);
    recent = recentLocationIds(afterFirst, afterSecond, recent);
    expect(recentFirst(afterSecond, recent).map((l) => l.id)).toEqual(['Satara', 'Nagpur', 'Akola', 'Pune']);
    // A removed one simply drops out.
    expect(recentFirst(afterFirst, recent).map((l) => l.id)).toEqual(['Nagpur', 'Akola', 'Pune']);
  });
});
