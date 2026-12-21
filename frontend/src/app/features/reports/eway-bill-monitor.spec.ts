import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { NotificationService } from '@core/services/notification.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { EwayBillActionsService } from '@features/shipment/eway-bill-actions.service';
import { EwayBillService } from '@features/shipment/eway-bill.service';
import { EwayBillMonitor } from './eway-bill-monitor';
import { EwayBillMonitorRow } from './eway-bill-monitor.util';

const at = new Date();
at.setHours(15, 15, 0, 0);
const base: EwayBillMonitorRow = {
  billId: 'b1', shipmentId: 's1', shipmentNumber: 'AMB-1', shipmentStatus: 'DISPATCHED', consignorName: 'Sender Traders',
  bookingBranchId: 'br1', ewayBillNumber: null, status: 'FAILED', validUntil: null, nextRetryAt: null, lastError: null,
  lastAttemptOutcome: 'REJECTED', testBill: false
};
const page = (content: EwayBillMonitorRow[]) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1, first: true, last: true, hasNext: false, hasPrevious: false });

describe('EwayBillMonitor', () => {
  const monitor = vi.fn();
  const counts = vi.fn();
  const actions = { retry: vi.fn(), correct: vi.fn(), extend: vi.fn(), cancelForCancelledShipment: vi.fn() };

  function create(roles: string[] = ['COMPANY_ADMIN']) {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { user: signal(null), roles: () => roles, permissions: () => [], hasAnyRole: (r: string[]) => r.some((x) => roles.includes(x)) } },
        { provide: NotificationService, useValue: { info: vi.fn(), error: vi.fn(), success: vi.fn() } },
        { provide: MasterDataService, useValue: { options: () => of([{ value: 'br1', label: 'Pune' }]) } },
        { provide: EwayBillService, useValue: { monitor, monitorCounts: counts } },
        { provide: EwayBillActionsService, useValue: actions }
      ]
    });
    const f = TestBed.createComponent(EwayBillMonitor);
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    const button = (label: string) => Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim().startsWith(label))!;
    return { f, el, button, text: () => el.textContent!.replace(/\s+/g, ' ') };
  }

  beforeEach(() => {
    vi.clearAllMocks();
    monitor.mockReturnValue(of(page([base])));
    counts.mockReturnValue(of({ accountBlockedReason: null, counts: { NEEDS_CORRECTION: 4, WAITING_RETRY: 2, EXPIRING: 0, NO_VEHICLE: 1, SHIPMENT_CANCELLED: 0, ALL: 90 } }));
  });

  it('shows the count on each tab and asks for the tab that is opened', () => {
    const { f, button, text } = create();
    expect(text()).toContain('Needs correction 4');
    expect(text()).toContain('Waiting to retry 2');
    expect(monitor.mock.calls[0][0]).toMatchObject({ view: 'NEEDS_CORRECTION', page: 0 });
    button('No vehicle').click();
    f.detectChanges();
    expect(monitor.mock.calls.at(-1)![0]).toMatchObject({ view: 'NO_VEHICLE', page: 0 });
  });

  it('says when a waiting bill is tried again, when validity is unknown, and marks test bills', () => {
    monitor.mockReturnValue(of(page([
      { ...base, nextRetryAt: at.toISOString() },
      { ...base, billId: 'b2', status: 'PART_A_GENERATED', ewayBillNumber: '123456789012', testBill: true }
    ])));
    const { text, el } = create();
    expect(text()).toContain('Next try 3:15 pm');
    expect(text()).toContain('Validity unknown');
    expect(Array.from(el.querySelectorAll('.tag')).map((t) => t.textContent!.trim())).toEqual(['TEST']);
  });

  it('shows why the account is blocked', () => {
    counts.mockReturnValue(of({ accountBlockedReason: 'Invalid password', counts: {} }));
    const { el } = create();
    expect(el.querySelector('[role=alert]')!.textContent).toContain('Invalid password');
  });

  it('runs the action of a row and reloads when something changed', () => {
    actions.correct.mockReturnValue(of(true));
    actions.retry.mockReturnValue(of(false));
    const { button } = create();
    button('Retry').click();
    expect(actions.retry).toHaveBeenCalledWith('b1');
    expect(monitor).toHaveBeenCalledTimes(1);
    button('Correct').click();
    expect(monitor).toHaveBeenCalledTimes(2);
    expect(counts).toHaveBeenCalledTimes(2);
  });

  it('offers no actions to someone who may only read', () => {
    const { button } = create(['ACCOUNTS']);
    expect(button('Retry')).toBeUndefined();
  });
});
