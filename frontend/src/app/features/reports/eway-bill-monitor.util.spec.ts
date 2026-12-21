import { EwayBillMonitorRow, actionsFor, portalQuestion, nextTryText, validityText } from './eway-bill-monitor.util';

const now = new Date(2026, 11, 21, 12, 0);
const hours = (h: number) => new Date(now.getTime() + h * 3_600_000).toISOString();
const row = (over: Partial<EwayBillMonitorRow>): EwayBillMonitorRow => ({
  billId: 'b1', shipmentId: 's1', shipmentNumber: 'AMB-1', shipmentStatus: 'DISPATCHED', consignorName: 'Sender',
  bookingBranchId: 'br1', ewayBillNumber: null, status: 'FAILED', validUntil: null, nextRetryAt: null, lastError: null,
  lastAttemptOutcome: 'REJECTED', testBill: false, ...over
});

describe('actionsFor', () => {
  it('failed without a number: correct and retry', () => {
    expect(actionsFor(row({}), now)).toEqual(['CORRECT', 'RETRY', 'ENTER_NUMBER']);
  });

  it('failed without a number but the last result is unknown: retry, which looks it up, or the number found on the portal', () => {
    expect(actionsFor(row({ lastAttemptOutcome: 'UNKNOWN' }), now)).toEqual(['RETRY', 'ENTER_NUMBER']);
  });

  it('failed with a number: retry, or the vehicle was updated on the portal, and extend in time', () => {
    expect(actionsFor(row({ ewayBillNumber: '123456789012' }), now)).toEqual(['RETRY', 'VEHICLE_ON_PORTAL']);
    expect(actionsFor(row({ ewayBillNumber: '123456789012', validUntil: hours(2) }), now)).toEqual(['RETRY', 'VEHICLE_ON_PORTAL', 'EXTEND']);
  });

  it('still waiting for a number: it can be entered', () => {
    expect(actionsFor(row({ status: 'PART_A_PENDING' }), now)).toEqual(['ENTER_NUMBER']);
  });

  it('validity within 8 hours either side: extend', () => {
    const bill = (h: number) => row({ status: 'GENERATED', ewayBillNumber: '123456789012', validUntil: hours(h) });
    expect(actionsFor(bill(7.9), now)).toEqual(['EXTEND']);
    expect(actionsFor(bill(-7.9), now)).toEqual(['EXTEND']);
    expect(actionsFor(bill(8.1), now)).toEqual([]);
    expect(actionsFor(bill(-8.1), now)).toEqual([]);
    expect(actionsFor(row({ status: 'GENERATED', ewayBillNumber: '123456789012' }), now)).toEqual([]);
  });

  it('cancelled shipment with a number: cancel', () => {
    expect(actionsFor(row({ status: 'GENERATED', ewayBillNumber: '123456789012', shipmentStatus: 'CANCELLED', validUntil: hours(1) }), now))
      .toEqual(['CANCEL']);
    expect(actionsFor(row({ shipmentStatus: 'CANCELLED' }), now)).toEqual([]);
  });
});

describe('texts', () => {
  it('next try: the time today, with the day otherwise', () => {
    expect(nextTryText(new Date(2026, 11, 21, 15, 15).toISOString(), now)).toBe('Next try 3:15 pm');
    expect(nextTryText(new Date(2026, 11, 22, 0, 5).toISOString(), now)).toBe('Next try 22 Dec, 12:05 am');
  });

  it('validity: unknown for a number without one, nothing without a number', () => {
    expect(validityText(row({ ewayBillNumber: '1' }), now)).toBe('Validity unknown');
    expect(validityText(row({}), now)).toBe('—');
    expect(validityText(row({ ewayBillNumber: '1', validUntil: new Date(2026, 11, 21, 23, 59).toISOString() }), now)).toBe('Until 21 Dec, 11:59 pm');
    expect(validityText(row({ ewayBillNumber: '1', validUntil: new Date(2026, 11, 20, 23, 59).toISOString() }), now)).toBe('Ended 20 Dec, 11:59 pm');
  });

  it('asks what the person must have looked for on the portal', () => {
    expect(portalQuestion('An earlier attempt got no answer and the provider could not be asked whether that bill exists (x). Check the E-Way Bill portal before retrying.'))
      .toContain('is there no bill for this invoice?');
    expect(portalQuestion('An earlier attempt got no answer and the provider could not say whether the vehicle is on the bill (x). Check the E-Way Bill portal before retrying.'))
      .toContain('is this vehicle not on the bill?');
    expect(portalQuestion('Whether E-Way Bill 1 still stands could not be read (x). Check the E-Way Bill portal before retrying.'))
      .toContain('does the old bill no longer stand?');
    expect(portalQuestion('pincode is wrong')).toBeNull();
    expect(portalQuestion(undefined)).toBeNull();
  });
});
