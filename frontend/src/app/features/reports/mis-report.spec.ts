import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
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
import { MisReport } from './mis-report';
import { MIS_HEADERS, MisReportRow, misFileName } from './mis-report.util';

const page = <T>(content: T[]) => ({ content, page: 0, size: content.length, totalElements: content.length, totalPages: 1, first: true, last: true, hasNext: false });

const row = (over: Partial<MisReportRow> = {}): MisReportRow => ({
  shipmentId: 's1', bookingDate: '2026-12-10', awbNo: '1055068', consignorName: 'WELMADE', origin: 'PUNE',
  consigneeName: 'WELMADE AHMEDABAD', location: 'AHMEDABAD', manifestLocation: 'Rajkot Hub', qty: 1,
  actualWeight: 3, chargeableWeight: 25, invoiceNo: '54686', invoiceValue: 554545, tat: 5,
  deliveryDate: '2026-12-15', edd: '2026-12-17', status: 'DELIVERED', pod: 'PHOTO', ...over
});

function setup(rows: MisReportRow[], user: { branchId?: string } | null = null) {
  const api = { page: vi.fn().mockReturnValue(of(page(rows))) };
  TestBed.configureTestingModule({
    imports: [MisReport],
    providers: [
      provideRouter([]), provideNoopAnimations(), provideHttpClient(), provideHttpClientTesting(),
      { provide: ApiService, useValue: api },
      { provide: AuthService, useValue: { user: signal(user), hasAnyRole: () => true, hasRole: () => true } },
      { provide: NotificationService, useValue: { info: vi.fn(), error: vi.fn() } },
      { provide: BreadcrumbService, useValue: { set: vi.fn() } },
      { provide: MasterDataService, useValue: { options: () => of([{ value: 'b1', label: 'Pune' }]) } },
      { provide: CustomerService, useValue: { businessCustomers: () => of([{ id: 'c1', displayName: 'WELMADE', customerCode: 'C001' }]) } },
      { provide: CompanyProfileService, useValue: { get: () => of({ companyName: 'Amazing Logistics' }) } }
    ]
  });
  const f = TestBed.createComponent(MisReport);
  f.detectChanges();
  return { f, api };
}

describe('MisReport', () => {
  afterEach(() => { vi.restoreAllMocks(); TestBed.resetTestingModule(); });

  it('opens on this month so far, booked dates required by the server', () => {
    const { api } = setup([row()]);
    const today = new Date();
    const first = localIsoDate(new Date(today.getFullYear(), today.getMonth(), 1));
    expect(api.page).toHaveBeenCalledWith('/reports/mis', expect.objectContaining({
      bookedFrom: first, bookedTo: localIsoDate(today), page: 0
    }));
  });

  it('shows all 18 MIS columns with a View POD link to the shipment page', () => {
    const { f } = setup([row()]);
    const el: HTMLElement = f.nativeElement;
    const heads = Array.from(el.querySelectorAll('thead th')).map((t) => t.textContent!.trim());
    expect(heads.length).toBe(18);
    expect(heads.slice(1)).toEqual(MIS_HEADERS.slice(1));
    const link = el.querySelector('a.pod') as HTMLAnchorElement;
    expect(link.textContent!.trim()).toBe('View POD');
    expect(link.getAttribute('href')).toBe('/shipments/s1');
    expect(link.target).toBe('_blank');
    expect(el.textContent).toContain('10/12/2026');
    expect(el.textContent).toContain('Delivered');
  });

  it('exports every row (ALL_ROWS) in the sample layout: merged title, header row, Sr No, POD hyperlinks', async () => {
    const { f, api } = setup([row(), row({ shipmentId: 's2', awbNo: '2', pod: 'DOCUMENT' }),
      row({ shipmentId: 's3', awbNo: '3', pod: null, tat: null, deliveryDate: null, status: 'IN_SCAN', manifestLocation: null })]);
    const dl = captureDownload();
    f.componentInstance.exportExcel();

    expect(api.page).toHaveBeenLastCalledWith('/reports/mis', expect.objectContaining({ size: ALL_ROWS, page: 0 }));
    expect(dl.type()).toBe(XLSX_TYPE);
    expect(dl.filename()).toMatch(/^Amazing Logistics - MIS Report - ALL-\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}\.xlsx$/);
    const rows = await dl.rows();
    expect(rows[0]).toEqual(['Amazing Logistics - MIS Report']);
    expect(rows[1]).toEqual(MIS_HEADERS);
    expect(rows[2]).toEqual(['1', '10/12/2026', '1055068', 'WELMADE', 'PUNE', 'WELMADE AHMEDABAD', 'AHMEDABAD', 'Rajkot Hub',
      '1', '3', '25', '54686', '554545', '5', '15/12/2026', '17/12/2026', 'Delivered', 'View POD']);
    expect(rows[4][0]).toBe('3');
    expect(rows[4][13] ?? '').toBe('');
    expect(rows[4][16]).toBe('In Scan');
    expect(rows[4][17] ?? '').toBe('');
    const sheet = await dl.sheet();
    expect(sheet).toContain('<mergeCell ref="A1:R1"/>');
    expect(sheet).toContain('<hyperlink ref="R3" r:id="rIdL1"/>');
    expect(sheet).toContain('<hyperlink ref="R4" r:id="rIdL2"/>');
    expect(sheet).not.toContain('ref="R5"');
  });

  it('names the file after the chosen customer', () => {
    expect(misFileName('Amazing Logistics', 'WELMADE', new Date(2026, 11, 31, 14, 28, 7)))
      .toBe('Amazing Logistics - MIS Report - WELMADE-2026-12-31_14-28-07.xlsx');
    expect(misFileName('', null, new Date(2026, 0, 2, 3, 4, 5)))
      .toBe('MIS Report - ALL-2026-01-02_03-04-05.xlsx');
    expect(misFileName('A/B', 'X:Y', new Date(2026, 0, 2, 3, 4, 5)))
      .toBe('A B - MIS Report - X Y-2026-01-02_03-04-05.xlsx');
  });
});
