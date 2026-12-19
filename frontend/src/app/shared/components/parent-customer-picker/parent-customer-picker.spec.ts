import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { of } from 'rxjs';
import { CustomerService } from '@features/customer/customer.service';
import { ParentCustomerPicker } from './parent-customer-picker';

/** The shared "Parent customer" filter: every customer that has children, plus "All customers". */
describe('ParentCustomerPicker', () => {
  const parents = [
    { id: 'p-1', displayName: 'Welmade Head Office', customerCode: 'WELMADE' },
    { id: 'p-2', displayName: 'Ambox Pune', customerCode: 'AMBOX' }
  ];

  function create(control = new FormControl<string | null>(null)) {
    TestBed.configureTestingModule({
      imports: [ParentCustomerPicker],
      providers: [{ provide: CustomerService, useValue: { parents: () => of(parents) } }]
    });
    const fixture = TestBed.createComponent(ParentCustomerPicker);
    fixture.componentRef.setInput('control', control);
    fixture.detectChanges();
    return { fixture, control, picker: fixture.componentInstance };
  }

  it('offers every parent customer by name and code', () => {
    const { picker } = create();
    expect(picker.options().map((o) => o.value)).toEqual(['p-1', 'p-2']);
    expect(picker.options()[0].label).toBe('Welmade Head Office (WELMADE)');
  });

  it('turns "All customers" into no filter', () => {
    const control = new FormControl<string | null>('p-1');
    create(control);
    control.setValue('');
    expect(ParentCustomerPicker.filterValue(control.value)).toBeUndefined();
    expect(ParentCustomerPicker.filterValue('p-2')).toBe('p-2');
  });
});
