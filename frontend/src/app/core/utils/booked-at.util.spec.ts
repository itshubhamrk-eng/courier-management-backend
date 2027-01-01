import { isAwaitingPickup } from './booked-at.util';

describe('isAwaitingPickup', () => {
  it('is true for a Customer booking not yet received at the hub', () => {
    expect(isAwaitingPickup({ bookedAt: 'CUSTOMER', status: 'BOOKED' })).toBe(true);
  });

  it('is false once cancelled', () => {
    expect(isAwaitingPickup({ bookedAt: 'CUSTOMER', status: 'CANCELLED' })).toBe(false);
  });

  it('is false once received, or for a hub booking', () => {
    expect(isAwaitingPickup({ bookedAt: 'CUSTOMER', pickupReceivedAt: '2027-01-01T00:00:00Z' })).toBe(false);
    expect(isAwaitingPickup({ bookedAt: 'HUB' })).toBe(false);
  });
});
