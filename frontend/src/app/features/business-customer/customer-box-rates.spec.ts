import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject, of, throwError } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { PermissionService } from '@core/auth/permission.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { CustomerService } from '@features/customer/customer.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { BoxRate, BoxRateImportResult } from '@core/models/customer-box-rate.model';
import { BusinessCustomerService } from './business-customer.service';
import { CustomerBoxRateService } from './customer-box-rate.service';
import { CustomerBoxRates } from './customer-box-rates';

const rate: BoxRate = {
  id: 'r1', customerId: 'c1', fromDistrictId: 'f1', fromDistrictName: 'Nashik', districtId: 'd1', districtName: 'Pune', stateName: 'Maharashtra',
  ratePerBox: 120, odaApplicable: true, odaCharge: 250, status: 'ACTIVE', version: 3
};

const result = (statuses: string[]): BoxRateImportResult => ({
  totalRows: statuses.length,
  okDistricts: statuses.filter((s) => s !== 'ERROR').length,
  failedRows: statuses.filter((s) => s === 'ERROR').length,
  rows: statuses.map((status, i) => ({
    rowNumber: i + 2, pincode: null, districtName: `District ${i}`, ratePerBox: 100, status,
    message: status === 'ERROR' ? 'District "Nowhere" is not on file.' : null
  }))
});

