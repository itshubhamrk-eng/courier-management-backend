import { describe, expect, it } from 'vitest';
import { DeliveryAttempt } from '@core/models/shipment.model';
import { FAILURE_REASONS, canMarkNotDelivered, failureReasonLabel, notDeliveredMessage } from './not-delivered.util';

const attempt = (over: Partial<DeliveryAttempt> = {}): DeliveryAttempt => ({
  id: 'a', shipmentId: 's', attemptNo: 1, maxAttempts: 3, reason: 'CUSTOMER_REFUSED', remarks: null,
  outcome: 'RETRY', deliveryUserId: null, deliveryBranchId: 'b1', drsNumber: 'DRS1', attemptedAt: '2027-01-01T10:00:00Z',
  ...over
});

describe('not delivered helpers', () => {
  it('offers the same reasons as the Ambox app, in the same order', () => {
    expect(FAILURE_REASONS.map((r) => [r.value, r.label])).toEqual([
      ['CUSTOMER_REFUSED', 'Customer refused'],
      ['ADDRESS_NOT_FOUND', 'Address not found'],
      ['CUSTOMER_UNAVAILABLE', 'Customer not available'],
      ['RESCHEDULE_REQUESTED', 'Customer asked to reschedule'],
      ['PAYMENT_NOT_READY', 'Payment not ready'],
      ['OTHER', 'Other']
    ]);
    expect(failureReasonLabel('ADDRESS_NOT_FOUND')).toBe('Address not found');
  });

  it('says where the parcel waits for the next DRS, with the reason', () => {
    expect(notDeliveredMessage('PNQH-000002', attempt(), 'Pune Hub (PNQH)'))
      .toBe('PNQH-000002 is back at Pune Hub (PNQH) for the next DRS (Customer refused).');
    expect(notDeliveredMessage('PNQH-000002', attempt({ reason: 'OTHER', remarks: 'Gate locked' })))
      .toBe('PNQH-000002 is back at the branch for the next DRS (Gate locked).');
  });

  it('says RTO after the last attempt', () => {
    expect(notDeliveredMessage('PNQH-000002', attempt({ attemptNo: 3, outcome: 'RTO' }), 'Pune'))
      .toBe('PNQH-000002 marked RTO after 3 attempts.');
  });

  it('is allowed for the server\'s writers or a DELIVERY_UPDATE grant only', () => {
    const perms = (roles: string[], permissions: string[] = []) => ({
      hasAnyRole: (r: string[]) => r.some((x) => roles.includes(x)),
      hasPermission: (p: string) => permissions.includes(p)
    });
    expect(canMarkNotDelivered(perms(['COMPANY_ADMIN']))).toBe(true);
    expect(canMarkNotDelivered(perms(['BRANCH_MANAGER']))).toBe(true);
    expect(canMarkNotDelivered(perms(['OPERATOR']))).toBe(true);
    expect(canMarkNotDelivered(perms(['DELIVERY_OPERATOR'], ['DELIVERY_UPDATE']))).toBe(true);
    expect(canMarkNotDelivered(perms(['BOOKING_OPERATOR'], ['SHIPMENT_CREATE']))).toBe(false);
    expect(canMarkNotDelivered(perms(['ACCOUNTS']))).toBe(false);
  });
});
