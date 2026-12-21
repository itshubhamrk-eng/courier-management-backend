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
  const vehicleOnPortal = vi.fn();
  const confirm = vi.fn();
  const open = vi.fn();
  const notify = { success: vi.fn(), error: vi.fn() };
  const unknown = throwError(() => ({ error: { message: 'Part-A retry failed: x. Check the E-Way Bill portal before retrying.' } }));

  function create() {
    TestBed.configureTestingModule({ providers: [
      { provide: EwayBillService, useValue: { retry, cancel, vehicleOnPortal } }, { provide: DialogService, useValue: { confirm } },
      { provide: NotificationService, useValue: notify }, { provide: MatDialog, useValue: { open } }] });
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
    expect(cancel).toHaveBeenCalledWith('b1', 'Shipment cancelled', 'ORDER_CANCELLED', false);
  });

  it('asks about the vehicle when that is what is not known', () => {
    retry.mockReturnValueOnce(throwError(() => ({ error: { message: 'could not say whether the vehicle is on the bill (x). Check the E-Way Bill portal before retrying.' } })));
    confirm.mockReturnValue(of(false));
    create().run('RETRY', 'b1').subscribe();
    expect(confirm.mock.calls[0][0].message).toContain('is this vehicle not on the bill?');
  });

  it('marks the vehicle as updated on the portal only after a question', () => {
    confirm.mockReturnValueOnce(of(false)).mockReturnValueOnce(of(true));
    vehicleOnPortal.mockReturnValue(of({}));
    const service = create();
    service.run('VEHICLE_ON_PORTAL', 'b1').subscribe();
    expect(vehicleOnPortal).not.toHaveBeenCalled();
    service.run('VEHICLE_ON_PORTAL', 'b1').subscribe();
    expect(vehicleOnPortal).toHaveBeenCalledWith('b1');
  });

  it('entering a number reloads once it is saved', () => {
    open.mockReturnValue({ afterClosed: () => of(true) });
    const done = vi.fn();
    create().run('ENTER_NUMBER', 'b1').subscribe(done);
    expect(open.mock.calls[0][1].data).toEqual({ id: 'b1' });
    expect(done).toHaveBeenCalledWith(true);
  });

  it('cancels an unanswered bill only after the person looked on the portal', () => {
    cancel.mockReturnValueOnce(throwError(() => ({ error: { message: 'whether that bill exists (x). Check the E-Way Bill portal before retrying.' } }))).mockReturnValueOnce(of({}));
    confirm.mockReturnValue(of(true));
    create().cancel('b1', 'booked twice', null).subscribe();
    expect(cancel.mock.calls).toEqual([['b1', 'booked twice', null, false], ['b1', 'booked twice', null, true]]);
  });
});
