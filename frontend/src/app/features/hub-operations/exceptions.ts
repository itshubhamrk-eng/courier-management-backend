import { ChangeDetectionStrategy, Component, OnInit, effect, inject, signal, untracked } from '@angular/core';
import { Subscription } from 'rxjs';
import { DatePipe } from '@angular/common';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { Page, PageQuery, emptyPage } from '@core/models/page.model';
import { UiTable, TableColumn, SortState } from '@shared/components/ui-table/ui-table';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { StatusBadge } from '@shared/components/status-badge/status-badge';
import { ShipmentService } from '@features/shipment/shipment.service';
import { HubOperationsService } from './hub-operations.service';
import { HUB_EXCEPTION_TYPES, HubException } from './hub-operations.model';
import { formProblems, notFoundOr } from '@shared/utils/error-reason.util';

const TYPE_OPTIONS: SelectOption[] = HUB_EXCEPTION_TYPES.map((t) => ({ value: t, label: t.replace('_', ' ') }));

/**
 * Exceptions — Missing / Damaged / Short / Wrong Destination / Misrouted / On Hold.
 * Raising one never marks the shipment delivered or changes its status; it is its own
 * incident record (`ShipmentException`), resolved explicitly by a human. See
 * `HubOperationsService.raiseException`/`resolveException`.
 */
