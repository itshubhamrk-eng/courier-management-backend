import { barcodeSvg } from './consignment-print.util';
import { printFileTitle, usePrintTitle } from './print-title.util';

/** Everything one package label needs. Built once per shipment; the same data renders
 *  `numberOfPackages` labels — there is never more than one shipment/AWB behind them. */
export interface ShipmentLabelData {
  companyName: string;
  companyLogo: string | null;
  trackingNumber: string;
  shipmentNumber: string;
  bookingDate: string;
  bookingBranchLabel: string;
  /** Destination city/branch label. */
  destinationLabel: string;
  /** Destination district (server `toDistrict`); printed between city and pincode. */
  destinationDistrict?: string | null;
  destinationPincode: string | null;
  senderName: string;
  receiverName: string;
  receiverContact: string;
  receiverAddress: string;
  weight: number;
  paymentModeLabel: string;
  serviceTypeLabel: string;
  /** Free-form routing line, e.g. "Pune → Hub Nagpur → Raipur". Null when unknown. */
  routing: string | null;
  numberOfPackages: number;
}

const esc = (s: string): string =>
  s.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c] as string));

const part = (s: string | null | undefined): string => (s ?? '').trim().toUpperCase();

/** The label's destination line, owner request 2027-01-01: `CITY - DISTRICT - PINCODE`, upper
 *  case, blank parts skipped, and the district left out when it is the same name as the city. */
export function labelDestination(city: string | null | undefined, district: string | null | undefined,
                                 pincode: string | null | undefined): string {
  const c = part(city), d = part(district), p = part(pincode);
  return [c, d === c ? '' : d, p].filter(Boolean).join(' - ');
}

/** Destination line as label HTML: the pincode stays in its own bold span so it reads at a glance. */
function destHtml(d: ShipmentLabelData): string {
  const place = labelDestination(d.destinationLabel, d.destinationDistrict, null);
  const pin = part(d.destinationPincode);
  if (!place && !pin) return '—';
  return `${esc(place)}${place && pin ? ' - ' : ''}${pin ? `<span class="dest-pin">${esc(pin)}</span>` : ''}`;
}

/** Package-level identifier, e.g. `PUN-000103-002` — what the barcode on each label encodes: the
 *  shipment no. (the AWB on labels printed before 2027), then which package it is. */
export function packageId(number: string, index: number): string {
  return `${number}-${String(index).padStart(3, '0')}`;
}

/** Parses a scanned package id back into shipment no. (or AWB) + package number; null when it has no package part. */
export function parsePackageId(scanned: string): { number: string; packageNo: number } | null {
  const m = /^(.+)-(\d{3})$/.exec(scanned.trim());
  return m ? { number: m[1], packageNo: parseInt(m[2], 10) } : null;
}

/** The identifiers a scanned value could mean, lower-cased: itself, plus the number before
 *  the package part when it is a package id. */
export function scanCandidates(raw: string): string[] {
  const r = raw.trim().toLowerCase();
  const p = parsePackageId(r);
  return p ? [r, p.number] : [r];
}

/** True when a scanned/typed value (AWB, shipment no., or a label's package id) names this shipment. */
export function matchesScan(s: { trackingNumber: string; shipmentNumber: string }, raw: string): boolean {
  const c = scanCandidates(raw);
  return c.includes(s.trackingNumber.toLowerCase()) || c.includes(s.shipmentNumber.toLowerCase());
}

/** The shipment a scanned/typed value names. One whose whole number it is wins over one whose
 *  package label it could be (`PUN-26-103` is a shipment no. and looks like package 103 of `PUN-26`). */
export function findByScan<T extends { trackingNumber: string; shipmentNumber: string }>(list: readonly T[], raw: string): T | undefined {
  const r = raw.trim().toLowerCase();
  return list.find((s) => s.trackingNumber.toLowerCase() === r || s.shipmentNumber.toLowerCase() === r)
    ?? list.find((s) => matchesScan(s, raw));
}

/** Booking date as printed on a label: `2026-10-02` (or an ISO date-time) becomes `02-10-2026`. */
export function labelDate(iso: string | null | undefined): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso ?? '');
  return m ? `${m[3]}-${m[2]}-${m[1]}` : (iso ?? '—');
}

