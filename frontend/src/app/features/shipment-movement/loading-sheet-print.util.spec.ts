import { Manifest, Shipment } from '@core/models/shipment.model';
import { renderLoadingSheetHtml } from './loading-sheet-print.util';

describe('renderLoadingSheetHtml (Manifest Creation print)', () => {
  const m = { id: 'm-1', manifestNumber: 'MFT-270102-0001', createdAt: '2027-01-02T10:00:00Z', bookingBranchId: 'b-1' } as unknown as Manifest;
  const ship = (no: string, pkgs: number, kg: number) =>
    ({ shipmentNumber: no, numberOfPackages: pkgs, chargeableWeight: kg, paymentModeId: 'pm' }) as unknown as Shipment;
  const html = renderLoadingSheetHtml(m, [ship('HB-PUN-000039', 11, 120), ship('HB-PUN-000040', 3, 20)], {
    topayModeIds: new Set<string>(), companyName: 'Amazing Logistics', companyLogo: null,
    companyAddress: 'Shivaji Nagar, Pune', companyGst: '27ABCDE1234F1Z5', companyContact: '9876543210',
    fromLabel: 'Pune Hub', toLabel: 'Latur'
  });

  it('has a QTY column with each shipment\'s packages and their total', () => {
    expect(html).toContain('<th class="c-qty">QTY</th>');
    expect(html).toContain('<td class="right">11</td>');
    expect(html).toContain('<td class="right">3</td>');
    expect(html).toMatch(/Total<\/td>\s*<td class="right">14<\/td>/);
  });

  it('uses the DRS / Trip Hire Challan header: letterhead, GST, contact and a barcoded Manifest No', () => {
    expect(html).toContain('class="head"');
    expect(html).toContain('Shivaji Nagar, Pune');
    expect(html).toContain('27ABCDE1234F1Z5');
    expect(html).toContain('9876543210');
    expect(html).toContain('Manifest No');
    expect(html).toContain('MFT-270102-0001');
    expect(html).not.toContain('class="challan-box"');
  });
});
