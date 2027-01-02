import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ActivatedRoute, Router } from '@angular/router';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { DrsDetail, DrsShipmentRow } from '@core/models/shipment.model';
import { VehicleService } from '@features/manifest/vehicle.service';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { MatDialog } from '@angular/material/dialog';
import { catchError } from 'rxjs/operators';
import { of } from 'rxjs';
import { AuthService } from '@core/auth/auth.service';
import { CompanyProfileService, CompanyLetterhead } from '@features/company/company-profile.service';
import { companyAddressLine } from '@features/shipment/consignment-print.util';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { renderDrsHtml } from '@features/shipment-movement/drs-print.util';
import { PrintLogService } from '@features/print-log/print-log.service';
import { PrintHistoryDialog, PrintHistoryData } from '@features/print-log/print-history-dialog';
import { ShipmentStatusBadge } from '../shipment/components/shipment-status-badge';
import { PermissionService } from '@core/auth/permission.service';
import { NotDeliveredService } from '@features/shipment-movement/not-delivered/not-delivered.service';
import { canMarkNotDelivered } from '@features/shipment-movement/not-delivered/not-delivered.util';
import { branchLabel } from '@shared/utils/branch-label.util';
import { ALL_ROWS } from '@core/models/page.model';
import { exportReportXlsx, formatDate, formatDateTime, num, words } from '@shared/utils/report-export.util';
import { withReason } from '@shared/utils/error-reason.util';

/** DRS Report's detail page — every shipment on one DRS run (delivery user + delivery
 *  branch + calendar day), the same fields Out For Delivery's Print DRS renders. */
