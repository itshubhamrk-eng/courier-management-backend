import { isTbbLabel } from '@core/utils/tbb.util';
import { ConsignmentPrintData, barcodeSvg } from './consignment-print.util';
import { printFileTitle, usePrintTitle } from './print-title.util';

/** "Shipment Copy" — compact black-and-white LR matching the legacy Ambox consignment
 *  copy (Consignment/Date/From/Destination box, consignor/consignee/QR code row, charges
 *  column, special instructions). Three copies stack on one A4 portrait page separated by
 *  a dashed cut line. Takes an array so the same renderer serves single and bulk print. */

const esc = (s: string | null | undefined): string =>
  (s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c] as string));

const COPIES = ['CUSTOMER COPY', 'POD COPY', 'OFFICE COPY'];

const money = (v: number | null | undefined): string => (v ? v.toFixed(2) : '');
const num = (v: number): string => (v % 1 === 0 ? v.toFixed(2) : v.toFixed(2));

function copy(d: ConsignmentPrintData, label: string): string {
  const actual = d.items.length ? d.items.reduce((s, i) => s + i.weight, 0) : d.chargeableWeight;
  const dims = d.items.length === 1 ? d.items[0] : null;
  const volumetric = d.volumetricWeight ?? 0;

  const mathadi = d.otherCharges + (d.appointmentDeliveryCharge ?? 0) + (d.doorDeliveryCharge ?? 0) + (d.toPayCharge ?? 0)
    + (d.dodCodCharge ?? 0);
  const total = d.charges.netAmount + mathadi;
  const gst = d.charges.gstAmount;
  const subtotal = total - gst;

  const mode = d.paymentModeLabel.toUpperCase();
  const isPaid = mode.includes('PAID') && !mode.includes('TO_PAY');
  const isToPay = mode.includes('TO_PAY') || mode.includes('TO PAY');
  // To Be Billed (TBB) is the credit account — billed to the customer later.
  const isCredit = mode.includes('CREDIT') || mode.includes('TBB');
  const modeText = isToPay ? 'TO PAY' : isPaid ? 'PAID' : isCredit ? 'CREDIT' : '';

  const isTbb = isTbbLabel(d.paymentModeLabel) || !!d.chargesHidden;
  // Only the roll-up is shown on the copy — the individual charge heads are not printed.
  // PAID: the customer already paid, so the POD copy (handed to the receiver) carries no amounts.
  // TO PAY: every copy shows the amounts.
  const hideAmounts = isPaid && !isToPay && label === 'POD COPY';
  const charges: Array<[string, string]> = isTbb ? [
    ['Total Charges', ''], ['GST', ''], ['Net Total', 'Credit Customer']
  ] : [
    ['Total Charges', money(subtotal)],
    ['GST', money(gst)],
    ['Net Total', money(total)]
  ];

  const dest = (d.deliveryBranchLabel || '—') + (d.deliveryPincode ? ` - ${d.deliveryPincode}` : '');
  const from = d.bookingBranchLabel + (d.bookingPincode ? ` - ${d.bookingPincode}` : '');
  return `
  <div class="slot"><div class="lr">
    <div class="top">
      <div class="logo">${d.companyLogo ? `<img src="${esc(d.companyLogo)}" alt="">` : `<b>${esc(d.companyName)}</b>`}</div>
      <div class="addr">${esc(d.companyAddress)}${d.companyContact ? ` &nbsp; Mobile : ${esc(d.companyContact)}` : ''}${d.companyWebsite ? ` &nbsp; ${esc(d.companyWebsite)}` : ''}
        ${d.companyGst ? `<div>GST NO : ${esc(d.companyGst)}</div>` : ''}
        ${d.createdByName ? `<div class="bookedby">BOOKED BY : ${esc(d.createdByName)}</div>` : ''}</div>
      <div class="meta">
        <div class="mr"><span class="mk">CONSIGNMENT</span><span class="mv big">${esc(d.shipmentNumber)}</span><span class="mk">DATE</span><span class="mv big">${esc(d.bookingDate)}</span></div>
        <div class="mr"><span class="mk">FROM</span><span class="mv big">${esc(from)}</span><span class="mk">DESTINATION</span><span class="mv big">${esc(dest)}</span></div>
      </div>
    </div>
    <div class="party">
      <div class="p1"><div class="h">CONSIGNOR</div><div class="b">${esc(d.senderName)}<div class="pd">${esc(d.senderAddress)}${d.senderContact ? `<br>Mob : ${esc(d.senderContact)}` : ''}</div></div></div>
      <div class="p2"><div class="h">CONSIGNEE</div><div class="b">${esc(d.receiverName)}<div class="pd">${esc(d.receiverAddress)}${d.receiverContact ? `<br>Mob : ${esc(d.receiverContact)}` : ''}</div></div></div>
      <div class="p3"><div class="h">BARCODE</div><div class="bc">${barcodeSvg(d.shipmentNumber)}</div><div class="bt">${esc(d.shipmentNumber)}</div></div>
    </div>
    <div class="grid">
      <div class="g-left">
        <div class="wt">
          <div><div class="h">No. of Piece</div><div class="c">${d.numberOfPackages}</div></div>
          <div><div class="h">Actual Weight</div><div class="c">${num(actual)}</div></div>
          <div><div class="h">Chargeable Weight</div><div class="c">${num(d.chargeableWeight)}</div></div>
        </div>
        <div class="wt2">
          <div><div class="h">Invoice Value</div><div class="c s">${(d.invoiceValue ?? 0).toFixed(2)}</div></div>
          <div><div class="h">Invoice No</div><div class="c s">0</div></div>
          <div><div class="h">Vehicle No</div><div class="c s"></div></div>
        </div>
        <div class="risk"><b>AT OWNER'S RISK / CARRIER'S RISK</b> If Insured details of Insurance Policy<br>
          Policy No : &nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp; Date: &nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp; Insurance Company :<br>
          Insurance Value : ${(d.declaredValue ?? 0).toFixed(2)}<br>
          Invoice &#9744; Y &#9744; N &nbsp; Packing List &#9744; Y &#9744; N &nbsp; Permit / Form &#9744; Y &#9744; N</div>
        <div class="terms">I/We hereby agree to the terms &amp; conditions setout on the reverse of this customer's copy &amp; declare that contents on this way bill are true and correct. The To-pay Freight has may/our consent and will be paid by the Consignee along with Service Charges as applicable at the time of Delivery.</div>
        <div class="sg">Name : <span class="ln w1"></span></div>
        <div class="sg">Signature : <span class="ln w2"></span></div>
        <div class="sg">Received By ${esc(d.companyName)}.</div>
        <div class="sg">Name: <span class="ln w3"></span></div>
        <div class="sg sp"><span>Date</span><span>Time</span><span>Booking Incharge${d.createdByName ? ` : ${esc(d.createdByName)}` : ''}</span></div>
      </div>
      <div class="g-mid">
        <div class="h two">VOLUMETRIC CHARGE WEIGHT</div>
        <div class="lbh"><span>Length</span><span>Breadth</span><span>Height</span></div>
        <div class="lbh v"><span>${dims?.lengthCm ?? ''}</span><span>${dims?.widthCm ?? ''}</span><span>${dims?.heightCm ?? ''}</span></div>
        <div class="av"><div class="h">ACTUAL WEIGHT</div><div class="h">VOLUMETRIC</div></div>
        <div class="av v"><div>${num(actual)}</div><div>${num(volumetric)}</div></div>
        <div class="av"><div class="h">D.O.D</div><div class="h">C.O.D</div></div>
        <div class="av e"><div></div><div></div></div>
        <div class="mop"><b>MODE OF PAYMENT</b></div>
        <div class="chk">${esc(modeText)}</div>
        <div class="tp"><b>TO PAY</b><br>Amount : ${isToPay ? total.toFixed(2) : '<span class="ln w4"></span>'}</div>
      </div>
      <div class="g-chg">
        <div class="h one">CHARGES</div>
        ${charges.map(([n]) => `<div class="cr"><span>${n}</span></div>`).join('')}
      </div>
      <div class="g-amt">
        <div class="h one">AMOUNT Rs.</div>
        ${charges.map(([, v]) => `<div class="ar">${hideAmounts ? '' : v}</div>`).join('')}
      </div>
      <div class="g-si">
        <div class="h one">SPECIAL INSTRUCTIONS</div>
        <div class="si">${esc(d.remarks)}</div>
        <div class="rcv">Received above shipment in order and good condition.<br><br>Date :<br>Time :<br>Receiver's Name, Sign &amp; Stamp</div>
        <div class="off">FOR OFFICE USE ONLY<br><br>Received By : <span class="ln w5"></span><br>Date : <span class="ln w5"></span><span class="tag">${label}</span></div>
      </div>
    </div>
  </div></div>`;
}

