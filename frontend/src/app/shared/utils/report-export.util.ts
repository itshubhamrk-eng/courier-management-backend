import { XlsxCell, downloadXlsx } from './xlsx-export.util';
import { localIsoDate } from './date.util';

/** One column of a report's Excel file: the table header and how to read a row into a cell. */
export interface ReportColumn<T> {
  header: string;
  value: (row: T) => XlsxCell;
  /** Sum this column into the bold Total row. */
  total?: boolean;
}

export interface ReportExport<T> {
  /** File name without date or extension, e.g. `booking-report`. Today's date is appended. */
  filename: string;
  /** Report name, the first bold line above the table. */
  title: string;
  /** Lines describing the filters in force (see `filterLines`). */
  filters?: string[];
  columns: ReportColumn<T>[];
  rows: T[];
  /** Sheet tab name; defaults to the title. */
  sheet?: string;
}

/**
 * Writes one report as a real .xlsx: title line, the active filters, a "Generated" stamp,
 * the header row, every row, and — when any column has `total` — a bold Total row.
 */
export function exportReportXlsx<T>(r: ReportExport<T>): void {
  const body: XlsxCell[][] = r.rows.map((row) => r.columns.map((c) => c.value(row)));
  const boldRows: number[] = [];
  if (r.rows.length && r.columns.some((c) => c.total)) {
    // "Total" goes in the first column that is not itself summed.
    const labelAt = r.columns.findIndex((c) => !c.total);
    boldRows.push(body.length);
    body.push(r.columns.map((c, i) => {
      if (c.total) {
        const sum = body.reduce((s, line) => s + (Number(line[i]) || 0), 0);
        return Math.round(sum * 1000) / 1000;
      }
      return i === labelAt ? 'Total' : '';
    }));
  }
  const header = r.columns.map((c) => c.header);
  downloadXlsx(`${r.filename}-${localIsoDate()}.xlsx`, [{
    name: r.sheet ?? r.title,
    title: [r.title, ...(r.filters ?? []), `Generated ${formatDateTime(new Date())}`],
    header,
    rows: body,
    boldRows
  }]);
}

/** `label: value` lines for the filters that are set; empty values are left out.
 *  With none set, a single "Filters: none" line. */
export function filterLines(pairs: [string, unknown][]): string[] {
  const lines = pairs
    .filter(([, v]) => v !== null && v !== undefined && v !== '' && !(Array.isArray(v) && !v.length))
    .map(([k, v]) => `${k}: ${Array.isArray(v) ? v.join(', ') : String(v)}`);
  return lines.length ? lines : ['Filters: none'];
}

/** A `from – to` date range line value, or undefined when neither end is set. */
export function dateRange(from?: string | null, to?: string | null): string | undefined {
  if (!from && !to) { return undefined; }
  return `${from ? formatDate(from) : '…'} to ${to ? formatDate(to) : '…'}`;
}

const pad = (n: number) => String(n).padStart(2, '0');

function toDate(v: string | Date): Date | null {
  if (v instanceof Date) { return v; }
  // A bare `yyyy-MM-dd` is a calendar day — read it as local, not UTC midnight.
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(v);
  const d = m ? new Date(+m[1], +m[2] - 1, +m[3]) : new Date(v);
  return isNaN(d.getTime()) ? null : d;
}

/** `dd-MM-yyyy`; '' for null; the input unchanged if it is not a date. */
export function formatDate(v: string | Date | null | undefined): string {
  if (!v) { return ''; }
  const d = toDate(v);
  return d ? `${pad(d.getDate())}-${pad(d.getMonth() + 1)}-${d.getFullYear()}` : String(v);
}

/** `dd-MM-yyyy HH:mm`; '' for null; the input unchanged if it is not a date. */
export function formatDateTime(v: string | Date | null | undefined): string {
  if (!v) { return ''; }
  const d = toDate(v);
  return d ? `${formatDate(d)} ${pad(d.getHours())}:${pad(d.getMinutes())}` : String(v);
}

/** A number cell from a number or numeric string; '' for null/blank. */
export function num(v: number | string | null | undefined): XlsxCell {
  if (v === null || v === undefined || v === '') { return ''; }
  const n = typeof v === 'number' ? v : Number(v);
  return Number.isFinite(n) ? n : String(v);
}

/** Enum-ish text such as `OUT_FOR_DELIVERY` as `OUT FOR DELIVERY`. */
export function words(v: string | null | undefined): string {
  return v ? v.split('_').join(' ') : '';
}
