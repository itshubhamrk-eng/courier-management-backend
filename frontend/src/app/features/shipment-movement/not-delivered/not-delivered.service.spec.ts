import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';
import { NotificationService } from '@core/services/notification.service';
import { NotDeliveredService } from './not-delivered.service';

function setup(result: unknown) {
  const open = vi.fn(() => ({ afterClosed: () => of(result) }));
  const success = vi.fn();
  const warn = vi.fn();
  TestBed.configureTestingModule({
    providers: [
      { provide: MatDialog, useValue: { open } },
      { provide: NotificationService, useValue: { success, warn } }
    ]
  });
  return { service: TestBed.inject(NotDeliveredService), open, success, warn };
}

describe('NotDeliveredService', () => {
  it('toasts where the parcel waits for the next DRS', () => {
    const { service, success, open } = setup({ attemptNo: 1, maxAttempts: 3, outcome: 'RETRY', reason: 'CUSTOMER_UNAVAILABLE', deliveryBranchId: 'b1' });
    let done: unknown;
    service.open({ shipmentId: 's1', shipmentNumber: 'PNQH-000002' }, (id) => (id === 'b1' ? 'Pune Hub (PNQH)' : undefined))
      .subscribe((a) => (done = a));
    expect(open).toHaveBeenCalled();
    expect(success).toHaveBeenCalledWith('PNQH-000002 is back at Pune Hub (PNQH) for the next DRS (Customer not available).');
    expect(done).toMatchObject({ attemptNo: 1 });
  });

  it('warns RTO after the last attempt', () => {
    const { service, warn } = setup({ attemptNo: 3, maxAttempts: 3, outcome: 'RTO', reason: 'CUSTOMER_REFUSED', deliveryBranchId: 'b1' });
    service.open({ shipmentId: 's1', shipmentNumber: 'PNQH-000002' }).subscribe();
    expect(warn).toHaveBeenCalledWith('PNQH-000002 marked RTO after 3 attempts.');
  });

  it('does nothing when cancelled', () => {
    const { service, success, warn } = setup(undefined);
    let done: unknown = 'x';
    service.open({ shipmentId: 's1', shipmentNumber: 'PNQH-000002' }).subscribe((a) => (done = a));
    expect(success).not.toHaveBeenCalled();
    expect(warn).not.toHaveBeenCalled();
    expect(done).toBeUndefined();
  });

  it('opens a named dialog that only Cancel can close, so a save in flight is not lost', () => {
    const { service, open } = setup(undefined);
    service.open({ shipmentId: 's1', shipmentNumber: 'PNQH-000002' }).subscribe();
    expect(open).toHaveBeenCalledWith(expect.anything(),
      expect.objectContaining({ disableClose: true, ariaLabelledBy: 'nd-title' }));
  });

  it('says "the branch" when the branch has no name', () => {
    const { service, success } = setup({ attemptNo: 1, maxAttempts: 3, outcome: 'RETRY', reason: 'CUSTOMER_REFUSED', deliveryBranchId: 'b9' });
    service.open({ shipmentId: 's1', shipmentNumber: 'PNQH-000002' }, () => undefined).subscribe();
    expect(success).toHaveBeenCalledWith('PNQH-000002 is back at the branch for the next DRS (Customer refused).');
  });
});
