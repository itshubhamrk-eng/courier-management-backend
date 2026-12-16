import { describe, expect, it } from 'vitest';
import { canEditShipment, routeLocked } from './shipment-edit-rules.util';

describe('shipment edit rules', () => {
  it('anyone with edit rights can edit while BOOKED', () => {
    expect(canEditShipment('BOOKED', false)).toBe(true);
    expect(canEditShipment('BOOKED', true)).toBe(true);
  });
  it('after BOOKED only a company admin can edit, at any status but CANCELLED', () => {
    for (const s of ['MANIFEST_CREATED', 'DISPATCHED', 'IN_SCAN', 'OUT_FOR_DELIVERY', 'DELIVERED', 'RETURNED']) {
      expect(canEditShipment(s, false)).toBe(false);
      expect(canEditShipment(s, true)).toBe(true);
    }
    expect(canEditShipment('CANCELLED', true)).toBe(false);
  });
  it('the route (pincodes) is locked once the shipment leaves BOOKED', () => {
    expect(routeLocked('BOOKED')).toBe(false);
    expect(routeLocked('DELIVERED')).toBe(true);
  });
});
