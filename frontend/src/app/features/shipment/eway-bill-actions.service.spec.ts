import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { NotificationService } from '@core/services/notification.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { EwayBillActionsService } from './eway-bill-actions.service';
import { EwayBillService } from './eway-bill.service';

describe('EwayBillActionsService', () => {
  const retry = vi.fn();
  const cancel = vi.fn();
  const confirm = vi.fn();
  const notify = { success: vi.fn(), error: vi.fn() };
  const unknown = throwError(() => ({ error: { message: 'Part-A retry failed: x. Check the E-Way Bill portal before retrying.' } }));

  function create() {
    TestBed.configureTestingModule({ providers: [
      { provide: EwayBillService, useValue: { retry, cancel } }, { provide: DialogService, useValue: { confirm } },
      { provide: NotificationService, useValue: notify }, { provide: MatDialog, useValue: {} }] });
    return TestBed.inject(EwayBillActionsService);
  }

  beforeEach(() => vi.clearAllMocks());

  it('asks about the portal only when the result is unknown, and then sends it again', () => {
    retry.mockReturnValueOnce(unknown).mockReturnValueOnce(of({}));
    confirm.mockReturnValue(of(true));
    const done = vi.fn();
    create().retry('b1').subscribe(done);
    expect(confirm.mock.calls[0][0].message).toContain('Have you checked the portal, and is there no bill for this invoice?');
    expect(retry.mock.calls).toEqual([['b1', false], ['b1', true]]);
    expect(done).toHaveBeenCalledWith(true);
    expect(notify.error).not.toHaveBeenCalled();
  });

  it('sends nothing when the person has not checked', () => {
    retry.mockReturnValue(unknown);
    confirm.mockReturnValue(of(false));
    create().retry('b1').subscribe();
    expect(retry).toHaveBeenCalledTimes(1);
  });

  it('a plain refusal is shown and still reloads, because the reason may be new', () => {
    retry.mockReturnValue(throwError(() => ({ error: { message: 'pincode is wrong' } })));
    const done = vi.fn();
    create().retry('b1').subscribe(done);
    expect(confirm).not.toHaveBeenCalled();
    expect(notify.error).toHaveBeenCalledWith('pincode is wrong');
    expect(done).toHaveBeenCalledWith(true);
  });

  it('cancels the bill of a cancelled shipment with that reason after a question', () => {
    confirm.mockReturnValue(of(true));
    cancel.mockReturnValue(of({}));
    create().cancelForCancelledShipment('b1').subscribe();
    expect(cancel).toHaveBeenCalledWith('b1', 'Shipment cancelled', 'ORDER_CANCELLED');
  });
});
