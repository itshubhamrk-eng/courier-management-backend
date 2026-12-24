import { Manifest } from '@core/models/shipment.model';
import { PENDING_PAGE_SIZE, filterPendingManifests, fromBranchOptions, nextShownCount } from './pending-manifest-filter.util';

const m = (id: string, manifestNumber: string, bookingBranchId: string) =>
  ({ id, manifestNumber, bookingBranchId } as Manifest);

describe('filterPendingManifests', () => {
  const list = [m('a', 'MFT-261223-4950', 'kol'), m('b', 'MFT-261224-1001', 'sat'), m('c', 'MFT-261224-2002', 'kol')];
  const numbers = new Map<string, string[]>([
    ['a', ['SHP-100', 'AWB-900']],
    ['b', ['SHP-200', 'AWB-800']]
  ]);

  it('keeps every manifest when nothing is picked or typed', () => {
    expect(filterPendingManifests(list, { fromBranchId: null, text: '', numbers }).map((x) => x.id)).toEqual(['a', 'b', 'c']);
  });

  it('keeps only manifests sent from the picked branch', () => {
    expect(filterPendingManifests(list, { fromBranchId: 'kol', text: '', numbers }).map((x) => x.id)).toEqual(['a', 'c']);
  });

  it('matches part of a manifest number, ignoring case and spaces', () => {
    expect(filterPendingManifests(list, { fromBranchId: null, text: '  mft-261224 ', numbers }).map((x) => x.id)).toEqual(['b', 'c']);
  });

  it('matches a shipment or AWB number carried on the manifest', () => {
    expect(filterPendingManifests(list, { fromBranchId: null, text: 'shp-200', numbers }).map((x) => x.id)).toEqual(['b']);
    expect(filterPendingManifests(list, { fromBranchId: null, text: 'AWB-900', numbers }).map((x) => x.id)).toEqual(['a']);
  });

  it('matches manifests the server found carrying the typed shipment, even before their cards load', () => {
    const hits = new Set(['c']);
    expect(filterPendingManifests(list, { fromBranchId: null, text: 'SHP-300', numbers, matchedIds: hits }).map((x) => x.id)).toEqual(['c']);
  });

  it('applies the branch and the typed number together', () => {
    expect(filterPendingManifests(list, { fromBranchId: 'sat', text: 'SHP-100', numbers })).toEqual([]);
  });
});

describe('fromBranchOptions', () => {
  it('lists each sending branch once, by name', () => {
    const list = [m('a', 'M1', 'kol'), m('b', 'M2', 'sat'), m('c', 'M3', 'kol')];
    const names = new Map([['kol', 'Kolhapur (CP-KOL)'], ['sat', 'Satara (CP-SAT)']]);
    expect(fromBranchOptions(list, names)).toEqual([
      { value: 'kol', label: 'Kolhapur (CP-KOL)' },
      { value: 'sat', label: 'Satara (CP-SAT)' }
    ]);
  });
});

describe('nextShownCount', () => {
  it('shows 20 more at a time, never past the end', () => {
    expect(PENDING_PAGE_SIZE).toBe(20);
    expect(nextShownCount(20, 75)).toBe(40);
    expect(nextShownCount(60, 75)).toBe(75);
    expect(nextShownCount(75, 75)).toBe(75);
  });
});
