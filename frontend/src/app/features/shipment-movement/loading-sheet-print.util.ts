import { A4_PORTRAIT_SAFE_PRINT_CSS } from '../../shared/utils/a4-print-page';
import { Manifest, Shipment } from '@core/models/shipment.model';

export interface LoadingSheetPrintOptions {
  /** Payment modes printed under TO PAY FREIGHT: `collectAtDelivery` and not `cashOnDelivery`. */
  topayModeIds: Set<string>;
  companyName: string | null;
  companyLogo: string | null;
  fromLabel: string | null;
  toLabel: string | null;
}

function esc(s: string | null | undefined): string {
  return (s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

/** Manifest Creation's print sheet (titled LOADING SHEET) — shared by Manifest Creation and the
 *  shipment page's Print Manifest, so both print the same document.
 *  Same branded challan layout as `TripHireChallan.renderThcHtml`, retitled and with the
 *  VEHICLE NO / DRIVER NAME meta cells swapped for FROM / TO BRANCH. */
export function renderLoadingSheetHtml(m: Manifest, shipments: Shipment[], o: LoadingSheetPrintOptions): string {
  const topayIds = o.topayModeIds;
  const topayFreight = (s: Shipment): number | null => topayIds.has(s.paymentModeId) ? (s.netAmount ?? 0) : null;
  const totalWeight = shipments.reduce((sum, s) => sum + (s.chargeableWeight ?? 0), 0);
  const totalFreight = shipments.reduce((sum, s) => sum + (topayFreight(s) ?? 0), 0);
  const bookingDate = (s: Shipment) => s.bookingDate ? esc(new Date(s.bookingDate).toLocaleDateString('en-GB')) : '—';
  const rows = shipments.map((s, i) => `<tr>
    <td class="center">${i + 1}</td>
    <td>${esc(s.shipmentNumber)}</td>
    <td>${esc(s.senderName)}</td>
    <td>${esc(s.receiverName)}</td>
    <td>${esc(s.fromCity) || '—'}</td>
    <td>${esc(s.toCity) || '—'}</td>
    <td class="center">${bookingDate(s)}</td>
    <td class="right">${s.chargeableWeight}</td>
    <td class="right">${topayFreight(s) ?? ''}</td>
  </tr>`).join('');
  const created = m.createdAt ? new Date(m.createdAt) : null;
  const companyName = esc(o.companyName ?? 'Manifest Creation');
  const companyLogo = o.companyLogo;
  const fromLabel = esc(o.fromLabel ?? '—');
  const toLabel = m.deliveryMode === 'DIRECT_COMPANY_DELIVERY'
    ? 'Direct Company Delivery'
    : esc(o.toLabel ?? '—');

  return `<!doctype html><html><head><meta charset="utf-8"><title>Manifest Creation ${esc(m.manifestNumber)}</title>
    <style>
      * { box-sizing: border-box; }
      body { margin: 0; padding: 20px; background: #f3f3f3; font-family: Arial, Helvetica, sans-serif; color: #111; font-size: 12px; }
      .toolbar { width: 900px; margin: 0 auto 10px; }
      button { padding: 5px 12px; margin-right: 5px; border: 1px solid #777; background: #eee; cursor: pointer; font-size: 15px; }
      .challan { width: 900px; margin: auto; background: #fff; border: 1px solid #777; }
      .title { text-align: center; font-size: 18px; font-weight: bold; padding: 4px 0; border-bottom: 1px solid #777; }
      .header { display: grid; grid-template-columns: 1fr 230px; border-bottom: 1px solid #777; }
      .company-info { text-align: center; padding: 10px; line-height: 15px; }
      .company-info .big { font-size: 16px; font-weight: bold; }
      .company-info .mark { max-width: 100%; max-height: 40px; object-fit: contain; }
      .challan-box { border-left: 1px solid #777; padding: 10px; text-align: center; }
      .challan-number { font-size: 15px; font-weight: bold; }
      .meta { display: grid; grid-template-columns: repeat(4, 1fr); border-bottom: 1px solid #777; }
      .meta div { padding: 4px 6px; border-right: 1px solid #777; }
      .meta div:last-child { border-right: 0; }
      .label { font-weight: bold; display: block; }
      table { width: 100%; border-collapse: collapse; table-layout: fixed; }
      th, td { border-right: 1px solid #777; border-bottom: 1px solid #777; padding: 3px 4px; vertical-align: middle; height: 19px; word-wrap: break-word; }
      th { font-weight: bold; text-align: center; background: #fafafa; font-size: 11px; }
      td { font-size: 11px; }
      td.center, th.center { text-align: center; }
      td.right, th.right { text-align: right; }
      .c-sr { width: 30px; }
      .c-date { width: 75px; }
      .c-weight, .c-freight { width: 75px; }
      .total-row td { font-weight: bold; height: 22px; }
      .footer { display: grid; grid-template-columns: 1fr 150px; min-height: 38px; }
      .footer-left { padding: 5px; border-right: 1px solid #777; }
      .footer-right { text-align: center; padding: 5px; font-weight: bold; }
      .signature { height: 22px; margin-top: 2px; }
      @media print {
        ${A4_PORTRAIT_SAFE_PRINT_CSS}
        .toolbar { display: none; }
        .challan { width: 100%; border: 1px solid #000; }
      }
      @media screen and (max-width: 950px) { .challan, .toolbar { width: 100%; overflow-x: auto; } }
    </style></head><body>

    <div class="toolbar">
      <button onclick="window.print()">Print</button>
      <button onclick="window.print()">Download PDF</button>
    </div>

    <div class="challan">
      <div class="title">LOADING SHEET</div>

      <div class="header">
        <div class="company-info">${companyLogo ? `<img class="mark" src="${esc(companyLogo)}" alt="${companyName}">` : `<span class="big">${companyName}</span>`}</div>
        <div class="challan-box">
          <div class="challan-number">${esc(m.manifestNumber)}</div>
        </div>
      </div>

      <div class="meta">
        <div><span class="label">DATE</span>${created ? esc(created.toLocaleDateString('en-GB')) : '—'}</div>
        <div><span class="label">TIME</span>${created ? esc(created.toLocaleTimeString()) : '—'}</div>
        <div><span class="label">FROM BRANCH</span>${fromLabel}</div>
        <div><span class="label">TO BRANCH</span>${toLabel}</div>
      </div>

      <table>
        <thead><tr>
          <th class="c-sr">SR<br>NO.</th>
          <th>SHIPMENT NO</th>
          <th>CONSIGNOR NAME</th>
          <th>CONSIGNEE NAME</th>
          <th>FROM CITY</th>
          <th>TO CITY</th>
          <th class="c-date">BOOKING<br>DATE</th>
          <th class="c-weight">WEIGHT</th>
          <th class="c-freight">TO PAY<br>FREIGHT</th>
        </tr></thead>
        <tbody>${rows || '<tr><td colspan="9" class="center">No shipments</td></tr>'}</tbody>
        <tfoot><tr class="total-row">
          <td colspan="7" class="right">Total</td>
          <td class="right">${totalWeight}</td>
          <td class="right">${totalFreight}</td>
        </tr></tfoot>
      </table>

      <div class="footer">
        <div class="footer-left"><strong>${companyName}</strong></div>
        <div class="footer-right">SIGNATURE<div class="signature"></div></div>
      </div>
    </div>
  </body></html>`;
}
