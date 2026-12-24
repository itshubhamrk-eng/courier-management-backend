import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { MatMenuModule } from '@angular/material/menu';
import { MatIconModule } from '@angular/material/icon';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { PermissionService } from '@core/auth/permission.service';
import { AppRole } from '@core/models/role.model';
import { D2dFreight } from '@core/models/district-to-district-freight.model';
import { Page, PageQuery, emptyPage } from '@core/models/page.model';
import { SortState, TableColumn, UiTable } from '@shared/components/ui-table/ui-table';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiSearch } from '@shared/components/ui-search/ui-search';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { StatusBadge } from '@shared/components/status-badge/status-badge';
import { MasterDataService } from '@features/masters/master-data.service';
import { D2dFreightImportDialog } from './components/d2d-freight-import-dialog';
import { D2dFreightService } from './d2d-freight.service';

const WRITERS = [AppRole.COMPANY_ADMIN];

/**
 * District to District Freight directory. District names arrive resolved on each row. A
 * company admin opens a row to edit it, deletes and imports; a branch manager only reads.
 * The State filters narrow the District ones; a To State with no To District picked lists
 * that state's State-level rates.
 */
@Component({
  selector: 'app-d2d-freight-list',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, DecimalPipe, MatMenuModule, MatIconModule,
    UiTable, UiPagination, UiButton, UiSearch, UiSelect, StatusBadge],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">District to District Freight</h1><p class="text-caption">Rate setup by From District + To District (or State) + weight slab — {{ page().totalElements }} in all.</p></div>
        @if (canWrite()) {
          <div class="page__actions">
            <app-button variant="stroked" icon="upload_file" (pressed)="openImport()">Import Excel</app-button>
            <app-button icon="add" (pressed)="create()">New Rate</app-button>
          </div>
        }
      </header>

      <div class="filters">
        <app-select [control]="fromStateFilter" label="From State" [options]="stateOptions()" [allowEmpty]="true" placeholder="All states" />
        <app-select [control]="fromDistrictFilter" label="From District" [options]="fromDistrictOptions()" [allowEmpty]="true" placeholder="All districts" />
        <app-select [control]="toStateFilter" label="To State" [options]="stateOptions()" [allowEmpty]="true" placeholder="All states" />
        <app-select [control]="toDistrictFilter" label="To District" [options]="toDistrictOptions()" [allowEmpty]="true" placeholder="All districts" />
        <app-select [control]="statusFilter" label="Status" [options]="statusOptions" [allowEmpty]="true" placeholder="All statuses" />
        <app-search label="Search" placeholder="District or state name" (changed)="onSearch($event)" />
      </div>

      <app-table [columns]="columns()" [rows]="page().content" [loading]="loading()" [sort]="sort()" [dense]="true"
                 [startIndex]="page().page * page().size" [rowLink]="canWrite()"
                 emptyTitle="No District to District Freight rates" emptyHint="No rate matches these filters."
                 (sortChange)="onSort($event)" (rowClick)="edit($event)">
        <ng-template #row let-r>
          <td><div class="cs">{{ r.fromDistrictName || '—' }}</div></td>
          <td>
            @if (r.level === 'STATE') {
              <div class="cs">{{ r.toStateName || '—' }} <span class="chip">State</span></div>
            } @else {
              <div class="cs">{{ r.toDistrictName || '—' }}</div>
            }
          </td>
          <td class="mono">{{ r.rate1To15 | number: '1.2-2' }}</td>
          <td class="mono">{{ r.rate16To50 | number: '1.2-2' }}</td>
          <td class="mono">{{ r.rate51To100 | number: '1.2-2' }}</td>
          <td class="mono">{{ r.rate101To1000 | number: '1.2-2' }}</td>
          <td class="mono">{{ r.rate1001To1500 | number: '1.2-2' }}</td>
          <td class="mono">{{ r.rate1501To2000 | number: '1.2-2' }}</td>
          <td class="mono">{{ r.odaApplicable ? (r.odaCharge | number: '1.2-2') : 'N/A' }}</td>
          <td><app-status-badge [value]="r.status" /></td>
          @if (canWrite()) {
            <td class="col-actions" (click)="$event.stopPropagation()">
              <button class="kebab" [matMenuTriggerFor]="menu" aria-label="Actions"><mat-icon>more_vert</mat-icon></button>
              <mat-menu #menu="matMenu">
                <button mat-menu-item (click)="edit(r)"><mat-icon>edit</mat-icon><span>Edit</span></button>
                <button mat-menu-item class="danger" (click)="remove(r)"><mat-icon>delete</mat-icon><span>Delete</span></button>
              </mat-menu>
            </td>
          }
        </ng-template>
      </app-table>

      <app-pagination [page]="page()" (pageChange)="onPage($event)" />
    </div>
  `,
  styles: [`
    .filters { display:grid; grid-template-columns:repeat(6,minmax(0,200px)); gap:12px; margin-bottom:14px; }
    @media (max-width:1100px){ .filters { grid-template-columns:repeat(3,minmax(0,1fr)); } }
    @media (max-width:760px){ .filters { grid-template-columns:1fr; } }
    .cs { font:600 17px var(--font-sans); }
    .mono { font:600 16px var(--font-mono, ui-monospace); color:var(--content-fg); }
    .col-actions { text-align:right; width:56px; }
    .kebab { border:0; background:transparent; cursor:pointer; color:var(--content-muted); display:inline-flex; padding:4px; border-radius:8px; }
    .kebab:hover { background:var(--surface-muted); }
    .danger { color:var(--danger); }
    .chip { font:600 13px var(--font-sans); padding:1px 8px; border-radius:999px; background:var(--brand-100); color:var(--brand-700, var(--content-fg)); margin-left:6px; }
  `]
})
export class D2dFreightList implements OnInit {
  private readonly service = inject(D2dFreightService);
  private readonly masters = inject(MasterDataService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly dialogService = inject(DialogService);
  private readonly perms = inject(PermissionService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);

  readonly loading = signal(true);
  readonly page = signal<Page<D2dFreight>>(emptyPage<D2dFreight>());
  readonly sort = signal<SortState | null>({ active: 'createdDate', direction: 'desc' });

  readonly stateOptions = signal<SelectOption[]>([]);
  readonly fromDistrictOptions = signal<SelectOption[]>([]);
  readonly toDistrictOptions = signal<SelectOption[]>([]);
  readonly statusOptions: SelectOption[] = [{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }];

  readonly fromStateFilter = new FormControl<string | null>(null);
  readonly fromDistrictFilter = new FormControl<string | null>(null);
  readonly toStateFilter = new FormControl<string | null>(null);
  readonly toDistrictFilter = new FormControl<string | null>(null);
  readonly statusFilter = new FormControl<string | null>(null);

  private query: PageQuery = { page: 0, size: 20, sort: 'createdDate,desc' };
  private q = '';

  readonly canWrite = computed(() => this.perms.canAccess({ roles: WRITERS }));
  readonly columns = computed<TableColumn<D2dFreight>[]>(() => [
    { key: 'from', header: 'From District' },
    { key: 'to', header: 'To' },
    { key: 'rate1To15', header: '1-15 KG' },
    { key: 'rate16To50', header: '16-50 KG' },
    { key: 'rate51To100', header: '51-100 KG' },
    { key: 'rate101To1000', header: '101-1000 KG' },
    { key: 'rate1001To1500', header: '1001-1500 KG' },
    { key: 'rate1501To2000', header: '1501-2000 KG' },
    { key: 'odaCharge', header: 'ODA' },
    { key: 'status', header: 'Status', sortable: true, width: '110px' },
    ...(this.canWrite() ? [{ key: 'actions', header: '', width: '56px', align: 'right' as const }] : [])
  ]);

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'District to District Freight' }]);
    this.masters.options('states').subscribe((o) => this.stateOptions.set(o));
    // Districts only load scoped to a State (too many to list in full).
    this.fromStateFilter.valueChanges.subscribe((stateId) => {
      this.scopeDistricts(stateId, this.fromDistrictFilter, this.fromDistrictOptions);
      this.reload();
    });
    this.toStateFilter.valueChanges.subscribe((stateId) => {
      this.scopeDistricts(stateId, this.toDistrictFilter, this.toDistrictOptions);
      this.reload();
    });
    this.fromDistrictFilter.valueChanges.subscribe(() => this.reload());
    this.toDistrictFilter.valueChanges.subscribe(() => this.reload());
    this.statusFilter.valueChanges.subscribe(() => this.reload());
    this.load();
  }

  private scopeDistricts(stateId: string | null, district: FormControl<string | null>,
                         options: { set: (o: SelectOption[]) => void }): void {
    district.setValue(null, { emitEvent: false });
    options.set([]);
    if (stateId) this.masters.masterOptionsScoped('districts', { stateId }).subscribe((o) => options.set(o));
  }

  private load(): void {
    this.loading.set(true);
    const toDistrictId = this.toDistrictFilter.value ?? undefined;
    this.service.list({
      ...this.query,
      fromDistrictId: this.fromDistrictFilter.value ?? undefined,
      toDistrictId,
      toStateId: toDistrictId ? undefined : this.toStateFilter.value ?? undefined,
      status: this.statusFilter.value ?? undefined,
      q: this.q || undefined
    }).subscribe({
      next: (p) => { this.page.set(p); this.loading.set(false); },
      error: () => this.loading.set(false)
    });
  }

  private reload(): void { this.query = { ...this.query, page: 0 }; this.load(); }
  onSearch(q: string): void { this.q = q; this.reload(); }
  onPage(i: number): void { this.query = { ...this.query, page: i }; this.load(); }
  onSort(s: SortState): void { this.sort.set(s); this.query = { ...this.query, sort: `${s.active},${s.direction}` }; this.reload(); }

  create(): void { this.router.navigate(['/district-to-district-freight/new']); }

  edit(row: D2dFreight): void {
    if (this.canWrite()) this.router.navigate(['/district-to-district-freight', row.id, 'edit']);
  }

  openImport(): void {
    this.dialog.open(D2dFreightImportDialog, { autoFocus: false, panelClass: 'app-dialog' })
      .afterClosed().subscribe((changed) => { if (changed) this.load(); });
  }

  remove(row: D2dFreight): void {
    const to = row.level === 'STATE' ? row.toStateName : row.toDistrictName;
    this.dialogService.confirm({
      title: 'Delete this rate?',
      message: `${row.fromDistrictName ?? 'This district'} → ${to ?? 'this destination'} will be removed.`,
      confirmLabel: 'Delete', danger: true
    }).subscribe((confirmed) => {
      if (!confirmed) return;
      this.service.remove(row.id).subscribe({
        next: () => { this.notify.success('Rate deleted.'); this.load(); },
        error: (e) => this.notify.error(e?.error?.message ?? 'Could not delete the rate.')
      });
    });
  }
}
