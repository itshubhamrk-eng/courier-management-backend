import { CUSTOM_ELEMENTS_SCHEMA, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { throwError } from 'rxjs';
import { Subject, of } from 'rxjs';
import { vi } from 'vitest';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { CustomerService } from '@features/customer/customer.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentPrintDataService } from '../shipment-print-data.service';
import { BulkBooking } from './bulk-booking';
import { BulkBookingService } from './bulk-booking.service';
import { BulkRowResult } from './bulk-booking.model';

describe('BulkBooking page', () => {
  const branchSig = signal('b1');
  let branches: { id: string; branchType: string }[] = [];
  let service: {
    template: ReturnType<typeof vi.fn>; parse: ReturnType<typeof vi.fn>;
    validate: ReturnType<typeof vi.fn>; book: ReturnType<typeof vi.fn>;
  };

  function create() {
    TestBed.configureTestingModule({
      imports: [BulkBooking],
      providers: [
        provideRouter([]),
        { provide: BulkBookingService, useValue: service },
        { provide: CustomerService, useValue: { businessCustomers: () => of([]) } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of(branches) } },
        { provide: ActingBranchService, useValue: { effectiveId: () => branchSig(), canAct: () => true } },
        { provide: ShipmentPrintDataService, useValue: { buildMany: () => of([]) } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn(), info: vi.fn() } },
        { provide: DialogService, useValue: { confirm: () => of(true) } },
      ],
    }).overrideComponent(BulkBooking, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const fixture = TestBed.createComponent(BulkBooking);
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(() => {
    branchSig.set('b1');
    branches = [{ id: 'b1', branchType: 'CP' }, { id: 'h1', branchType: 'HUB' }];
    service = {
      template: vi.fn(),
      parse: vi.fn(() => of({
        rows: [
          { rowNo: 2, cells: { receiverName: 'Asha' } },
          { rowNo: 3, cells: { receiverName: 'Ravi' } },
        ],
        fileErrors: [],
      })),
      validate: vi.fn(() => of([
        { rowNo: 2, errors: [], freight: 120, netAmount: 141.6, ewayBillRequired: false },
        { rowNo: 3, errors: [{ column: 'pieces', message: 'Pieces is required.' }], freight: null, netAmount: null, ewayBillRequired: false },
      ])),
      book: vi.fn(),
    };
  });

  it('in TBB mode the upload is disabled until a customer is picked', () => {
    const fixture = create();
    fixture.componentInstance.setMode('TBB');
    fixture.detectChanges();
    const input = fixture.nativeElement.querySelector('input[type=file]') as HTMLInputElement;
    expect(input.disabled).toBe(true);

    fixture.componentInstance.customerCtrl.setValue('c1');
    fixture.detectChanges();
    expect(input.disabled).toBe(false);
  });

  it('shows checked rows: ready count on the Book button and the bad cell marked', () => {
    const fixture = create();
    fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
    fixture.detectChanges();

    const book = fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement;
    expect(book.querySelector('.bb-btn__label')?.textContent?.trim()).toBe('Book 1 ready row');
    expect(book.disabled).toBe(false);
    const bad = fixture.nativeElement.querySelector('tr[data-row="3"] input[data-key="pieces"]') as HTMLInputElement;
    expect(bad.classList).toContain('bad');
    expect(bad.title).toBe('Pieces is required.');
  });

  it('books once even when Book is clicked twice', () => {
    const pending = new Subject<BulkRowResult[]>();
    service.book.mockReturnValue(pending);
    const fixture = create();
    fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
    fixture.detectChanges();

    const book = fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement;
    book.click();
    fixture.detectChanges();
    book.click();

    expect(service.book).toHaveBeenCalledTimes(1);
    expect(service.book.mock.calls[0][0].rows.map((r: { rowNo: number }) => r.rowNo)).toEqual([2]);
  });

  it('a booked row shows its number and can no longer be edited', () => {
    service.book.mockReturnValue(of([{ rowNo: 2, shipmentId: 's2', shipmentNumber: 'SHP0002', error: null }]));
    const fixture = create();
    fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement).click();
    fixture.detectChanges();

    const row = fixture.nativeElement.querySelector('tr[data-row="2"]') as HTMLElement;
    expect(row.textContent).toContain('SHP0002');
    const inputs = Array.from(row.querySelectorAll('input')) as HTMLInputElement[];
    expect(inputs.length).toBeGreaterThan(0);
    expect(inputs.every((i) => i.readOnly)).toBe(true);
  });

  it('a book call with no answer locks its rows instead of letting them be booked again', () => {
    service.book.mockReturnValue(throwError(() => ({ status: 504 })));
    const fixture = create();
    fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement).click();
    fixture.detectChanges();

    const row = fixture.componentInstance.rows().find((r) => r.rowNo === 2)!;
    expect(row.status).toBe('UNKNOWN');
    const el = fixture.nativeElement.querySelector('tr[data-row="2"]') as HTMLElement;
    expect(el.textContent).toContain('Shipment Search');
    expect((Array.from(el.querySelectorAll('input')) as HTMLInputElement[]).every((i) => i.readOnly)).toBe(true);
    fixture.componentInstance.recheckFailed();
    expect(fixture.componentInstance.rows().find((r) => r.rowNo === 2)!.status).toBe('UNKNOWN');
    expect((fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement).disabled).toBe(true);
  });

  it('customer and branch are fixed at upload: picker disabled, later branch change ignored', () => {
    service.book.mockReturnValue(of([]));
    const fixture = create();
    fixture.componentInstance.setMode('TBB');
    fixture.componentInstance.customerCtrl.setValue('c1');
    fixture.detectChanges();
    fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
    fixture.detectChanges();

    expect(fixture.componentInstance.customerCtrl.disabled).toBe(true);
    branchSig.set('b2');
    (fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement).click();
    expect(service.book.mock.calls[0][0]).toMatchObject({ mode: 'TBB', branchId: 'b1', customerId: 'c1' });

    fixture.componentInstance.clear();
    fixture.detectChanges();
    expect(fixture.componentInstance.customerCtrl.disabled).toBe(false);
  });

  it('after upload shows the file name and row count beside Upload', () => {
    const fixture = create();
    fixture.componentInstance.upload(new File(['x'], 'riyansh_jan01.xlsx'));
    fixture.detectChanges();
    const info = fixture.nativeElement.querySelector('[data-test=file-info]') as HTMLElement;
    expect(info.textContent?.replace(/\s+/g, ' ').trim()).toBe('riyansh_jan01.xlsx · 2 rows');
  });

  it('booking type is a two-option switch and filters are tabs with counts', () => {
    const fixture = create();
    const el: HTMLElement = fixture.nativeElement;
    const types = Array.from(el.querySelectorAll('[aria-label="Booking type"] [role=radio]')) as HTMLElement[];
    expect(types.map((t) => t.getAttribute('aria-checked'))).toEqual(['false', 'true']);
    fixture.componentInstance.setMode('TBB');
    fixture.detectChanges();
    expect(types.map((t) => t.getAttribute('aria-checked'))).toEqual(['true', 'false']);
    fixture.componentInstance.setMode('CASH');

    fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
    fixture.detectChanges();
    const tabs = Array.from(el.querySelectorAll('[role=tab]')) as HTMLElement[];
    expect(tabs.map((t) => t.textContent?.replace(/\s+/g, ' ').trim())).toEqual(['All 2', 'Errors 1', 'Ready 1', 'Booked 0']);
    expect(tabs[0].getAttribute('aria-selected')).toBe('true');
    tabs[1].click();
    fixture.detectChanges();
    expect(tabs[1].getAttribute('aria-selected')).toBe('true');
  });

  it('Clear table is a danger button on the right of the file row', () => {
    const fixture = create();
    fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
    fixture.detectChanges();
    const clear = fixture.nativeElement.querySelector('[data-test=clear]') as HTMLButtonElement;
    expect(clear.classList).toContain('bb-btn--danger');
  });
  describe('Booked at', () => {
    const switchEl = (f: { nativeElement: HTMLElement }) => f.nativeElement.querySelector('[data-test=booked-at]') as HTMLElement | null;
    const opts = (f: { nativeElement: HTMLElement }) =>
      Array.from(f.nativeElement.querySelectorAll('[aria-label="Booked at"] [role=radio]')) as HTMLButtonElement[];
    const labels = (f: { nativeElement: HTMLElement }) =>
      (Array.from(f.nativeElement.querySelectorAll('.bb-step__label')) as HTMLElement[]).map((l) => l.textContent?.trim());

    it('is hidden for a branch that is not a hub, and rows go as HUB', () => {
      const fixture = create();
      expect(switchEl(fixture)).toBeNull();
      expect(labels(fixture)).toEqual(['1 · Booking type', '2 · Excel']);
      fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
      expect(service.validate.mock.calls[0][0].bookedAt).toBe('HUB');
    });

    it('shows for a hub as a Hub / At customer switch, Hub by default, and renumbers the steps', () => {
      branchSig.set('h1');
      const fixture = create();
      expect(switchEl(fixture)).not.toBeNull();
      expect(opts(fixture).map((o) => o.textContent?.trim())).toEqual(['warehouseHub', 'storefrontAt customer']);
      expect(opts(fixture).map((o) => o.getAttribute('aria-checked'))).toEqual(['true', 'false']);
      expect(labels(fixture)).toEqual(['1 · Booking type', '2 · Booked at', '3 · Excel']);
      fixture.componentInstance.setMode('TBB');
      fixture.detectChanges();
      expect(labels(fixture)).toEqual(['1 · Booking type', '2 · Booked at', '4 · Excel']);
      expect(fixture.componentInstance.steps().customer).toBe(3);
    });

    it('At customer is sent with validate and book and shown beside the file name', () => {
      branchSig.set('h1');
      service.book.mockReturnValue(of([]));
      const fixture = create();
      opts(fixture)[1].click();
      fixture.detectChanges();
      fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
      fixture.detectChanges();
      (fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement).click();

      expect(service.validate.mock.calls[0][0]).toMatchObject({ branchId: 'h1', bookedAt: 'CUSTOMER' });
      expect(service.book.mock.calls[0][0]).toMatchObject({ branchId: 'h1', bookedAt: 'CUSTOMER' });
      const info = fixture.nativeElement.querySelector('[data-test=file-info]') as HTMLElement;
      expect(info.textContent?.replace(/\s+/g, ' ').trim()).toBe('b.xlsx · 2 rows · Booked at customer');
    });

    it('is locked after upload and fixed in the batch', () => {
      branchSig.set('h1');
      service.book.mockReturnValue(of([]));
      const fixture = create();
      fixture.componentInstance.setBookedAt('CUSTOMER');
      fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
      fixture.detectChanges();

      expect(opts(fixture).every((o) => o.disabled)).toBe(true);
      fixture.componentInstance.setBookedAt('HUB');
      expect(fixture.componentInstance.bookedAt()).toBe('CUSTOMER');
      // Even if the choice changed some other way, the rows keep the one they were checked with.
      fixture.componentInstance.bookedAt.set('HUB');
      (fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement).click();
      expect(service.book.mock.calls[0][0].bookedAt).toBe('CUSTOMER');
    });
  });
  describe('Book on behalf of', () => {
    it('is not offered to a branch that is not a hub, and nothing is sent', () => {
      const fixture = create();
      expect(fixture.nativeElement.querySelector('[data-test=on-behalf]')).toBeNull();
      fixture.componentInstance.setOnBehalf('b1');
      fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
      expect(service.validate.mock.calls[0][0].onBehalfOfBranchId).toBeUndefined();
    });

    it('a hub picks one branch for the whole file: sent with validate and book, locked after upload', () => {
      branchSig.set('h1');
      service.book.mockReturnValue(of([]));
      const fixture = create();
      expect(fixture.nativeElement.querySelector('[data-test=on-behalf]')).not.toBeNull();
      fixture.componentInstance.setOnBehalf('b1');
      fixture.componentInstance.upload(new File(['x'], 'b.xlsx'));
      fixture.detectChanges();

      expect(service.validate.mock.calls[0][0]).toMatchObject({ branchId: 'h1', onBehalfOfBranchId: 'b1' });
      fixture.componentInstance.setOnBehalf(null);
      expect(fixture.componentInstance.onBehalfOf()).toBe('b1');
      // Even if the choice changed some other way, the rows keep the one they were checked with.
      fixture.componentInstance.onBehalfOf.set(null);
      (fixture.nativeElement.querySelector('[data-test=book]') as HTMLButtonElement).click();
      expect(service.book.mock.calls[0][0]).toMatchObject({ branchId: 'h1', onBehalfOfBranchId: 'b1' });
    });

    it('a pick made for one hub is cleared when the acting hub changes', () => {
      branchSig.set('h1');
      const fixture = create();
      fixture.componentInstance.setOnBehalf('b1');
      fixture.detectChanges();
      expect(fixture.componentInstance.onBehalfOf()).toBe('b1');

      branchSig.set('h2');
      fixture.detectChanges();
      expect(fixture.componentInstance.onBehalfOf()).toBeNull();
    });
  });
});
