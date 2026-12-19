import { applyChecks, applyResults, bookableRows, cellError, chunk, editCell, markUnknown, summary, toGridRows } from './bulk-booking.util';
import { BulkGridRow } from './bulk-booking.model';

function grid(): BulkGridRow[] {
  return toGridRows([
    { rowNo: 2, cells: { receiverName: 'A' } },
    { rowNo: 3, cells: { receiverName: 'B' } },
    { rowNo: 4, cells: { receiverName: 'C' } },
  ]);
}

describe('bulk booking rows', () => {
  it('starts every uploaded row as CHECKING', () => {
    expect(grid().map((r) => r.status)).toEqual(['CHECKING', 'CHECKING', 'CHECKING']);
  });

  it('applyChecks marks READY or ERROR and never touches a BOOKED row', () => {
    let g = applyResults(grid(), [{ rowNo: 4, shipmentId: 's4', shipmentNumber: 'SHP4', error: null }]);
    g = applyChecks(g, [
      { rowNo: 2, errors: [], freight: 120, netAmount: 141.6, ewayBillRequired: false },
      { rowNo: 3, errors: [{ column: 'pieces', message: 'Pieces is required.' }], freight: null, netAmount: null, ewayBillRequired: false },
      { rowNo: 4, errors: [{ column: null, message: 'x' }], freight: null, netAmount: null, ewayBillRequired: false },
    ]);
    expect(g.map((r) => r.status)).toEqual(['READY', 'ERROR', 'BOOKED']);
    expect(g[0].freight).toBe(120);
    expect(g[2].errors).toEqual([]);
    expect(cellError(g[1], 'pieces')).toBe('Pieces is required.');
    expect(cellError(g[1], 'receiverName')).toBeNull();
  });

  it('bookableRows is READY rows only', () => {
    const statuses = ['READY', 'ERROR', 'CHECKING', 'BOOKING', 'BOOKED', 'FAILED'] as const;
    const g = statuses.map((status, i) => ({ ...grid()[0], rowNo: i + 2, status }));
    expect(bookableRows(g).map((r) => r.rowNo)).toEqual([2]);
  });

  it('chunk splits into pieces of the given size', () => {
    const list = Array.from({ length: 120 }, (_, i) => i);
    expect(chunk(list, 50).map((c) => c.length)).toEqual([50, 50, 20]);
    expect(chunk([], 50)).toEqual([]);
  });

  it('applyResults marks BOOKED with the number, or FAILED with the reason', () => {
    const g = applyResults(grid(), [
      { rowNo: 2, shipmentId: 's2', shipmentNumber: 'SHP2', error: null },
      { rowNo: 3, shipmentId: null, shipmentNumber: null, error: 'Insufficient wallet balance.' },
    ]);
    expect(g[0]).toMatchObject({ status: 'BOOKED', shipmentNumber: 'SHP2', shipmentId: 's2' });
    expect(g[1]).toMatchObject({ status: 'FAILED', failure: 'Insufficient wallet balance.' });
    expect(g[2].status).toBe('CHECKING');
  });

  it('editCell refuses a BOOKED row', () => {
    const g = applyResults(grid(), [{ rowNo: 2, shipmentId: 's2', shipmentNumber: 'SHP2', error: null }]);
    expect(editCell(g, 2, 'receiverName', 'Z')).toBe(g);
  });

  it('editCell sets the value and sends the row back to CHECKING', () => {
    let g = applyChecks(grid(), [{ rowNo: 3, errors: [{ column: 'pieces', message: 'bad' }], freight: null, netAmount: null, ewayBillRequired: false }]);
    g = applyResults(g, [{ rowNo: 3, shipmentId: null, shipmentNumber: null, error: 'boom' }]);
    g = editCell(g, 3, 'pieces', '2');
    expect(g[1]).toMatchObject({ status: 'CHECKING', errors: [], failure: null });
    expect(g[1].cells['pieces']).toBe('2');
    expect(g[0].cells['pieces']).toBeUndefined();
  });

  it('summary counts statuses and sums ready freight', () => {
    let g = applyChecks(grid(), [
      { rowNo: 2, errors: [], freight: 100, netAmount: 118, ewayBillRequired: false },
      { rowNo: 3, errors: [], freight: 50.5, netAmount: 60, ewayBillRequired: false },
      { rowNo: 4, errors: [{ column: null, message: 'x' }], freight: null, netAmount: null, ewayBillRequired: false },
    ]);
    g = applyResults(g, [{ rowNo: 3, shipmentId: 's', shipmentNumber: 'N', error: null }]);
    expect(summary(g)).toEqual({ total: 3, ready: 1, errors: 1, booked: 1, failed: 0, unknown: 0, readyFreight: 100 });
  });

  it('markUnknown locks rows whose booking got no answer: not bookable, not editable', () => {
    let g = applyChecks(grid(), [{ rowNo: 2, errors: [], freight: 1, netAmount: 1, ewayBillRequired: false }]);
    g = markUnknown(g, [2], 'No answer');
    expect(g[0]).toMatchObject({ status: 'UNKNOWN', failure: 'No answer' });
    expect(bookableRows(g)).toEqual([]);
    expect(editCell(g, 2, 'pieces', '3')).toBe(g);
    expect(applyChecks(g, [{ rowNo: 2, errors: [], freight: 1, netAmount: 1, ewayBillRequired: false }])[0].status).toBe('UNKNOWN');
    expect(summary(g).unknown).toBe(1);
  });
});
