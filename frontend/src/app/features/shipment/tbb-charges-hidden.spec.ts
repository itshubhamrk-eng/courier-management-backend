import { describe, expect, it } from 'vitest';
import { ConsignmentPrintData } from './consignment-print.util';
import { renderShipmentCopiesHtml } from './shipment-copy-print.util';
import { renderConsignmentHtml } from './consignment-print.util';
import { renderPerformaHtml } from './performa-bill-print.util';
import { renderAmboxHtml } from './ambox-consignment-print.util';
import { hiddenPrintCharges } from './shipment-print-data.service';

/** A credit-account shipment whose label does not say TBB, printed by a non-admin: the server
 *  sent its charges as nulls with chargesHidden set (owner's rule 2026-12-31). */
const base = {
  companyName: 'Acme', companyLogo: null, companyAddress: null, companyGst: null,
  companyContact: null, companyWebsite: null, shipmentNumber: 'PUN-000001', trackingNumber: 'T',
  bookingDate: '2026-12-31', expectedDeliveryDate: null, bookingBranchLabel: 'Pune', deliveryBranchLabel: 'Nagpur',
  bookingPincode: null, bookingDistrict: null, bookingArea: null, deliveryPincode: null, deliveryDistrict: null,
  deliveryArea: null, senderName: 'S', senderAddress: 'A', senderContact: '1', receiverName: 'R',
  receiverAddress: 'B', receiverContact: '2', serviceTypeLabel: 'Std', packageTypeLabel: 'Box',
  paymentModeLabel: 'Credit Account', deliveryType: 'OFFICE', numberOfPackages: 1, chargeableWeight: 1,
  declaredValue: 4321, otherCharges: 0, dodCodCharge: 0, remarks: null, createdByName: null, invoiceValue: null,
  items: []
};

const hidden = { ...base, ...hiddenPrintCharges(), chargesHidden: true } as unknown as ConsignmentPrintData;

describe('prints of a TBB shipment whose charges the server hid', () => {
  it('fills every amount with 0 internally so no print math meets a null', () => {
    const c = hiddenPrintCharges().charges;
    expect(c.netAmount).toBe(0);
    expect(c.gstAmount).toBe(0);
  });

  for (const [name, render] of [
    ['shipment copy', (d: ConsignmentPrintData) => renderShipmentCopiesHtml([d])],
    ['consignment / LR copy', (d: ConsignmentPrintData) => renderConsignmentHtml(d, false)],
    ['performa bill', renderPerformaHtml],
    ['ambox consignment', renderAmboxHtml]
  ] as const) {
    it(`${name}: prints "Credit Customer" or no amount, never a 0.00 price`, () => {
      const html = render(hidden);
      expect(html).not.toMatch(/Net Total[^<]*<\/(td|span|div)>\s*<(td|span|div)[^>]*>\s*(&#8377;|₹)?\s*0\.00/);
      expect(html).not.toContain('GST Applied');
      expect(html).not.toContain('Taxable Amount');
    });
  }

  it('control: the same shipment without the flag (Company Admin) still prints its amounts', () => {
    const shown = { ...base, ...hiddenPrintCharges() } as unknown as ConsignmentPrintData;
    expect(renderConsignmentHtml(shown, false)).toContain('Taxable Amount');
    expect(renderPerformaHtml(shown)).toContain('Taxable Amount');
  });
});

import { rateHidden, rateUsable } from './quick-booking';

describe('Instant Booking with a TBB price the server hid', () => {
  it('keeps the service bookable and marks it hidden instead of unpriced', () => {
    expect(rateHidden({ chargesHidden: true }, null)).toBe(true);
    expect(rateHidden(null, { chargesHidden: true })).toBe(true);
    expect(rateHidden({}, {})).toBe(false);
    expect(rateUsable({ net: null, hidden: true })).toBe(true);
    expect(rateUsable({ net: null })).toBe(false);
    expect(rateUsable({ net: 120 })).toBe(true);
  });
});

describe('Instant Booking with a TBB customer who has no rate', () => {
  it('keeps the service bookable when the server says Rate Not Setup', () => {
    expect(rateUsable({ net: null, rateNotSet: true })).toBe(true);
  });
});