/** The label shows the shipment no. as its headline and in its barcode
 *  (`<shipment no.>-NNN`), and never prints the AWB. */
function label(d: ShipmentLabelData, n: number): string {
  const pkgId = packageId(d.shipmentNumber || d.trackingNumber, n);
  const weight = d.weight % 1 === 0 ? d.weight.toFixed(0) : d.weight.toFixed(3);
  return `
  <section class="label">
    <div class="row top">
      <div class="brand">${d.companyLogo
        ? `<img src="${esc(d.companyLogo)}" alt="${esc(d.companyName)}">`
        : `<span>${esc(d.companyName)}</span>`}</div>
      <div class="svc">${esc(d.serviceTypeLabel)}</div>
    </div>
    <div class="awb">
      <div class="k">SHIPMENT NO.</div>
      <div class="awb-no">${esc(d.shipmentNumber)}</div>
      <div class="shp-no">Booking Date <b>${esc(labelDate(d.bookingDate))}</b></div>
    </div>
    <div class="codes">
      <div class="bar">${barcodeSvg(pkgId)}</div>
    </div>
    <div class="dest">
      <div class="dest-main">
        <div class="k">DESTINATION</div>
        <div class="dest-city">${destHtml(d)}</div>
      </div>
      <div class="pkg"><div class="k">PKG</div><div class="pkg-no">${n}/${d.numberOfPackages}</div></div>
    </div>
    <table>
      <tr><td class="k">To</td><td colspan="3"><b>${esc(d.receiverName)}</b> &nbsp; ${esc(d.receiverContact)}</td></tr>
      <tr><td class="k">Address</td><td colspan="3" class="addr">${esc(d.receiverAddress)}</td></tr>
      <tr><td class="k">Origin</td><td colspan="3">${esc(d.bookingBranchLabel)}</td></tr>
      <tr><td class="k">Weight</td><td>${esc(weight)} kg</td><td class="k">Payment</td><td><b>${esc(d.paymentModeLabel)}</b></td></tr>
      ${d.routing ? `<tr><td class="k">Route</td><td colspan="3">${esc(d.routing)}</td></tr>` : ''}
    </table>
  </section>`;
}

/** Compact label for 2x3in rolls: only what a sorter needs at a glance. The barcode still
 *  encodes the package id, so hub scanning resolves the shipment exactly as on the big label. */
function mobileLabel(d: ShipmentLabelData, n: number): string {
  const pkgId = packageId(d.shipmentNumber || d.trackingNumber, n);
  return `
  <section class="label m">
    <div class="m-top"><span class="m-brand">${esc(d.companyName)}</span><span class="m-pkg">${n}/${d.numberOfPackages}</span></div>
    <div class="m-awb">${esc(d.shipmentNumber)}</div>
    <div class="m-shp">Booked ${esc(labelDate(d.bookingDate))}</div>
    <div class="m-bar">${barcodeSvg(pkgId)}</div>
    <div class="m-dest">${destHtml(d)}</div>
    <div class="m-to"><b>${esc(d.receiverName)}</b> ${esc(d.receiverContact)}</div>
    <div class="m-addr">${esc(d.receiverAddress)}</div>
    <div class="m-pay">${esc(d.paymentModeLabel)}</div>
  </section>`;
}

