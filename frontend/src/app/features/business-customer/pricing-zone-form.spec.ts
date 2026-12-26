import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { EMPTY, of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';
import { PermissionService } from '@core/auth/permission.service';
import { NotificationService } from '@core/services/notification.service';
import { PricingZone } from '@core/models/pricing-zone.model';
import { CustomerService } from '@features/customer/customer.service';
import { BusinessCustomerService } from './business-customer.service';
import { PricingZoneForm } from './pricing-zone-form';

const DISTRICTS = ['Akola', 'Nagpur', 'Pune', 'Satara'];
const zone = (...names: string[]): PricingZone => ({
  id: 'z1', customerId: 'c1', customerName: 'Alpha', zoneName: 'West', fallbackScope: null, status: 'ACTIVE', hasRate: false, version: 0,
  locations: [...names].sort().map((n) => ({ id: 'id-' + n, districtId: n, districtName: n }))
});

describe('PricingZoneForm districts', () => {
  function create(id: string | null, service: Record<string, unknown> = {}) {
    TestBed.configureTestingModule({
      providers: [
        provideNoopAnimations(), provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => id } } } },
        { provide: PermissionService, useValue: { canAccess: () => true } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: CustomerService, useValue: {
          countries: () => of([{ id: 'in', label: 'India' }]), states: () => of([{ id: 'mh', label: 'Maharashtra' }]),
          districts: () => of(DISTRICTS.map((d) => ({ id: d, label: d }))), cities: () => of([]) } },
        { provide: BusinessCustomerService, useValue: { businessCustomers: () => EMPTY, zones: () => of([]), ...service } }
      ]
    });
    const f = TestBed.createComponent(PricingZoneForm);
    f.detectChanges();
    const c = f.componentInstance as unknown as { districtCtl: { setValue(v: string): void }; addLocation(): void };
    const names = () => Array.from((f.nativeElement as HTMLElement).querySelectorAll('.loc__name')).map((e) => e.textContent!.trim());
    return {
      f, names,
      add: (d: string) => { c.districtCtl.setValue(d); c.addLocation(); f.detectChanges(); },
      remove: (i: number) => { (f.nativeElement as HTMLElement).querySelectorAll<HTMLButtonElement>('.loc__rm')[i].click(); f.detectChanges(); }
    };
  }

  it('new zone: the district just added is on top, and remove takes out the right one', () => {
    const { add, remove, names } = create(null);
    add('Pune'); add('Akola'); add('Satara');
    expect(names()).toEqual(['Satara', 'Akola', 'Pune']);
    remove(1);
    expect(names()).toEqual(['Satara', 'Pune']);
  });

  it('existing zone: the district just added is on top although the server returns A–Z', () => {
    const addLocation = vi.fn()
      .mockReturnValueOnce(of(zone('Akola', 'Pune', 'Satara')))
      .mockReturnValueOnce(of(zone('Akola', 'Nagpur', 'Pune', 'Satara')));
    const { add, names } = create('z1', { zone: () => of(zone('Akola', 'Pune')), addLocation });
    expect(names()).toEqual(['Akola', 'Pune']);
    add('Satara'); add('Nagpur');
    expect(names()).toEqual(['Nagpur', 'Satara', 'Akola', 'Pune']);
  });
});
