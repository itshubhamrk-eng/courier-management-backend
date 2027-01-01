import { describe, expect, it } from 'vitest';
import { barcodeSvg } from './consignment-print.util';
import { findByScan, labelDestination, matchesScan, packageId, parsePackageId, renderLabelsHtml, ShipmentLabelData } from './shipment-label-print.util';

const data: ShipmentLabelData = {
  companyName: 'Acme', companyLogo: null, trackingNumber: 'AWB10001', shipmentNumber: 'CP-KRD-000020', bookingDate: '2026-10-02',
  bookingBranchLabel: 'Pune', destinationLabel: 'Raipur', destinationPincode: '492001',
  senderName: 'S', receiverName: 'R', receiverContact: '9999999999', receiverAddress: 'Addr',
  weight: 12, paymentModeLabel: 'Prepaid (PAID)', serviceTypeLabel: 'Express', routing: null, numberOfPackages: 3
};

describe('shipment labels', () => {
  it('has no QR code, no From line and no id text under the barcode', () => {
    for (const size of ['a4', 'thermal', 'mobile'] as const) {
      const h = renderLabelsHtml(data, undefined, false, size);
      expect(h).not.toContain('class="qr"');
      expect(h).not.toContain('>From<');
      expect(h).not.toContain('class="pid"');
      expect(h).not.toContain('class="m-pid"');
    }
  });
  it('shows the shipment no. on every label size', () => {
    for (const size of ['a4', 'thermal', 'mobile'] as const) {
      expect(renderLabelsHtml(data, undefined, false, size)).toContain('CP-KRD-000020');
    }
  });
  it('prints the shipment no., never the AWB as text and its barcode holds the shipment no. too', () => {
    for (const size of ['a4', 'thermal', 'mobile'] as const) {
      const h = renderLabelsHtml(data, undefined, false, size);
      const text = h.replace(/<svg[\s\S]*?<\/svg>/g, '');
      expect(text).not.toContain('AWB10001');
      expect(text).not.toContain('>AWB<');
      expect(h).toContain('<title>CP-KRD-000020 labels</title>');
      for (const n of [1, 2, 3]) expect(h).toContain(barcodeSvg(`CP-KRD-000020-00${n}`));
      expect(h).not.toContain(barcodeSvg('AWB10001-001'));
    }
  });
  it('shows the booking date on every label size', () => {
    for (const size of ['a4', 'thermal', 'mobile'] as const) {
      expect(renderLabelsHtml(data, undefined, false, size)).toContain('02-10-2026');
    }
  });
  it('builds and parses package ids', () => {
    expect(packageId('AWB10001', 2)).toBe('AWB10001-002');
    expect(parsePackageId('AWB10001-002')).toEqual({ number: 'AWB10001', packageNo: 2 });
    expect(parsePackageId('AWB10001')).toBeNull();
  });
  it('renders one label per package, or only the requested ones', () => {
    const count = (h: string) => (h.match(/<section class="label">/g) ?? []).length;
    expect(count(renderLabelsHtml(data))).toBe(3);
    const one = renderLabelsHtml(data, [2]);
    expect(count(one)).toBe(1);
    expect(one).toContain('2/3');
  });
  it('A4 puts 8 labels on a sheet and starts a new sheet for the 9th', () => {
    const sheets = (h: string) => (h.match(/<div class="sheet">/g) ?? []).length;
    expect(sheets(renderLabelsHtml({ ...data, numberOfPackages: 8 }))).toBe(1);
    expect(sheets(renderLabelsHtml({ ...data, numberOfPackages: 9 }))).toBe(2);
    expect(renderLabelsHtml(data)).toContain('grid-template-rows:repeat(4,');
    expect(renderLabelsHtml(data)).toContain('size:A4 portrait');
  });
  it('thermal keeps one 100x150mm label per page with no sheets', () => {
    const h = renderLabelsHtml(data, undefined, false, 'thermal');
    expect(h).not.toContain('class="sheet"');
    expect(h).toContain('size:100mm 150mm');
  });
  it('a whole shipment no. wins over the shipment it could be a label of', () => {
    const list = [{ trackingNumber: 'A1', shipmentNumber: 'PUN-26' }, { trackingNumber: 'A2', shipmentNumber: 'PUN-26-103' }];
    expect(findByScan(list, 'pun-26-103')?.trackingNumber).toBe('A2');
    expect(findByScan(list, 'PUN-26-001')?.trackingNumber).toBe('A1');
    expect(findByScan(list, 'PUN-27-001')).toBeUndefined();
  });
  it('matches a scanned package id, AWB or shipment no. to its shipment', () => {
    const ship = { trackingNumber: 'AWB10001', shipmentNumber: 'SHP-1' };
    expect(matchesScan(ship, 'awb10001-002')).toBe(true);
    expect(matchesScan(ship, 'AWB10001')).toBe(true);
    expect(matchesScan(ship, 'SHP-1')).toBe(true);
    expect(matchesScan(ship, 'SHP-1-002')).toBe(true);
    expect(matchesScan(ship, 'AWB10002-001')).toBe(false);
  });

  describe('destination: city - district - pincode', () => {
    it('joins the three parts with " - ", upper case', () => {
      expect(labelDestination('Hadapsar', 'Pune', '411028')).toBe('HADAPSAR - PUNE - 411028');
    });
    it('skips blank parts', () => {
      expect(labelDestination('Raipur', null, '492001')).toBe('RAIPUR - 492001');
      expect(labelDestination('Raipur', '  ', null)).toBe('RAIPUR');
      expect(labelDestination(null, 'Pune', '411001')).toBe('PUNE - 411001');
      expect(labelDestination('', undefined, '')).toBe('');
    });
    it('shows the district once when it equals the city (trimmed, any case)', () => {
      expect(labelDestination('Pune', ' PUNE ', '411001')).toBe('PUNE - 411001');
    });
    it('is printed on every label size', () => {
      const d = { ...data, destinationLabel: 'Hadapsar', destinationDistrict: 'Pune', destinationPincode: '411028' };
      for (const size of ['a4', 'thermal', 'mobile'] as const) {
        const text = renderLabelsHtml(d, undefined, false, size).replace(/<[^>]+>/g, '');
        expect(text).toContain('Hadapsar - Pune - 411028'.toUpperCase());
      }
    });
    it('without a district prints city - pincode', () => {
      const text = renderLabelsHtml(data, undefined, false, 'thermal').replace(/<[^>]+>/g, '');
      expect(text).toContain('RAIPUR - 492001');
    });
  });
});
