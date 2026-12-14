import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { ApiService } from '@core/services/api.service';
import { AuthService } from '@core/auth/auth.service';
import { API } from '@core/config/api-endpoints';
import { storage } from '@core/utils/storage.util';

/** One permission box that had no real effect before its module moved to permission ticks. */
export interface TickSwitchRow {
  userName: string | null;
  roleName: string | null;
  branchName: string | null;
  menuTitle: string;
  action: string;
  module: string;
  /** What the box said; the system did the opposite and still does. */
  wasTicked: boolean;
}

const DISMISSED_KEY = 'tickSwitchReport.dismissedCount';

/**
 * Company admins only: the boxes that were not applied when a module moved to permission
 * ticks. Access was kept as it really was, so each row is something to review by hand.
 * Hidden when there is nothing to show, and after Dismiss until the list grows or shrinks.
 */
@Component({
  selector: 'app-tick-switch-report-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule],
  template: `
    @if (visible()) {
      <section class="tsr" role="status">
        <header class="tsr__head">
          <mat-icon>info</mat-icon>
          <div class="tsr__title">
            <strong>Old ticks and unticks that were not applied</strong>
            <span>These boxes never had an effect. Access was kept exactly as it really worked. Change a box below or on the role to apply it.</span>
          </div>
          <button type="button" class="tsr__dismiss" (click)="dismiss()">Dismiss</button>
        </header>
        <div class="tsr__scroll">
          <table class="tsr__table">
            <thead><tr><th>User / role</th><th>Branch</th><th>Menu</th><th>Box</th><th>What happened</th></tr></thead>
            <tbody>
              @for (r of rows(); track $index) {
                <tr>
                  <td>{{ r.roleName ? 'Role: ' + r.roleName : r.userName }}</td>
                  <td>{{ r.branchName ?? '—' }}</td>
                  <td>{{ r.menuTitle }}</td>
                  <td>{{ label(r.action) }}</td>
                  <td>{{ r.wasTicked ? 'Was ticked, still not allowed' : 'Was unticked, still allowed' }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      </section>
    }
  `,
  styles: [`
    .tsr { border: 1px solid var(--color-warning, #d99a00); border-radius: 8px; background: var(--color-warning-bg, #fff8e6); margin-bottom: 16px; }
    .tsr__head { display: flex; gap: 12px; align-items: flex-start; padding: 12px 16px; }
    .tsr__title { flex: 1; display: flex; flex-direction: column; gap: 2px; font-size: 13px; }
    .tsr__dismiss { border: 0; background: none; cursor: pointer; font-weight: 600; color: inherit; text-decoration: underline; }
    .tsr__scroll { max-height: 240px; overflow: auto; border-top: 1px solid rgba(0, 0, 0, .08); }
    .tsr__table { width: 100%; border-collapse: collapse; font-size: 13px; }
    .tsr__table th, .tsr__table td { text-align: left; padding: 6px 16px; white-space: nowrap; }
    .tsr__table th { position: sticky; top: 0; background: var(--color-warning-bg, #fff8e6); font-weight: 600; }
  `]
})
export class TickSwitchReportPanel implements OnInit {
  private readonly api = inject(ApiService);
  private readonly auth = inject(AuthService);

  protected readonly rows = signal<TickSwitchRow[]>([]);
  private readonly dismissedCount = signal<number>(Number(storage.get(DISMISSED_KEY) ?? -1));
  protected readonly visible = computed(() => this.rows().length > 0 && this.rows().length !== this.dismissedCount());

  ngOnInit(): void {
    if (!this.auth.hasAnyRole(['COMPANY_ADMIN'])) return;
    this.api.get<TickSwitchRow[]>(API.tickSwitchReport).subscribe({
      next: (rows) => this.rows.set(rows ?? []),
      error: () => this.rows.set([])
    });
  }

  protected dismiss(): void {
    storage.set(DISMISSED_KEY, String(this.rows().length));
    this.dismissedCount.set(this.rows().length);
  }

  protected label(action: string): string {
    return action.charAt(0) + action.slice(1).toLowerCase();
  }
}
