import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { describe, expect, it, vi, afterEach } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { NotificationService } from '@core/services/notification.service';
import { Manifest, ShipmentDrs } from '@core/models/shipment.model';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { PrintLogService } from '@features/print-log/print-log.service';
import { ShipmentMovementService } from './shipment-movement.service';
import { ShipmentDocPrintService } from './shipment-doc-print.service';

/** Prints a tracked shipment's DRS run and manifest legs, the same sheets DRS Report and
 *  Manifest Creation print. */
describe('ShipmentDocPrintService', () => {
  const printWindow = vi.fn();
  const drsDetail = vi.fn();
  const shipments = vi.fn();
  const error = vi.fn();

  function setup() {
    printWindow.mockReset(); drsDetail.mockReset(); shipments.mockReset(); error.mockReset();
    TestBed.configureTestingModule({
      providers: [
        { provide: PrintLogService, useValue: { printWindow } },
        { provide: ShipmentMovementService, useValue: { drsDetail } },
        { provide: ManifestService, useValue: { shipments } },
        { provide: MasterDataService, useValue: {
          branchDirectory: () => of([{ id: 'b1', branchName: 'Pune', branchCode: 'PUN', city: 'Pune' },
                                     { id: 'b2', branchName: 'Mumbai', branchCode: 'MUM', city: null }]),
          options: () => of([{ value: 'pm1', label: 'To Pay' }]),
          list: () => of({ content: [{ id: 'pm1', collectAtDelivery: true, cashOnDelivery: false }] })
        } },
        { provide: CompanyProfileService, useValue: { get: () => of({ companyName: 'OCCPL Logistics Pvt Ltd' }) } },
        { provide: AuthService, useValue: { companyName: () => 'OCCPL', companyLogo: () => null } },
        { provide: NotificationService, useValue: { error } }
      ]
    });
    return TestBed.inject(ShipmentDocPrintService);
  }

  afterEach(() => vi.restoreAllMocks());

  const DRS: ShipmentDrs = {
    drsNumber: 'DRS-7', deliveryBranchId: 'b2', deliveryUserId: 'u1', status: 'OUT_FOR_DELIVERY',
    assignedAt: '2026-12-29T20:30:00Z'
  };

  it('prints the whole DRS run (delivery user + branch + UTC day) as the DRS sheet', () => {
    const svc = setup();
    const win = {} as Window;
    vi.spyOn(window, 'open').mockReturnValue(win);
    drsDetail.mockReturnValue(of({
      deliveryUserId: 'u1', deliveryBranchId: 'b2', runDate: '2026-12-29', drsNumber: 'DRS-7',
      shipments: [
        { shipmentNumber: 'SHP-1', receiverName: 'A', receiverContact: '1', paymentModeId: 'pm1', netAmount: 250 },
        { shipmentNumber: 'SHP-2', receiverName: 'B', receiverContact: '2', paymentModeId: 'pm1', netAmount: 100 }
      ]
    }));
    svc.printDrs(DRS, 'Ravi');
    expect(drsDetail).toHaveBeenCalledWith('u1', 'b2', '2026-12-29', null, null);
    expect(printWindow).toHaveBeenCalledWith(win, expect.any(String), 'DRS', 'DRS-7', 'DRS-7');
    const html = printWindow.mock.calls[0][1] as string;
    expect(html).toContain('DELIVERY RUN SHEET');
    expect(html).toContain('SHP-1');
    expect(html).toContain('SHP-2');
    expect(html).toContain('Ravi');
    expect(html).toContain('350');
  });

  it('asks for a named delivery person run by name and mobile', () => {
    const svc = setup();
    vi.spyOn(window, 'open').mockReturnValue({} as Window);
    drsDetail.mockReturnValue(of({ deliveryBranchId: 'b2', runDate: '2026-12-29', drsNumber: 'DRS-7', shipments: [] }));
    svc.printDrs({ ...DRS, deliveryUserId: null, deliveryPersonName: 'Raju', deliveryPersonMobile: '98' }, 'Raju');
    expect(drsDetail).toHaveBeenCalledWith(null, 'b2', '2026-12-29', 'Raju', '98');
  });

  it('prints a manifest leg as the Manifest Creation sheet with every shipment on it', () => {
    const svc = setup();
    const win = {} as Window;
    vi.spyOn(window, 'open').mockReturnValue(win);
    shipments.mockReturnValue(of([
      { shipmentNumber: 'SHP-1', senderName: 'S', receiverName: 'R', chargeableWeight: 5, paymentModeId: 'pm1', netAmount: 400 },
      { shipmentNumber: 'SHP-9', senderName: 'S2', receiverName: 'R2', chargeableWeight: 3, paymentModeId: 'x', netAmount: 90 }
    ]));
    const m = { id: 'm1', manifestNumber: 'MF-11', bookingBranchId: 'b1', deliveryBranchId: 'b2', createdAt: '2026-12-28T10:00:00Z' } as Manifest;
    svc.printManifest(m);
    expect(shipments).toHaveBeenCalledWith('m1');
    expect(printWindow).toHaveBeenCalledWith(win, expect.any(String), 'LOADING_SHEET', 'm1', 'MF-11');
    const html = printWindow.mock.calls[0][1] as string;
    expect(html).toContain('MF-11');
    expect(html).toContain('SHP-1');
    expect(html).toContain('SHP-9');
    expect(html).toContain('Pune');
    expect(html).toContain('Mumbai');
  });

  it('says so when the browser blocks the print tab', () => {
    const svc = setup();
    vi.spyOn(window, 'open').mockReturnValue(null);
    svc.printManifest({ id: 'm1', manifestNumber: 'MF-11' } as Manifest);
    svc.printDrs(DRS, 'Ravi');
    expect(error).toHaveBeenCalledTimes(2);
    expect(shipments).not.toHaveBeenCalled();
    expect(drsDetail).not.toHaveBeenCalled();
  });
});