@Component({
  selector: 'app-drs-detail',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, UiLoader, UiButton, ShipmentStatusBadge],
  template: `
    <div class="page">
      <header class="page__head">
        <div>
          <h1 class="text-h1">DRS Detail</h1>
          @if (detail()?.drsNumber; as no) { <p class="text-caption">{{ no }}</p> }
        </div>
        <div class="page__actions">
          @if (detail()?.drsNumber) {
            <app-button variant="stroked" icon="print" (pressed)="reprint()">{{ printCount() ? 'Reprint DRS (' + printCount() + ')' : 'Print DRS' }}</app-button>
            @if (printCount()) {
              <app-button variant="stroked" icon="history" (pressed)="history()">Print History</app-button>
            }
            <app-button variant="stroked" icon="manage_search" (pressed)="activity()">Activity Timeline</app-button>
          }
          @if (detail()) {
            <app-button variant="stroked" icon="download" (pressed)="exportExcel()">Export Excel</app-button>
          }
          <app-button variant="stroked" icon="arrow_back" (pressed)="back()">Back</app-button>
        </div>
      </header>

      @if (loading()) {
        <app-loader [minHeight]="160" caption="Loading…" />
      } @else if (detail(); as d) {
        <section class="app-card box" aria-label="DRS details">
          <dl class="facts">
            <div><dt>DRS no.</dt><dd>{{ d.drsNumber || '—' }}</dd></div>
            <div><dt>Date</dt><dd>{{ d.runDate | date: 'dd MMM y' }}</dd></div>
            <div><dt>Driver</dt><dd>{{ userLabel(d) }}</dd></div>
            <div><dt>Driver contact</dt><dd>{{ userContact(d) }}</dd></div>
            <div><dt>Vehicle</dt><dd>{{ vehicleLabel(d) }}</dd></div>
            <div><dt>Vehicle charge</dt><dd>{{ d.hireCharge != null ? '₹' + (d.hireCharge | number: '1.0-2') : '—' }}</dd></div>
            <div><dt>Vendor</dt><dd>{{ d.vendorId ? branchLabel(d.vendorId) : '—' }}</dd></div>
            <div><dt>From branch</dt><dd>{{ d.deliveryBranchId ? branchLabel(d.deliveryBranchId) : '—' }}</dd></div>
          </dl>
          <dl class="totals">
            <div><dt>Shipments</dt><dd>{{ d.shipments.length }}</dd></div>
            <div><dt>Delivered</dt><dd>{{ totals().delivered }}</dd></div>
            <div><dt>Total qty</dt><dd>{{ totals().qty }}</dd></div>
            <div><dt>Total weight</dt><dd>{{ totals().weight | number: '1.0-3' }} kg</dd></div>
            <div><dt>Total amount</dt><dd>₹{{ totals().amount | number: '1.0-2' }}</dd></div>
          </dl>
        </section>

        <h2 class="text-h3">Shipments</h2>
        @if (!d.shipments.length) {
          <section class="app-card box"><p class="empty">No shipments on this DRS run.</p></section>
        }
        <ul class="cards">
          @for (s of d.shipments; track s.shipmentId) {
            <li class="app-card box ship">
              <div class="ship__head"><h3>{{ s.shipmentNumber }}</h3><app-shipment-status-badge [status]="s.status" /></div>
              <div>
                <div class="strong">{{ s.receiverName }}</div>
                <div>{{ s.receiverContact }}</div>
                <div class="muted">{{ s.receiverAddress || '—' }}</div>
              </div>
              <dl class="facts facts--ship">
                <div><dt>Qty</dt><dd>{{ s.numberOfPackages ?? '—' }}</dd></div>
                <div><dt>Actual weight</dt><dd>{{ s.actualWeight != null ? s.actualWeight + ' kg' : '—' }}</dd></div>
                <div><dt>Payment</dt><dd>{{ paymentModeLabel(s.paymentModeId) }}</dd></div>
                <div><dt>Amount</dt><dd>{{ s.netAmount != null ? '₹' + (s.netAmount | number: '1.0-2') : '—' }}</dd></div>
                <div><dt>From</dt><dd>{{ s.fromCity || '—' }}</dd></div>
                <div><dt>To</dt><dd>{{ s.toCity || '—' }}</dd></div>
                <div><dt>E-Way Bill</dt><dd>{{ s.ewayBillNumber || '—' }}</dd></div>
                <div><dt>Delivered at</dt><dd>{{ s.deliveredAt ? (s.deliveredAt | date: 'dd MMM y, h:mm a') : '—' }}</dd></div>
              </dl>
              @if (canNotDeliver() && s.status === 'OUT_FOR_DELIVERY') {
                <div class="ship__actions">
                  <app-button variant="stroked" icon="report_problem" (pressed)="markNotDelivered(s)">Not delivered</app-button>
                </div>
              }
            </li>
          }
        </ul>
      } @else {
        <section class="app-card box"><p class="empty">This DRS could not be loaded.</p></section>
      }
    </div>
  `,
  styles: [`
    .box { padding:20px; }
    .empty { margin:0; font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
    h2, h3, dl, dd, ul { margin:0; padding:0; }
    dt { font:400 14px var(--font-sans); color:var(--content-muted); }
    dd { font:600 16px/1.35 var(--font-sans); color:var(--content-fg); overflow-wrap:anywhere; }
    .facts { display:grid; grid-template-columns:repeat(auto-fill, minmax(200px, 1fr)); gap:16px 20px; }
    .totals { display:grid; grid-template-columns:repeat(auto-fit, minmax(120px, 1fr)); gap:12px 20px; margin-top:20px; padding-top:16px; border-top:1px solid var(--surface-border); }
    .totals dd { font-size:22px; font-weight:700; font-variant-numeric:tabular-nums; }
    .cards { display:grid; grid-template-columns:repeat(auto-fill, minmax(min(100%, 340px), 1fr)); gap:16px; list-style:none; }
    .ship { display:flex; flex-direction:column; gap:14px; font:400 16px/1.45 var(--font-sans); color:var(--content-fg); }
    .ship__head { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:8px; }
    .ship__head h3 { font:700 17px var(--font-sans); overflow-wrap:anywhere; }
    .ship__actions { display:flex; justify-content:flex-end; }
    .strong { font-weight:600; }
    .muted { color:var(--content-muted); }
    .facts--ship { grid-template-columns:1fr 1fr; gap:10px 16px; margin-top:auto; padding-top:14px; border-top:1px solid var(--surface-border); }
    .facts--ship dd { font-size:15px; }
  `]
})
export class DrsDetailPage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly masters = inject(MasterDataService);
  private readonly movementService = inject(ShipmentMovementService);

  private readonly auth = inject(AuthService);
  private readonly companyProfile = inject(CompanyProfileService);
  private readonly printLog = inject(PrintLogService);
  private readonly dialog = inject(MatDialog);
  protected readonly printCount = signal(0);
  private readonly letterhead = signal<CompanyLetterhead | null>(null);
  private readonly collectIds = signal<Set<string>>(new Set());

  private readonly notDelivered = inject(NotDeliveredService);
  /** Same gate the server puts on a failed delivery: report-only readers don't get it. */
  private readonly perms = inject(PermissionService);
  protected readonly canNotDeliver = computed(() => canMarkNotDelivered(this.perms));

  protected readonly loading = signal(true);
  protected readonly detail = signal<DrsDetail | null>(null);
  protected readonly paymentModeOptions = signal<SelectOption[]>([]);

  private readonly branches = signal<Map<string, string>>(new Map());
  private readonly users = signal<Map<string, string>>(new Map());
  private readonly userContacts = signal<Map<string, { name: string; mobile: string }>>(new Map());

  private readonly vehicleService = inject(VehicleService);
  private readonly vehicles = signal<Map<string, string>>(new Map());

  protected readonly totals = computed(() => {
    const rows = this.detail()?.shipments ?? [];
    return {
      delivered: rows.filter((s) => s.status === 'DELIVERED').length,
      qty: rows.reduce((sum, s) => sum + (s.numberOfPackages ?? 0), 0),
      weight: rows.reduce((sum, s) => sum + (s.actualWeight ?? 0), 0),
      amount: rows.reduce((sum, s) => sum + (s.netAmount ?? 0), 0)
    };
  });

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Reports' }, { label: 'DRS Report', route: '/reports/drs' }, { label: 'Detail' }]);
    this.masters.options('payment-modes').subscribe((o) => this.paymentModeOptions.set(o));
    this.masters.branchDirectory().subscribe((list) =>
      this.branches.set(new Map(list.map((b) => [b.id, `${branchLabel(b)}`]))));
    this.movementService.userOptions().subscribe((list) =>
      this.users.set(new Map(list.map((u) => [u.id, u.label]))));
    this.movementService.userDirectory().subscribe((m) => this.userContacts.set(m));

    // Inactive ones too: an old DRS may have used a vehicle since switched off.
    this.vehicleService.list(false).pipe(catchError(() => of([]))).subscribe((list) =>
      this.vehicles.set(new Map(list.map((v) => [v.id, v.hired ? `${v.vehicleNumber} (Hired)` : v.vehicleNumber]))));

    this.companyProfile.get().pipe(catchError(() => of(null))).subscribe((c) => this.letterhead.set(c));
    this.masters.list(MASTER_DEFINITIONS['payment-modes'], { page: 0, size: ALL_ROWS, status: 'ACTIVE' }).subscribe((p) =>
      this.collectIds.set(new Set(p.content.filter((r) => r['collectAtDelivery'] === true).map((r) => r.id))));

    this.loadDetail(true);
  }

  private loadDetail(first = false): void {
    const { deliveryUserId, deliveryBranchId, runDate } = this.route.snapshot.params;
    const q = this.route.snapshot.queryParams;
    this.movementService.drsDetail(deliveryUserId === 'none' ? null : deliveryUserId, deliveryBranchId, runDate,
      q['name'], q['mobile']).subscribe({
      next: (d) => {
        this.detail.set(d); this.loading.set(false);
        if (first && d.drsNumber) this.printLog.history('DRS', d.drsNumber).subscribe({ next: (h) => this.printCount.set(h.count), error: () => undefined });
      },
      error: (err: unknown) => { this.loading.set(false); this.notify.error(withReason('Could not load this DRS run.', err)); }
    });
  }

  /** Records a failed delivery for a parcel still out on this DRS, then reloads the run so
   *  its status (next DRS, or RTO) shows. */
  protected markNotDelivered(s: DrsShipmentRow): void {
    this.notDelivered.open({ shipmentId: s.shipmentId, shipmentNumber: s.shipmentNumber }, (id) => this.branches().get(id))
      .subscribe((attempt) => { if (attempt) this.loadDetail(); });
  }

  protected userLabel(d: DrsDetail): string {
    if (d.deliveryPersonName) return d.deliveryPersonName;
    return d.deliveryUserId ? (this.users().get(d.deliveryUserId) ?? d.deliveryUserId) : '—';
  }
  protected userContact(d: DrsDetail): string {
    if (d.deliveryPersonName) return d.deliveryPersonMobile || '—';
    return d.deliveryUserId ? (this.userContacts().get(d.deliveryUserId)?.mobile ?? '—') : '—';
  }
  protected vehicleLabel(d: DrsDetail): string {
    return (d.vehicleIds ?? []).map((id) => this.vehicles().get(id) ?? '—').join(', ') || '—';
  }
  protected branchLabel(id: string): string { return this.branches().get(id) ?? id; }
  protected paymentModeLabel(id: string): string { return this.paymentModeOptions().find((o) => o.value === id)?.label ?? '—'; }

  /** Every shipment on this DRS run, with the run's details above the table. */
  exportExcel(): void {
    const d = this.detail();
    if (!d) return;
    exportReportXlsx<DrsShipmentRow>({
      filename: `drs-${d.drsNumber || d.runDate}`, title: 'DRS Detail',
      filters: [
        `DRS no.: ${d.drsNumber || '—'}`, `Date: ${formatDate(d.runDate)}`,
        `Driver: ${this.userLabel(d)} (${this.userContact(d)})`, `Vehicle: ${this.vehicleLabel(d)}`,
        `Vehicle charge: ${d.hireCharge ?? '—'}`, `Vendor: ${d.vendorId ? this.branchLabel(d.vendorId) : '—'}`,
        `From branch: ${d.deliveryBranchId ? this.branchLabel(d.deliveryBranchId) : '—'}`
      ],
      columns: [
        { header: 'Shipment No.', value: (s) => s.shipmentNumber },
        { header: 'Receiver', value: (s) => s.receiverName },
        { header: 'Contact', value: (s) => s.receiverContact },
        { header: 'Address', value: (s) => s.receiverAddress ?? '' },
        { header: 'Qty', value: (s) => num(s.numberOfPackages), total: true },
        { header: 'Actual weight (kg)', value: (s) => num(s.actualWeight), total: true },
        { header: 'Payment', value: (s) => this.paymentModeLabel(s.paymentModeId) },
        { header: 'Amount', value: (s) => num(s.netAmount), total: true },
        { header: 'From', value: (s) => s.fromCity ?? '' },
        { header: 'To', value: (s) => s.toCity ?? '' },
        { header: 'E-Way Bill', value: (s) => s.ewayBillNumber ?? '' },
        { header: 'Status', value: (s) => words(s.status) },
        { header: 'Delivered at', value: (s) => formatDateTime(s.deliveredAt) }
      ],
      rows: d.shipments
    });
  }

  /** Reprints this DRS exactly as Out For Delivery printed it, and logs who reprinted it. */
  protected reprint(): void {
    const d = this.detail();
    if (!d?.drsNumber) return;
    const win = window.open('', '_blank', 'width=800,height=900');
    if (!win) { this.notify.error('Pop-up blocked — allow pop-ups to print the DRS.'); return; }
    const c = this.letterhead();
    const [y, m, day] = d.runDate.split('-');
    const html = renderDrsHtml({
      rows: d.shipments.map((s) => ({
        shipmentNumber: s.shipmentNumber, senderName: s.senderName, receiverName: s.receiverName,
        receiverContact: s.receiverContact, fromCity: s.fromCity, toCity: s.toCity,
        paymentLabel: this.paymentModeLabel(s.paymentModeId),
        collectAmount: this.collectIds().has(s.paymentModeId) ? (s.netAmount ?? 0) : null
      })),
      drsNumber: d.drsNumber,
      branchLabel: this.branchLabel(d.deliveryBranchId),
      deliveryUserLabel: this.userLabel(d),
      dateLabel: `${day}/${m}/${y}`,
      companyName: c?.companyName ?? this.auth.companyName() ?? '',
      companyLogo: c?.logo ?? this.auth.companyLogo() ?? null,
      companyAddress: companyAddressLine(c),
      companyGst: c?.gstNumber ?? null,
      companyContact: c?.mobile ?? null
    });
    this.printLog.printWindow(win, html, 'DRS', d.drsNumber, d.drsNumber, (count) => this.printCount.set(count));
  }

  protected history(): void {
    const no = this.detail()?.drsNumber;
    if (!no) return;
    this.dialog.open<PrintHistoryDialog, PrintHistoryData>(PrintHistoryDialog, { data: { docType: 'DRS', docRef: no, title: no } });
  }

  back(): void { this.router.navigate(['/reports/drs']); }
  activity(): void {
    const n = this.detail()?.drsNumber;
    if (n) this.router.navigate(['/activity', 'Drs', n], { queryParams: { label: n } });
  }
}
