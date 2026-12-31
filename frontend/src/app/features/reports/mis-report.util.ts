import { ShipmentStatus } from '@core/models/shipment.model';
import { shipmentStatusLabel } from '@features/shipment/components/shipment-status-badge';
import { XlsxCell, XlsxLink, downloadXlsx } from '@shared/utils/xlsx-export.util';

/** One line of GET /api/v1/reports/mis. Dates are `yyyy-MM-dd` India days. */
export interface MisReportRow {
  shipmentId: string;
  bookingDate: string | null;
  awbNo: string | null;
  consignorName: string | null;
  origin: string | null;
  consigneeName: string | null;
  location: string | null;
  manifestLocation: string | null;
  qty: number | null;
  actualWeight: number | null;
  chargeableWeight: number | null;
  invoiceNo: string | null;
  invoiceValue: number | null;
  /** Days from booking to delivery; null until delivered. */
  tat: number | null;
  deliveryDate: string | null;
  edd: string | null;
  status: ShipmentStatus;
  /** PHOTO: delivery photo/signature on the shipment page. DOCUMENT: an uploaded POD document. */
  pod: 'PHOTO' | 'DOCUMENT' | null;
}

/** The owner's sample file headers, exact text and order. */
export const MIS_HEADERS = ['Sr No', 'Booking Date', 'Awb No', 'Consignor Name', 'Origin', 'Consignee Name',
  'Location', 'Manifest Location', 'Qty', 'ActualWeight', 'ChargeableWeight', 'InvoiceNo', 'InvoiceValue',
  'TAT', 'Delivery Date', 'EDD', 'POD Status', 'View POD'];

const pad = (n: number) => String(n).padStart(2, '0');

/** `yyyy-MM-dd` as `dd/MM/yyyy`, as in the sample file; '' for none. */
export function misDate(v: string | null | undefined): string {
  const m = v ? /^(\d{4})-(\d{2})-(\d{2})/.exec(v) : null;
  return m ? `${m[3]}/${m[2]}/${m[1]}` : (v ?? '');
}

/** The app page where a row's POD can be seen (sign-in needed), or null when it has none.
 *  POD files sit in private storage, so the link goes to the page, not the file. */
export function podRoute(r: Pick<MisReportRow, 'shipmentId' | 'pod'>): string | null {
  if (r.pod === 'PHOTO') { return `/shipments/${r.shipmentId}`; }
  if (r.pod === 'DOCUMENT') { return `/shipments/${r.shipmentId}/documents`; }
  return null;
}

/** `<Company> - MIS Report - <CUSTOMER or ALL>-<yyyy-MM-dd_HH-mm-ss>.xlsx`, like the sample file. */
export function misFileName(company: string | null | undefined, customer: string | null | undefined, at = new Date()): string {
  const clean = (s: string) => s.replace(/[\\/:*?"<>|]+/g, ' ').replace(/\s+/g, ' ').trim();
  const stamp = `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())}_`
    + `${pad(at.getHours())}-${pad(at.getMinutes())}-${pad(at.getSeconds())}`;
  const head = clean(company ?? '');
  return `${head ? head + ' - ' : ''}MIS Report - ${clean(customer ?? '') || 'ALL'}-${stamp}.xlsx`;
}

const n = (v: number | null | undefined): XlsxCell => (v === null || v === undefined ? '' : Number(v));

/** Writes the MIS file in the sample layout: merged title row, header row, one row per shipment. */
export function exportMisXlsx(rows: MisReportRow[], company: string | null | undefined,
                              customer: string | null | undefined, origin: string): void {
  const links: XlsxLink[] = [];
  const body: XlsxCell[][] = rows.map((r, i) => {
    const pod = podRoute(r);
    if (pod) { links.push({ row: i, col: MIS_HEADERS.length - 1, url: origin + pod }); }
    return [i + 1, misDate(r.bookingDate), r.awbNo ?? '', r.consignorName ?? '', r.origin ?? '', r.consigneeName ?? '',
      r.location ?? '', r.manifestLocation ?? '', n(r.qty), n(r.actualWeight), n(r.chargeableWeight), r.invoiceNo ?? '',
      n(r.invoiceValue), n(r.tat), misDate(r.deliveryDate), misDate(r.edd), shipmentStatusLabel(r.status),
      pod ? 'View POD' : ''];
  });
  const title = `${company ? company + ' - ' : ''}MIS Report`;
  downloadXlsx(misFileName(company, customer), [{
    name: 'Sheet1', title: [title], mergeTitle: true, header: MIS_HEADERS, rows: body, links
  }]);
}
