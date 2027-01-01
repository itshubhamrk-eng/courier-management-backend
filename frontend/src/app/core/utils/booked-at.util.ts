/**
 * "Booked at": a hub booking may be taken at the customer's premises. Such a parcel must be
 * scanned in at the hub (on a "Pickup to my hub" manifest) before it can move onward.
 */
export type BookedAt = 'HUB' | 'CUSTOMER';

export const BOOKED_AT_OPTIONS: readonly { value: BookedAt; label: string }[] = [
  { value: 'HUB', label: 'Hub' },
  { value: 'CUSTOMER', label: 'Customer' }
];

/** Label for the badge on shipment lists and views. */
export const AT_CUSTOMER_LABEL = 'At customer';

/** Booked at the customer and not yet received at the hub (a cancelled one is no longer waiting). */
export function isAwaitingPickup(s: { bookedAt?: BookedAt | null; pickupReceivedAt?: string | null; status?: string }): boolean {
  return s.bookedAt === 'CUSTOMER' && !s.pickupReceivedAt && s.status !== 'CANCELLED';
}

/** 'Booked at' may be corrected only while the shipment is BOOKED and on no manifest. */
export function canChangeBookedAt(s: { status: string; manifestId?: string | null }): boolean {
  return s.status === 'BOOKED' && !s.manifestId;
}
