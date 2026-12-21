import { TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { EwayBillDetail } from '@core/models/shipment.model';
import { EwayBillService } from '../eway-bill.service';
import { EwayBillCorrectDialog } from './eway-bill-correct-dialog';

const party = { gstin: null, name: 'Sender', address: 'A', place: 'Pune', pincode: '411001', stateCode: '27' };
const detail = (over: Partial<EwayBillDetail> = {}): EwayBillDetail => ({
  id: 'b1', shipmentId: 's1', version: 4, status: 'FAILED', ewayBillNumber: null, lastError: 'Receiver pincode is wrong', lastAttemptOutcome: 'REJECTED',
  documentType: 'INVOICE', documentNumber: 'INV-1', documentDate: '2026-12-21', invoiceValue: 118000, distance: null,
  taxableValue: 100000, cgstAmount: 0, sgstAmount: 0, igstAmount: 18000, cessAmount: 0,
  consignor: { ...party }, consignee: { ...party, name: 'Receiver', pincode: '1', stateCode: '29' },
  lines: [{ productName: 'Laptop', hsnCode: '84713010', quantity: 1, quantityUnit: 'NOS', taxableValue: 100000, cgstRate: null, sgstRate: null, igstRate: 18, cessRate: null }],
  errors: [{ field: 'consigneePincode', message: 'Receiver pincode must be 6 digits.' }], warnings: [], ...over
});

describe('EwayBillCorrectDialog', () => {
  const correct = vi.fn();
  const close = vi.fn();

  function create() {
    TestBed.configureTestingModule({ providers: [
      { provide: MAT_DIALOG_DATA, useValue: { id: 'b1' } }, { provide: MatDialogRef, useValue: { close, disableClose: false } },
      { provide: EwayBillService, useValue: { detail: () => of(detail()), correct } }] });
    const f = TestBed.createComponent(EwayBillCorrectDialog);
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    const type = (name: string, v: string) => {
      const i = el.querySelector<HTMLInputElement>(`[name="${name}"]`)!;
      i.value = v; i.dispatchEvent(new Event('input')); i.dispatchEvent(new Event('change')); f.detectChanges();
    };
    const press = (label: string) => { Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim().startsWith(label))!.click(); f.detectChanges(); };
    const errorBeside = (name: string) => el.querySelector(`[name="${name}"]`)!.closest('label')!.querySelector('.err')?.textContent?.trim();
    return { f, el, type, press, errorBeside };
  }

  beforeEach(() => vi.clearAllMocks());

  it('shows each server error beside its field', () => {
    const { errorBeside } = create();
    expect(errorBeside('consigneePincode')).toBe('Receiver pincode must be 6 digits.');
    expect(errorBeside('consignorPincode')).toBeUndefined();
  });

  it('sends the corrected data and closes when the bill went through', () => {
    correct.mockReturnValue(of(detail({ status: 'PART_A_GENERATED', ewayBillNumber: '123456789012', errors: [] })));
    const { type, press } = create();
    type('consigneePincode', '560001');
    press('Save and send');
    expect(correct.mock.calls[0][0]).toBe('b1');
    expect(correct.mock.calls[0][1]).toMatchObject({ version: 4, documentNumber: 'INV-1', consignee: { pincode: '560001' }, lines: [{ hsnCode: '84713010', igstRate: 18 }] });
    expect(close).toHaveBeenCalledWith(true);
  });

  it('stays open with the new errors, and the next save uses the new version', () => {
    correct.mockReturnValue(of(detail({ version: 6, errors: [{ field: 'lines[0].hsnCode', message: 'Line 1: HSN code must be 4, 6 or 8 digits.' }] })));
    const { press, errorBeside } = create();
    press('Save and send');
    expect(close).not.toHaveBeenCalled();
    expect(errorBeside('lines[0].hsnCode')).toContain('HSN code');
    expect(errorBeside('consigneePincode')).toBeUndefined();
    press('Save and send');
    expect(correct.mock.calls[1][1].version).toBe(6);
    press('Close');
    expect(close).toHaveBeenCalledWith(true);
  });

  it('puts request validation errors beside their fields too', () => {
    correct.mockReturnValue(throwError(() => ({ error: { message: 'Request validation failed', errors: [{ field: 'consignee.name', message: 'must not be blank' }] } })));
    const { press, errorBeside } = create();
    press('Save and send');
    expect(errorBeside('consigneeName')).toBe('must not be blank');
    expect(close).not.toHaveBeenCalled();
  });

  it('adds and removes goods lines', () => {
    correct.mockReturnValue(of(detail()));
    const { el, press, type } = create();
    press('+ Add line');
    expect(el.querySelectorAll('.line').length).toBe(2);
    type('lines[1].productName', 'Phone');
    el.querySelector<HTMLButtonElement>('[aria-label="Remove line 1"]')!.click();
    press('Save and send');
    expect(correct.mock.calls[0][1].lines.map((l: { productName: string }) => l.productName)).toEqual(['Phone']);
  });

  it('closes with nothing changed when nothing was saved', () => {
    const { press } = create();
    press('Close');
    expect(close).toHaveBeenCalledWith(false);
  });
});
