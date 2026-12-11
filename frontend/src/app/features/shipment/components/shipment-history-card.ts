import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { catchError, of } from 'rxjs';
import { MasterOption } from '@core/models/master.model';
import { ShipmentActivityChange, ShipmentActivityEntry } from '@core/models/shipment.model';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '../shipment.service';

/** Readable names for the fields an action can change. */
const FIELD_LABELS: Record<string, string> = {
  status: 'Status',
  senderName: 'Sender name', senderAddress: 'Sender address', senderContact: 'Sender mobile',
  receiverName: 'Receiver name', receiverAddress: 'Receiver address', receiverContact: 'Receiver mobile',
  pickupPincode: 'Pickup pincode', deliveryPincode: 'Delivery pincode',
  serviceTypeId: 'Service type', packageTypeId: 'Package type', paymentModeId: 'Payment mode',
  shipmentType: 'Shipment type', bookingDate: 'Booking date',
  actualWeight: 'Weight (kg)', chargeableWeight: 'Chargeable weight (kg)',
  declaredValue: 'Declared value', numberOfPackages: 'Packages', invoiceValue: 'Invoice value',
  deliveryType: 'Delivery type', remarks: 'Remarks',
  freight: 'Freight', ratePerKg: 'Rate per kg', otherCharges: 'Other charges', odaCharge: 'ODA charge',
  gstAmount: 'GST', netAmount: 'Net amount', commission: 'Commission',
  documentType: 'Document type', documentName: 'Document', kind: 'File', podApproved: 'POD approved'
};

/** Fields holding a master-data id: shown by name, never as a raw id. */
const ID_FIELDS = new Set(['serviceTypeId', 'packageTypeId', 'paymentModeId']);
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const KIND_ICONS: Record<ShipmentActivityEntry['kind'], string> = {
  BOOKED: 'add_box', STATUS: 'local_shipping', EDIT: 'edit', FILE: 'attach_file', VIEW: 'visibility', OTHER: 'history'
};

/**
 * A shipment's full History for staff: every action, who did it and from which branch or hub,
 * when, and for edits each field's old → new value. Newest first; views and tracking lookups
 * are hidden until "Show views" is ticked. Loads itself from {@code /shipments/:id/activity}.
 */
@Component({
  selector: 'app-shipment-history-card',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, MatIconModule, UiCard, UiLoader],
  template: `
    <app-card title="History" subtitle="Every action on this shipment, who did it and what changed">
      <label card-actions class="hc__toggle">
        <input type="checkbox" [checked]="showViews()" (change)="showViews.set(!showViews())" />
        Show views ({{ viewCount() }})
      </label>
      @if (loading()) {
        <app-loader [minHeight]="120" caption="Loading…" />
      } @else if (failed()) {
        <p class="hc__empty">Could not load the history.</p>
      } @else if (!visible().length) {
        <p class="hc__empty">Nothing recorded yet.</p>
      } @else {
        <ol class="hc">
          @for (e of visible(); track $index) {
            <li class="hc__row" [attr.data-kind]="e.kind">
              <div class="hc__icon"><mat-icon>{{ icon(e) }}</mat-icon></div>
              <div class="hc__body">
                <div class="hc__head">
                  <strong class="hc__title">{{ e.title }}</strong>
                  <span class="hc__time">{{ e.occurredAt | date: 'dd MMM yyyy, hh:mm a' }}</span>
                </div>
                <div class="hc__who">
                  <mat-icon>person</mat-icon>
                  <span>{{ e.userName || e.userEmail || 'System' }}</span>
                  @if (e.userBranch) { <span class="hc__branch">· {{ e.userBranch }}</span> }
                </div>
                @if (e.location) { <div class="hc__meta">At {{ e.location }}</div> }
                @if (e.remarks) { <div class="hc__meta">{{ e.remarks }}</div> }
                @if (e.changes.length) {
                  <ul class="hc__changes">
                    @for (c of e.changes; track c.field) {
                      <li>
                        <span class="hc__field">{{ fieldLabel(c.field) }}:</span>
                        @if (hasOld(c)) {
                          <span class="hc__old">{{ value(c.field, c.oldValue) }}</span>
                          <span class="hc__arrow">→</span>
                        }
                        <span class="hc__new">{{ value(c.field, c.newValue) }}</span>
                      </li>
                    }
                  </ul>
                }
              </div>
            </li>
          }
        </ol>
      }
    </app-card>
  `,
  styles: [`
    .hc { list-style:none; margin:0; padding:0; display:flex; flex-direction:column; }
    .hc__row { display:flex; gap:12px; padding:12px 0; border-bottom:1px solid var(--surface-border); }
    .hc__row:last-child { border-bottom:0; }
    .hc__icon { width:34px; height:34px; flex:0 0 34px; border-radius:50%; display:grid; place-items:center;
      background:var(--surface-muted, #f3f4f6); color:var(--content-muted); }
    .hc__icon mat-icon { font-size:18px; width:18px; height:18px; }
    .hc__row[data-kind='EDIT'] .hc__icon { background:#fff4e5; color:#b45309; }
    .hc__row[data-kind='STATUS'] .hc__icon, .hc__row[data-kind='BOOKED'] .hc__icon { background:#e8f1ff; color:#1d4ed8; }
    .hc__body { flex:1; min-width:0; display:flex; flex-direction:column; gap:3px; }
    .hc__head { display:flex; justify-content:space-between; gap:12px; flex-wrap:wrap; }
    .hc__title { font:700 16px var(--font-sans); color:var(--content-fg); }
    .hc__time { font:500 14px var(--font-sans); color:var(--content-muted); white-space:nowrap; }
    .hc__who { display:flex; align-items:center; gap:4px; font:500 14px var(--font-sans); color:var(--content-fg); }
    .hc__who mat-icon { font-size:16px; width:16px; height:16px; color:var(--content-muted); }
    .hc__branch { color:var(--content-muted); }
    .hc__meta { font:400 14px var(--font-sans); color:var(--content-muted); }
    .hc__changes { list-style:none; margin:4px 0 0; padding:8px 10px; border-radius:8px;
      background:var(--surface-muted, #f8fafc); display:flex; flex-direction:column; gap:4px; font:400 14px var(--font-sans); }
    .hc__field { font-weight:600; margin-right:4px; }
    .hc__old { color:#b91c1c; text-decoration:line-through; }
    .hc__arrow { margin:0 6px; color:var(--content-muted); }
    .hc__new { color:#15803d; font-weight:600; }
    .hc__empty { color:var(--content-muted); margin:8px 0; }
    .hc__toggle { display:flex; align-items:center; gap:6px; font:500 14px var(--font-sans); color:var(--content-muted); cursor:pointer; }
  `]
})
export class ShipmentHistoryCard {
  private readonly service = inject(ShipmentService);
  private readonly masters = inject(MasterDataService);

