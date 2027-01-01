import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { MasterDataService } from '@features/masters/master-data.service';
import { VendorCodes } from './vendor-codes.service';

describe('VendorCodes', () => {
  function make() {
    TestBed.configureTestingModule({
      providers: [{ provide: MasterDataService, useValue: { branchDirectory: () => of([
        { id: 'v1', branchCode: 'VND-HYD', branchName: 'Hyderabad Express', branchType: 'PICKUP_DELIVERY_PARTNER' },
        { id: 'c1', branchCode: 'CP-AKLJ', branchName: 'AKLUJ', branchType: 'CP' }
      ]) } }]
    });
    return TestBed.inject(VendorCodes);
  }

  it('hides a vendor code, found by code or by id', () => {
    const v = make();
    expect(v.shown('VND-HYD')).toBeNull();
    expect(v.shown('OLD-CODE', 'v1')).toBeNull();
    expect(v.isVendor('VND-HYD')).toBe(true);
  });

  it('keeps any other code, and treats blank as nothing', () => {
    const v = make();
    expect(v.shown('CP-AKLJ', 'c1')).toBe('CP-AKLJ');
    expect(v.shown('UNKNOWN')).toBe('UNKNOWN');
    expect(v.shown('')).toBeNull();
    expect(v.shown(null)).toBeNull();
  });
});
