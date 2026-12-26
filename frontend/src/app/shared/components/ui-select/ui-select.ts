import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, input, signal, viewChild } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatAutocompleteModule, MatAutocompleteSelectedEvent, MatAutocompleteTrigger } from '@angular/material/autocomplete';
import { MatSelectModule } from '@angular/material/select';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';

/** `hidden`: still used to show the label of a value already chosen, but not offered in the
 *  list (e.g. vendor branches in an ordinary branch picker). */
export interface SelectOption { value: string; label: string; hidden?: boolean;
  /** Secondary text shown muted under the label in the list (e.g. a branch's own user) and
   *  matched by search, but not shown in the box once picked. */
  hint?: string | null; }

/** Labelled field over a FormControl. Options are plain {value,label}. Single-select is a
 *  type-to-filter autocomplete (the control holds the option `value`, never the typed text:
 *  an unmatched entry snaps back to the current selection on blur); `multiple` stays a
 *  checkbox dropdown. */
@Component({
  selector: 'app-select',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, MatSelectModule, MatAutocompleteModule, MatInputModule, MatFormFieldModule],
  template: `
    <label class="sel">
      @if (label()) { <span class="sel__label">{{ label() }}</span> }
      <mat-form-field appearance="outline" class="sel__field" subscriptSizing="dynamic">
        @if (multiple()) {
          <mat-select [formControl]="control()" [placeholder]="placeholder()" [multiple]="true" panelClass="ui-opt-panel">
            @if (allowEmpty()) { <mat-option [value]="null">{{ emptyLabel() }}</mat-option> }
            @for (opt of offered(); track opt.value) {
              <mat-option [value]="opt.value" [title]="opt.hint ? opt.label + ' · ' + opt.hint : opt.label">
                <span class="ui-opt__main">{{ opt.label }}</span>
                @if (opt.hint) { <span class="ui-opt__hint">{{ opt.hint }}</span> }
              </mat-option>
            }
          </mat-select>
        } @else {
          <input #inputEl matInput autocomplete="off" [placeholder]="placeholder()" [matAutocomplete]="auto"
                 [disabled]="disabled()"
                 (focus)="onFocus()" (input)="onType($event)" (blur)="onBlur()" />
          <mat-autocomplete #auto="matAutocomplete" class="ui-opt-panel" (optionSelected)="onPick($event)" (closed)="onClosed()">
            @if (allowEmpty()) { <mat-option [value]="null">{{ emptyLabel() }}</mat-option> }
            @for (opt of filtered(); track opt.value) {
              <mat-option [value]="opt.value" [title]="opt.hint ? opt.label + ' · ' + opt.hint : opt.label">
                <span class="ui-opt__main">{{ opt.label }}</span>
                @if (opt.hint) { <span class="ui-opt__hint">{{ opt.hint }}</span> }
              </mat-option>
            }
            @if (filtered().length === 0) { <mat-option disabled>No match</mat-option> }
          </mat-autocomplete>
        }
      </mat-form-field>
    </label>
  `,
  styles: [`
    .sel { display:flex; flex-direction:column; gap:6px; }
    .sel__label { font:500 16px var(--font-sans); color:var(--content-fg); }
    .sel__field { width:100%; }
    // Material's outline appearance, restyled into a clay "well" to match app-input —
    // ::ng-deep since the outline/wrapper are Material internals, not this component's own DOM.
    .sel__field ::ng-deep .mdc-notched-outline > * { border-color:transparent !important; }
    .sel__field ::ng-deep .mat-mdc-text-field-wrapper {
      background:var(--surface-muted); border-radius:var(--r-field); box-shadow:var(--shadow-clay-inset);
    }
    .sel__field ::ng-deep .mat-mdc-form-field-flex { min-height:44px; align-items:center; }
    .sel__field.mat-focused ::ng-deep .mat-mdc-text-field-wrapper { box-shadow:var(--shadow-clay-inset), 0 0 0 3px var(--brand-100); }
  `]
})
export class UiSelect {
  readonly control = input.required<FormControl>();
  readonly options = input<SelectOption[]>([]);
  readonly label = input('');
  readonly placeholder = input('Select…');
  readonly multiple = input(false);
  readonly allowEmpty = input(false);
  readonly emptyLabel = input('All');