  readonly shipmentId = input.required<string>();

  readonly entries = signal<ShipmentActivityEntry[]>([]);
  readonly loading = signal(true);
  readonly failed = signal(false);
  readonly showViews = signal(false);
  private readonly names = signal<Record<string, string>>({});

  readonly viewCount = computed(() => this.entries().filter((e) => e.kind === 'VIEW').length);
  readonly visible = computed(() => this.showViews() ? this.entries() : this.entries().filter((e) => e.kind !== 'VIEW'));

  constructor() {
    effect(() => this.load(this.shipmentId()));
    for (const src of ['service-types', 'package-types', 'payment-modes'] as const) {
      this.masters.options(src).pipe(catchError(() => of([] as MasterOption[]))).subscribe((opts) =>
        this.names.update((m) => ({ ...m, ...Object.fromEntries(opts.map((o) => [o.value, o.label])) })));
    }
  }

  /** Reloads — call after an action on the page so the new line shows. */
  load(id: string = this.shipmentId()): void {
    if (!id) return;
    this.loading.set(true);
    this.failed.set(false);
    this.service.activity(id).subscribe({
      next: (rows) => { this.entries.set(rows ?? []); this.loading.set(false); },
      error: () => { this.failed.set(true); this.loading.set(false); }
    });
  }

  icon(e: ShipmentActivityEntry): string { return KIND_ICONS[e.kind] ?? 'history'; }

  fieldLabel(field: string): string {
    return FIELD_LABELS[field] ?? field.replace(/([A-Z])/g, ' $1').replace(/^./, (c) => c.toUpperCase());
  }

  /** An "old" side worth showing: a change, not a first value (documents, uploads). */
  hasOld(c: ShipmentActivityChange): boolean { return c.oldValue !== undefined && c.oldValue !== null || c.newValue === null; }

  value(field: string, v: unknown): string {
    if (v === null || v === undefined || v === '') return '—';
    if (typeof v === 'boolean') return v ? 'Yes' : 'No';
    const s = String(v);
    if (ID_FIELDS.has(field) || UUID_RE.test(s)) return this.names()[s] ?? 'another value';
    if (field === 'status' || field === 'shipmentType' || field === 'deliveryType' || field === 'kind' || field === 'documentType') {
      return s.toLowerCase().split('_').map((w) => w.charAt(0).toUpperCase() + w.slice(1)).join(' ');
    }
    return s;
  }
}
