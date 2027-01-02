import { describe, expect, it } from 'vitest';
import { renderDrsHtml } from './drs-print.util';
import { transportTermsEnglish, transportTermsMarathi } from './print-terms.util';

const html = renderDrsHtml({
  rows: [{
    shipmentNumber: 'SHP-1', senderName: 'Ramesh Traders', receiverName: 'Suresh', receiverContact: '9000000000',
    fromCity: 'Pune', toCity: 'Nashik', paymentLabel: 'PAID', collectAmount: null
  }],
  drsNumber: 'DRS1', branchLabel: 'Pune', deliveryUserLabel: 'Ravi', dateLabel: '02/01/2027',
  companyName: 'Ambox', companyLogo: null, companyAddress: null, companyGst: null, companyContact: null
});

describe('renderDrsHtml', () => {
  it('prints the sender name where the E-Way Bill No. was', () => {
    expect(html).toContain('<th>SENDER</th>');
    expect(html).toContain('<td>Ramesh Traders</td>');
    expect(html).not.toContain('E-WAY');
  });

  it('prints the THC terms in English and Marathi', () => {
    expect(html).toContain('TERMS &amp; CONDITIONS');
    expect(html).toContain('नियम व अटी');
    for (const t of [...transportTermsEnglish('Ambox'), ...transportTermsMarathi('Ambox')]) {
      expect(html).toContain(`<li>${t}</li>`);
    }
  });

  it('shows the DRS number as a barcode only, no QR code', () => {
    expect(html).toContain('class="lrbox-barcode"');
    expect(html).not.toContain('lrbox-qr"');
  });

  it('has one Marathi term for each English term', () => {
    expect(transportTermsMarathi('X')).toHaveLength(transportTermsEnglish('X').length);
  });
});
