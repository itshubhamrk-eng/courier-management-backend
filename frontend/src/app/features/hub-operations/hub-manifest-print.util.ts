import { A4_PORTRAIT_SAFE_PRINT_CSS } from '../../shared/utils/a4-print-page';
import { Manifest, Shipment } from '@core/models/shipment.model';

export interface HubManifestPrintInfo {
  companyName: string;
  companyLogo: string | null;
  from: string;
  to: string;
  vehicle: string;
  paymentMode: (s: Shipment) => string;
  destination: (s: Shipment) => string;
}

const esc = (s: string | number | null | undefined): string =>
  String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

/** Printable hub manifest: header, from / to / vehicle / driver, and one row per shipment. */
export function renderHubManifestHtml(m: Manifest, shipments: Shipment[], info: HubManifestPrintInfo): string {
  const created = m.createdAt ? new Date(m.createdAt) : null;
  const pcs = shipments.reduce((sum, s) => sum + (s.numberOfPackages ?? 0), 0);
  const kg = shipments.reduce((sum, s) => sum + (s.chargeableWeight ?? 0), 0);
  const rows = shipments.map((s, i) => `<tr>
      <td class="center">${i + 1}</td>
      <td>${esc(s.shipmentNumber)}</td>
      <td>${esc(s.receiverName)}</td>
      <td>${esc(info.destination(s))}</td>
      <td class="right">${esc(s.numberOfPackages ?? '')}</td>
      <td class="right">${esc(s.chargeableWeight)}</td>
      <td>${esc(info.paymentMode(s))}</td>
    </tr>`).join('');
  const driver = [m.driverName, m.driverMobile].filter(Boolean).join(' · ') || '—';
  return `<!doctype html><html><head><meta charset="utf-8"><title>Manifest ${esc(m.manifestNumber)}</title>
    <style>
      * { box-sizing: border-box; }
      body { margin: 0; padding: 20px; background: #f3f3f3; font-family: Arial, Helvetica, sans-serif; color: #111; font-size: 12px; }
      .toolbar { width: 900px; margin: 0 auto 10px; }
      button { padding: 5px 12px; border: 1px solid #777; background: #eee; cursor: pointer; font-size: 15px; }
      .sheet { width: 900px; margin: auto; background: #fff; border: 1px solid #777; }
      .title { text-align: center; font-size: 18px; font-weight: bold; padding: 4px 0; border-bottom: 1px solid #777; }
      .header { display: grid; grid-template-columns: 1fr 230px; border-bottom: 1px solid #777; }
      .company { text-align: center; padding: 10px; font-size: 16px; font-weight: bold; }
      .company img { max-width: 100%; max-height: 40px; object-fit: contain; }
      .number { border-left: 1px solid #777; padding: 10px; text-align: center; font-size: 15px; font-weight: bold; }
      .meta { display: grid; grid-template-columns: repeat(4, 1fr); border-bottom: 1px solid #777; }
      .meta div { padding: 4px 6px; border-right: 1px solid #777; }
      .meta div:last-child { border-right: 0; }
      .label { font-weight: bold; display: block; }
      table { width: 100%; border-collapse: collapse; }
      th, td { border-right: 1px solid #777; border-bottom: 1px solid #777; padding: 3px 4px; font-size: 11px; }
      th { background: #fafafa; }
      .center { text-align: center; } .right { text-align: right; }
      .total td { font-weight: bold; }
      .sign { display: grid; grid-template-columns: 1fr 1fr; min-height: 60px; }
      .sign div { padding: 6px; border-right: 1px solid #777; font-weight: bold; }
      .sign div:last-child { border-right: 0; }
      @media print { ${A4_PORTRAIT_SAFE_PRINT_CSS} .toolbar { display: none; } .sheet { width: 100%; } }
    </style></head><body>
    <div class="toolbar"><button onclick="window.print()">Print</button></div>
    <div class="sheet">
      <div class="title">MANIFEST</div>
      <div class="header">
        <div class="company">${info.companyLogo ? `<img src="${esc(info.companyLogo)}" alt="${esc(info.companyName)}">` : esc(info.companyName)}</div>
        <div class="number">${esc(m.manifestNumber)}</div>
      </div>
      <div class="meta meta--sum">
        <div><span class="label">SHIPMENTS</span>${shipments.length}</div>
        <div><span class="label">PCS</span>${pcs}</div>
        <div><span class="label">WEIGHT</span>${Math.round(kg * 1000) / 1000} kg</div>
        <div><span class="label">BAGS</span>${esc(m.bagCount ?? 0)}</div>
      </div>
      <div class="meta">
        <div><span class="label">DATE</span>${created ? esc(created.toLocaleString('en-GB')) : '—'}</div>
        <div><span class="label">FROM → TO</span>${esc(m.pickupFromName || info.from)} → ${esc(info.to)}</div>
        <div><span class="label">VEHICLE</span>${esc(info.vehicle)}</div>
        <div><span class="label">DRIVER</span>${esc(driver)}</div>
      </div>
      <table>
        <thead><tr><th class="center">SR</th><th>SHIPMENT NO</th><th>RECEIVER</th><th>DESTINATION</th><th class="right">QTY</th><th class="right">WT</th><th>PAYMODE</th></tr></thead>
        <tbody>${rows}
          <tr class="total"><td></td><td colspan="3">${shipments.length} shipment(s)</td><td class="right">${pcs}</td><td class="right">${Math.round(kg * 1000) / 1000}</td><td></td></tr>
        </tbody>
      </table>
      <div class="sign"><div>Loaded by</div><div>Driver signature</div></div>
    </div></body></html>`;
}
