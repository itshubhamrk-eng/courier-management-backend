import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { FormControl } from '@angular/forms';
import { of, throwError } from 'rxjs';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { BranchResponse, CreateBranchRequest } from '@core/models/branch.model';
import { PermissionService } from '@core/auth/permission.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { BranchForm } from './branch-form';

/**
 * The create payload is what matters here: one submit has to carry the branch *and* its
 * user, and an untouched user section has to serialise as an absent block rather than an
 * object full of nulls — the two mean different things to a reader, even though the
 * backend treats them alike.
 */
describe('BranchForm — the branchUser block', () => {
  let fixture: ComponentFixture<BranchForm>;
  let form: BranchForm;

  const emitted = (): CreateBranchRequest => {
    let body: CreateBranchRequest | undefined;
    fixture.componentInstance.saved.subscribe((b) => (body = b as CreateBranchRequest));
    (form as unknown as { submit: () => void }).submit();
    expect(body).toBeDefined();
    return body!;
  };

  const group = () => (form as unknown as { form: { patchValue: (v: object) => void } }).form;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [BranchForm],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations()]
    });
    fixture = TestBed.createComponent(BranchForm);
    fixture.componentRef.setInput('mode', 'create');
    form = fixture.componentInstance;
    fixture.detectChanges();

    group().patchValue({
      branchCode: 'LATUR', branchName: 'Latur', branchType: 'BRANCH'
    });
  });

  it('omits the block entirely when the user section is untouched', () => {
    expect(emitted().branchUser).toBeNull();
  });

  it('sends what was typed, trimmed', () => {
    group().patchValue({
      branchUser: { firstName: ' Asha ', lastName: '', password: ' Str0ng#Pass1 ' }
    });

    expect(emitted().branchUser).toEqual({
      email: null, firstName: 'Asha', lastName: null, mobile: null, password: 'Str0ng#Pass1'
    });
  });

  it('login email and mobile are always the Contact details', () => {
    group().patchValue({ email: ' latur@legacy.test ', mobile: '+91 90000 00000' });

    const block = emitted().branchUser!;
    expect(block.email).toBe('latur@legacy.test');
    expect(block.mobile).toBe('+91 90000 00000');
    expect(block.password).toBeNull();
  });

  it('refuses to submit an invalid contact email', () => {
    group().patchValue({ email: 'not-an-address' });

    let called = false;
    form.saved.subscribe(() => (called = true));
    (form as unknown as { submit: () => void }).submit();

    expect(called).toBe(false);
  });
});

