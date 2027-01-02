import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { FormControl } from '@angular/forms';
import { delay, of, throwError } from 'rxjs';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { BranchResponse, CreateBranchRequest } from '@core/models/branch.model';
import { PermissionService } from '@core/auth/permission.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { BranchService } from '../branch.service';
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

/**
 * Short form first: the handful of fields a branch needs on day one sit in one card at the
 * top; everything else is in collapsed sections that summarise their values. Nothing is
 * removed — the payload below is the same as before the reorganisation.
 */
describe('BranchForm — short form first', () => {
  type Internals = { form: { get: (n: string) => FormControl; patchValue: (v: object) => void }; submit: () => void };

  function setup(branch?: Partial<BranchResponse>) {
    TestBed.configureTestingModule({
      imports: [BranchForm],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations(),
        { provide: PermissionService, useValue: { hasRole: () => true } },
        { provide: MasterDataService, useValue: {
          lookupPincodeArea: () => of({ matched: false }),
          masterOptionsScoped: () => of([]),
          get: () => of({})
        } }
      ]
    });
    const fixture = TestBed.createComponent(BranchForm);
    fixture.componentRef.setInput('mode', branch ? 'edit' : 'create');
    if (branch) fixture.componentRef.setInput('branch', branch);
    fixture.detectChanges();
    const form = fixture.componentInstance as unknown as Internals;
    const el = fixture.nativeElement as HTMLElement;
    const section = (id: string) => el.querySelector<HTMLElement>(`[data-section="${id}"]`)!;
    return {
      fixture, form, el, section,
      isOpen: (id: string) => section(id).querySelector('.sec__head')!.getAttribute('aria-expanded') === 'true',
      bodyHidden: (id: string) => section(id).querySelector<HTMLElement>('.sec__body')!.hidden,
      summary: (id: string) => section(id).querySelector('.sec__sum')!.textContent?.replace(/\s+/g, ' ').trim() ?? '',
      essentialLabels: () => Array.from(
        el.querySelectorAll('.essentials .field__label, .essentials .sel__label'), (n) => n.textContent?.replace('*', '').trim()),
      patch: (v: object) => { form.form.patchValue(v); fixture.detectChanges(); },
      submit: () => {
        let body: Record<string, unknown> | undefined;
        fixture.componentInstance.saved.subscribe((b) => (body = b as unknown as Record<string, unknown>));
        form.submit();
        fixture.detectChanges();
        return body;
      }
    };
  }

  it('shows the essentials up front', () => {
    const t = setup();
    expect(t.essentialLabels()).toEqual([
      'Branch Code', 'Branch Name', 'Vendor / Branch Type', 'Mobile', 'State', 'Area / District', 'City'
    ]);
  });

  it('starts every other section collapsed', () => {
    const t = setup();
    for (const id of ['login', 'contact', 'address', 'hours', 'operations', 'tax', 'charges', 'notes']) {
      expect(t.section(id), id).toBeTruthy();
      expect(t.isOpen(id), id).toBe(false);
      expect(t.bodyHidden(id), id).toBe(true);
    }
  });

  it('expands a section when its header is clicked', () => {
    const t = setup();
    t.section('charges').querySelector<HTMLButtonElement>('.sec__head')!.click();
    t.fixture.detectChanges();
    expect(t.isOpen('charges')).toBe(true);
    expect(t.bodyHidden('charges')).toBe(false);
  });

  it('summarises the default charges and switches while collapsed', () => {
    const t = setup();
    expect(t.summary('charges')).toContain('GST 5%');
    expect(t.summary('charges')).toContain('commission 20% / 20%');
    expect(t.summary('charges')).toContain('service 10%');
    expect(t.summary('operations')).toBe('All on');
    t.patch({ allowWallet: false });
    expect(t.summary('operations')).toContain('Wallet off');
  });

  it('summarises the login with the branch name and a generated password', () => {
    const t = setup();
    t.patch({ branchName: 'Datta Latur' });
    expect(t.summary('login')).toBe('Datta Latur · password auto-generated');
    t.patch({ branchUser: { firstName: 'Datta', password: 'Secret#123' } });
    expect(t.summary('login')).toBe('Datta · password set');
  });

  it('opens a collapsed section that holds an invalid field on submit', () => {
    const t = setup();
    t.patch({ branchCode: 'LATUR', branchName: 'Latur', branchType: 'BRANCH', gstPercentage: 200, email: 'nope' });
    expect(t.submit()).toBeUndefined();
    expect(t.isOpen('charges')).toBe(true);
    expect(t.isOpen('contact')).toBe(true);
    expect(t.isOpen('address')).toBe(false);
  });

  it('still sends the same create payload', () => {
    const t = setup();
    t.patch({ branchCode: 'LATUR', branchName: ' Datta Latur ', branchType: 'PICKUP_DELIVERY_PARTNER', mobile: '8446614448' });
    expect(t.submit()).toEqual({
      branchCode: 'LATUR', branchName: 'Datta Latur', branchType: 'PICKUP_DELIVERY_PARTNER',
      email: null, mobile: '8446614448', alternateMobile: null,
      addressLine1: null, addressLine2: null, country: null, state: null, city: null,
      district: null, taluka: null, postalCode: null, latitude: null, longitude: null,
      openingTime: null, closingTime: null, workingDays: null,
      allowBooking: true, allowDelivery: true, allowPickup: true, allowManifest: true,
      allowCashCollection: true, allowWallet: true, instantCommission: true,
      remarks: null, gstNumber: null, panNumber: null,
      gstPercentage: 5, commissionOnOtherCharges: 20, commissionOnBasicFreight: 20,
      companyServiceChargePercentage: 10, drsChargePerQty: 1.5, deliveryCommissionRatePerKg: 1.5,
      deliveryCommissionMinWeightKg: 10, odaChargeAmount: 150, rateType: 'PER_KG',
      branchUser: { email: null, firstName: null, lastName: null, mobile: '8446614448', password: null }
    });
  });

  it('uses the same layout in edit, without the login section', () => {
    const t = setup({
      id: 'b-9', branchCode: 'LATUR', branchName: 'Latur', branchType: 'BRANCH', state: 'Maharashtra',
      district: 'Latur', city: 'Latur', gstPercentage: 18, commissionOnOtherCharges: 20, commissionOnBasicFreight: 10,
      companyServiceChargePercentage: 10, drsChargePerQty: 2, deliveryCommissionRatePerKg: 1.5,
      deliveryCommissionMinWeightKg: 10, odaChargeAmount: 0, version: 1,
      allowBooking: true, allowDelivery: true, allowPickup: true, allowManifest: true,
      allowCashCollection: true, allowWallet: true, instantCommission: true
    });
    expect(t.essentialLabels()).toEqual([
      'Branch Code', 'Branch Name', 'Vendor / Branch Type', 'Mobile', 'State', 'Area / District', 'City'
    ]);
    expect(t.el.querySelector('[data-section="login"]')).toBeNull();
    expect(t.isOpen('charges')).toBe(false);
    expect(t.summary('charges')).toContain('GST 18%');
  });
});

