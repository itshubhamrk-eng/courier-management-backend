import { DeliveryAttempt, DeliveryFailureReason } from '@core/models/shipment.model';

/** Failed attempts allowed before the server returns the shipment to origin — backend
 *  `ShipmentService.MAX_DELIVERY_ATTEMPTS`. The server's own `maxAttempts` wins when known. */
export const MAX_DELIVERY_ATTEMPTS = 3;

/** Same reasons, order and labels as the Ambox app's "Could not deliver" list. */
export const FAILURE_REASONS: { value: DeliveryFailureReason; label: string }[] = [
  { value: 'CUSTOMER_REFUSED', label: 'Customer refused' },
  { value: 'ADDRESS_NOT_FOUND', label: 'Address not found' },
  { value: 'CUSTOMER_UNAVAILABLE', label: 'Customer not available' },
  { value: 'RESCHEDULE_REQUESTED', label: 'Customer asked to reschedule' },
  { value: 'PAYMENT_NOT_READY', label: 'Payment not ready' },
  { value: 'OTHER', label: 'Other' }
];

export function failureReasonLabel(reason: DeliveryFailureReason | string | null | undefined): string {
  return FAILURE_REASONS.find((r) => r.value === reason)?.label ?? (reason || 'Unknown reason');
}

/** The roles the server's `recordFailedDelivery` admits (its movement WRITERS: COMPANY_ADMIN,
 *  BRANCH_MANAGER, OPERATOR), besides the DELIVERY_UPDATE grant — same gate as Deliver. Plain
 *  strings: OPERATOR has no AppRole entry. */
const WRITER_ROLES = ['COMPANY_ADMIN', 'BRANCH_MANAGER', 'OPERATOR'];

/** Mirrors the server: `WRITERS or hasAuthority('DELIVERY_UPDATE')`. */
export function canMarkNotDelivered(perms: { hasAnyRole(roles: string[]): boolean; hasPermission(code: string): boolean }): boolean {
  return perms.hasAnyRole(WRITER_ROLES) || perms.hasPermission('DELIVERY_UPDATE');
}

/** The toast after a recorded attempt: where the parcel waits for its next DRS, or RTO. */
export function notDeliveredMessage(shipmentNumber: string, a: DeliveryAttempt, branchName?: string | null): string {
  if (a.outcome === 'RTO') return `${shipmentNumber} marked RTO after ${a.attemptNo} attempts.`;
  const why = a.reason === 'OTHER' && a.remarks ? a.remarks : failureReasonLabel(a.reason);
  return `${shipmentNumber} is back at ${branchName || 'the branch'} for the next DRS (${why}).`;
}
