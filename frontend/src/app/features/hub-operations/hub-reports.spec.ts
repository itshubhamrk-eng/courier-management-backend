import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ALL_ROWS } from '@core/models/page.model';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { localIsoDate } from '@shared/utils/date.util';
import { HubOperationsService } from './hub-operations.service';
import { captureDownload, XLSX_TYPE } from '@shared/utils/xlsx-capture.testing';
import { HubReports } from './hub-reports';

const page = <T>(content: T[]) => of({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1,
  first: true, last: true, hasNext: false });

describe('HubReports', () => {
  const receivedReport = vi.fn();
  const receivedSummary = vi.fn();
  const shipmentList = vi.fn();
  const shipmentSummary = vi.fn();
  const manifestList = vi.fn();
  const manifestSummary = vi.fn();

  function create(branchId: string | null) {
    receivedReport.mockReset().mockReturnValue(page([{ receivedAt: '2026-12-30T06:00:00Z', shipmentId: 's1',
      shipmentNumber: 'SHP-1', manifestNumber: 'MFT-1', fromBranchId: 'kol', boxes: 2, weight: 3, receivedByName: 'Ravi' }]));
    receivedSummary.mockReset().mockReturnValue(of({ count: 1, boxes: 2, weight: 3 }));
    shipmentList.mockReset().mockReturnValue(page([]));
    shipmentSummary.mockReset().mockReturnValue(of({ totalCount: 0, totalChargeableWeight: 0, totalNetAmount: 0, statusCounts: {} }));
    manifestList.mockReset().mockReturnValue(page([]));
    manifestSummary.mockReset().mockReturnValue(of({ totalManifests: 0, totalShipments: 0, totalWeight: 0, totalPackages: 0, totalTripExpenses: 0 }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideNoopAnimations(),
        { provide: AuthService, useValue: { user: () => ({ branchId }), hasAnyRole: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { info: vi.fn(), error: vi.fn() } },
        { provide: HubOperationsService, useValue: { receivedReport, receivedSummary } },
        { provide: ShipmentService, useValue: { list: shipmentList, summary: shipmentSummary } },
        { provide: ManifestService, useValue: { list: manifestList, summary: manifestSummary } },
        { provide: MasterDataService, useValue: {
          options: () => of([{ value: 'pm1', label: 'Paid' }]),
          branchDirectory: () => of([
            { id: 'hub1', branchName: 'Pune Hub', branchCode: 'HB-PUN', branchType: 'HUB' },
            { id: 'hub2', branchName: 'Nagpur Hub', branchCode: 'HB-NGP', branchType: 'HUB' },
            { id: 'kol', branchName: 'Kolhapur', branchCode: 'CP-KOL', branchType: 'CP' }]) } }
      ]
    });
    const f = TestBed.createComponent(HubReports);
    f.detectChanges();
    return f;
  }

  afterEach(() => { TestBed.resetTestingModule(); vi.restoreAllMocks(); });

  it('shows the three report tabs', () => {
    const text = create('hub1').nativeElement.textContent;
    expect(text).toContain('Shipments Received at Hub');
    expect(text).toContain('Shipments Booked at Hub');
    expect(text).toContain('Manifests Created at Hub');
  });

  it('a hub login gets no picker and reads its own hub for today', () => {
    const f = create('hub1');
    expect(f.componentInstance.canPickHub).toBe(false);
    expect(f.nativeElement.querySelector('app-select')).toBeNull();
    const today = localIsoDate();
    expect(receivedReport).toHaveBeenLastCalledWith(expect.objectContaining({ hubBranchId: 'hub1', from: today, to: today, page: 0 }));
    expect(receivedSummary).toHaveBeenLastCalledWith(expect.objectContaining({ hubBranchId: 'hub1', from: today, to: today }));
    expect(f.nativeElement.textContent).toContain('SHP-1');
  });

  it('an admin gets a picker of hubs only, and nothing loads until one is picked', () => {
    const f = create(null);
    const p = f.componentInstance;
    expect(p.canPickHub).toBe(true);
    expect(f.nativeElement.querySelector('app-select')).not.toBeNull();
    expect(p.hubOptions().map((o) => o.value)).toEqual(['hub2', 'hub1']);
    expect(receivedReport).not.toHaveBeenCalled();
    p.hubControl.setValue('hub2');
    expect(receivedReport).toHaveBeenLastCalledWith(expect.objectContaining({ hubBranchId: 'hub2' }));
  });

  it('sends the picked dates and search on every tab', () => {
    const p = create('hub1').componentInstance;
    p.setFrom('2026-12-01');
    p.setTo('2026-12-30');
    p.onSearch('SHP');
    expect(receivedReport).toHaveBeenLastCalledWith(expect.objectContaining({ from: '2026-12-01', to: '2026-12-30', search: 'SHP' }));

    p.selectTab('booked');
    expect(shipmentList).toHaveBeenLastCalledWith(expect.objectContaining({
      bookingBranchId: 'hub1', bookingDateFrom: '2026-12-01', bookingDateTo: '2026-12-30', search: 'SHP' }));
    const status = shipmentList.mock.lastCall![0].status as unknown as string[];
    expect(status).not.toContain('CANCELLED');
    expect(shipmentSummary).toHaveBeenLastCalledWith(expect.objectContaining({ bookingBranchId: 'hub1', bookingDateFrom: '2026-12-01' }));

    p.selectTab('manifests');
    expect(manifestList).toHaveBeenLastCalledWith(expect.objectContaining({
      bookingBranchId: 'hub1', createdFrom: '2026-12-01', createdTo: '2026-12-30', search: 'SHP' }));
    expect(manifestSummary).toHaveBeenLastCalledWith(expect.objectContaining({ bookingBranchId: 'hub1', createdTo: '2026-12-30' }));
  });

  it('export asks for every filtered row, not one page, and writes .xlsx', async () => {
    const dl = captureDownload();
    const p = create('hub1').componentInstance;
    p.exportExcel();
    expect(receivedReport).toHaveBeenLastCalledWith(expect.objectContaining({ size: ALL_ROWS, page: 0, hubBranchId: 'hub1' }));
    expect(dl.type()).toBe(XLSX_TYPE);
    expect(dl.filename()).toMatch(/^hub-received-.*\.xlsx$/);
    const rows = await dl.rows();
    expect(rows[0]).toEqual(['Shipments Received at Hub']);
    expect(rows.find((r) => r[1] === 'SHP-1')!.slice(6, 9)).toEqual(['2', '3', 'Ravi']);
    expect(rows.flat()).not.toContain('AWB');
    expect(rows[rows.length - 1][0]).toBe('Total');
    p.selectTab('booked');
    p.exportExcel();
    expect(shipmentList).toHaveBeenLastCalledWith(expect.objectContaining({ size: ALL_ROWS, bookingBranchId: 'hub1' }));
    expect(dl.filename()).toMatch(/^hub-booked-.*\.xlsx$/);
    p.selectTab('manifests');
    p.exportExcel();
    expect(manifestList).toHaveBeenLastCalledWith(expect.objectContaining({ size: ALL_ROWS, bookingBranchId: 'hub1' }));
    expect(dl.filename()).toMatch(/^hub-manifests-.*\.xlsx$/);
    vi.restoreAllMocks();
  });
});
