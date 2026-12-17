import { describe, expect, it } from 'vitest';
import { ConsignmentPrintData, renderConsignmentHtml } from './consignment-print.util';
import { renderPerformaHtml } from './performa-bill-print.util';
import { renderShipmentCopiesHtml } from './shipment-copy-print.util';
import { renderAmboxHtml } from './ambox-consignment-print.util';
import { renderLabelsHtml } from './shipment-label-print.util';

/** The AWB (tracking number) is never printed: every copy shows the shipment number instead. */
const AWB = 'ZZAWB777';
const data: ConsignmentPrintData = {
  companyName: 'Acme', companyLogo: null, companyAddress: null, companyGst: null, companyContact: null,
  companyWebsite: null, shipmentNumber: 'PUN-000001', trackingNumber: AWB, bookingDate: '2026-12-11',
  expectedDeliveryDate: null, bookingBranchLabel: 'Pune', deliveryBranchLabel: 'Nagpur',
  bookingPincode: null, bookingDistrict: null, bookingArea: null, deliveryPincode: '440001',
  deliveryDistrict: null, deliveryArea: null, senderName: 'S', senderAddress: 'A', senderContact: '1',
  receiverName: 'R', receiverAddress: 'B', receiverContact: '2', serviceTypeLabel: 'Std',
  packageTypeLabel: 'Box', paymentModeLabel: 'Paid (PAID)', deliveryType: 'OFFICE',
  numberOfPackages: 2, chargeableWeight: 15, declaredValue: null,
  charges: {
    freight: 150, fuelCharge: 0, handlingCharge: 0, odaCharge: 0, insuranceCharge: 0,
    applicableCharges: 0, applicableChargeLines: [], gstAmount: 0, discount: 0, roundOff: 0, netAmount: 150
  },
  otherCharges: 0, dodCodCharge: 0, remarks: null, createdByName: null, invoiceValue: null, items: []
};

describe('prints never show the AWB', () => {
  it.each([
    ['consignment note', () => renderConsignmentHtml(data, false)],
    ['performa bill', () => renderPerformaHtml(data)],
    ['shipment copy', () => renderShipmentCopiesHtml([data])],
    ['Ambox consignment', () => renderAmboxHtml(data)]
  ])('%s shows the shipment no. and not the AWB', (_name, render) => {
    const html = render();
    expect(html).toContain('PUN-000001');
    expect(html).not.toContain(AWB);
  });

  it('package labels print no AWB text', () => {
    const html = renderLabelsHtml({
      companyName: 'Acme', companyLogo: null, shipmentNumber: 'PUN-000001', trackingNumber: AWB,
      bookingDate: '2026-12-11', serviceTypeLabel: 'Std', destinationLabel: 'Nagpur', destinationPincode: '440001',
      receiverName: 'R', receiverContact: '2', receiverAddress: 'B', bookingBranchLabel: 'Pune', weight: 15,
      paymentModeLabel: 'Paid', routing: null, numberOfPackages: 2
    } as never);
    expect(html).toContain('PUN-000001');
    expect(html).not.toContain(AWB);
  });
});
