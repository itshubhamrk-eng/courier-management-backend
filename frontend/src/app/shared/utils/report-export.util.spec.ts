import { afterEach, describe, expect, it, vi } from 'vitest';
import { captureDownload, XLSX_TYPE } from './xlsx-capture.testing';
import { dateRange, exportReportXlsx, filterLines, formatDate, formatDateTime, num } from './report-export.util';

describe('report-export.util', () => {
  afterEach(() => vi.restoreAllMocks());

  it('writes title, filters, header, every row and a bold Total row as .xlsx', async () => {
    const dl = captureDownload();
    exportReportXlsx({
      filename: 'booking-report', title: 'Booking Report', filters: ['Branch: Pune'],
      columns: [
        { header: 'Shipment', value: (r: { no: string; amt: number }) => r.no },
        { header: 'Amount', value: (r) => r.amt, total: true }
      ],
      rows: [{ no: 'A1', amt: 10.5 }, { no: 'A2', amt: 4 }]
    });
    expect(dl.type()).toBe(XLSX_TYPE);
    expect(dl.filename()).toMatch(/^booking-report-\d{4}-\d{2}-\d{2}\.xlsx$/);
    const rows = await dl.rows();
    expect(rows[0]).toEqual(['Booking Report']);
    expect(rows[1]).toEqual(['Branch: Pune']);
    expect(rows[2][0]).toMatch(/^Generated \d{2}-\d{2}-\d{4} \d{2}:\d{2}$/);
    expect(rows.slice(4)).toEqual([['Shipment', 'Amount'], ['A1', '10.5'], ['A2', '4'], ['Total', '14.5']]);
    const xml = await dl.sheet();
    expect(xml).toContain('<c r="B6"><v>10.5</v></c>');                       // numbers stay numbers
    expect(xml).toMatch(/<c r="A8" s="1" t="inlineStr"><is><t xml:space="preserve">Total/); // bold total
  });

  it('skips the Total row when no rows', async () => {
    const dl = captureDownload();
    exportReportXlsx({ filename: 'x', title: 'X', columns: [{ header: 'N', value: (r: number) => r, total: true }], rows: [] });
    expect((await dl.rows()).slice(-1)).toEqual([['N']]);
  });

  it('formats filters, dates and numbers', () => {
    expect(filterLines([['Branch', 'Pune'], ['Status', ''], ['Modes', ['A', 'B']], ['X', []]])).toEqual(['Branch: Pune', 'Modes: A, B']);
    expect(filterLines([['Branch', undefined]])).toEqual(['Filters: none']);
    expect(formatDate('2026-12-05')).toBe('05-12-2026');
    expect(formatDate(null)).toBe('');
    expect(formatDateTime(new Date(2026, 11, 5, 9, 7))).toBe('05-12-2026 09:07');
    expect(dateRange('2026-12-01', undefined)).toBe('01-12-2026 to …');
    expect(dateRange(undefined, null)).toBeUndefined();
    expect(num('12.5')).toBe(12.5);
    expect(num(null)).toBe('');
  });
});