export function renderShipmentCopiesHtml(list: ConsignmentPrintData[]): string {
  const body = list.flatMap((d) => COPIES.map((l) => copy(d, l)));
  // 3 slots per A4 page; the dashed line is each slot's bottom border.
  return `<!doctype html><html><head><meta charset="utf-8"><title>${esc(printFileTitle(list.map((d) => d.shipmentNumber)))}</title>
<style>
  *{box-sizing:border-box}
  html,body{margin:0}
  body{font-family:Arial,Helvetica,sans-serif;color:#000;font-size:7.4px;-webkit-print-color-adjust:exact;print-color-adjust:exact}
  @page{size:A4 portrait;margin:6mm}
  .slot{height:94mm;padding:.5mm 0;border-bottom:1px dashed #000;page-break-inside:avoid;overflow:hidden}
  .slot:nth-child(3n){page-break-after:always;border-bottom:none}
  .slot:last-child{page-break-after:auto}
  .lr{width:198mm;margin:0 auto;border:1px solid #000;height:100%;display:flex;flex-direction:column}
  .top{display:flex;height:22mm;border-bottom:2px solid #000}
  .logo{width:24%;border-right:1px solid #000;display:flex;align-items:center;justify-content:center;padding:.5mm}
  .logo img{width:100%;height:100%;object-fit:contain}
  .addr{width:30%;padding:1mm 1.5mm;font-size:7.6px;line-height:1.3;border-right:2px solid #000}
  .addr .bookedby{margin-top:.6mm;font-size:8.4px;font-weight:bold}
  .meta{flex:1;display:flex;flex-direction:column}
  .mr{display:flex;flex:1;border-bottom:1px solid #000;align-items:stretch}
  .mr:last-child{border-bottom:none}
  .mk{width:21%;font-weight:700;font-size:7.6px;padding:1mm;border-right:1px solid #000;display:flex;align-items:center}
  .mv{flex:1;padding:0 1.5mm;display:flex;align-items:center;border-right:1px solid #000;font-weight:700}
  .mv:last-child{border-right:none}
  .big{font-size:11px}
  .h{background:#e6e6e6;font-weight:700;text-align:center;padding:.8mm;border-bottom:1px solid #000;font-size:7.6px}
  .h.one{height:6mm;display:flex;align-items:center;justify-content:center}
  .h.two{height:6mm;display:flex;align-items:center;justify-content:center}
  .party{display:flex;height:15mm;border-bottom:2px solid #000}
  .party>div{border-right:1px solid #000;display:flex;flex-direction:column}
  .party>div:last-child{border-right:none}
  .p1{width:31%}.p2{width:38%}.p3{flex:1}
  .party .h{text-align:left;padding-left:2mm}
  .party .b{flex:1;font-weight:700;font-size:12px;padding:1mm 2mm}
  .party .b{overflow:hidden;font-size:9.5px;padding:.6mm 2mm;line-height:1.15}
  .pd{font-weight:400;font-size:7px;line-height:1.15;margin-top:.3mm}
  .bc{flex:1;display:flex;align-items:center;justify-content:center;overflow:hidden}
  .bc{padding:.5mm}.bc svg{width:100%;height:auto;max-height:11mm}.bt{text-align:center;font-size:6.5pt;line-height:1}
  .grid{display:flex;flex:1;min-height:0}
  .g-left{width:36.4%;border-right:1px solid #000;display:flex;flex-direction:column}
  .wt,.wt2{display:flex}
  .wt>div,.wt2>div{flex:1;border-right:1px solid #000}
  .wt>div:last-child,.wt2>div:last-child{border-right:none}
  .c{text-align:center;font-weight:700;font-size:12px;padding:1mm;border-bottom:1px solid #000}
  .c.s{font-weight:400;font-size:8px;padding:.6mm}
  .risk{padding:.6mm 1mm;line-height:1.2;border-bottom:1px solid #000;font-size:7.4px}
  .terms{padding:.6mm 1mm;line-height:1.15;font-size:7.4px}
  .sg{padding:.4mm 1mm;font-size:7.4px}
  .sg.sp{display:flex;justify-content:space-between;padding-right:4mm}
  .ln{display:inline-block;border-bottom:1px solid #000;height:7px;vertical-align:bottom}
  .w1{width:62%}.w2{width:24%}.w3{width:52%}.w4{width:20mm}.w5{width:22mm}
  .g-mid{width:15.5%;border-right:1px solid #000;display:flex;flex-direction:column}
  .lbh{display:flex;border-bottom:1px solid #000}
  .lbh span{flex:1;text-align:center;border-right:1px solid #000;font-weight:700;font-size:7px}
  .lbh span:last-child{border-right:none}
  .lbh.v{height:5mm}.lbh.v span{font-weight:400}
  .av{display:flex;border-bottom:1px solid #000}
  .av>div{flex:1;text-align:center;border-right:1px solid #000;padding:.6mm}
  .av>div:last-child{border-right:none}
  .av .h{border-bottom:none;background:none;font-size:7px}
  .av.v>div{font-weight:700;font-size:12px;padding:1.5mm}
  .av.e>div{height:6mm}
  .mop{padding:1mm;border-bottom:1px solid #000;font-size:8px;margin-top:2mm}
  .chk{padding:1.2mm 1.5mm;font-size:13px;font-weight:700;text-align:center;border-bottom:1px solid #000}
  .tp{padding:1mm;font-size:8px}
  .g-chg{width:9.5%;border-right:1px solid #000;display:flex;flex-direction:column}
  .g-amt{width:7.7%;border-right:1px solid #000;display:flex;flex-direction:column}
  .cr,.ar{flex:none;height:8mm;border-bottom:1px solid #000;display:flex;align-items:center;font-size:9px;font-weight:700}
  .cr{justify-content:center;text-align:center}
  .ar{justify-content:flex-end;padding:0 1.5mm}
  .g-chg .cr:last-child,.g-amt .ar:last-child{height:9mm;font-size:10.5px}
  .g-si{flex:1;display:flex;flex-direction:column}
  .si{height:15mm;padding:1.5mm;font-size:8px}
  .rcv{padding:1mm 1.5mm;font-weight:700;font-size:7.6px;border-top:1px solid #fff}
  .off{margin-top:auto;border-top:1px solid #000;padding:1mm 1.5mm;font-weight:700;font-size:7.6px;position:relative}
  .tag{position:absolute;right:1.5mm;bottom:1mm;font-size:7px}
  @media screen{ body{background:#eee;padding:10px} .slot{background:#fff} }
</style></head><body>${body.join('')}
<script>window.onload = () => setTimeout(() => window.print(), 50);</script>
</body></html>`;
}

/** Prints one or many shipments, three copies each, via a hidden iframe (popup-blocker
 *  safe, same mechanism as `printAmboxCopies`). */
export function printShipmentCopies(list: ConsignmentPrintData[]): void {
  if (!list.length) return;
  const iframe = document.createElement('iframe');
  iframe.style.cssText = 'position:fixed;right:0;bottom:0;width:0;height:0;border:0';
  document.body.appendChild(iframe);
  const restoreTitle = usePrintTitle(printFileTitle(list.map((d) => d.shipmentNumber)));
  const cleanup = () => { restoreTitle(); iframe.parentNode?.removeChild(iframe); };
  iframe.contentWindow?.addEventListener('afterprint', cleanup);
  setTimeout(cleanup, 30_000);
  const doc = iframe.contentWindow?.document;
  if (!doc) { cleanup(); return; }
  doc.open();
  doc.write(renderShipmentCopiesHtml(list));
  doc.close();
}