describe('CustomerBoxRates', () => {
  let fixture: ComponentFixture<CustomerBoxRates>;
  let page: CustomerBoxRates;
  const file = new File(['x'], 'boxes.xlsx');
  const service = {
    list: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn(),
    activate: vi.fn(), deactivate: vi.fn(), preview: vi.fn(), import: vi.fn(), template: vi.fn()
  };
  const getCustomer = vi.fn();
  const loadDistricts = vi.fn();
  const notifyError = vi.fn();

  const text = () => (fixture.nativeElement as HTMLElement).textContent ?? '';
  const pick = (id: string) => { page.customerCtl.setValue(id); fixture.detectChanges(); };
  const upload = () => {
    page.onFile({ target: { files: [file], value: 'boxes.xlsx' } } as unknown as Event);
    fixture.detectChanges();
  };
  const pickFrom = () => {
    page.fromStateCtl.setValue('s1');
    page.fromDistrictCtl.setValue('f1');
    fixture.detectChanges();
  };
  const button = (label: string) => Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'))
    .find((b) => b.textContent?.includes(label))!;
  const importButton = () => (fixture.nativeElement as HTMLElement)
    .querySelector<HTMLButtonElement>('[data-test="import"] button');

  beforeEach(() => {
    Object.values(service).forEach((f) => f.mockReset());
    service.list.mockReturnValue(of([rate]));
    loadDistricts.mockReset().mockReturnValue(of([{ value: 'f1', label: 'Nashik' }]));
    notifyError.mockReset();
    getCustomer.mockReset().mockReturnValue(of({ id: 'c1', displayName: 'Acme', rateType: 'PER_BOX' }));
    TestBed.configureTestingModule({
      imports: [CustomerBoxRates],
      providers: [
        provideNoopAnimations(),
        { provide: CustomerBoxRateService, useValue: service },
        { provide: BusinessCustomerService, useValue: {
          businessCustomers: () => of({ content: [{ id: 'c1', customerCode: 'C1', displayName: 'Acme' }] }) } },
        { provide: CustomerService, useValue: { get: getCustomer } },
        { provide: MasterDataService, useValue: { options: () => of([]), masterOptionsScoped: loadDistricts } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: notifyError } },
        { provide: DialogService, useValue: { confirm: () => of(true) } },
        { provide: PermissionService, useValue: { canAccess: () => true } }
      ]
    });
    fixture = TestBed.createComponent(CustomerBoxRates);
    page = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('loads rates for the picked customer', () => {
    expect(service.list).not.toHaveBeenCalled();
    pick('c1');
    expect(service.list).toHaveBeenCalledWith('c1', undefined);
    expect(text()).toContain('Pune');
    expect(text()).toContain('Maharashtra');
    expect(text()).not.toContain('This customer is priced per kg');
  });

  it('preview shows error rows and counts', () => {
    service.preview.mockReturnValue(of(result(['OK', 'ERROR'])));
    pick('c1');
    pickFrom();
    upload();
    expect(service.preview).toHaveBeenCalledWith('c1', 'f1', file);
    expect(text()).toContain('Rows: 2');
    expect(text()).toContain('Errors: 1');
    expect(text()).toContain('District "Nowhere" is not on file.');
    expect((fixture.nativeElement as HTMLElement).querySelectorAll('tr.err').length).toBe(1);
  });

  it('import button disabled when preview has no OK rows', () => {
    service.preview.mockReturnValue(of(result(['ERROR'])));
    pick('c1');
    pickFrom();
    upload();
    expect(importButton()!.disabled).toBe(true);
  });

  it('imports the previewed file and reloads the list', () => {
    service.preview.mockReturnValue(of(result(['OK'])));
    service.import.mockReturnValue(of(result(['CREATED'])));
    pick('c1');
    pickFrom();
    upload();
    expect(importButton()!.disabled).toBe(false);
    importButton()!.click();
    fixture.detectChanges();
    expect(service.import).toHaveBeenCalledWith('c1', 'f1', file);
    expect(service.list).toHaveBeenCalledTimes(3);
    expect(importButton()).toBeNull();
  });

  it('drops a preview that arrives after the customer changed', () => {
    const late = new Subject<BoxRateImportResult>();
    service.preview.mockReturnValue(late);
    pick('c1');
    pickFrom();
    upload();
    pick('c2');
    late.next(result(['OK']));
    fixture.detectChanges();
    expect(importButton()).toBeNull();
  });

  it('shows per-kg note for PER_KG customer', () => {
    getCustomer.mockReturnValue(of({ id: 'c1', displayName: 'Acme', rateType: 'PER_KG' }));
    pick('c1');
    expect(text()).toContain(
      'This customer is priced per kg. Set Rate type to Per Box on the customer to use these rates.');
  });

  it('saves an edited rate with its version', () => {
    service.update.mockReturnValue(of(rate));
    pick('c1');
    page.edit(rate);
    page.form.controls.ratePerBox.setValue(150);
    page.save();
    expect(service.update).toHaveBeenCalledWith('r1', {
      customerId: 'c1', fromDistrictId: 'f1', districtId: 'd1', ratePerBox: 150, odaApplicable: true, odaCharge: 250, version: 3
    });
  });

  it('sends a cleared ODA charge as null, not 0', () => {
    service.update.mockReturnValue(of(rate));
    pick('c1');
    for (const cleared of ['', null, undefined]) {
      page.edit(rate);
      page.form.controls.odaCharge.setValue(cleared as unknown as number);
      page.save();
      expect(service.update).toHaveBeenLastCalledWith('r1', expect.objectContaining({ odaCharge: null }));
    }
    page.edit(rate);
    page.form.controls.odaCharge.setValue(0);
    page.save();
    expect(service.update).toHaveBeenLastCalledWith('r1', expect.objectContaining({ odaCharge: 0 }));
  });

  it('opens Add Rate with the default ODA charge', () => {
    pick('c1');
    pickFrom();
    page.add();
    expect(page.form.controls.odaCharge.value).toBe(250);
    expect(page.form.controls.odaApplicable.value).toBe(true);
  });

  it('reloads the list after an import even when the preview was closed meanwhile', () => {
    const pending = new Subject<BoxRateImportResult>();
    service.preview.mockReturnValue(of(result(['OK'])));
    service.import.mockReturnValue(pending);
    pick('c1');
    pickFrom();
    upload();
    importButton()!.click();
    page.closePreview();
    pending.next(result(['CREATED']));
    fixture.detectChanges();
    expect(service.list).toHaveBeenCalledTimes(3);
    expect(importButton()).toBeNull();
  });

  it('disables Cancel and Upload Excel while an import is running', () => {
    service.preview.mockReturnValue(of(result(['OK'])));
    service.import.mockReturnValue(new Subject<BoxRateImportResult>());
    pick('c1');
    pickFrom();
    upload();
    importButton()!.click();
    fixture.detectChanges();
    expect(button('Cancel').disabled).toBe(true);
    expect(button('Upload Excel').disabled).toBe(true);
  });

  it('upload and add disabled until From district picked', () => {
    expect(button('Upload Excel').disabled).toBe(true);
    expect(button('Add Rate').disabled).toBe(true);
    pick('c1');
    expect(button('Upload Excel').disabled).toBe(true);
    expect(button('Add Rate').disabled).toBe(true);
    expect(text()).toContain('Pick the From district first.');
    upload();
    page.add();
    fixture.detectChanges();
    expect(service.preview).not.toHaveBeenCalled();
    expect(text()).not.toContain('New rate');
    pickFrom();
    expect(button('Upload Excel').disabled).toBe(false);
    expect(button('Add Rate').disabled).toBe(false);
    expect(text()).not.toContain('Pick the From district first.');
  });

  it('list requests rows for picked From district', () => {
    pick('c1');
    pickFrom();
    expect(service.list).toHaveBeenLastCalledWith('c1', 'f1');
    page.fromStateCtl.setValue('s2');
    expect(service.list).toHaveBeenLastCalledWith('c1', undefined);
  });

  it('preview sends fromDistrictId', () => {
    service.preview.mockReturnValue(of(result(['OK'])));
    pick('c1');
    pickFrom();
    upload();
    expect(service.preview).toHaveBeenCalledWith('c1', 'f1', file);
    expect(text()).toContain('From Nashik');
  });

  it('drops the preview when the From district changes', () => {
    const late = new Subject<BoxRateImportResult>();
    service.preview.mockReturnValue(late);
    pick('c1');
    pickFrom();
    upload();
    page.fromDistrictCtl.setValue(null);
    late.next(result(['OK']));
    fixture.detectChanges();
    expect(importButton()).toBeNull();
  });

  it('add form saves with picked From district', () => {
    service.create.mockReturnValue(of(rate));
    pick('c1');
    pickFrom();
    page.add();
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('form')!.textContent).toContain('Nashik');
    page.form.patchValue({ districtId: 'd1', ratePerBox: 90 });
    page.save();
    expect(service.create).toHaveBeenCalledWith({
      customerId: 'c1', fromDistrictId: 'f1', districtId: 'd1', ratePerBox: 90, odaApplicable: true, odaCharge: 250
    });
  });

  it('legacy row shows From: not set', () => {
    const { fromDistrictId, fromDistrictName, ...legacy } = rate;
    service.list.mockReturnValue(of([legacy]));
    pick('c1');
    expect(text()).toContain('From: not set');
  });

  it('edits a rate under its own From district, whatever From is picked', () => {
    service.update.mockReturnValue(of(rate));
    pick('c1');
    pickFrom();
    page.edit({ ...rate, fromDistrictId: 'f9', fromDistrictName: 'Satara' });
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('form')!.textContent).toContain('Satara');
    page.save();
    expect(service.update).toHaveBeenCalledWith('r1', expect.objectContaining({ fromDistrictId: 'f9' }));
  });

  it('gives a rate with no From district the picked one', () => {
    service.update.mockReturnValue(of(rate));
    pick('c1');
    pickFrom();
    const { fromDistrictId, fromDistrictName, ...legacy } = rate;
    page.edit(legacy);
    page.save();
    expect(service.update).toHaveBeenCalledWith('r1', expect.objectContaining({ fromDistrictId: 'f1' }));
  });

  it('keeps loading From districts after one load fails', () => {
    loadDistricts.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })));
    page.fromStateCtl.setValue('s1');
    expect(notifyError).toHaveBeenCalledWith('Could not load districts.');
    pick('c1');
    page.fromStateCtl.setValue('s2');
    page.fromDistrictCtl.setValue('f1');
    fixture.detectChanges();
    expect(loadDistricts).toHaveBeenCalledTimes(2);
    expect(service.list).toHaveBeenLastCalledWith('c1', 'f1');
    expect(button('Add Rate').disabled).toBe(false);
  });
});
