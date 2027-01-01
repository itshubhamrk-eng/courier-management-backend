import { isTbbLabel } from '@core/utils/tbb.util';
import { AT_CUSTOMER_LABEL, isAwaitingPickup } from '@core/utils/booked-at.util';
import { RATE_NOT_SET_LABEL } from '@core/utils/rate-not-set.util';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DecimalPipe } from '@angular/common';
import { MatMenuModule } from '@angular/material/menu';
import { MatIconModule } from '@angular/material/icon';
import { UiTable, TableColumn, SortState } from '@shared/components/ui-table/ui-table';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { ShipmentStatusBadge } from './shipment-status-badge';
import { Shipment, CANCELLABLE_STATUSES } from '@core/models/shipment.model';
import { canEditShipment } from '../shipment-edit-rules.util';

export interface ShipmentPerms { update: boolean; cancel: boolean; /** Company admin: may edit past BOOKED. */ editAnyStatus?: boolean; }
export type ShipmentAction = 'view' | 'edit' | 'cancel';

/** Shipment list table. Columns follow the backend list projection (ShipmentSummaryResponse). */
@Component({
  selector: 'app-shipment-table',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe, RouterLink, UiTable, ShipmentStatusBadge, MatMenuModule, MatIconModule],
  template: `
    <app-table [dense]="true" [columns]="columns" [rows]="rows()" [loading]="loading()" [sort]="sort()" [startIndex]="startIndex()"
               emptyTitle="No shipments" emptyHint="Book your first shipment to get started."
               emptyIllustration="package"
               (sortChange)="sortChange.emit($event)">
      <ng-template #head>
        <input type="checkbox" class="sel" aria-label="Select all on this page" [checked]="allSelected()"
               (click)="$event.stopPropagation()" (change)="toggleAll($any($event.target).checked)" />
      </ng-template>
      <ng-template #row let-s>
        <td class="col-sel" (click)="$event.stopPropagation()">
          <input type="checkbox" class="sel" [attr.aria-label]="'Select ' + s.shipmentNumber"
                 [checked]="selectedIds().has(s.id)" (change)="toggle(s, $any($event.target).checked)" />
        </td>
        <!-- Only the shipment no opens the shipment (a real link: Ctrl/Cmd-click opens a new tab);
             clicking elsewhere in the row does nothing, so text can be selected and copied. -->
        <td><a class="main mono link" [routerLink]="['/shipments', s.id]" [attr.title]="'Open ' + s.shipmentNumber">{{ s.shipmentNumber }}</a></td>
        <td><span class="main nowrap">{{ s.bookingDate }}</span>
          <span class="sub">{{ s.deliveryType === 'DOOR' ? 'Door Delivery' : 'Office Delivery' }}</span></td>
        <td><span class="main strong">{{ s.senderName }}</span><span class="sub mono">{{ s.senderContact }}</span>
          <span class="sub">{{ branchLabel(s.bookingBranchId) }}</span><span class="sub">{{ s.fromCity || '—' }}</span></td>
        <td><span class="main strong">{{ s.receiverName }}</span><span class="sub mono">{{ s.receiverContact }}</span>
          <span class="sub">{{ branchLabel(s.deliveryBranchId) }}</span><span class="sub">{{ s.toCity || '—' }}</span></td>
        <td class="num">
          <span class="main">{{ s.chargeableWeight | number: '1.3-3' }} kg</span>
          <span class="sub">Qty {{ s.numberOfPackages ?? '—' }}</span>
        </td>
        <td class="num">
          <span class="main">{{ isTbb(s.paymentModeId) || s.chargesHidden ? 'Credit' : s.netAmount != null ? ('₹' + (s.netAmount | number: '1.2-2')) : '—' }}</span>
          <span class="sub">{{ paymentModeLabel(s.paymentModeId) }}</span>
        </td>
        <td class="num">
          <span class="main">{{ s.totalCommission != null ? ('₹' + (s.totalCommission | number: '1.2-2')) : '—' }}</span>
          <span class="sub">Freight {{ s.commissionOnBasicFreight != null ? ('₹' + (s.commissionOnBasicFreight | number: '1.2-2')) : '—' }}</span>
          <span class="sub">Other {{ s.branchCommissionOnOtherAmount != null ? ('₹' + (s.branchCommissionOnOtherAmount | number: '1.2-2')) : '—' }}</span>
          @if (showCompanyCommission()) { <span class="sub">Company {{ s.companyCommissionOnBasicFreight != null ? ('₹' + (s.companyCommissionOnBasicFreight | number: '1.2-2')) : '—' }}</span> }
        </td>
        <td><app-shipment-status-badge [status]="s.status" />
          @if (s.rateNotSet) { <span class="rate-not-set" title="Booked without a rate — priced automatically once the rate is added">{{ rateNotSetLabel }}</span> }
          @if (awaitingPickup(s)) { <span class="at-customer" title="Booked at the customer — not yet received at the hub">{{ atCustomerLabel }}</span> }
        </td>
        <td class="col-actions" (click)="$event.stopPropagation()">
          <button class="kebab" [matMenuTriggerFor]="menu" aria-label="Actions"><mat-icon>more_vert</mat-icon></button>
          <mat-menu #menu="matMenu">
            <button mat-menu-item (click)="act('view', s)"><mat-icon>visibility</mat-icon><span>View</span></button>
            @if (perms().update && isEditable(s)) {
              <button mat-menu-item (click)="act('edit', s)"><mat-icon>edit</mat-icon><span>Edit</span></button>
            }
            @if (perms().cancel && isCancellable(s)) {
              <button mat-menu-item class="danger" (click)="act('cancel', s)"><mat-icon>cancel</mat-icon><span>Cancel</span></button>
            }
          </mat-menu>
        </td>
      </ng-template>
    </app-table>
  `,
  styles: [`
    .rate-not-set, .at-customer { display:inline-block; margin-top:4px; padding:2px 8px; border-radius:999px; font:600 12px var(--font-sans); white-space:nowrap;
      color:var(--warning-fg, #92400e); background:var(--warning-bg, #fef3c7); border:1px solid var(--warning, #f59e0b); }
    .mono { font:600 16px var(--font-mono, ui-monospace); color:var(--content-fg); }
    .awb { color:var(--brand-600); }
    .link { text-decoration:none; cursor:pointer; width:fit-content; }
    .link:hover, .link:focus-visible { text-decoration:underline; color:var(--brand-700); }
    .main, .sub { display:block; }
    .strong { font-weight:600; }
    .sub { font-size:15px; color:var(--content-muted); }
    .sub.awb { color:var(--brand-600); }
    .num .main, .num .sub, .nowrap { white-space:nowrap; }
    .num { text-align:right; }
    .col-sel { width:44px; }
    .sel { width:18px; height:18px; cursor:pointer; accent-color:var(--brand-600); }
    .col-actions { text-align:right; width:56px; }
    .kebab { border:0; background:transparent; cursor:pointer; color:var(--content-muted); display:inline-flex; padding:4px; border-radius:8px; }
    .kebab:hover { background:var(--surface-muted); }
    .danger { color:var(--danger); }
  `]
})
export class ShipmentTable {
  readonly rows = input<Shipment[]>([]);
  readonly startIndex = input(0);
  readonly loading = input(false);
  readonly sort = input<SortState | null>(null);
  readonly perms = input.required<ShipmentPerms>();
  /** Resolves `bookingBranchId`/`deliveryBranchId` to a name — every field the list
   *  projection (`ShipmentSummaryResponse`) carries is shown; branch is the one that's an
   *  id rather than a plain string. */
  readonly branchOptions = input<SelectOption[]>([]);
  readonly paymentModeOptions = input<SelectOption[]>([]);

