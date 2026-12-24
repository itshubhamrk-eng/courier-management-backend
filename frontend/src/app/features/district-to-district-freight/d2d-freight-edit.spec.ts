import { TestBed } from '@angular/core/testing';
import { describe, expect, it, vi } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, Router } from '@angular/router';
import { By } from '@angular/platform-browser';
import { of } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { D2dFreightForm } from './components/d2d-freight-form';
import { D2dFreightEdit } from './d2d-freight-edit';
import { D2dFreightService } from './d2d-freight.service';

describe('D2dFreightEdit', () => {
  it('offers the To State\'s districts when a State-level row is switched to District', () => {
    const goaDistricts = [{ value: 'd-9', label: 'North Goa' }];
    const row = {
      id: 'r-1', companyId: 'c', fromDistrictId: 'd-1', fromDistrictName: 'Pune',
      toDistrictId: null, toDistrictName: null, toStateId: 's-2', toStateName: 'Goa', level: 'STATE',
      rate1To15: 10, rate16To50: 9, rate51To100: 8, rate101To1000: 7, rate1001To1500: 6, rate1501To2000: 5,
      odaApplicable: true, odaCharge: 250, status: 'ACTIVE', version: 3
    };
    const masterOptionsScoped = vi.fn((_: string, p: Record<string, string>) =>
      of(p['stateId'] === 's-2' ? goaDistricts : []));
    TestBed.configureTestingModule({
      imports: [D2dFreightEdit],
      providers: [
        provideNoopAnimations(),
        { provide: D2dFreightService, useValue: { get: () => of(row) } },
        { provide: MasterDataService, useValue: {
          options: () => of([]), get: () => of({ stateId: 's-1' }), masterOptionsScoped
        } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: Router, useValue: { navigate: vi.fn() } },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 'r-1' } } } }
      ]
    });
    const fixture = TestBed.createComponent(D2dFreightEdit);
    fixture.detectChanges();
    const form = fixture.debugElement.query(By.directive(D2dFreightForm)).componentInstance as unknown as {
      form: { patchValue: (v: object) => void };
    };

    form.form.patchValue({ level: 'DISTRICT' });

    expect(fixture.componentInstance.toDistrictOptions()).toEqual(goaDistricts);
  });
});
