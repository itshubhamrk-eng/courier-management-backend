import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of } from 'rxjs';
import { MasterDataService } from '@features/masters/master-data.service';
import { CustomerService } from '@features/customer/customer.service';
import { ShipmentSearchRequest } from '@core/models/shipment.model';
import { ShipmentFilter } from './shipment-filter';

/** The shared shipment / report filter carries the parent-customer choice. */
describe('ShipmentFilter — parent customer', () => {
  function create() {
    TestBed.configureTestingModule({
      imports: [ShipmentFilter],
      providers: [
        provideNoopAnimations(),
        { provide: MasterDataService, useValue: { options: () => of([]) } },
        { provide: CustomerService, useValue: { parents: () => of([{ id: 'p-1', displayName: 'Head', customerCode: 'H' }]) } }
      ]
    });
    const fixture = TestBed.createComponent(ShipmentFilter);
    fixture.detectChanges();
    const filter = fixture.componentInstance as unknown as {
      form: { patchValue: (v: object) => void }; apply: () => void;
    };
    let emitted: ShipmentSearchRequest | undefined;
    fixture.componentInstance.changed.subscribe((r) => (emitted = r));
    return { filter, emitted: () => emitted };
  }

  it('sends the picked parent customer', () => {
    const { filter, emitted } = create();
    filter.form.patchValue({ parentCustomerId: 'p-1' });
    filter.apply();
    expect(emitted()?.parentCustomerId).toBe('p-1');
  });

  it('leaves it out for "All customers"', () => {
    const { filter, emitted } = create();
    filter.form.patchValue({ parentCustomerId: '' });
    filter.apply();
    expect(emitted()?.parentCustomerId).toBeUndefined();
  });
});