  /** Branch logins don't see the company's own commission. */
  readonly showCompanyCommission = input(true);

  /** Ids ticked for bulk print — owned by the list so selection survives paging. */
  readonly selectedIds = input<ReadonlySet<string>>(new Set<string>());
  readonly selectionChange = output<{ ids: string[]; selected: boolean }>();

  readonly sortChange = output<SortState>();
  readonly action = output<{ type: ShipmentAction; shipment: Shipment }>();

  readonly columns: TableColumn<Shipment>[] = [
    { key: 'select', header: '', width: '44px' },
    { key: 'shipmentNumber', header: 'Shipment No.', sortable: true },
    { key: 'bookingDate', header: 'Booked', sortable: true },
    { key: 'senderName', header: 'Sender / From' },
    { key: 'receiverName', header: 'Receiver / To' },
    { key: 'chargeableWeight', header: 'Weight', sortable: true, align: 'right' },
    { key: 'netAmount', header: 'Amount', align: 'right' },
    { key: 'totalCommission', header: 'Commission', align: 'right' },
    { key: 'status', header: 'Status', sortable: true },
    { key: 'actions', header: '', width: '56px', align: 'right' }
  ];

  protected readonly rateNotSetLabel = RATE_NOT_SET_LABEL;
  protected readonly atCustomerLabel = AT_CUSTOMER_LABEL;
  protected readonly awaitingPickup = isAwaitingPickup;

  readonly allSelected = computed(() => this.rows().length > 0 && this.rows().every((r) => this.selectedIds().has(r.id)));
  toggle(s: Shipment, selected: boolean): void { this.selectionChange.emit({ ids: [s.id], selected }); }
  toggleAll(selected: boolean): void { this.selectionChange.emit({ ids: this.rows().map((r) => r.id), selected }); }

  act(type: ShipmentAction, shipment: Shipment): void { this.action.emit({ type, shipment }); }
  isEditable(s: Shipment): boolean { return canEditShipment(s.status, !!this.perms().editAnyStatus); }
  isCancellable(s: Shipment): boolean { return CANCELLABLE_STATUSES.includes(s.status); }
  branchLabel(id: string): string { return this.branchOptions().find((o) => o.value === id)?.label ?? '—'; }
  isTbb(id: string): boolean { return isTbbLabel(this.paymentModeLabel(id)); }
  paymentModeLabel(id: string): string { return this.paymentModeOptions().find((o) => o.value === id)?.label ?? '—'; }
}
