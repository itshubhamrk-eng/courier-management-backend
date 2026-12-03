import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { of, throwError } from 'rxjs';
import { NotificationService } from '@core/services/notification.service';
import { BusinessCustomerService } from './business-customer.service';
import { CopyRatesDialog } from './copy-rates-dialog';

describe('CopyRatesDialog', () => {
  let fixture: ComponentFixture<CopyRatesDialog>;
  let dialog: CopyRatesDialog;
  const copySetup = vi.fn();
  const close = vi.fn();
  const error = vi.fn();
  const customers = { content: [
    { id: 'a', customerCode: 'C1', displayName: 'Alpha' },
    { id: 'b', customerCode: 'C2', displayName: 'Beta' },
    { id: 'c', customerCode: 'C3', displayName: 'Gamma' }] };

  function create(data: { targetCustomerId?: string } = {}) {
    TestBed.configureTestingModule({
      imports: [CopyRatesDialog],
      providers: [
        provideNoopAnimations(),
        { provide: MatDialogRef, useValue: { close } },
        { provide: MAT_DIALOG_DATA, useValue: data },
        { provide: NotificationService, useValue: { error } },
        { provide: BusinessCustomerService, useValue: { businessCustomers: () => of(customers), copySetup } }
      ]
    });
    fixture = TestBed.createComponent(CopyRatesDialog);
    dialog = fixture.componentInstance;
    fixture.detectChanges();
  }

  beforeEach(() => {
    copySetup.mockReset().mockReturnValue(of({ zonesCreated: 2, locationsCreated: 3, ratesCopied: 1 }));
    close.mockReset(); error.mockReset();
  });

  it('cannot submit until source and target are chosen and differ', () => {
    create();
    expect(dialog.canSubmit()).toBe(false);
    dialog.source.setValue('a');
    expect(dialog.canSubmit()).toBe(false);
    dialog.target.setValue('b');
    expect(dialog.canSubmit()).toBe(true);
  });

  it('never offers the source as a target and clears it if already picked', () => {
    create();
    dialog.target.setValue('a');
    dialog.source.setValue('a');
    expect(dialog.targetOptions().map((o) => o.value)).toEqual(['b', 'c']);
    expect(dialog.target.value).toBeNull();
  });

  it('prefills the target when launched for one customer', () => {
    create({ targetCustomerId: 'b' });
    expect(dialog.target.value).toBe('b');
  });

  it('submits and shows the copied counts', () => {
    create();
    dialog.source.setValue('a'); dialog.target.setValue('b');
    dialog.submit();
    expect(copySetup).toHaveBeenCalledWith({ sourceCustomerId: 'a', targetCustomerId: 'b' });
    expect(dialog.result()).toEqual({ zonesCreated: 2, locationsCreated: 3, ratesCopied: 1 });
  });

  it('shows the server message on a refusal and stays editable', () => {
    copySetup.mockReturnValue(throwError(() => ({ error: { message: 'Nothing was copied. zone \'West\' already exists on Beta.' } })));
    create();
    dialog.source.setValue('a'); dialog.target.setValue('b');
    dialog.submit();
    expect(error).toHaveBeenCalledWith('Nothing was copied. zone \'West\' already exists on Beta.');
    expect(dialog.result()).toBeNull();
    expect(dialog.saving()).toBe(false);
  });

  it('closes with true only after a successful copy', () => {
    create();
    dialog.close();
    expect(close).toHaveBeenLastCalledWith(false);
    dialog.source.setValue('a'); dialog.target.setValue('b');
    dialog.submit();
    dialog.close();
    expect(close).toHaveBeenLastCalledWith(true);
  });
});
