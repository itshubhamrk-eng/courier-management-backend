import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { MasterDataService } from '@features/masters/master-data.service';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { branchLabel } from '@shared/utils/branch-label.util';

/** Branch choice for a wallet page opened by someone with no branch of their own. Writes it to
 *  `?branchId=`, which is where every wallet page already reads it from. */
@Component({
  selector: 'app-wallet-branch-picker',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [UiCard, UiAutocomplete],
  template: `
    <app-card>
      <app-autocomplete [control]="control" label="Branch" [options]="options()" placeholder="Search branch to view its wallet…" />
    </app-card>
  `,
  styles: [`:host { display:block; margin-bottom:14px; }`]
})
export class WalletBranchPicker implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly masters = inject(MasterDataService);

  protected readonly options = signal<SelectOption[]>([]);
  readonly control = new FormControl<string | null>(null);

  constructor() {
    this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe((p) =>
      this.control.setValue(p.get('branchId'), { emitEvent: false }));
  }

  ngOnInit(): void {
    this.masters.branchDirectory().subscribe((list) => this.options.set(list
      .map((b) => ({ value: b.id, label: branchLabel(b) }))
      .sort((a, b) => a.label.localeCompare(b.label))));
    // The control holds typed text until an option is picked; only a real branch (or clearing) counts.
    this.control.valueChanges.subscribe((id) => {
      if (id && !this.options().some((o) => o.value === id)) return;
      this.router.navigate([], { relativeTo: this.route, queryParams: { branchId: id || null } });
    });
  }
}
