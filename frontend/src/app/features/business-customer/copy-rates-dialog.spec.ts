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
    copySetup.mockReset().mockReturnValue(of({ results: [
      { targetCustomerId: 'b', copied: true, zonesCreated: 2, locationsCreated: 3, ratesCopied: 1, error: null },
      { targetCustomerId: 'c', copied: false, zonesCreated: 0, locationsCreated: 0, ratesCopied: 0, error: 'zone West already exists' }] }));
    close.mockReset(); error.mockReset();
  });

  it('cannot submit until source and target are chosen and differ', () => {
    create();
    expect(dialog.canSubmit()).toBe(false);
    dialog.source.setValue('a');
    expect(dialog.canSubmit()).toBe(false);
    dialog.targets.setValue(['b']);
    expect(dialog.canSubmit()).toBe(true);
  });

  it('can submit with several targets selected', () => {
    create();
    dialog.source.setValue('a'); dialog.targets.setValue(['b', 'c']);
    expect(dialog.canSubmit()).toBe(true);
  });

  it('never offers the source as a target and clears it if already picked', () => {
    create();
    dialog.targets.setValue(['a', 'b']);
    dialog.source.setValue('a');
    expect(dialog.targetOptions().map((o) => o.value)).toEqual(['b', 'c']);
    expect(dialog.targets.value).toEqual(['b']);
  });

  it('prefills the target when launched for one customer', () => {
    create({ targetCustomerId: 'b' });
    expect(dialog.targets.value).toEqual(['b']);
  });

  it('submits and shows the copied counts', () => {
    create();
    dialog.source.setValue('a'); dialog.targets.setValue(['b', 'c']);
    dialog.submit();
    expect(copySetup).toHaveBeenCalledWith({ sourceCustomerId: 'a', targetCustomerIds: ['b', 'c'] });
    const rows = dialog.rows();
    expect(rows.map((r) => r.label)).toEqual(['C2 · Beta', 'C3 · Gamma']);
    expect(rows[0]).toMatchObject({ copied: true, zonesCreated: 2, locationsCreated: 3, ratesCopied: 1 });
    expect(rows[1]).toMatchObject({ copied: false, error: 'zone West already exists' });
  });

  it('shows the server message on a request failure and stays editable', () => {
    copySetup.mockReturnValue(throwError(() => ({ error: { message: 'Access denied' } })));
    create();
    dialog.source.setValue('a'); dialog.targets.setValue(['b']);
    dialog.submit();
    expect(error).toHaveBeenCalledWith('Access denied');
    expect(dialog.result()).toBeNull();
    expect(dialog.saving()).toBe(false);
  });

  it('closes with true only when at least one target was copied', () => {
    create();
    dialog.close();
    expect(close).toHaveBeenLastCalledWith(false);
    dialog.source.setValue('a'); dialog.targets.setValue(['b', 'c']);
    dialog.submit();
    dialog.close();
    expect(close).toHaveBeenLastCalledWith(true);
  });

  it('closes with false when every target was refused', () => {
    copySetup.mockReturnValue(of({ results: [
      { targetCustomerId: 'b', copied: false, zonesCreated: 0, locationsCreated: 0, ratesCopied: 0, error: 'clash' }] }));
    create();
    dialog.source.setValue('a'); dialog.targets.setValue(['b']);
    dialog.submit();
    dialog.close();
    expect(close).toHaveBeenLastCalledWith(false);
  });
});
