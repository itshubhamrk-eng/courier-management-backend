import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject, of, throwError } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { PermissionService } from '@core/auth/permission.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { BranchService } from '@features/branch/branch.service';
import { CpBoxRate, CpBoxRateImportResult } from '@core/models/cp-box-rate.model';
import { CpBoxRateService } from './cp-box-rate.service';
import { CpBoxRates } from './cp-box-rates';

const rate: CpBoxRate = {
  id: 'r1', branchId: 'cp1', districtId: 'd1', districtName: 'Pune', stateName: 'Maharashtra',
  ratePerBox: 150, odaApplicable: true, odaCharge: 250, status: 'ACTIVE', version: 3
};

const result = (statuses: string[]): CpBoxRateImportResult => ({
  totalRows: statuses.length,
  okDistricts: statuses.filter((s) => s !== 'ERROR').length,
  failedRows: statuses.filter((s) => s === 'ERROR').length,
  rows: statuses.map((status, i) => ({
    rowNumber: i + 2, pincode: null, districtName: `District ${i}`, ratePerBox: 100, status,
    message: status === 'ERROR' ? 'District "Nowhere" is not on file.' : null
  }))
});

const directory = [
  { id: 'cp1', branchCode: 'JBCP', branchName: 'Jaysingpur CP', branchType: 'CP', status: 'ACTIVE' },
  { id: 'h1', branchCode: 'PNHUB', branchName: 'Pune Hub', branchType: 'HUB', status: 'ACTIVE' },
  { id: 'b1', branchCode: 'KOP', branchName: 'Kolhapur Branch', branchType: 'BRANCH', status: 'ACTIVE' }
];

