import { BulkGridRow, BulkRowCheck, BulkRowDto, BulkRowResult } from './bulk-booking.model';

/** Booked, or perhaps booked: such a row never changes and is never sent again. */
export function final(row: BulkGridRow): boolean {
  return row.status === 'BOOKED' || row.status === 'UNKNOWN';
}

/** Rows whose book call got no answer: perhaps booked, so locked with this message. */
export function markUnknown(grid: BulkGridRow[], rowNos: number[], message: string): BulkGridRow[] {
  const wanted = new Set(rowNos);
  return grid.map((row) => wanted.has(row.rowNo) && row.status !== 'BOOKED'
    ? { ...row, status: 'UNKNOWN', failure: message, errors: [] }
    : row);
}

/** Uploaded rows, waiting for their first check. */
export function toGridRows(rows: BulkRowDto[]): BulkGridRow[] {
  return rows.map((r) => ({
    rowNo: r.rowNo, cells: { ...r.cells }, status: 'CHECKING', errors: [], freight: null,
    shipmentId: null, shipmentNumber: null, failure: null,
  }));
}

/** Checks onto their rows. A booked row is final and never changes again. */
export function applyChecks(grid: BulkGridRow[], checks: BulkRowCheck[]): BulkGridRow[] {
  const byRow = new Map(checks.map((c) => [c.rowNo, c]));
  return grid.map((row) => {
    const check = byRow.get(row.rowNo);
    if (!check || final(row)) return row;
    return {
      ...row, errors: check.errors, freight: check.errors.length ? null : check.freight,
      status: check.errors.length ? 'ERROR' : 'READY', failure: null,
    };
  });
}

/** Rows that may be sent to Book: checked and clean, never booked or in flight. */
export function bookableRows(grid: BulkGridRow[]): BulkGridRow[] {
  return grid.filter((r) => r.status === 'READY');
}

export function chunk<T>(list: T[], size: number): T[][] {
  const out: T[][] = [];
  for (let i = 0; i < list.length; i += size) out.push(list.slice(i, i + size));
  return out;
}

/** Booking results onto their rows. */
export function applyResults(grid: BulkGridRow[], results: BulkRowResult[]): BulkGridRow[] {
  const byRow = new Map(results.map((r) => [r.rowNo, r]));
  return grid.map((row) => {
    const result = byRow.get(row.rowNo);
    if (!result || final(row)) return row;
    return result.shipmentNumber
      ? { ...row, status: 'BOOKED', shipmentId: result.shipmentId, shipmentNumber: result.shipmentNumber, failure: null, errors: [] }
      : { ...row, status: 'FAILED', failure: result.error ?? 'Booking failed.' };
  });
}

/** One cell typed by the operator; the row must be checked again. Booked rows cannot change. */
export function editCell(grid: BulkGridRow[], rowNo: number, key: string, value: string): BulkGridRow[] {
  const target = grid.find((r) => r.rowNo === rowNo);
  if (!target || final(target)) return grid;
  return grid.map((row) => {
    if (row.rowNo !== rowNo) return row;
    const cells = { ...row.cells };
    if (value.trim()) cells[key] = value; else delete cells[key];
    return { ...row, cells, status: 'CHECKING', errors: [], failure: null, freight: null };
  });
}

export interface BulkSummary {
  total: number;
  ready: number;
  errors: number;
  booked: number;
  failed: number;
  unknown: number;
  readyFreight: number;
}

export function summary(grid: BulkGridRow[]): BulkSummary {
  const ready = grid.filter((r) => r.status === 'READY');
  return {
    total: grid.length,
    ready: ready.length,
    errors: grid.filter((r) => r.status === 'ERROR').length,
    booked: grid.filter((r) => r.status === 'BOOKED').length,
    failed: grid.filter((r) => r.status === 'FAILED').length,
    unknown: grid.filter((r) => r.status === 'UNKNOWN').length,
    readyFreight: Math.round(ready.reduce((s, r) => s + (r.freight ?? 0), 0) * 100) / 100,
  };
}

/** The message for one cell, or null. */
export function cellError(row: BulkGridRow, key: string): string | null {
  return row.errors.find((e) => e.column === key)?.message ?? null;
}
