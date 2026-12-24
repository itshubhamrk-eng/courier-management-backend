import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { SaveDistrictToDistrictFreightRequest } from '@core/models/district-to-district-freight.model';
import { D2dFreightForm } from './d2d-freight-form';

const rates = { rate1To15: 10, rate16To50: 8.5, rate51To100: 8, rate101To1000: 7.5, rate1001To1500: 6, rate1501To2000: 6 };
const KEYS = ['fromDistrictId', 'toDistrictId', 'toStateId', 'rate1To15', 'rate16To50', 'rate51To100',
  'rate101To1000', 'rate1001To1500', 'rate1501To2000', 'odaApplicable', 'odaCharge', 'status'];

describe('D2dFreightForm', () => {
  let fixture: ComponentFixture<D2dFreightForm>;

  type Internals = {
    form: { patchValue: (v: object) => void; getRawValue: () => Record<string, unknown> };
    submit: () => void;
  };
  const internals = (f = fixture) => f.componentInstance as unknown as Internals;

  const emitted = (f = fixture): SaveDistrictToDistrictFreightRequest | undefined => {
    let body: SaveDistrictToDistrictFreightRequest | undefined;
    f.componentInstance.saved.subscribe((b) => (body = b));
    internals(f).submit();
    return body;
  };

  const fill = (patch: object) => { internals().form.patchValue(patch); fixture.detectChanges(); };

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [D2dFreightForm], providers: [provideNoopAnimations()] });
    fixture = TestBed.createComponent(D2dFreightForm);
    fixture.componentRef.setInput('mode', 'create');
    fixture.detectChanges();
  });

  it('needsFromDistrict', () => {
    fill({ toDistrictId: 'd-2', ...rates });
    expect(emitted()).toBeUndefined();
  });

  it('needsExactlyOneOfToDistrictOrState', () => {
    fill({ fromDistrictId: 'd-1', ...rates });
    expect(emitted()).toBeUndefined();

    fill({ toDistrictId: 'd-2' });
    let body = emitted();
    expect(body!.toDistrictId).toBe('d-2');
    expect(body!.toStateId).toBeNull();

    fill({ level: 'STATE' });
    expect(emitted()).toBeUndefined();

    fill({ toStateId: 's-2' });
    body = emitted();
    expect(body!.toStateId).toBe('s-2');
    expect(body!.toDistrictId).toBeNull();
  });

  it('District level never sends the narrowing state as toStateId', () => {
    fill({ fromDistrictId: 'd-1', toStateId: 's-2', toDistrictId: 'd-2', ...rates });
    expect(emitted()!.toStateId).toBeNull();
  });

  it('slabsMustBeZeroOrMore', () => {
    fill({ fromDistrictId: 'd-1', toDistrictId: 'd-2', ...rates, rate1To15: -1 });
    expect(emitted()).toBeUndefined();
    fill({ rate1To15: null });
    expect(emitted()).toBeUndefined();
    fill({ rate1To15: 0 });
    expect(emitted()!.rate1To15).toBe(0);
  });

  it('odaChargeRequired', () => {
    fill({ fromDistrictId: 'd-1', toDistrictId: 'd-2', ...rates, odaCharge: null });
    expect(emitted()).toBeUndefined();
    fill({ odaCharge: 0 });
    expect(emitted()!.odaCharge).toBe(0);
  });

  it('emitsRequestShape', () => {
    fill({ fromDistrictId: 'd-1', toDistrictId: 'd-2', ...rates });
    const body = emitted()!;
    expect(Object.keys(body).sort()).toEqual([...KEYS].sort());
    expect(body).toEqual({
      fromDistrictId: 'd-1', toDistrictId: 'd-2', toStateId: null, ...rates,
      odaApplicable: true, odaCharge: 250, status: 'ACTIVE'
    });
  });

  it('clears a picked district when its State changes', () => {
    fill({ fromStateId: 's-1', toStateId: 's-2' });
    fill({ fromDistrictId: 'd-1', toDistrictId: 'd-2' });
    fill({ fromStateId: 's-3' });
    fill({ toStateId: 's-4' });
    expect(internals().form.getRawValue()['fromDistrictId']).toBeNull();
    expect(internals().form.getRawValue()['toDistrictId']).toBeNull();
  });

  it('edit of a state-level row keeps its state and sends the loaded version', () => {
    const edit = TestBed.createComponent(D2dFreightForm);
    edit.componentRef.setInput('mode', 'edit');
    edit.componentRef.setInput('initialFromStateId', 's-1');
    edit.componentRef.setInput('row', {
      id: 'r-1', companyId: 'c', fromDistrictId: 'd-1', fromDistrictName: 'Pune',
      toDistrictId: null, toDistrictName: null, toStateId: 's-2', toStateName: 'Goa', level: 'STATE',
      ...rates, odaApplicable: false, odaCharge: 0, status: 'INACTIVE', version: 3
    });
    edit.detectChanges();

    expect(internals(edit).form.getRawValue()['fromStateId']).toBe('s-1');
    expect(emitted(edit)).toEqual({
      fromDistrictId: 'd-1', toDistrictId: null, toStateId: 's-2', ...rates,
      odaApplicable: false, odaCharge: 0, status: 'INACTIVE', version: 3
    });
  });

  it('switching to District level with a To State set asks for that state\'s districts', () => {
    const edit = TestBed.createComponent(D2dFreightForm);
    const asked: (string | null)[] = [];
    edit.componentInstance.toStateChanged.subscribe((v) => asked.push(v));
    edit.componentRef.setInput('mode', 'edit');
    edit.componentRef.setInput('row', {
      id: 'r-1', companyId: 'c', fromDistrictId: 'd-1', fromDistrictName: 'Pune',
      toDistrictId: null, toDistrictName: null, toStateId: 's-2', toStateName: 'Goa', level: 'STATE',
      ...rates, odaApplicable: true, odaCharge: 250, status: 'ACTIVE', version: 3
    });
    edit.detectChanges();
    expect(asked).toEqual([]);

    internals(edit).form.patchValue({ level: 'DISTRICT' });
    expect(asked).toEqual(['s-2']);
  });
});