describe('BranchForm — CP rate level and home district', () => {
  type Internals = {
    form: { get: (n: string) => FormControl; patchValue: (v: object) => void };
    submit: () => void;
  };

  const states = [{ value: 's-1', label: 'Maharashtra (MH)' }];
  const districts = [{ value: 'd-1', label: 'Pune (PUN)' }, { value: 'd-2', label: 'Nagpur (NAG)' }];

  function setup(opts: { admin?: boolean; branch?: Partial<BranchResponse>; lookupFails?: boolean } = {}) {
    const lookupPincodeArea = vi.fn((_: string) => opts.lookupFails
      ? throwError(() => new Error('directory down'))
      : of({ matched: true, districtName: 'Pune', stateName: 'Maharashtra' }));
    TestBed.configureTestingModule({
      imports: [BranchForm],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations(),
        { provide: PermissionService, useValue: { hasRole: () => opts.admin ?? true } },
        { provide: MasterDataService, useValue: {
          lookupPincodeArea,
          masterOptionsScoped: (key: string) => of(key === 'states' ? states : districts),
          get: () => of({ stateId: 's-1' })
        } }
      ]
    });
    const fixture = TestBed.createComponent(BranchForm);
    fixture.componentRef.setInput('mode', opts.branch ? 'edit' : 'create');
    if (opts.branch) fixture.componentRef.setInput('branch', opts.branch);
    fixture.detectChanges();
    const form = fixture.componentInstance as unknown as Internals;
    const el = fixture.nativeElement as HTMLElement;
    return {
      fixture, form, lookupPincodeArea,
      control: (n: string) => form.form.get(n),
      patch: (v: object) => { form.form.patchValue(v); fixture.detectChanges(); },
      labels: () => Array.from(el.querySelectorAll('.sel__label'), (n) => n.textContent?.trim()),
      text: () => el.textContent ?? '',
      submit: () => {
        let body: Record<string, unknown> | undefined;
        fixture.componentInstance.saved.subscribe((b) => (body = b as unknown as Record<string, unknown>));
        form.submit();
        fixture.detectChanges();
        return body;
      }
    };
  }

  const basics = { branchCode: 'PUNECP', branchName: 'Pune CP', branchType: 'CP' };

  const existing: Partial<BranchResponse> = {
    id: 'b-1', branchCode: 'PUNECP', branchName: 'Pune CP', branchType: 'CP',
    gstPercentage: 5, commissionOnOtherCharges: 20, commissionOnBasicFreight: 20,
    companyServiceChargePercentage: 10, drsChargePerQty: 1.5, deliveryCommissionRatePerKg: 1.5,
    deliveryCommissionMinWeightKg: 10, odaChargeAmount: 150, version: 2,
    rateLevel: 'DISTRICT', homeDistrictId: 'd-2', homeDistrictName: 'Nagpur'
  };

  it('rateFieldsOnlyForCp', () => {
    const t = setup();
    for (const branchType of ['HUB', 'BRANCH']) {
      t.patch({ ...basics, branchType });
      expect(t.labels()).not.toContain('Rate level');
      expect(t.labels()).not.toContain('Home district');
      const body = t.submit()!;
      expect('rateLevel' in body).toBe(false);
      expect('homeDistrictId' in body).toBe(false);
    }
    t.patch(basics);
    expect(t.labels()).toContain('Rate level');
    expect(t.labels()).toContain('Home district');
  });

  it('rateFieldsReadOnlyForNonAdmin', () => {
    const t = setup({ admin: false, branch: existing });

    expect(t.control('rateLevel').disabled).toBe(true);
    expect(t.control('homeDistrictId').disabled).toBe(true);
    expect(t.control('rateLevel').value).toBe('DISTRICT');
    const inputs = Array.from(
      (t.fixture.nativeElement as HTMLElement).querySelectorAll<HTMLInputElement>('.rate input'),
      (i) => [i.value, i.disabled]);
    expect(inputs).toEqual([['Per Kg', true], ['District (home district rates)', true], ['Nagpur', true]]);
    const body = t.submit()!;
    expect('rateLevel' in body).toBe(false);
    expect('homeDistrictId' in body).toBe(false);
    t.patch({ postalCode: '411001' });
    expect(t.lookupPincodeArea).not.toHaveBeenCalled();
  });

  it('defaultsToSelf', () => {
    const t = setup();
    t.patch(basics);
    const body = t.submit()!;
    expect(body['rateLevel']).toBe('SELF');
    expect(body['homeDistrictId']).toBeNull();
  });

  it('sends the saved rate level and home district back on edit', () => {
    const t = setup({ branch: existing });
    expect(t.control('homeStateId').value).toBe('s-1');
    const body = t.submit()!;
    expect(body['rateLevel']).toBe('DISTRICT');
    expect(body['homeDistrictId']).toBe('d-2');
  });

  it('districtNeedsHomeDistrict', () => {
    const t = setup();
    t.patch({ ...basics, rateLevel: 'DISTRICT' });
    expect(t.text()).toContain('Choose the home district first');
    expect(t.submit()).toBeUndefined();

    t.patch({ homeStateId: 's-1' });
    t.patch({ homeDistrictId: 'd-2' });
    expect(t.text()).not.toContain('Choose the home district first');
    expect(t.submit()!['homeDistrictId']).toBe('d-2');
  });

  it('prefillsHomeDistrictFromPincode', () => {
    const t = setup();
    t.patch(basics);
    t.patch({ postalCode: '411001' });
    expect(t.lookupPincodeArea).toHaveBeenCalledWith('411001');
    expect(t.control('homeStateId').value).toBe('s-1');
    expect(t.control('homeDistrictId').value).toBe('d-1');
  });

  it('never overwrites a home district already chosen', () => {
    const t = setup();
    t.patch(basics);
    t.patch({ homeStateId: 's-1' });
    t.patch({ homeDistrictId: 'd-2' });
    t.patch({ postalCode: '411001' });
    expect(t.control('homeDistrictId').value).toBe('d-2');
  });

  it('stays silent when the pincode lookup fails', () => {
    const t = setup({ lookupFails: true });
    t.patch(basics);
    t.patch({ postalCode: '411001' });
    expect(t.control('homeDistrictId').value).toBeNull();
    expect(t.submit()).toBeDefined();
  });

  it('rate type select shows only for a CP', () => {
    const t = setup();
    t.patch({ ...basics, branchType: 'HUB' });
    expect(t.labels()).not.toContain('Rate type');
    t.patch(basics);
    expect(t.labels()).toContain('Rate type');
  });

  it('rate type defaults to PER_KG and is sent', () => {
    const t = setup();
    t.patch(basics);
    expect(t.submit()!['rateType']).toBe('PER_KG');
    t.patch({ rateType: 'PER_BOX' });
    expect(t.submit()!['rateType']).toBe('PER_BOX');
  });

  it('switching the type away from CP resets the rate type to PER_KG', () => {
    const t = setup();
    t.patch({ ...basics, rateType: 'PER_BOX' });
    t.patch({ branchType: 'BRANCH' });
    expect(t.control('rateType').value).toBe('PER_KG');
    expect(t.submit()!['rateType']).toBe('PER_KG');
  });

  it('loads the saved rate type on edit and sends it back', () => {
    const t = setup({ branch: { ...existing, rateType: 'PER_BOX' } });
    expect(t.control('rateType').value).toBe('PER_BOX');
    expect(t.submit()!['rateType']).toBe('PER_BOX');
  });

  it('rate type is read-only for a non-admin and never sent', () => {
    const t = setup({ admin: false, branch: { ...existing, rateType: 'PER_BOX' } });
    expect(t.control('rateType').disabled).toBe(true);
    expect(t.control('rateType').value).toBe('PER_BOX');
    expect('rateType' in t.submit()!).toBe(false);
  });
});
