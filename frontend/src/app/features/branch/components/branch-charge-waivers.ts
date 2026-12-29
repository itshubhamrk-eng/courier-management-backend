import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { catchError, forkJoin, map, of } from 'rxjs';
import { PermissionService } from '@core/auth/permission.service';
import { NotificationService } from '@core/services/notification.service';
import { Charge, ChargeWaiver } from '@core/models/charge.model';
import { ALL_ROWS } from '@core/models/page.model';
import { AppRole } from '@core/models/role.model';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { ChargeService } from '@features/charges/charge.service';
import { MasterDataService } from '@features/masters/master-data.service';

/** The charges left off bookings made at one branch; a company admin can change them. */
@Component({
  selector: 'app-branch-charge-waivers',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatCheckboxModule, UiButton, UiCard],
  template: `
    <app-card title="Charges not applied" subtitle="Charges left off bookings made at this branch.">
      @if (canEdit && waived() && charges() && !editing()) {
        <app-button card-actions variant="stroked" icon="edit" (pressed)="edit()">Edit</app-button>
      }

      @if (failed()) {
        <p class="note">Could not load the waived charges.</p>
      } @else if (editing()) {
        <div class="opts">
          @for (o of options(); track o.value) {
            <mat-checkbox [checked]="selected().has(o.value)" (change)="toggle(o.value, $event.checked)">{{ o.label }}</mat-checkbox>
          } @empty {
            <p class="note">No active charges.</p>
          }
        </div>
        <div class="bar">
          <app-button variant="stroked" [disabled]="saving()" (pressed)="editing.set(false)">Cancel</app-button>
          <app-button icon="save" [loading]="saving()" (pressed)="save()">Save</app-button>
        </div>
      } @else if (waived()) {
        @if (waived()!.length) {
          <ul class="list">
            @for (w of waived()!; track w.chargeId) { <li>{{ label(w.chargeId, w.chargeName) }}</li> }
          </ul>
        } @else {
          <p class="note">None — every charge applies.</p>
        }
      } @else {
        <p class="note">Loading…</p>
      }
    </app-card>
  `,
  styles: [`
    :host { display:block; }
    .list { margin:0; padding-left:20px; font:600 17px var(--font-sans); color:var(--content-fg); }
    .note { margin:0; font:400 16px var(--font-sans); color:var(--content-muted); }
    .opts { display:flex; flex-direction:column; gap:4px; }
    .bar { display:flex; justify-content:flex-end; gap:10px; margin-top:16px; }
  `]
})
export class BranchChargeWaivers implements OnInit {
  private readonly service = inject(ChargeService);
  private readonly masters = inject(MasterDataService);
  private readonly notify = inject(NotificationService);
  private readonly perms = inject(PermissionService);

  readonly branchId = input.required<string>();
  protected readonly canEdit = this.perms.canAccess({ roles: [AppRole.COMPANY_ADMIN] });

  protected readonly waived = signal<ChargeWaiver[] | null>(null);
  /** Every charge, active or not; null when the list could not be loaded. */
  protected readonly charges = signal<Charge[] | null>(null);
  private readonly serviceTypes = signal<SelectOption[]>([]);
  protected readonly failed = signal(false);
  protected readonly editing = signal(false);
  protected readonly saving = signal(false);
  protected readonly selected = signal<ReadonlySet<string>>(new Set());

  /** The active charges, plus any waived one that is not among them, so saving keeps it. */
  protected readonly options = computed<SelectOption[]>(() => {
    const active = (this.charges() ?? []).filter((c) => c.status === 'ACTIVE');
    const ids = new Set(active.map((c) => c.id));
    const rest = (this.waived() ?? []).filter((w) => !ids.has(w.chargeId));
    return [
      ...active.map((c) => ({ value: c.id, label: this.label(c.id, c.chargeName) })),
      ...rest.map((w) => ({ value: w.chargeId, label: this.label(w.chargeId, w.chargeName) }))
    ];
  });

  ngOnInit(): void {
    forkJoin({
      waived: this.service.waivers(this.branchId()),
      charges: this.service.list({ page: 0, size: ALL_ROWS, sort: 'chargeName,asc' })
        .pipe(map((p) => p.content), catchError(() => of(null))),
      serviceTypes: this.masters.options('service-types').pipe(catchError(() => of([])))
    }).subscribe({
      next: (l) => { this.charges.set(l.charges); this.serviceTypes.set(l.serviceTypes); this.waived.set(l.waived); },
      error: () => this.failed.set(true)
    });
  }

  /** A charge name is unique per service type only, so a shared name says which one it is. */
  protected label(chargeId: string, chargeName: string): string {
    const all = this.charges() ?? [];
    if (all.filter((c) => c.chargeName === chargeName).length < 2) return chargeName;
    const typeId = all.find((c) => c.id === chargeId)?.serviceTypeId;
    const type = this.serviceTypes().find((t) => t.value === typeId)?.label;
    return type ? `${chargeName} (${type})` : chargeName;
  }

  protected edit(): void {
    this.selected.set(new Set(this.waived()!.map((w) => w.chargeId)));
    this.editing.set(true);
  }

  protected toggle(chargeId: string, checked: boolean): void {
    this.selected.update((current) => {
      const next = new Set(current);
      if (checked) next.add(chargeId); else next.delete(chargeId);
      return next;
    });
  }

  protected save(): void {
    this.saving.set(true);
    this.service.saveWaivers(this.branchId(), [...this.selected()]).subscribe({
      next: (waived) => {
        this.saving.set(false);
        this.waived.set(waived);
        this.editing.set(false);
        this.notify.success('Charges not applied saved.');
      },
      error: (e) => {
        this.saving.set(false);
        this.notify.error(e?.error?.message ?? 'Could not save the charges.');
      }
    });
  }
}
