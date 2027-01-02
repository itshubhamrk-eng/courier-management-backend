import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute } from '@angular/router';
import { Location } from '@angular/common';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { ActivityLogService } from '@core/services/activity-log.service';
import { NotificationService } from '@core/services/notification.service';
import { ActivityLog } from '@core/models/activity-log.model';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { downloadCsv } from '@shared/utils/csv-export.util';
import { ALL_ROWS } from '@core/models/page.model';
import { withReason } from '@shared/utils/error-reason.util';

interface Row {
  log: ActivityLog;
  changes: { field: string; from: string; to: string }[];
}

/**
 * Activity Timeline for one shipment, manifest or DRS — everything stored about it: who did
 * what, when, from which IP/device, and the old and new values of whatever changed (including
 * who tracked or opened a shipment). Oldest first. Exportable to CSV.
 * Route: /activity/:entityType/:entityId (entityType Shipment | Manifest | Drs; a DRS is
 * identified by its DRS number).
 */
@Component({
  selector: 'app-entity-activity',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, UiCard, UiLoader, UiButton],
  template: `
    <div class="page">
      <header class="page__head">
        <div>
          <h1 class="text-h1">{{ typeLabel }} Activity Timeline</h1>
          <p class="text-caption"><a href="javascript:void(0)" (click)="back()">← Back</a>
            · {{ label }} · {{ rows().length }} event(s)</p>
        </div>
        <div class="page__actions">
          <app-button variant="stroked" icon="download" [disabled]="!rows().length" (pressed)="exportCsv()">Export</app-button>
        </div>
      </header>

      @if (loading()) {
        <app-loader [minHeight]="240" caption="Loading…" />
      } @else if (!rows().length) {
        <app-card><p class="empty">No activity stored for this {{ typeLabel.toLowerCase() }} yet.</p></app-card>
      } @else {
        <app-card>
          <div class="tbl__wrap">
            <table class="tbl">
              <thead><tr><th>When</th><th>Who</th><th>Event</th><th>Details / changes</th><th>From</th></tr></thead>
              <tbody>
                @for (r of rows(); track r.log.id) {
                  <tr>
                    <td>{{ r.log.occurredAt | date: 'dd MMM y, h:mm:ss a' }}</td>
                    <td>{{ r.log.userFullName || r.log.username || 'Anonymous' }}
                      @if (!r.log.userId) { <span class="muted"> (not signed in)</span> }</td>
                    <td><span class="act">{{ pretty(r.log.action) }}</span></td>
                    <td class="wrap">
                      {{ r.log.description }}
                      @for (c of r.changes; track c.field) {
                        <div class="chg"><span class="muted">{{ c.field }}:</span> {{ c.from }} → <strong>{{ c.to }}</strong></div>
                      }
                    </td>
                    <td class="muted">{{ r.log.ipAddress }} · {{ r.log.device }} {{ r.log.browser }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        </app-card>
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; align-items:flex-start; justify-content:space-between; gap:16px; flex-wrap:wrap; margin-bottom:12px; }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
    .tbl__wrap { overflow-x:auto; }
    .tbl { width:100%; border-collapse:collapse; font:400 15px var(--font-sans); }
    .tbl th { text-align:left; padding:9px 12px; background:var(--surface-muted); color:var(--content-muted); font:600 13px var(--font-sans); text-transform:uppercase; letter-spacing:.03em; white-space:nowrap; }
    .tbl td { padding:9px 12px; border-top:1px solid var(--surface-border); vertical-align:top; white-space:nowrap; }
    .tbl td.wrap { white-space:normal; min-width:320px; }
    .muted { color:var(--content-muted); }
    .act { font:600 13px var(--font-sans); padding:2px 8px; border-radius:10px; background:var(--surface-muted); }
    .chg { margin-top:3px; font-size:14px; }
  `]
})
export class EntityActivity implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly service = inject(ActivityLogService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly location = inject(Location);

  protected readonly loading = signal(true);
  protected readonly rows = signal<Row[]>([]);
  protected typeLabel = '';
  protected label = '';
  private entityType = '';
  private entityId = '';

  ngOnInit(): void {
    const p = this.route.snapshot.params;
    this.entityType = p['entityType'];
    this.entityId = p['entityId'];
    this.typeLabel = this.entityType === 'Drs' ? 'DRS' : this.entityType;
    this.label = this.route.snapshot.queryParams['label'] ?? this.entityId;
    this.breadcrumb.set([{ label: 'Activity Timeline' }]);
    this.service.search({ entityType: this.entityType, entityId: this.entityId, page: 0, size: ALL_ROWS, sort: 'occurredAt,asc' }).subscribe({
      next: (page) => { this.rows.set(page.content.map((log) => ({ log, changes: this.changesOf(log) }))); this.loading.set(false); },
      error: (err: unknown) => { this.loading.set(false); this.notify.error(withReason('Could not load the activity.', err)); }
    });
  }

  back(): void { this.location.back(); }

  protected pretty(action: string): string {
    return action.split('_').join(' ').toLowerCase().replace(/^\w/, (c) => c.toUpperCase());
  }

  private parse(v?: string | null): Record<string, unknown> {
    if (!v) return {};
    try { const o = JSON.parse(v); return o && typeof o === 'object' ? o : {}; } catch { return {}; }
  }

  private show(v: unknown): string { return v === null || v === undefined || v === '' ? '—' : String(v); }

  private changesOf(log: ActivityLog): { field: string; from: string; to: string }[] {
    const oldV = this.parse(log.oldValue);
    const newV = this.parse(log.newValue);
    const keys = new Set([...Object.keys(oldV), ...Object.keys(newV)]);
    return [...keys].map((k) => ({ field: k, from: this.show(oldV[k]), to: this.show(newV[k]) }));
  }

  exportCsv(): void {
    const header = ['when', 'who', 'event', 'description', 'changes', 'ip', 'device', 'browser'];
    const lines = this.rows().map((r) => [
      r.log.occurredAt, r.log.userFullName || r.log.username || 'Anonymous', this.pretty(r.log.action), r.log.description ?? '',
      r.changes.map((c) => `${c.field}: ${c.from} -> ${c.to}`).join('; '),
      r.log.ipAddress ?? '', r.log.device ?? '', r.log.browser ?? ''
    ]);
    downloadCsv(`${this.entityType.toLowerCase()}-activity-${this.entityId}.csv`, header, lines);
    this.notify.info(`Exported ${lines.length} event(s).`);
  }
}