  private readonly inputEl = viewChild<ElementRef<HTMLInputElement>>('inputEl');
  private readonly trigger = viewChild(MatAutocompleteTrigger);
  private readonly query = signal('');
  protected readonly disabled = signal(false);
  /** Bumped on every control change so the displayed text re-syncs. */
  private readonly tick = signal(0);

  /** Options shown in the list: all but `hidden` ones, unless one is the current value. */
  protected readonly offered = computed(() => {
    this.tick();
    const v = this.control().value;
    const chosen = (x: string) => (Array.isArray(v) ? v.includes(x) : v === x);
    return this.options().filter((o) => !o.hidden || chosen(o.value));
  });

  protected readonly filtered = computed(() => {
    // Every typed word must appear somewhere, in any order; a trailing space changes nothing.
    const words = this.query().toLowerCase().split(/\s+/).filter(Boolean);
    const opts = this.offered();
    return words.length
      ? opts.filter((o) => { const text = `${o.label} ${o.hint ?? ''}`.toLowerCase(); return words.every((w) => text.includes(w)); })
      : opts;
  });

  private labelOf(value: unknown): string {
    return this.options().find((o) => o.value === value)?.label ?? '';
  }

  constructor() {
    effect((onCleanup) => {
      const ctrl = this.control();
      this.disabled.set(ctrl.disabled);
      const values = ctrl.valueChanges.subscribe(() => this.tick.update((n) => n + 1));
      // Not `statusChanges`: that stays silent when a form calls enable({ emitEvent: false }),
      // which left the field looking locked. There is no public unregister, hence the flag.
      let current = true;
      ctrl.registerOnDisabledChange((disabled) => { if (current) this.disabled.set(disabled); });
      onCleanup(() => { current = false; values.unsubscribe(); });
    });
    // Re-render the text from the control + options (options often arrive after the value).
    effect(() => {
      this.tick(); this.options();
      const el = this.inputEl()?.nativeElement;
      if (el && document.activeElement !== el) el.value = this.labelOf(this.control().value);
    });
  }

  protected onFocus(): void {
    this.query.set('');
    this.inputEl()?.nativeElement.select();
  }

  protected onType(e: Event): void {
    const text = (e.target as HTMLInputElement).value;
    this.query.set(text);
    // Clearing the text clears the value when the field allows "no selection".
    if (!text && this.allowEmpty() && this.control().value != null) {
      this.control().setValue(null);
      this.control().markAsDirty();
    }
  }

  protected onPick(e: MatAutocompleteSelectedEvent): void {
    const ctrl = this.control();
    ctrl.setValue(e.option.value);
    ctrl.markAsDirty();
    const el = this.inputEl()?.nativeElement;
    if (!el) return;
    el.value = this.labelOf(e.option.value);
    // Show the chosen name from its start, not highlighted: the box refocuses after a pick,
    // which selected the whole text and scrolled long names to their end.
    setTimeout(() => { el.setSelectionRange(0, 0); el.scrollLeft = 0; });
  }

  /** Pressing an option takes focus off the box before its click arrives. Resetting the search
   *  here would put the full list back under the pointer, and the click would land on another
   *  row or none, so while the list is open the reset waits for it to close. */
  protected onBlur(): void {
    this.control().markAsTouched();
    if (!this.trigger()?.panelOpen) this.restoreText();
  }

  /** The panel can close while the box still has focus (e.g. Escape): keep the typed text
   *  then, so it can be corrected; leaving the box restores it (onBlur). */
  protected onClosed(): void {
    if (document.activeElement !== this.inputEl()?.nativeElement) this.restoreText();
  }

  /** Shows the chosen option's label again and ends the search. */
  protected restoreText(): void {
    const el = this.inputEl()?.nativeElement;
    if (el) el.value = this.labelOf(this.control().value);
    this.query.set('');
  }
}