describe('BranchForm — geography lists', () => {
  // The lists arrive after the form has opened, as they do from the server.
  const later = <T>(rows: T) => of(rows).pipe(delay(0));
  const geo = {
    countries: vi.fn((_?: string) => later([{ id: 'c-1', name: 'India (IN)' }])),
    states: vi.fn((_?: string) => later([{ id: 's-1', name: 'Maharashtra (MH)' }])),
    districts: vi.fn((_?: string) => later([{ id: 'd-1', name: 'Ahmednagar (MH-AHM)' }])),
    cities: vi.fn((_?: string) => later([]))
  };

  async function open(mode: 'create' | 'edit', branch?: object) {
    vi.clearAllMocks();
    TestBed.configureTestingModule({
      imports: [BranchForm],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideNoopAnimations(),
        { provide: BranchService, useValue: geo }]
    });
    const fixture = TestBed.createComponent(BranchForm);
    fixture.componentRef.setInput('mode', mode);
    if (branch) fixture.componentRef.setInput('branch', branch);
    fixture.detectChanges();
    await new Promise((r) => setTimeout(r, 30));
    return fixture.componentInstance as unknown as { form: { getRawValue: () => Record<string, unknown> } };
  }

  it('edit keeps the saved district and city', async () => {
    const saved = {
      country: 'India (IN)', state: 'Goa (GA)', district: 'Ahmednagar (MH-AHM)', city: 'Ahmednagar (MH-AHM-C)'
    };
    const form = await open('edit', { branchCode: 'CP-X', branchName: 'X', branchType: 'BRANCH', version: 1, ...saved });
    expect(form.form.getRawValue()).toMatchObject(saved);
    expect(geo.countries).not.toHaveBeenCalled();
  });

  it('create still starts on India and Maharashtra', async () => {
    expect((await open('create')).form.getRawValue()).toMatchObject({
      countryId: 'c-1', country: 'India (IN)', stateId: 's-1', state: 'Maharashtra (MH)'
    });
    expect(geo.districts).toHaveBeenCalledWith('s-1');
  });
});
