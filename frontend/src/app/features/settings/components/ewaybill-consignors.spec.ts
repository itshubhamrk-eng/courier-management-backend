import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { NotificationService } from '@core/services/notification.service';
import { EwayBillConsignorService } from '../ewaybill-consignor.service';
import { EwayBillConsignors } from './ewaybill-consignors';

const listed = [
  { id: 'c1', gstin: '27AAPFU0939F1ZV', name: 'Sender Traders', authorised: true, authorisedOn: '2026-12-21', authorisedNote: 'Letter 12', eInvoiceEnabled: false },
  { id: 'c2', gstin: '29AAGCB7383J1Z4', name: 'Big Mills', authorised: false, authorisedOn: null, authorisedNote: null, eInvoiceEnabled: true }
];

describe('EwayBillConsignors', () => {
  const service = { list: vi.fn(), create: vi.fn(), update: vi.fn() };
  const notify = { success: vi.fn(), error: vi.fn() };

  function create() {
    TestBed.configureTestingModule({ providers: [{ provide: EwayBillConsignorService, useValue: service }, { provide: NotificationService, useValue: notify }] });
    const f = TestBed.createComponent(EwayBillConsignors);
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    const button = (label: string) => Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim().startsWith(label))!;
    const press = (label: string) => { button(label).click(); f.detectChanges(); };
    const type = (name: string, v: string) => { const i = el.querySelector<HTMLInputElement>(`[name=${name}]`)!; i.value = v; i.dispatchEvent(new Event('input')); f.detectChanges(); };
    const tick = (name: string) => { el.querySelector<HTMLInputElement>(`[name=${name}]`)!.click(); f.detectChanges(); };
    return { el, button, press, type, tick, text: () => el.textContent!.replace(/\s+/g, ' ') };
  }

  beforeEach(() => { vi.clearAllMocks(); service.list.mockReturnValue(of(listed)); });

  it('lists who authorised us, when, and who uses e-invoicing', () => {
    const { text } = create();
    expect(text()).toContain('27AAPFU0939F1ZV');
    expect(text()).toContain('Sender Traders');
    expect(text()).toContain('Authorised on 21 Dec 2026');
    expect(text()).toContain('Not authorised');
    expect(text()).toContain('E-invoice');
    expect(text()).toContain('Bills are made automatically only for customers ticked here. Keep their written authorisation on file.');
  });

  it('cannot save an authorised customer without a date', () => {
    service.create.mockReturnValue(of({ ...listed[0], id: 'c3', gstin: '27AAPFU0939F1ZV' }));
    const { press, type, tick, button } = create();
    press('+ Add customer');
    type('gstin', '27aapfu0939f1zv');
    type('name', 'New Co');
    expect(button('Save').disabled).toBe(false);
    tick('authorised');
    expect(button('Save').disabled).toBe(true);
    type('authorisedOn', '2026-12-20');
    expect(button('Save').disabled).toBe(false);
    press('Save');
    expect(service.create).toHaveBeenCalledWith({ gstin: '27AAPFU0939F1ZV', name: 'New Co', authorised: true, authorisedOn: '2026-12-20', authorisedNote: null, eInvoiceEnabled: false });
  });

  it('says what is wrong with a GSTIN', () => {
    const { press, type, text, button } = create();
    press('+ Add customer');
    type('name', 'X');
    type('gstin', '27AAPFU0939F1ZZ');
    expect(text()).toContain('27AAPFU0939F1ZZ has a wrong check character');
    expect(button('Save').disabled).toBe(true);
    type('gstin', 'URP');
    expect(button('Save').disabled).toBe(true);
  });

  it('keeps the form open when the server refuses', () => {
    service.update.mockReturnValue(throwError(() => ({ error: { message: 'already on the list' } })));
    const { press, el } = create();
    press('Edit');
    press('Save');
    expect(service.update.mock.calls[0][0]).toBe('c1');
    expect(notify.error).toHaveBeenCalledWith('already on the list');
    expect(el.querySelector('[name=gstin]')).not.toBeNull();
  });
});
