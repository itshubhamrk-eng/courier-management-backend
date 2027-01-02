import { describe, expect, it } from 'vitest';
import { ConsignmentPrintData } from './consignment-print.util';
import { renderShipmentCopiesHtml } from './shipment-copy-print.util';

const data = {
  companyName: 'Acme', companyLogo: 'https://example.test/logo.png', companyAddress: null, companyGst: null,
  companyContact: null, companyWebsite: null, shipmentNumber: 'PUN-000001', trackingNumber: 'T',
  bookingDate: '2026-12-23', expectedDeliveryDate: null, bookingBranchLabel: 'Pune', deliveryBranchLabel: 'Nagpur',
  bookingPincode: null, bookingDistrict: null, bookingArea: null, deliveryPincode: null, deliveryDistrict: null,
  deliveryArea: null, senderName: 'S', senderAddress: 'A', senderContact: '1', receiverName: 'R',
  receiverAddress: 'B', receiverContact: '2', serviceTypeLabel: 'Std', packageTypeLabel: 'Box',
  paymentModeLabel: 'Paid', deliveryType: 'OFFICE', numberOfPackages: 1, chargeableWeight: 1, declaredValue: null,
  charges: {
    freight: 1, fuelCharge: 0, handlingCharge: 0, odaCharge: 0, insuranceCharge: 0, applicableCharges: 0,
    applicableChargeLines: [], gstAmount: 0, discount: 0, roundOff: 0, netAmount: 1
  },
  otherCharges: 0, dodCodCharge: 0, remarks: null, createdByName: null, invoiceValue: null, items: []
} as ConsignmentPrintData;

const css = (rule: string) => {
  const m = renderShipmentCopiesHtml([data]).match(new RegExp(`\\s${rule.replace('.', '\\.')}\\{([^}]*)\\}`));
  return m ? m[1] : '';
};

describe('shipment copy logo', () => {
  it('gives the logo a header at least 22mm tall', () => {
    const h = Number(/height:(\d+(?:\.\d+)?)mm/.exec(css('.top'))?.[1]);
    expect(h).toBeGreaterThanOrEqual(22);
  });

  it('stretches the logo to fill its box, so a small image still prints large', () => {
    const img = css('.logo img');
    expect(img).toContain('width:100%');
    expect(img).toContain('height:100%');
    expect(img).toContain('object-fit:contain');
  });
});

it('prints the volumetric weight the server worked out, not one of its own', () => {
  const item = { itemName: 'Box', quantity: 2, weight: 1, lengthCm: 60, widthCm: 50, heightCm: 45 };
  const html = renderShipmentCopiesHtml([{ ...data, items: [item], volumetricWeight: 70 } as unknown as ConsignmentPrintData]);
  expect(html).toContain('<div>70.00</div>');
  expect(html).not.toContain('<div>27.00</div>');
});

describe('shipment copy booked by', () => {
  it('prints the booking user on every copy', () => {
    const html = renderShipmentCopiesHtml([{ ...data, createdByName: 'Priya Shah' }]);
    expect(html.match(/BOOKED BY : Priya Shah/g)).toHaveLength(3);
  });

  it('prints no booked-by line when the server gave no name', () => {
    expect(renderShipmentCopiesHtml([data])).not.toContain('BOOKED BY');
  });
});