describe('CpBoxRates', () => {
  let fixture: ComponentFixture<CpBoxRates>;
  let page: CpBoxRates;
  const file = new File(['x'], 'boxes.xlsx');
  const service = {
    list: vi.fn(), create: vi.fn(), update: vi.fn(), remove: vi.fn(),
    activate: vi.fn(), deactivate: vi.fn(), preview: vi.fn(), import: vi.fn(), template: vi.fn()
  };
  const getBranch = vi.fn();
  const notifyError = vi.fn();

  const text = () => (fixture.nativeElement as HTMLElement).textContent ?? '';
  const pick = (id: string) => { page.branchCtl.setValue(id); fixture.detectChanges(); };
  const upload = () => {
    page.onFile({ target: { files: [file], value: 'boxes.xlsx' } } as unknown as Event);
    fixture.detectChanges();
  };
  const button = (label: string) => Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'))
    .find((b) => b.textContent?.includes(label))!;
  const importButton = () => (fixture.nativeElement as HTMLElement)
    .querySelector<HTMLButtonElement>('[data-test="import"] button');

  beforeEach(() => {
    Object.values(service).forEach((f) => f.mockReset());
    service.list.mockReturnValue(of([rate]));
    notifyError.mockReset();
    getBranch.mockReset().mockReturnValue(of({ id: 'cp1', branchType: 'CP', rateType: 'PER_BOX' }));
    TestBed.configureTestingModule({
      imports: [CpBoxRates],
      providers: [
        provideNoopAnimations(),
        { provide: CpBoxRateService, useValue: service },
        { provide: BranchService, useValue: { getSilently: getBranch } },
        { provide: MasterDataService, useValue: {
          branchDirectory: () => of(directory), options: () => of([]), masterOptionsScoped: () => of([]) } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: notifyError } },
        { provide: DialogService, useValue: { confirm: () => of(true) } },
        { provide: PermissionService, useValue: { hasRole: () => true } }
      ]
    });
    fixture = TestBed.createComponent(CpBoxRates);
    page = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('lists only CP branches in the picker', () => {
    const opts = (page as unknown as { branchOpts: () => { value: string; label: string }[] }).branchOpts();
    expect(opts.map((o) => o.value)).toEqual(['cp1']);
    expect(opts[0].label).toContain('Jaysingpur CP');
  });

  it('shows the hint until a CP is picked, with Upload and Add disabled', () => {
    expect(text()).toContain('Pick the CP first.');
    expect(button('Upload Excel').disabled).toBe(true);
    expect(button('Add Rate').disabled).toBe(true);
    expect(service.list).not.toHaveBeenCalled();
    pick('cp1');
    expect(text()).not.toContain('Pick the CP first.');
    expect(button('Upload Excel').disabled).toBe(false);
    expect(button('Add Rate').disabled).toBe(false);
  });

  it('loads rows for the picked CP', () => {
    pick('cp1');
    expect(service.list).toHaveBeenCalledWith('cp1');
    expect(text()).toContain('Pune');
    expect(text()).toContain('Maharashtra');
    expect(text()).not.toContain('This CP is priced per kg');
  });

  it('shows a per-kg note for a PER_KG CP', () => {
    getBranch.mockReturnValue(of({ id: 'cp1', branchType: 'CP', rateType: 'PER_KG' }));
    pick('cp1');
    expect(text()).toContain('This CP is priced per kg. Set Rate type to Per Box on the branch to use these rates.');
  });

  it('a load error shows a message rather than a broken page', () => {
    service.list.mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 500 })));
    pick('cp1');
    expect(notifyError).toHaveBeenCalledWith('Could not load the rates.');
    expect(text()).toContain('No box rates');
    // The stream survives: the next load still works.
    page.branchCtl.setValue('');
    pick('cp1');
    expect(text()).toContain('Pune');
  });

  it('upload sends branchId and shows the preview', () => {
    service.preview.mockReturnValue(of(result(['OK', 'ERROR'])));
    pick('cp1');
    upload();
    expect(service.preview).toHaveBeenCalledWith('cp1', file);
    expect(text()).toContain('Rows: 2');
    expect(text()).toContain('Errors: 1');
    expect(text()).toContain('District "Nowhere" is not on file.');
  });

  it('imports the previewed file under the picked CP and reloads', () => {
    service.preview.mockReturnValue(of(result(['OK'])));
    service.import.mockReturnValue(of(result(['CREATED'])));
    pick('cp1');
    upload();
    importButton()!.click();
    fixture.detectChanges();
    expect(service.import).toHaveBeenCalledWith('cp1', file);
    expect(service.list).toHaveBeenCalledTimes(2);
    expect(importButton()).toBeNull();
  });

  it('drops a preview that arrives after the CP changed', () => {
    const late = new Subject<CpBoxRateImportResult>();
    service.preview.mockReturnValue(late);
    pick('cp1');
    upload();
    pick('cp2');
    late.next(result(['OK']));
    fixture.detectChanges();
    expect(importButton()).toBeNull();
  });

  it('opens Add Rate with ODA applicable at 250 and saves under the picked CP', () => {
    service.create.mockReturnValue(of(rate));
    pick('cp1');
    page.add();
    expect(page.form.controls.odaCharge.value).toBe(250);
    expect(page.form.controls.odaApplicable.value).toBe(true);
    page.form.patchValue({ districtId: 'd1', ratePerBox: 90 });
    page.save();
    expect(service.create).toHaveBeenCalledWith({
      branchId: 'cp1', districtId: 'd1', ratePerBox: 90, odaApplicable: true, odaCharge: 250
    });
  });

  it('saves an edited rate with its version, a cleared ODA charge as null', () => {
    service.update.mockReturnValue(of(rate));
    pick('cp1');
    page.edit(rate);
    page.form.controls.ratePerBox.setValue(175);
    page.form.controls.odaCharge.setValue('' as unknown as number);
    page.save();
    expect(service.update).toHaveBeenCalledWith('r1', {
      branchId: 'cp1', districtId: 'd1', ratePerBox: 175, odaApplicable: true, odaCharge: null, version: 3
    });
  });

  it('activates and deactivates a row', () => {
    service.deactivate.mockReturnValue(of(rate));
    service.activate.mockReturnValue(of(rate));
    pick('cp1');
    page.setStatus(rate, 'deactivate');
    page.setStatus({ ...rate, status: 'INACTIVE' }, 'activate');
    expect(service.deactivate).toHaveBeenCalledWith('r1');
    expect(service.activate).toHaveBeenCalledWith('r1');
  });
});