@Component({
  selector: 'app-hub-exceptions',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, DatePipe, UiTable, UiPagination, UiCard, UiButton, UiInput, UiSelect, StatusBadge],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Exceptions</h1><p class="text-caption">{{ page().totalElements }} exception(s) at {{ acting.canAct() ? 'the hub' : 'your hub' }}.</p></div>
        <div class="head-actions">
          <app-act-as-branch />
          <app-button variant="stroked" icon="refresh" (pressed)="load()">Refresh</app-button>
        </div>
      </header>

      <app-card title="Raise Exception">
        <form class="row" [formGroup]="raiseForm" (ngSubmit)="raise()">
          <app-input [control]="c('trackingNumber')" label="Shipment No." placeholder="Scan or type…" />
          <app-select [control]="c('exceptionType')" label="Type" [options]="typeOptions" placeholder="Select type…" />
          <app-input [control]="c('remarks')" label="Remarks" placeholder="Optional" />
          <app-button type="submit" icon="report_problem" [loading]="raising()">Raise</app-button>
        </form>
      </app-card>

      <app-table [columns]="columns" [rows]="page().content" [loading]="loading()" [sort]="sort()"
                 [startIndex]="page().page * page().size"
                 [emptyTitle]="myBranchId ? 'No exceptions' : 'No hub selected'"
                 [emptyHint]="myBranchId ? 'Nothing raised at this hub.' : acting.canAct() ? 'Pick a branch or hub above.' : 'No hub assigned — ask an admin.'" (sortChange)="onSort($event)" idKey="id">
        <ng-template #row let-e>
          <td>{{ e.exceptionType.replace('_', ' ') }}</td>
          <td class="mono">{{ e.shipmentNumber || '—' }}</td>
          <td><app-status-badge [value]="e.status" /></td>
          <td>{{ e.remarks || '—' }}</td>
          <td>{{ e.raisedAt | date: 'dd MMM, HH:mm' }}</td>
          <td>
            @if (e.status === 'OPEN') {
              <app-button variant="stroked" [loading]="resolvingId() === e.id" (pressed)="resolve(e)">Resolve</app-button>
            } @else {
              <span class="text-caption">{{ e.resolutionRemarks || 'Resolved' }}</span>
            }
          </td>
        </ng-template>
      </app-table>
      <app-pagination [page]="page()" (pageChange)="onPage($event)" />
    </div>
  `,
  styles: [`
    .page__head { display:flex; justify-content:space-between; align-items:flex-start; gap:12px; flex-wrap:wrap; }
    .head-actions { display:flex; align-items:flex-end; gap:8px; flex-wrap:wrap; }
    .row { display:flex; gap:12px; align-items:flex-end; flex-wrap:wrap; }
    .row app-input, .row app-select { flex:1; min-width:180px; }
    .mono { font:600 16px var(--font-mono); white-space:nowrap; }
  `]
})
export class HubExceptions implements OnInit {
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  protected readonly acting = inject(ActingBranchService);
  private readonly fb = inject(FormBuilder);
  private readonly shipmentService = inject(ShipmentService);
  private readonly hubOperationsService = inject(HubOperationsService);

  /** The user's own branch, or the one a user without a branch picked to act as. */
  protected get myBranchId(): string | null { return this.acting.effectiveId(); }
  private loadSub?: Subscription;
  readonly loading = signal(true);
  readonly raising = signal(false);
  readonly resolvingId = signal<string | null>(null);
  readonly page = signal<Page<HubException>>(emptyPage());
  readonly sort = signal<SortState | null>(null);
  readonly typeOptions = TYPE_OPTIONS;

  private query: PageQuery = { page: 0, size: 20 };

  readonly raiseForm = this.fb.nonNullable.group({
    trackingNumber: ['', Validators.required],
    exceptionType: ['', Validators.required],
    remarks: ['']
  });

  readonly columns: TableColumn<HubException>[] = [
    { key: 'exceptionType', header: 'Type' },
    { key: 'shipmentNumber', header: 'Shipment No.' },
    { key: 'status', header: 'Status', width: '110px' },
    { key: 'remarks', header: 'Remarks' },
    { key: 'raisedAt', header: 'Raised', width: '140px' },
    { key: 'actions', header: '', width: '120px' }
  ];

  constructor() {
    effect(() => {
      this.acting.effectiveId();
      untracked(() => { this.query = { ...this.query, page: 0 }; this.load(); });
    });
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Exceptions' }]);
  }

  c(name: 'trackingNumber' | 'exceptionType' | 'remarks') {
    return this.raiseForm.controls[name];
  }

  load(): void {
    this.loadSub?.unsubscribe();
    if (!this.myBranchId) { this.page.set(emptyPage()); this.loading.set(false); return; }
    this.loading.set(true);
    this.loadSub = this.hubOperationsService.listExceptions({ ...this.query, hubBranchId: this.myBranchId }).subscribe({
      next: (p) => { this.page.set(p); this.loading.set(false); },
      error: () => this.loading.set(false)
    });
  }

  raise(): void {
    if (!this.myBranchId) {
      this.notify.error(this.acting.canAct() ? 'Pick a branch or hub at the top first.' : 'No hub is assigned to your login. Ask your company admin.');
      return;
    }
    if (this.raiseForm.invalid) { this.raiseForm.markAllAsTouched(); this.notify.error(formProblems(this.raiseForm)); return; }
    const { trackingNumber, exceptionType, remarks } = this.raiseForm.getRawValue();
    this.raising.set(true);
    this.shipmentService.getByTrackingNumber(trackingNumber).subscribe({
      next: (shipment) => {
        this.hubOperationsService.raiseException({
          shipmentId: shipment.id, hubBranchId: this.myBranchId!,
          exceptionType: exceptionType as HubException['exceptionType'], remarks: remarks || null
        }).subscribe({
          next: () => {
            this.raising.set(false);
            this.notify.success('Exception raised.');
            this.raiseForm.reset({ trackingNumber: '', exceptionType: '', remarks: '' });
            this.load();
          },
          error: (e) => { this.raising.set(false); this.notify.error(e.error?.message ?? 'Could not raise exception.'); }
        });
      },
      error: (err: unknown) => { this.raising.set(false); this.notify.error(notFoundOr('No such shipment number.', err)); }
    });
  }

  resolve(e: HubException): void {
    this.resolvingId.set(e.id);
    this.hubOperationsService.resolveException(e.id, { resolutionRemarks: 'Resolved' }).subscribe({
      next: () => { this.resolvingId.set(null); this.notify.success('Exception resolved.'); this.load(); },
      error: (err) => { this.resolvingId.set(null); this.notify.error(err.error?.message ?? 'Could not resolve.'); }
    });
  }

  onPage(i: number): void {
    this.query = { ...this.query, page: i };
    this.load();
  }

  onSort(s: SortState): void {
    this.sort.set(s);
    this.load();
  }
}
