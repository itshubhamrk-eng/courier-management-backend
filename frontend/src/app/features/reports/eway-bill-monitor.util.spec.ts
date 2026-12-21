import { EwayBillMonitorRow, actionsFor, needsPortalCheck, nextTryText, validityText } from './eway-bill-monitor.util';

const now = new Date(2026, 11, 21, 12, 0);
const hours = (h: number) => new Date(now.getTime() + h * 3_600_000).toISOString();
const row = (over: Partial<EwayBillMonitorRow>): EwayBillMonitorRow => ({
  billId: 'b1', shipmentId: 's1', shipmentNumber: 'AMB-1', shipmentStatus: 'DISPATCHED', consignorName: 'Sender',
  bookingBranchId: 'br1', ewayBillNumber: null, status: 'FAILED', validUntil: null, nextRetryAt: null, lastError: null,
  lastAttemptOutcome: 'REJECTED', testBill: false, ...over
});

describe('actionsFor', () => {
  it('failed without a number: correct and retry', () => {
    expect(actionsFor(row({}), now)).toEqual(['CORRECT', 'RETRY']);
  });

  it('failed without a number but the last result is unknown: only retry, which looks it up', () => {
    expect(actionsFor(row({ lastAttemptOutcome: 'UNKNOWN' }), now)).toEqual(['RETRY']);
  });

  it('failed with a number: retry', () => {
    expect(actionsFor(row({ ewayBillNumber: '123456789012' }), now)).toEqual(['RETRY']);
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

  it('knows a refusal that asks for a look at the portal', () => {
    expect(needsPortalCheck('E-Way Bill Part-A retry failed: … (x). Check the E-Way Bill portal before retrying.')).toBe(true);
    expect(needsPortalCheck('pincode is wrong')).toBe(false);
    expect(needsPortalCheck(undefined)).toBe(false);
  });
});
