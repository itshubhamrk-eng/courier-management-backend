import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { NEVER, of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';
import { ShipmentMovementService } from '../shipment-movement.service';
import { NotDeliveredDialog } from './not-delivered-dialog';

function create(opts: { previous?: number; record?: ReturnType<typeof vi.fn> } = {}) {
  const close = vi.fn();
  const record = opts.record ?? vi.fn(() => of({ attemptNo: 1, outcome: 'RETRY' }));
  const previous = Array.from({ length: opts.previous ?? 0 }, (_, i) => ({ attemptNo: i + 1, maxAttempts: 3 }));
  TestBed.configureTestingModule({
    imports: [NotDeliveredDialog],
    providers: [
      { provide: MatDialogRef, useValue: { close } },
      { provide: MAT_DIALOG_DATA, useValue: { shipmentId: 'shp-1', shipmentNumber: 'PNQH-000002' } },
      { provide: ShipmentMovementService, useValue: { recordFailedDelivery: record, deliveryAttempts: () => of(previous) } }
    ]
  });
  const f = TestBed.createComponent(NotDeliveredDialog);
  f.detectChanges();
  const el = f.nativeElement as HTMLElement;
  const pick = (value: string) => {
    const radio = el.querySelector<HTMLInputElement>(`input[type=radio][value=${value}]`)!;
    radio.click();
    f.detectChanges();
  };
  const type = (text: string) => {
    const box = el.querySelector<HTMLTextAreaElement>('textarea')!;
    box.value = text;
    box.dispatchEvent(new Event('input'));
    f.detectChanges();
  };
  const submit = () => {
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    f.detectChanges();
  };
  return { f, el, close, record, pick, type, submit };
}

describe('NotDeliveredDialog', () => {
  it('lists the six reasons and asks for one before saving', () => {
    const { el, record, submit } = create();
    expect(el.querySelectorAll('input[type=radio]').length).toBe(6);
    expect(el.textContent).toContain('Customer asked to reschedule');
    submit();
    expect(record).not.toHaveBeenCalled();
    expect(el.textContent).toContain('Choose why the delivery failed.');
  });

  it('needs remarks for Other', () => {
    const { el, record, pick, submit, type } = create();
    pick('OTHER');
    expect(el.textContent).toContain('Remarks (required)');
    type('   ');
    submit();
    expect(record).not.toHaveBeenCalled();
    expect(el.textContent).toContain('Add remarks for "Other".');
    type('Gate locked');
    submit();
    expect(record).toHaveBeenCalledWith('shp-1', 'OTHER', 'Gate locked');
  });

  it('saves a plain reason and closes with the recorded attempt', () => {
    const { close, record, pick, submit } = create();
    pick('CUSTOMER_REFUSED');
    submit();
    expect(record).toHaveBeenCalledWith('shp-1', 'CUSTOMER_REFUSED', '');
    expect(close).toHaveBeenCalledWith({ attemptNo: 1, outcome: 'RETRY' });
  });

  it('shows the attempt number, and warns when this one returns the parcel to origin', () => {
    const first = create({ previous: 1 });
    expect(first.el.textContent).toContain('Attempt 2 of 3');
    expect(first.el.textContent).not.toContain('returned to origin (RTO)');
    TestBed.resetTestingModule();
    const last = create({ previous: 2 });
    expect(last.el.textContent).toContain('Attempt 3 of 3');
    expect(last.el.textContent).toContain('returned to origin (RTO)');
  });

  it('keeps the dialog open with the server message when the server refuses', () => {
    const record = vi.fn(() => throwError(() => new HttpErrorResponse({
      status: 422, error: { message: 'Shipment PNQH-000002 is DELIVERED — only an OUT_FOR_DELIVERY shipment can have a failed delivery attempt.' }
    })));
    const { el, close, pick, submit } = create({ record });
    pick('ADDRESS_NOT_FOUND');
    submit();
    expect(close).not.toHaveBeenCalled();
    expect(el.textContent).toContain('only an OUT_FOR_DELIVERY shipment can have a failed delivery attempt');
  });

  it('says the outcome is unknown when the server did not answer (0, 502, 503, 504)', () => {
    for (const status of [0, 502, 503, 504]) {
      TestBed.resetTestingModule();
      const record = vi.fn(() => throwError(() => new HttpErrorResponse({ status })));
      const { el, pick, submit } = create({ record });
      pick('CUSTOMER_REFUSED');
      submit();
      expect(el.textContent, `status ${status}`).toContain('may or may not have been recorded');
    }
  });

  it('posts once when submitted again while saving', () => {
    const record = vi.fn(() => NEVER);
    const { pick, submit } = create({ record });
    pick('CUSTOMER_REFUSED');
    submit();
    submit();
    expect(record).toHaveBeenCalledTimes(1);
  });

  it('names the heading and marks remarks required only for Other', () => {
    const { el, pick } = create();
    expect(el.querySelector('h2')!.id).toBe('nd-title');
    const box = el.querySelector('textarea')!;
    expect(box.getAttribute('aria-required')).toBeNull();
    pick('OTHER');
    expect(box.getAttribute('aria-required')).toBe('true');
  });
});