/** 2x3in portrait page. Overrides the base `.label` box (100x150mm) with the page size. */
const MOBILE_CSS = `
  @page{size:50.8mm 76.2mm;margin:0}
  .label.m{width:50.8mm;height:76.2mm;border:0;padding:1.5mm;gap:.8mm;margin:0}
  .m-top{display:flex;justify-content:space-between;align-items:center;border-bottom:1.5px solid #000;padding-bottom:.5mm}
  .m-brand{font-size:7pt;font-weight:800;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;max-width:34mm}
  .m-pkg{font-size:10pt;font-weight:900;border:1.5px solid #000;padding:0 1.5mm}
  .m-awb{font-size:12pt;font-weight:900;letter-spacing:.3px;text-align:center;line-height:1.1;overflow-wrap:anywhere}
  .m-shp{font-size:7.5pt;font-weight:800;text-align:center;line-height:1.1;overflow-wrap:anywhere}
  .m-bar{text-align:center}
  .m-bar svg{width:100%;height:12mm}
  .m-dest{font-size:9pt;font-weight:900;text-transform:uppercase;line-height:1.1;border-top:1.5px solid #000;border-bottom:1.5px solid #000;padding:.8mm 0;overflow-wrap:anywhere}
  .m-to{font-size:7.5pt;line-height:1.15}
  .m-addr{font-size:6.5pt;line-height:1.15;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
  .m-pay{font-size:7.5pt;font-weight:800;margin-top:auto}
  @media screen{body{background:#e9e9e9;padding:8px}.label.m{background:#fff;margin:0 auto 10px;border:1px solid #888}}
`;

/** 4x6in (100x150mm) thermal/laser label CSS — black on white, no graphics. Shared by the
 *  on-screen preview and the print document so what you preview is what prints. */
const LABEL_CSS = `
  *{box-sizing:border-box}
  html,body{margin:0;padding:0;font-family:Arial,Helvetica,sans-serif;color:#000;background:#fff}
  .label{width:100mm;height:150mm;border:2px solid #000;padding:2mm;display:flex;flex-direction:column;gap:1.5mm;overflow:hidden;page-break-after:always;break-after:page;margin:0 auto}
  .label:last-child{page-break-after:auto;break-after:auto}
  .k{font-size:7pt;font-weight:700;letter-spacing:.5px}
  .row.top{display:flex;justify-content:space-between;align-items:center;border-bottom:2px solid #000;padding-bottom:1mm}
  .brand{font-size:14pt;font-weight:800;display:flex;align-items:center;min-width:0}
  .brand img{display:block;height:16mm;max-width:70mm;width:auto;object-fit:contain}
  .svc{font-size:9pt;font-weight:700;border:1.5px solid #000;padding:0 2mm}
  .awb{border-bottom:2px solid #000;padding-bottom:1mm}
  .awb-no{font-size:22pt;font-weight:900;letter-spacing:1px;line-height:1.1}
  .shp-no{font-size:10pt;line-height:1.2}
  .codes{display:flex;align-items:center;justify-content:space-between;gap:2mm;border-bottom:2px solid #000;padding-bottom:1.5mm}
  .bar{flex:1;text-align:center}
  .bar svg{width:100%;height:20mm}
  .dest{display:flex;justify-content:space-between;align-items:stretch;border-bottom:2px solid #000;padding-bottom:1.5mm}
  .dest-main{flex:1;min-width:0}
  .dest-city{font-size:16pt;font-weight:900;line-height:1.1;text-transform:uppercase;overflow-wrap:anywhere}
  .dest-pin{font-weight:900;letter-spacing:1px;white-space:nowrap}
  .pkg{border:3px solid #000;padding:1mm 3mm;text-align:center;display:flex;flex-direction:column;justify-content:center}
  .pkg-no{font-size:26pt;font-weight:900;line-height:1}
  table{width:100%;border-collapse:collapse}
  td{border:1px solid #000;padding:.8mm 1.5mm;font-size:8.5pt;vertical-align:top}
  td.k{width:14mm;background:#fff;font-size:7pt}
  td.addr{font-size:8pt}
`;

/** `thermal` = one 100x150mm label per page; `a4` = 8 labels (2 x 4) per A4 sheet;
 *  `mobile` = one compact 2x3in (50.8x76.2mm) label per page, for small phone-connected printers. */
export type LabelSize = 'a4' | 'thermal' | 'mobile';

/** A4 sheet: 6 mm page margin leaves 198x285mm, i.e. a 2 x 4 grid of 99x71.25mm cells. Same label
 *  markup as thermal, scaled down to fit; the destination line wraps if it must.
 *  The dashed border is the cut line. */
