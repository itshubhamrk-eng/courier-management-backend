import { describe, expect, it } from 'vitest';
import { recordPackageScan, scannedLabels, receivedSplit } from './package-scan.util';

const ships = [
  { trackingNumber: 'AWB1', shipmentNumber: 'SHP-1', numberOfPackages: 3 },
  { trackingNumber: 'AWB2', shipmentNumber: 'SHP-2', numberOfPackages: 1 }
];

describe('recordPackageScan', () => {
  it('adds a package label of a shipment on the manifest', () => {
    const r = recordPackageScan(ships, new Map(), 'AWB1-002');
    expect(r.outcome).toBe('added');
    expect([...r.scanned.get('AWB1')!]).toEqual([2]);
  });

  it('flags the same label scanned twice', () => {
    const first = recordPackageScan(ships, new Map(), 'AWB1-002');
    expect(recordPackageScan(ships, first.scanned, ' awb1-002 ').outcome).toBe('duplicate');
  });

  it('refuses a label of a shipment not on this manifest', () => {
    expect(recordPackageScan(ships, new Map(), 'AWB9-001').outcome).toBe('not-on-manifest');
  });

  it('refuses a package number above the shipment count', () => {
    expect(recordPackageScan(ships, new Map(), 'AWB1-004').outcome).toBe('out-of-range');
  });

  it('takes a plain AWB or shipment number as package 1 of a one-package shipment', () => {
    expect(recordPackageScan(ships, new Map(), 'AWB2').outcome).toBe('added');
    expect(recordPackageScan(ships, new Map(), 'SHP-2').outcome).toBe('added');
  });

  it('asks for the package sticker when a plain AWB has several packages', () => {
    expect(recordPackageScan(ships, new Map(), 'AWB1').outcome).toBe('scan-package-label');
  });
});

describe('scannedLabels and receivedSplit', () => {
  it('lists labels to send and splits full from short shipments', () => {
    let m = new Map<string, Set<number>>();
    for (const raw of ['AWB1-001', 'AWB1-002', 'AWB2']) m = recordPackageScan(ships, m, raw).scanned;
    expect(scannedLabels(m)).toEqual(['AWB1-001', 'AWB1-002', 'AWB2-001']);
    expect(receivedSplit(ships, m)).toEqual({ complete: ['AWB2'], short: ['AWB1'] });
  });
});
