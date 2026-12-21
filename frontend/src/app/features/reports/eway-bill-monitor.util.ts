import { EwayBillStatus } from '@core/models/shipment.model';

export type MonitorView = 'NEEDS_CORRECTION' | 'WAITING_RETRY' | 'EXPIRING' | 'NO_VEHICLE' | 'SHIPMENT_CANCELLED' | 'ALL';

export const MONITOR_VIEWS: ReadonlyArray<{ value: MonitorView; label: string; empty: string }> = [
  { value: 'NEEDS_CORRECTION', label: 'Needs correction', empty: 'No refused E-Way Bills.' },
  { value: 'WAITING_RETRY', label: 'Waiting to retry', empty: 'Nothing is waiting for the E-Way Bill system.' },
  { value: 'EXPIRING', label: 'Expiring', empty: 'No bill on the road ends within a day.' },
  { value: 'NO_VEHICLE', label: 'No vehicle', empty: 'Every bill on the road has its vehicle.' },
  { value: 'SHIPMENT_CANCELLED', label: 'Shipment cancelled', empty: 'No cancelled shipment has a standing bill.' },
  { value: 'ALL', label: 'All', empty: 'No E-Way Bills yet.' }
];

/** One line of GET /api/v1/eway-bills/monitor. */
export interface EwayBillMonitorRow {
  billId: string;
  shipmentId: string;
  shipmentNumber: string;
  shipmentStatus: string;
  consignorName?: string | null;
  bookingBranchId?: string | null;
  ewayBillNumber?: string | null;
  status: EwayBillStatus;
  validUntil?: string | null;
  nextRetryAt?: string | null;
  lastError?: string | null;
  lastAttemptOutcome?: string | null;
  testBill: boolean;
}

export type EwayBillAction = 'CORRECT' | 'RETRY' | 'EXTEND' | 'CANCEL';

const EXTENSION_WINDOW_MS = 8 * 3_600_000;

/** What a person can do about a bill now. The server decides again. */
export function actionsFor(
  bill: Pick<EwayBillMonitorRow, 'status' | 'ewayBillNumber' | 'validUntil' | 'shipmentStatus' | 'lastAttemptOutcome'>,
  now = new Date()
): EwayBillAction[] {
  if (bill.shipmentStatus === 'CANCELLED') {
    return bill.ewayBillNumber && bill.status !== 'CANCELLED' && bill.status !== 'EXPIRED' ? ['CANCEL'] : [];
  }
  if (bill.status === 'FAILED') {
    // Unknown whether the last attempt went through: Retry looks it up, a correction would be refused.
    return bill.ewayBillNumber || bill.lastAttemptOutcome === 'UNKNOWN' ? ['RETRY'] : ['CORRECT', 'RETRY'];
  }
  if (bill.status === 'EXPIRED') return ['RETRY'];
  if (bill.status === 'GENERATED' && bill.validUntil
    && Math.abs(new Date(bill.validUntil).getTime() - now.getTime()) <= EXTENSION_WINDOW_MS) return ['EXTEND'];
  return [];
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function time(d: Date): string {
  return `${d.getHours() % 12 || 12}:${String(d.getMinutes()).padStart(2, '0')} ${d.getHours() < 12 ? 'am' : 'pm'}`;
}
function dayAndTime(d: Date): string { return `${d.getDate()} ${MONTHS[d.getMonth()]}, ${time(d)}`; }

export function nextTryText(iso: string, now = new Date()): string {
  const d = new Date(iso);
  return `Next try ${d.toDateString() === now.toDateString() ? time(d) : dayAndTime(d)}`;
}

export function validityText(bill: Pick<EwayBillMonitorRow, 'ewayBillNumber' | 'validUntil'>, now = new Date()): string {
  if (!bill.ewayBillNumber) return '—';
  if (!bill.validUntil) return 'Validity unknown';
  const until = new Date(bill.validUntil);
  return `${until < now ? 'Ended' : 'Until'} ${dayAndTime(until)}`;
}

/** The server could not find out whether an unanswered attempt made a bill; a person must look. */
export function needsPortalCheck(message: string | null | undefined): boolean {
  return /check the e-way bill portal/i.test(message ?? '');
}
