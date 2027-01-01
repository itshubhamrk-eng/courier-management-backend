import { describe, expect, it } from 'vitest';
import { markShipmentReceived, recordPackageScan, scannedLabels, receivedSplit } from './package-scan.util';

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

  it('reads a label that carries the shipment no. as the same package as one with the AWB', () => {
    const r = recordPackageScan(ships, new Map(), ' shp-1-002 ');
    expect(r.outcome).toBe('added');
    expect([...r.scanned.get('AWB1')!]).toEqual([2]);
    expect(recordPackageScan(ships, r.scanned, 'AWB1-002').outcome).toBe('duplicate');
    expect(recordPackageScan(ships, new Map(), 'SHP-1-004').outcome).toBe('out-of-range');
    expect(scannedLabels(r.scanned)).toEqual(['AWB1-002']);
  });

  it('a value that is itself a shipment no. wins over reading it as a package label', () => {
    const two = [{ trackingNumber: 'A1', shipmentNumber: 'PUN-26', numberOfPackages: 200 },
      { trackingNumber: 'A2', shipmentNumber: 'PUN-26-103', numberOfPackages: 1 }];
    expect(recordPackageScan(two, new Map(), 'PUN-26-103').trackingNumber).toBe('A2');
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

describe('markShipmentReceived', () => {
  const two = { trackingNumber: 'AWB1', shipmentNumber: 'SHP-1', numberOfPackages: 2 };
  const one = { trackingNumber: 'AWB2', shipmentNumber: 'SHP-2', numberOfPackages: 1 };

  it('marks every package of a shipment as scanned with one click', () => {
    const m = markShipmentReceived(new Map(), two, true);
    expect([...m.get('AWB1')!]).toEqual([1, 2]);
    expect(scannedLabels(m)).toEqual(['AWB1-001', 'AWB1-002']);
    expect(receivedSplit([two, one], m)).toEqual({ complete: ['AWB1'], short: ['AWB2'] });
  });

  it('fills in the rest when some packages were already scanned', () => {
    const m = markShipmentReceived(new Map([['AWB1', new Set([2])]]), two, true);
    expect([...m.get('AWB1')!].sort()).toEqual([1, 2]);
  });

  it('clears a shipment on a second click, leaving the others and the input alone', () => {
    const start = new Map([['AWB1', new Set([1, 2])], ['AWB2', new Set([1])]]);
    const m = markShipmentReceived(start, two, false);
    expect(m.has('AWB1')).toBe(false);
    expect([...m.get('AWB2')!]).toEqual([1]);
    expect([...start.get('AWB1')!]).toEqual([1, 2]);
  });
});
