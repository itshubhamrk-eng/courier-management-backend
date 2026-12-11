import { describe, expect, it } from 'vitest';
import { renderAmboxHtml } from './ambox-consignment-print.util';
import { ConsignmentPrintData } from './consignment-print.util';

/** Freight 150, ODA 10, Other 20, DOD/COD 30 (no GST), GST 30.60. As the print data service
 *  builds it, charges.netAmount excludes the raw lines the print adds back. */
const data: ConsignmentPrintData = {
  companyName: 'Acme', companyLogo: null, companyAddress: null, companyGst: null, companyContact: null,
  companyWebsite: null, shipmentNumber: 'PUN-000001', trackingNumber: 'AWB1', bookingDate: '2026-12-11',
  expectedDeliveryDate: null, bookingBranchLabel: 'Pune', deliveryBranchLabel: 'Nagpur',
  bookingPincode: null, bookingDistrict: null, bookingArea: null, deliveryPincode: '440001',
  deliveryDistrict: null, deliveryArea: null, senderName: 'S', senderAddress: 'A', senderContact: '1',
  receiverName: 'R', receiverAddress: 'B', receiverContact: '2', serviceTypeLabel: 'Std',
  packageTypeLabel: 'Box', paymentModeLabel: 'Paid (PAID)', deliveryType: 'OFFICE',
  numberOfPackages: 1, chargeableWeight: 15, declaredValue: null,
  charges: {
    freight: 150, fuelCharge: 0, handlingCharge: 0, odaCharge: 10, insuranceCharge: 0,
    applicableCharges: 0, applicableChargeLines: [], gstAmount: 30.6, discount: 0, roundOff: 0,
    netAmount: 190.6
  },
  otherCharges: 20, dodCodCharge: 30, remarks: null, createdByName: null, invoiceValue: null, items: []
};

describe('AMBOX consignment print', () => {
  it('prints DOD/COD Ch. on its own row, ODA under OSC, and adds DOD/COD to the total', () => {
    const html = renderAmboxHtml(data);
    const first = html.slice(html.indexOf('<div class="sheet">'), html.indexOf('<div class="sheet">', html.indexOf('<div class="sheet">') + 1));
    const rs = [...first.matchAll(/<div class="rs pad">([^<]*)<\/div>/g)].map((m) => m[1]);
    // FREIGHT, DOOR DELIVERY, DOOR COLLECTION, WBC, HANDLING, D.O.D/C.O.D, OSC, HAMALI, TOTAL, TAX, GRAND TOTAL
    expect(rs).toEqual(['150', '', '', '', '', '30', '30', '', '210', '30', '240']);
    expect(first).toContain('D.O.D / C.O.D SERVICE CHARGES');
  });
});
