import { ChangeDetectionStrategy, Component, computed, effect, inject, input, model, signal, untracked } from '@angular/core';
import { FormControl } from '@angular/forms';
import { MasterDataService } from '@features/masters/master-data.service';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { branchLabel, isVendorBranch } from '@shared/utils/branch-label.util';

/**
 * Hub "Book on behalf of": a hub picks the branch a booking is for. That branch pays from its
 * wallet, is priced at its rates, gets its own shipment number and earns the commission; the parcel
 * stays at the hub. Shown only when the booking branch (`hubId`) is a hub. Empty = a normal hub booking.
 * Every active branch of the company is offered (CPs, offices, vendors, other hubs), not the hub itself.
 */
@Component({
  selector: 'app-book-on-behalf',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [UiAutocomplete],
  template: `
    @if (isHub()) {
      <div class="obo">
        <app-autocomplete [control]="control" label="Book on behalf of" [options]="options()" [wrap]="true"
                          placeholder="Search branch — empty = this hub" />
        @if (pickedName(); as name) {
          <p class="obo__note" role="note">Booked for {{ name }}: its wallet, rates and commission. Parcel stays at {{ hubName() }}.</p>
        }
      </div>
    }
  `,
  styles: [`
    .obo { display:flex; flex-direction:column; gap:4px; min-width:240px; }
    .obo__note { margin:0; font:500 13px var(--font-sans); color:var(--brand-700, #7a1f2b); }
  `]
})
export class BookOnBehalf {
  /** The booking branch: the hub booking on behalf (own branch, or the "Book as branch / hub" pick). */
  readonly hubId = input<string | null>(null);
  /** Locked (e.g. Bulk Booking after upload): shown, not changeable. */
  readonly locked = input(false);
  /** The picked branch id; null = none. */
  readonly branchId = model<string | null>(null);

  private readonly masters = inject(MasterDataService);
  private readonly directory = signal<{ id: string; branchName: string; branchCode: string; branchType?: string | null }[]>([]);

  readonly control = new FormControl<string | null>(null);

  protected readonly isHub = computed(() => {
    const id = this.hubId();
    return !!id && this.directory().some((b) => b.id === id && b.branchType === 'HUB');
  });
  protected readonly hubName = computed(() => this.directory().find((b) => b.id === this.hubId())?.branchName ?? 'the hub');
  protected readonly options = computed<SelectOption[]>(() => this.directory()
    .filter((b) => b.id !== this.hubId())
    .map((b) => ({ value: b.id, label: `${branchLabel(b)}${typeSuffix(b)}` }))
    .sort((a, b) => a.label.localeCompare(b.label)));
  protected readonly pickedName = computed(() => {
    const id = this.branchId();
    return id ? this.directory().find((b) => b.id === id)?.branchName ?? null : null;
  });

  constructor() {
    this.masters.branchDirectory().subscribe((list) => this.directory.set(list));
    // While typing, the control holds the typed text — only a picked option (or clearing) counts.
    this.control.valueChanges.subscribe((id) => {
      if (!id) this.branchId.set(null);
      else if (this.options().some((o) => o.value === id)) this.branchId.set(id);
    });
    // Kept in step when the screen sets or clears it (a reset, a new upload).
    effect(() => {
      const id = this.branchId();
      untracked(() => { if (this.control.value !== id) this.control.setValue(id, { emitEvent: false }); });
    });
    effect(() => {
      if (this.locked()) this.control.disable({ emitEvent: false }); else this.control.enable({ emitEvent: false });
    });
    // A different booking branch (or not a hub any more): the pick no longer applies.
    effect(() => {
      const hub = this.hubId();
      const isHub = this.isHub();
      const loaded = this.directory().length > 0;
      untracked(() => {
        const id = this.branchId();
        if (id && loaded && (!isHub || id === hub)) this.branchId.set(null);
      });
    });
  }
}

function typeSuffix(b: { branchType?: string | null }): string {
  if (b.branchType === 'HUB') return ' — HUB';
  if (isVendorBranch(b)) return ' — Vendor';
  return '';
}
