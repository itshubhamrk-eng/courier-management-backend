import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { NotificationService } from '@core/services/notification.service';
import { Customer } from '@core/models/customer.model';
import { CustomerService } from '../customer.service';

export interface AddChildCustomersData {
  parentId: string;
  parentName: string;
  /** Ids already children of this parent: not offered again. */
  currentChildIds: string[];
}

/** Which business customers may be ticked as children of a parent: not the parent itself, not
 *  its current children, and not a customer that has children of its own (one level only). */
export function childCandidates(all: Customer[], data: AddChildCustomersData, parentIds: Set<string>): Customer[] {
  const current = new Set(data.currentChildIds);
  return all.filter((c) => c.id !== data.parentId && !current.has(c.id) && !parentIds.has(c.id));
}

/** "Add child customers": tick several business customers and save once. Customers that already
 *  have another parent are named in a confirm step before they are moved. Closes with true when
 *  anything was added. */
@Component({
  selector: 'app-add-child-customers-dialog',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatDialogModule, MatCheckboxModule, UiButton],
  template: `
    <div class="acd">
      <h2 class="text-h2">Add child customers to {{ data.parentName }}</h2>
      @if (!confirming()) {
        <input class="acd__search" type="search" placeholder="Search name or code…" [value]="query()"
               (input)="query.set($any($event.target).value)" />
        <div class="acd__list">
          @for (c of visible(); track c.id) {
            <mat-checkbox [checked]="picked().has(c.id)" (change)="toggle(c.id)">
              {{ c.displayName }} <span class="acd__code">({{ c.customerCode }})</span>
              @if (c.parentCustomerId) { <span class="acd__note">— under {{ c.parentCustomerName || 'another parent' }}</span> }
            </mat-checkbox>
          } @empty {
            <p class="acd__empty">{{ loading() ? 'Loading…' : 'No business customers match.' }}</p>
          }
        </div>
      } @else {
        <p>Move {{ moving().length }} customer(s) from their current parent?</p>
        <ul>@for (c of moving(); track c.id) { <li>{{ c.displayName }} — now under {{ c.parentCustomerName || 'another parent' }}</li> }</ul>
      }
      <div class="acd__bar">
        <span class="acd__count">{{ picked().size }} selected</span>
        <app-button variant="text" (pressed)="ref.close(false)">Cancel</app-button>
        <app-button [disabled]="!picked().size" [loading]="saving()" (pressed)="save()">
          {{ confirming() ? 'Move and add' : 'Add' }}
        </app-button>
      </div>
    </div>
  `,
  styles: [`
    .acd { display:flex; flex-direction:column; gap:14px; padding:24px; min-width:min(560px, 90vw); }
    .acd__search { padding:10px 12px; border-radius:var(--r-field); border:1px solid var(--surface-border); font:400 16px var(--font-sans); }
    .acd__list { display:flex; flex-direction:column; gap:4px; max-height:50vh; overflow:auto; }
    .acd__code, .acd__note { color:var(--content-muted); }
    .acd__empty { color:var(--content-muted); }
    .acd__bar { display:flex; align-items:center; justify-content:flex-end; gap:10px; }
    .acd__count { margin-right:auto; color:var(--content-muted); }
  `]
})
export class AddChildCustomersDialog {
  protected readonly data = inject<AddChildCustomersData>(MAT_DIALOG_DATA);
  protected readonly ref = inject(MatDialogRef<AddChildCustomersDialog, boolean>);
  private readonly service = inject(CustomerService);
  private readonly notify = inject(NotificationService);

  protected readonly loading = signal(true);
  protected readonly saving = signal(false);
  protected readonly confirming = signal(false);
  protected readonly query = signal('');
  protected readonly picked = signal(new Set<string>());
  private readonly candidates = signal<Customer[]>([]);

  protected readonly visible = computed(() => {
    const words = this.query().toLowerCase().split(/\s+/).filter(Boolean);
    return this.candidates().filter((c) => {
      const text = `${c.displayName} ${c.customerCode}`.toLowerCase();
      return words.every((w) => text.includes(w));
    });
  });
  protected readonly moving = computed(() =>
    this.candidates().filter((c) => this.picked().has(c.id) && c.parentCustomerId && c.parentCustomerId !== this.data.parentId));

  constructor() {
    this.service.parents().subscribe((parents) => {
      const parentIds = new Set(parents.map((p) => p.id));
      this.service.businessCustomers().subscribe({
        next: (all) => { this.candidates.set(childCandidates(all, this.data, parentIds)); this.loading.set(false); },
        error: () => this.loading.set(false)
      });
    });
  }

  protected toggle(id: string): void {
    const next = new Set(this.picked());
    if (next.has(id)) next.delete(id); else next.add(id);
    this.picked.set(next);
    this.confirming.set(false);
  }

  protected save(): void {
    if (this.moving().length && !this.confirming()) { this.confirming.set(true); return; }
    this.saving.set(true);
    this.service.addChildren(this.data.parentId, [...this.picked()]).subscribe({
      next: (added) => { this.notify.success(`${added.length} child customer(s) added.`); this.ref.close(true); },
      error: (e) => { this.saving.set(false); this.notify.error(e?.error?.message ?? 'Could not add the child customers.'); }
    });
  }
}
