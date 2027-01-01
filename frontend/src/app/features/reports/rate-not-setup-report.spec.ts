import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of } from 'rxjs';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { NotificationService } from '@core/services/notification.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { ApiService } from '@core/services/api.service';
import { ALL_ROWS } from '@core/models/page.model';
import { MasterDataService } from '@features/masters/master-data.service';
import { CustomerService } from '@features/customer/customer.service';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { localIsoDate } from '@shared/utils/date.util';
import { captureDownload, XLSX_TYPE } from '@shared/utils/xlsx-capture.testing';
import { RateNotSetupReport, RateNotSetupRow, RATE_NOT_SETUP_HEADERS, rateNotSetupFileName } from './rate-not-setup-report';

const page = <T>(content: T[]) => ({ content, page: 0, size: content.length, totalElements: content.length, totalPages: 1, first: true, last: true, hasNext: false });

const row = (over: Partial<RateNotSetupRow> = {}): RateNotSetupRow => ({
  shipmentId: 's1', bookingDate: '2026-12-10', awbNo: 'PUN-000001', customerName: 'WELMADE', fromBranch: 'Pune',
  fromDistrict: 'PUNE', toDistrict: 'AHMEDABAD', toPincode: '380001', pieces: 2, chargeableWeight: 25,
  bookingBranchName: 'Pune CP', rateNotSetSince: '2026-12-10T10:00:00', daysPending: 21, ...over
});

function setup(rows: RateNotSetupRow[], user: { branchId?: string } | null = null) {
  const api = { page: vi.fn().mockReturnValue(of(page(rows))) };
  TestBed.configureTestingModule({
    imports: [RateNotSetupReport],
    providers: [
      provideRouter([]), provideNoopAnimations(),
      { provide: ApiService, useValue: api },
      { provide: AuthService, useValue: { user: signal(user), hasAnyRole: () => true, hasRole: () => true } },
      { provide: NotificationService, useValue: { info: vi.fn(), error: vi.fn() } },
      { provide: BreadcrumbService, useValue: { set: vi.fn() } },
      { provide: MasterDataService, useValue: { options: () => of([{ value: 'b1', label: 'Pune' }]) } },
      { provide: CustomerService, useValue: { businessCustomers: () => of([{ id: 'c1', displayName: 'WELMADE', customerCode: 'C001' }]) } },
      { provide: CompanyProfileService, useValue: { get: () => of({ companyName: 'Amazing Logistics' }) } }
    ]
  });
  const f = TestBed.createComponent(RateNotSetupReport);
  f.detectChanges();
  return { f, api };
}

describe('RateNotSetupReport', () => {
  afterEach(() => { vi.restoreAllMocks(); TestBed.resetTestingModule(); });

  it('opens on this month so far', () => {
    const { api } = setup([row()]);
    const today = new Date();
    expect(api.page).toHaveBeenCalledWith('/reports/rate-not-setup', expect.objectContaining({
      bookedFrom: localIsoDate(new Date(today.getFullYear(), today.getMonth(), 1)), bookedTo: localIsoDate(today), page: 0
    }));
  });

  it('a branch user always gets their own branch and sees no Branch filter', () => {
    const { api, f } = setup([row()], { branchId: 'b9' });
    expect(api.page.mock.calls[0][1].branchId).toBeUndefined();
    expect((f.nativeElement as HTMLElement).textContent).not.toContain('All branches');
  });

  it('shows the columns, the shipment no. as a link to the shipment, and days pending', () => {
    const { f } = setup([row()]);
    const el: HTMLElement = f.nativeElement;
    const heads = Array.from(el.querySelectorAll('thead th')).map((t) => t.textContent!.trim());
    expect(heads.slice(1)).toEqual(RATE_NOT_SETUP_HEADERS.slice(1));
    const link = el.querySelector('a.awb') as HTMLAnchorElement;
    expect(link.textContent!.trim()).toBe('PUN-000001');
    expect(link.getAttribute('href')).toBe('/shipments/s1');
    expect(el.textContent).toContain('10/12/2026');
    expect(el.textContent).toContain('21');
  });

  it('exports every filtered row (ALL_ROWS), not one page', async () => {
    const { f, api } = setup([row(), row({ shipmentId: 's2', awbNo: 'PUN-000002', pieces: null, daysPending: 0 })]);
    const dl = captureDownload();
    f.componentInstance.exportExcel();

    expect(api.page).toHaveBeenLastCalledWith('/reports/rate-not-setup', expect.objectContaining({ size: ALL_ROWS, page: 0 }));
    expect(dl.type()).toBe(XLSX_TYPE);
    expect(dl.filename()).toMatch(/^Amazing Logistics - Rate Not Setup - \d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}\.xlsx$/);
    const rows = await dl.rows();
    expect(rows[0]).toEqual(RATE_NOT_SETUP_HEADERS);
    expect(rows[1]).toEqual(['1', '10/12/2026', 'PUN-000001', 'WELMADE', 'Pune', 'PUNE', 'AHMEDABAD', '380001', '2', '25', 'Pune CP', '21']);
    expect(rows.length).toBe(3);
  });

  it('names the file <Company> - Rate Not Setup - <stamp>', () => {
    expect(rateNotSetupFileName('Amazing Logistics', new Date(2026, 11, 31, 14, 28, 7)))
      .toBe('Amazing Logistics - Rate Not Setup - 2026-12-31_14-28-07.xlsx');
    expect(rateNotSetupFileName(null, new Date(2026, 0, 2, 3, 4, 5))).toBe('Rate Not Setup - 2026-01-02_03-04-05.xlsx');
  });
});
