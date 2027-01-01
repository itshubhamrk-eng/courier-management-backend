import { Observable, forkJoin, of } from 'rxjs';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { XlsxCell, XlsxSheet } from '@shared/utils/xlsx-export.util';

/** Shapes of `GET /dashboard/operations` and `GET /dashboard/operations/{stage}/shipments`. */
export interface StageCount { stage: string; label: string; count: number; }
export interface BranchRow { branchId: string | null; branchCode: string | null; branchName: string; counts: Record<string, number>; }
export interface OperationsSummary { stages: StageCount[]; branches: BranchRow[]; }
export interface LrCard {
  id: string; shipmentNumber: string; trackingNumber: string; bookingDate: string; status: string;
  senderName: string | null; receiverName: string | null; fromCity: string | null; toCity: string | null;
  numberOfPackages: number | null;
}
export interface BranchGroup { branchId: string | null; branchCode?: string | null; branchName: string; count: number; truncated: boolean; lrs: LrCard[]; }
export interface StageDetail { stage: string; label: string; total: number; groups: BranchGroup[]; }

/** Every shipment behind every non-zero stage count — `all=true` lifts the 100-per-branch cap. */
export function loadAllStageDetails(api: ApiService, summary: OperationsSummary,
                                    query: Record<string, string>): Observable<StageDetail[]> {
  const stages = summary.stages.filter((s) => s.count > 0);
  if (!stages.length) { return of([]); }
  const q = { ...query, all: 'true' };
  return forkJoin(stages.map((s) => api.get<StageDetail>(`${API.operationsDashboard}/${s.stage}/shipments`, q)));
}

/**
 * The Operations workbook: "Summary" (pending per stage), "Branch Counts" (branch x stage,
 * as the Branch Operations Report table) and — when `details` is given — "Shipments" (one
 * row per pending shipment, with its stage and the branch it is at).
 *
 * @param filters lines describing the filters in force, shown above each table
 * @param isVendor a vendor's Branch Code cell is left blank (owner, 2027-01-01)
 */
export function operationsWorkbook(summary: OperationsSummary, details: StageDetail[] | null,
                                   filters: string[],
                                   isVendor: (b: { branchId: string | null; branchCode: string | null }) => boolean = () => false): XlsxSheet[] {
  const title = (name: string) => [name, ...filters, `Generated ${new Date().toLocaleString('en-IN')}`];
  const stages = summary.stages;
  const total = stages.reduce((n, s) => n + s.count, 0);

  const summarySheet: XlsxSheet = {
    name: 'Summary',
    title: title('Operations Summary'),
    header: ['Stage', 'Pending'],
    rows: [...stages.map((s) => [s.label, s.count]), ['Total', total]],
    boldRows: [stages.length]
  };

  const branchRows: XlsxCell[][] = summary.branches.map((b, i) => {
    const counts = stages.map((s) => b.counts[s.stage] ?? 0);
    return [i + 1, b.branchName, isVendor(b) ? '' : (b.branchCode ?? ''), ...counts, counts.reduce((n, c) => n + c, 0)];
  });
  branchRows.push(['', 'Total', '', ...stages.map((s) => s.count), total]);
  const branchSheet: XlsxSheet = {
    name: 'Branch Counts',
    title: title('Branch Operations Report'),
    header: ['#', 'Branch', 'Branch Code', ...stages.map((s) => s.label), 'Total'],
    rows: branchRows,
    boldRows: [branchRows.length - 1]
  };

  if (!details) { return [summarySheet, branchSheet]; }

  const shipmentRows: XlsxCell[][] = [];
  for (const d of details) {
    for (const g of d.groups) {
      for (const l of g.lrs) {
        shipmentRows.push([shipmentRows.length + 1, d.label, g.branchName, l.shipmentNumber,
          l.bookingDate, l.fromCity ?? '', l.toCity ?? '', l.senderName ?? '', l.receiverName ?? '',
          l.numberOfPackages ?? '', l.status.split('_').join(' ')]);
      }
    }
  }
  const shipmentSheet: XlsxSheet = {
    name: 'Shipments',
    title: title('Pending Shipments'),
    header: ['#', 'Stage', 'Current Branch', 'Shipment No.', 'Booking Date', 'From', 'To',
      'Sender', 'Receiver', 'Pkgs', 'Status'],
    rows: shipmentRows
  };
  return [summarySheet, branchSheet, shipmentSheet];
}

/** "Booked 2026-12-01 to 2026-12-10" / "All booking dates", plus the branch when filtered. */
export function filterLines(from: string, to: string, branch?: string): string[] {
  const lines = [from || to ? `Booked ${from || '…'} to ${to || '…'}` : 'All booking dates'];
  if (branch) { lines.push(`Branch: ${branch}`); }
  return lines;
}
