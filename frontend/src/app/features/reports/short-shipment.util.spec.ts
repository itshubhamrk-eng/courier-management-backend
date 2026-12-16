import { describe, expect, it } from 'vitest';
import { packagesText, shortStatus } from './short-shipment.util';

describe('short shipment report rows', () => {
  it('shows packages as scanned of total', () => {
    expect(packagesText({ packagesScanned: 2, packagesTotal: 3 })).toBe('2 / 3');
    expect(packagesText({ packagesScanned: null, packagesTotal: null })).toBe('—');
  });
  it('is Pending until received, then Received', () => {
    expect(shortStatus({ receivedAt: null })).toBe('Pending');
    expect(shortStatus({ receivedAt: '2026-12-16T10:00:00Z' })).toBe('Received');
  });
});