const A4_CSS = `
  @page{size:A4 portrait;margin:6mm}
  .sheet{display:grid;grid-template-columns:99mm 99mm;grid-template-rows:repeat(4,71.25mm);width:198mm;height:285mm;page-break-after:always;break-after:page}
  .sheet:last-child{page-break-after:auto;break-after:auto}
  .sheet .label{width:99mm;height:71.25mm;margin:0;border:1.5px dashed #000;padding:1.2mm 1.5mm;gap:.6mm;page-break-after:auto;break-after:auto}
  .label .row.top{padding-bottom:.5mm;border-bottom-width:1.5px}
  .label .brand{font-size:13pt}.label .brand img{height:14mm;max-width:70mm}
  .label .svc{font-size:7.5pt}
  .label .awb{display:flex;align-items:baseline;gap:2mm;flex-wrap:wrap;padding-bottom:.5mm;border-bottom-width:1.5px}
  .label .awb .k{display:none}
  .label .awb-no{font-size:14pt}.label .shp-no{font-size:8pt}
  .label .codes{padding-bottom:.5mm;border-bottom-width:1.5px}
  .label .bar svg{height:12mm}
  .label .dest{padding-bottom:.5mm;border-bottom-width:1.5px}
  .label .dest .k{display:none}
  .label .dest-main{display:flex;align-items:baseline;gap:2mm;flex-wrap:wrap}
  .label .dest-city{font-size:11pt}
  .label .pkg{padding:0 2mm;border-width:2px}.label .pkg .k{font-size:6pt}.label .pkg-no{font-size:14pt}
  .label td{font-size:7.5pt;padding:.35mm 1mm}.label td.k{font-size:6pt;width:12mm}
  .label td.addr{font-size:7.2pt;line-height:1.15}
  @media screen{body{background:#e9e9e9;padding:8px}.sheet{background:#fff;margin:0 auto 10px;box-shadow:0 0 4px #888}}
`;

const THERMAL_PAGE_CSS = `
  @media screen{body{background:#e9e9e9;padding:8px}.label{background:#fff;margin:0 auto 10px}}
  @page{size:100mm 150mm;margin:0}
`;

/** Full document for the given 1-based package numbers (all of them when omitted). Pure
 *  string so it can be previewed in an iframe or printed without touching the app DOM. */
export function renderLabelsHtml(d: ShipmentLabelData, packages?: number[], autoPrint = false, size: LabelSize = 'a4'): string {
  const nums = packages?.length ? packages : Array.from({ length: Math.max(1, d.numberOfPackages) }, (_, i) => i + 1);
  const labels = nums.map((n) => (size === 'mobile' ? mobileLabel(d, n) : label(d, n)));
  let body = labels.join('');
  if (size === 'a4') {
    body = '';
    for (let i = 0; i < labels.length; i += 8) body += `<div class="sheet">${labels.slice(i, i + 8).join('')}</div>`;
  }
  return `<!doctype html><html><head><meta charset="utf-8"><title>${esc(d.shipmentNumber)} labels</title>
<style>
${LABEL_CSS}
${size === 'a4' ? A4_CSS : size === 'mobile' ? MOBILE_CSS : THERMAL_PAGE_CSS}
</style></head><body>
  ${body}
  ${autoPrint ? '<script>window.onload = () => setTimeout(() => window.print(), 50);</script>' : ''}
</body></html>`;
}

/** Prints via a hidden iframe (same approach as `printConsignmentCopies`) so no app UI,
 *  sidebar or browser chrome is in the print job; `@page margin:0` drops headers/footers. */
export function printLabels(d: ShipmentLabelData, packages?: number[], size: LabelSize = 'a4'): void {
  const iframe = document.createElement('iframe');
  iframe.style.cssText = 'position:fixed;right:0;bottom:0;width:0;height:0;border:0';
  document.body.appendChild(iframe);
  const restoreTitle = usePrintTitle(printFileTitle([d.shipmentNumber]));
  const cleanup = () => { restoreTitle(); if (iframe.parentNode) iframe.parentNode.removeChild(iframe); };
  iframe.contentWindow?.addEventListener('afterprint', cleanup);
  setTimeout(cleanup, 15_000);
  const doc = iframe.contentWindow?.document;
  if (!doc) { cleanup(); return; }
  doc.open();
  doc.write(renderLabelsHtml(d, packages, true, size));
  doc.close();
}
