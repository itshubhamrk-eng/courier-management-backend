import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { EwayBillService } from '../eway-bill.service';
import { EwayBillNumberDialog } from './eway-bill-number-dialog';

describe('EwayBillNumberDialog', () => {
  const enterNumber = vi.fn();
  const close = vi.fn();

  function create() {
    TestBed.configureTestingModule({ providers: [
      { provide: MAT_DIALOG_DATA, useValue: { id: 'b1' } }, { provide: MatDialogRef, useValue: { close } },
      { provide: EwayBillService, useValue: { enterNumber } }] });
    const f = TestBed.createComponent(EwayBillNumberDialog);
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    const type = (name: string, value: string) => {
      const input = el.querySelector<HTMLInputElement>(`[name=${name}]`)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
      f.detectChanges();
    };
    const save = () => Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Save')!;
    return { f, el, type, save };
  }

  beforeEach(() => vi.clearAllMocks());

  it('saves a 12 or 14 digit number, with the validity when given', () => {
    enterNumber.mockReturnValue(of({}));
    const { type, save } = create();
    type('number', '12345');
    expect(save().disabled).toBe(true);
    type('number', '3310 0012 3456');
    save().click();
    expect(enterNumber).toHaveBeenCalledWith('b1', '331000123456', null);
    expect(close).toHaveBeenCalledWith(true);
    type('validUntil', '2026-12-24T23:59');
    save().click();
    expect(enterNumber.mock.calls[1][2]).toBe(new Date('2026-12-24T23:59').toISOString());
  });

  it('stays open and says why it was refused', () => {
    enterNumber.mockReturnValue(throwError(() => ({ error: { message: 'already belongs to shipment AMB-7' } })));
    const { f, el, type, save } = create();
    type('number', '331000123456');
    save().click();
    f.detectChanges();
    expect(el.textContent).toContain('AMB-7');
    expect(close).not.toHaveBeenCalled();
  });
});
