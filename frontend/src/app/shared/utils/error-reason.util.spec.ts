import { HttpErrorResponse } from '@angular/common/http';
import { FormArray, FormControl, FormGroup, Validators } from '@angular/forms';
import { describe, expect, it } from 'vitest';
import { describeHttpError, formProblems, notFoundOr, reasonOf, withReason } from './error-reason.util';

const http = (status: number, error: unknown = null) => new HttpErrorResponse({ status, error });

describe('error reasons', () => {
  it('keeps the server reason', () => {
    expect(describeHttpError(http(422, { message: 'Shipment 1 is already on a manifest.' }))).toBe('Shipment 1 is already on a manifest.');
  });

  it('always has a reason when the server gave none', () => {
    expect(describeHttpError(http(0, new ProgressEvent('error')))).toContain('Cannot reach the server');
    expect(describeHttpError(http(503))).toContain('restarting');
    expect(describeHttpError(http(413))).toContain('too large');
    expect(describeHttpError(http(418))).toContain('418');
  });

  it('adds the log reference to a server fault, once', () => {
    const first = describeHttpError(http(500, { message: 'Boom.', requestId: '808d3baa-6aa4' }));
    expect(first).toBe('Boom. (Reference 808d3baa)');
    expect(describeHttpError(http(500, { message: first, requestId: '808d3baa-6aa4' }))).toBe(first);
  });

  it('does not invite a second save when the answer was lost', () => {
    expect(describeHttpError(http(0), null, true)).toContain('may already be saved');
    expect(describeHttpError(http(504), null, true)).toContain('may already be saved');
    expect(describeHttpError(http(422, { message: 'No.' }), { message: 'No.' }, true)).toBe('No.');
  });

  it('uses the screen name and the row of a field', () => {
    const slab = () => new FormGroup({ ratePerKg: new FormControl(null, Validators.required) });
    const form = new FormGroup({
      trackingNumber: new FormControl('', Validators.required), branchId: new FormControl('', Validators.required),
      slabs: new FormArray([slab(), slab()])
    });
    expect(formProblems(form, { branchId: 'From Station' })).toBe(
      'Shipment No. is required; From Station is required; Rate per kg (row 1) is required; Rate per kg (row 2) is required.');
  });

  it('names the fields when an older server only says validation failed', () => {
    expect(describeHttpError(http(400, { message: 'Request validation failed', errors: [{ field: 'bookingBranchId', message: 'must not be null' }] })))
      .toBe('Booking branch must not be null');
  });

  it('joins what failed with why, and does not call a lost connection "not found"', () => {
    expect(withReason('Export failed.', http(422, { message: 'Pick at most 90 days.' }))).toBe('Export failed. Pick at most 90 days.');
    expect(notFoundOr('No such shipment.', http(404))).toBe('No such shipment.');
    expect(notFoundOr('No such shipment.', http(0))).toContain('Cannot reach the server');
    expect(reasonOf(new Error('x'))).toBeNull();
  });

  it('says why a form cannot be saved', () => {
    const form = new FormGroup({
      driverName: new FormControl('', Validators.required),
      fuelCost: new FormControl(-1, Validators.min(0)),
      trip: new FormGroup({ vehicleId: new FormControl(null, Validators.required) }),
      remarks: new FormControl('')
    });
    expect(formProblems(form)).toBe('Driver name is required; Fuel cost must be 0 or more; Vehicle is required.');
  });
});
