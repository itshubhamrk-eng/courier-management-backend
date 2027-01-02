/** Bulk Booking: one Excel file of shipments, checked and booked row by row. */
export type BulkMode = 'TBB' | 'CASH';

export interface BulkColumnDef {
  key: string;
  header: string;
  required: boolean;
}

const SENDER: BulkColumnDef[] = [
  { key: 'senderName', header: 'Sender Name', required: true },
  { key: 'senderPhone', header: 'Sender Phone', required: true },
  { key: 'senderAddress', header: 'Sender Address', required: true },
  { key: 'senderPincode', header: 'Sender Pincode', required: true },
];

const COMMON: BulkColumnDef[] = [
  { key: 'shipmentNo', header: 'Shipment No', required: false },
  { key: 'receiverName', header: 'Receiver Name', required: true },
  { key: 'receiverPhone', header: 'Receiver Phone', required: true },
  { key: 'receiverAddress', header: 'Receiver Address', required: true },
  { key: 'receiverPincode', header: 'Receiver Pincode', required: true },
  { key: 'receiverArea', header: 'Receiver Area', required: false },
  { key: 'serviceType', header: 'Service Type', required: true },
  { key: 'type', header: 'Type', required: false },
  { key: 'pieces', header: 'Pieces', required: true },
  { key: 'weightKg', header: 'Weight (kg)', required: true },
  { key: 'invoiceNo', header: 'Invoice No', required: false },
  { key: 'invoiceDate', header: 'Invoice Date', required: false },
  { key: 'invoiceValue', header: 'Invoice Value', required: true },
  // One per Invoice No, comma separated in the same order; needed for an invoice over the E-Way Bill limit.
  { key: 'ewayBillNo', header: 'E-Way Bill No', required: false },
  { key: 'senderGstin', header: 'Sender GSTIN', required: false },
  { key: 'receiverGstin', header: 'Receiver GSTIN', required: false },
  { key: 'hsnCode', header: 'HSN Code', required: false },
  { key: 'remarks', header: 'Remarks', required: false },
];

/** Same keys, headers and order as the server's BulkColumn. TBB files have no sender columns. */
export const BULK_COLUMNS: Record<BulkMode, BulkColumnDef[]> = {
  CASH: [...SENDER, ...COMMON],
  TBB: COMMON,
};

export interface BulkRowDto {
  rowNo: number;
  cells: Record<string, string>;
}

export interface BulkParseResponse {
  rows: BulkRowDto[];
  fileErrors: string[];
}

export interface BulkBookingRequest {
  mode: BulkMode;
  branchId: string;
  customerId: string | null;
  /** Where every row is booked; CUSTOMER only for a hub branch. */
  bookedAt: 'HUB' | 'CUSTOMER';
  /** Hub "Book on behalf of": every row is booked for this branch; omit for none. */
  onBehalfOfBranchId?: string | null;
  rows: BulkRowDto[];
}

/** One problem; `column` null means the row as a whole. */
export interface BulkCellError {
  column: string | null;
  message: string;
}

export interface BulkRowCheck {
  rowNo: number;
  errors: BulkCellError[];
  freight: number | null;
  netAmount: number | null;
  ewayBillRequired: boolean;
}

export interface BulkRowResult {
  rowNo: number;
  shipmentId: string | null;
  shipmentNumber: string | null;
  error: string | null;
}

/**
 * UNKNOWN: the book call got no answer (network drop, timeout, server error), so the row
 * may or may not be booked. It is locked: booking it again could book it twice.
 */
export type BulkStatus = 'CHECKING' | 'READY' | 'ERROR' | 'BOOKING' | 'BOOKED' | 'FAILED' | 'UNKNOWN';

/** A row of the on-screen table. */
export interface BulkGridRow {
  rowNo: number;
  cells: Record<string, string>;
  status: BulkStatus;
  errors: BulkCellError[];
  freight: number | null;
  shipmentId: string | null;
  shipmentNumber: string | null;
  failure: string | null;
}
