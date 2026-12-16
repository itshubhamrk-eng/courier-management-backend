/** One line of GET /api/v1/reports/short-shipments. */
export interface ShortShipmentRow {
  id: string;
  reportedAt: string;
  manifestNumber?: string | null;
  fromBranchId?: string | null;
  receivingBranchId: string;
  trackingNumber: string;
  shipmentNumber?: string | null;
  shipmentId: string;
  bookingBranchId?: string | null;
  deliveryBranchId?: string | null;
  packagesScanned?: number | null;
  packagesTotal?: number | null;
  ticketNumber?: string | null;
  receivedAt?: string | null;
  receivedBranchId?: string | null;
  shipmentStatus?: string | null;
}

export type ShortStatusFilter = 'ALL' | 'OPEN' | 'RECEIVED';

export function packagesText(r: Pick<ShortShipmentRow, 'packagesScanned' | 'packagesTotal'>): string {
  return r.packagesTotal != null ? `${r.packagesScanned ?? 0} / ${r.packagesTotal}` : '—';
}

export function shortStatus(r: Pick<ShortShipmentRow, 'receivedAt'>): 'Pending' | 'Received' {
  return r.receivedAt ? 'Received' : 'Pending';
}
