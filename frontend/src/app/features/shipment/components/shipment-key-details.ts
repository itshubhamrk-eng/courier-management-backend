import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { ShipmentResponse } from '@core/models/shipment.model';

/** What staff ask first when a shipment is tracked, in one look: which branch booked it,
 *  who sent it and from where, who receives it, how many packages and how heavy. */
@Component({
  selector: 'app-shipment-key-details',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe],
  template: `
    @let s = shipment();
    <section class="kd" aria-label="Key details">
      <div class="kd__cell kd__cell--branch">
        <span class="kd__label">Booking Branch</span>
        <strong class="kd__main">{{ bookingBranch() || '—' }}</strong>
        <span class="kd__sub">{{ s.fromCity }}@if (s.fromCity && s.pickupPincode) { · }{{ s.pickupPincode }}</span>
      </div>
      <div class="kd__cell">
        <span class="kd__label">Sender</span>
        <strong class="kd__main">{{ s.senderName || '—' }}</strong>
        @if (s.senderContact) { <a class="kd__tel" [href]="'tel:' + s.senderContact">{{ s.senderContact }}</a> }
        <span class="kd__label kd__label--in">Booking Address</span>
        <span class="kd__sub">{{ s.senderAddress || '—' }}</span>
      </div>
      <div class="kd__cell">
        <span class="kd__label">Receiver</span>
        <strong class="kd__main">{{ s.receiverName || '—' }}</strong>
        @if (s.receiverContact) { <a class="kd__tel" [href]="'tel:' + s.receiverContact">{{ s.receiverContact }}</a> }
        <span class="kd__label kd__label--in">Delivery Address</span>
        <span class="kd__sub">{{ s.receiverAddress || '—' }}</span>
      </div>
      <div class="kd__cell kd__cell--load">
        <div>
          <span class="kd__label">Qty</span>
          <strong class="kd__num">{{ s.numberOfPackages }}</strong>
        </div>
        <div>
          <span class="kd__label">Weight</span>
          <strong class="kd__num">{{ s.actualWeight | number: '1.0-3' }} kg</strong>
          @if (s.chargeableWeight !== s.actualWeight) {
            <span class="kd__sub kd__sub--line">Chargeable {{ s.chargeableWeight | number: '1.0-3' }} kg</span>
          }
        </div>
      </div>
    </section>
  `,
  styles: [`
    .kd { display:grid; grid-template-columns:minmax(0,1fr) minmax(0,1.35fr) minmax(0,1.35fr) minmax(172px,.6fr);
      padding:20px 26px; border-radius:var(--r-card-lg); background:var(--surface); box-shadow:var(--shadow-clay); }
    .kd__cell { display:flex; flex-direction:column; align-items:flex-start; gap:3px; min-width:0; padding:0 20px; border-left:1px solid var(--surface-border); }
    .kd__cell:first-child { padding-left:0; border-left:0; }
    .kd__cell:last-child { padding-right:0; }
    .kd__cell--load { gap:12px; }
    .kd__cell--load > div { display:flex; flex-direction:column; gap:2px; }
    .kd__label { font:500 15px var(--font-sans); color:var(--content-muted); }
    .kd__label--in { margin-top:6px; }
    .kd__main { font:600 18px var(--font-sans); color:var(--content-fg); overflow-wrap:anywhere; }
    .kd__num { font:700 22px var(--font-sans); color:var(--content-fg); }
    .kd__sub { font:400 16px var(--font-sans); color:var(--content-fg); overflow-wrap:anywhere; }
    .kd__sub--line { white-space:nowrap; }
    .kd__tel { font:600 17px var(--font-sans); color:var(--brand-600); text-decoration:none; }
    .kd__tel:hover { text-decoration:underline; }
    @media (max-width:1100px) {
      .kd { grid-template-columns:repeat(2,minmax(0,1fr)); gap:18px 20px; padding:18px 20px; }
      .kd__cell { padding:0; border-left:0; }
      .kd__cell--load { flex-direction:row; gap:28px; order:-1; }
      .kd__cell--branch { order:-2; }
    }
    @media (max-width:560px) { .kd { grid-template-columns:minmax(0,1fr); } }
  `]
})
export class ShipmentKeyDetails {
  readonly shipment = input.required<ShipmentResponse>();
  /** "Name (CODE)"; empty while the branch list loads or when the branch is no longer active. */
  readonly bookingBranch = input<string>('');
}
