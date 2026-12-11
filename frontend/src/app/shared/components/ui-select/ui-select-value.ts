import { ChangeDetectionStrategy, Component, DestroyRef, effect, inject, input, output } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { SelectOption, UiSelect } from './ui-select';

/** `app-select` driven by a plain value instead of a FormControl — for one-off dropdowns
 *  (a filter, a per-row setting in a table) whose value lives in a signal or a row object.
 *  `valueChange` fires only on the user's pick, with '' for the empty choice. */
@Component({
  selector: 'app-select-value',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [UiSelect],
  template: `
    <app-select [control]="ctl" [options]="options()" [label]="label()" [placeholder]="placeholder()"
      [allowEmpty]="allowEmpty()" [emptyLabel]="emptyLabel()" [attr.aria-label]="ariaLabel() || null" />
  `,
  styles: [`:host { display:block; min-width:0; }`]
})
export class UiSelectValue {
  readonly value = input<string | null | undefined>(null);
  readonly options = input<SelectOption[]>([]);
  readonly label = input('');
  readonly placeholder = input('Select…');
  readonly allowEmpty = input(false);
  readonly emptyLabel = input('All');
  readonly disabled = input(false);
  readonly ariaLabel = input('');
  readonly valueChange = output<string>();

  protected readonly ctl = new FormControl<string | null>(null);

  constructor() {
    effect(() => {
      const v = this.value() ?? null;
      if (this.ctl.value !== v) this.ctl.setValue(v === '' ? null : v, { emitEvent: false });
    });
    // Status events on so app-select greys out; the value is unchanged, so no valueChange follows.
    effect(() => { if (this.disabled()) this.ctl.disable(); else this.ctl.enable(); });
    this.ctl.valueChanges.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe((v) => {
      if ((v ?? '') !== (this.value() ?? '')) this.valueChange.emit(v ?? '');
    });
  }
}
