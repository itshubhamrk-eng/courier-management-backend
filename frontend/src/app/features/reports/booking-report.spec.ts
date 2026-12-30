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
import { ALL_ROWS } from '@core/models/page.model';
import { MasterDataService } from '@features/masters/master-data.service';
import { captureDownload, XLSX_TYPE } from '@shared/utils/xlsx-capture.testing';
import { ShipmentService } from '../shipment/shipment.service';
import { BookingReport } from './booking-report';

const page = <T>(content: T[]) => ({ content, page: 0, size: content.length, totalElements: content.length, totalPages: 1, first: true, last: true, hasNext: false });

describe('BookingReport export', () => {
  afterEach(() => { vi.restoreAllMocks(); TestBed.resetTestingModule(); });

  it('fetches every matching booking (ALL_ROWS) and writes .xlsx with a Total row', async () => {
    const ship = (n: string, amt: number) => ({ id: n, shipmentNumber: n, bookingDate: '2026-12-05', senderName: 'S', receiverName: 'R',
      bookingBranchId: 'b1', deliveryBranchId: 'b1', paymentModeId: 'p', chargeableWeight: 2, numberOfPackages: 1, netAmount: amt, status: 'BOOKED' });
    const service = {
      list: vi.fn().mockReturnValue(of(page([ship('A1', 100), ship('A2', 50)]))),
      summary: vi.fn().mockReturnValue(of(null)), commissionSummary: vi.fn().mockReturnValue(of([]))
    };
    TestBed.configureTestingModule({
      imports: [BookingReport],
      providers: [
        provideRouter([]), provideNoopAnimations(), provideHttpClient(), provideHttpClientTesting(),
        { provide: ShipmentService, useValue: service },
        { provide: AuthService, useValue: { user: signal(null), hasAnyRole: () => true, hasRole: () => true } },
        { provide: NotificationService, useValue: { info: vi.fn(), error: vi.fn() } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: MasterDataService, useValue: { options: () => of([{ value: 'b1', label: 'Pune' }, { value: 'p', label: 'Paid' }]) } }
      ]
    });
    const f = TestBed.createComponent(BookingReport);
    f.detectChanges();
    const dl = captureDownload();
    f.componentInstance.exportExcel();

    expect(service.list).toHaveBeenLastCalledWith(expect.objectContaining({ size: ALL_ROWS, page: 0 }));
    expect(dl.type()).toBe(XLSX_TYPE);
    expect(dl.filename()).toMatch(/^booking-report-.*\.xlsx$/);
    const rows = await dl.rows();
    expect(rows[0]).toEqual(['Booking Report']);
    const header = rows.find((r) => r[0] === 'Shipment No.')!;
    const amountAt = header.indexOf('Amount');
    expect(rows.find((r) => r[0] === 'A1')![1]).toBe('05-12-2026');
    expect(rows[rows.length - 1][amountAt]).toBe('150');
  });
});
