import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { StatusBadge } from '@shared/components/status-badge/status-badge';
import { ShipmentStatus } from '@core/models/shipment.model';

const TONE: Record<ShipmentStatus, 'success' | 'warning' | 'danger' | 'info' | 'neutral'> = {
  BOOKED: 'info',
  READY_FOR_MANIFEST: 'info',
  MANIFEST_CREATED: 'info',
  DISPATCHED: 'warning',
  IN_SCAN: 'warning',
  OUT_FOR_DELIVERY: 'warning',
  DELIVERED: 'success',
  RETURNED: 'danger',
  CANCELLED: 'danger'
};

/** Overrides the default word-split label — MANIFEST_CREATED doubles as "manifest creation
 *  created" (V20, on direct request: adding a shipment to a manifest already is the
 *  manifest creation milestone, no separate scan step). Every other status keeps its plain
 *  word-split label. */
const LABEL: Partial<Record<ShipmentStatus, string>> = {
  MANIFEST_CREATED: 'Manifest Creation Created',
  OUT_FOR_DELIVERY: 'DRS'
};

/** A status as the app shows it (e.g. "Delivered", "In Scan", "DRS"), for reports that print it. */
export function shipmentStatusLabel(status: ShipmentStatus | null | undefined): string {
  if (!status) { return ''; }
  return LABEL[status] ?? status.split('_').map((w) => w.charAt(0) + w.slice(1).toLowerCase()).join(' ');
}

/** Shipment lifecycle pill — the full nine-state vocabulary. Shipment Booking only ever
 *  writes BOOKED/CANCELLED; Shipment Movement writes everything from MANIFEST_CREATED
 *  through DELIVERED (see ShipmentStatus.canTransitionTo on the backend). */
@Component({
  selector: 'app-shipment-status-badge',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [StatusBadge],
  template: `<app-status-badge [value]="status()" [label]="pretty()" [tone]="tone()" />`
})
export class ShipmentStatusBadge {
  readonly status = input.required<ShipmentStatus>();
  protected readonly tone = computed(() => TONE[this.status()]);
  protected pretty(): string {
    return shipmentStatusLabel(this.status());
  }
}
