import { ChangeDetectionStrategy, Component, ElementRef, computed, effect, input, signal, viewChild } from '@angular/core';
import { FormControl } from '@angular/forms';
import { MatAutocompleteModule, MatAutocompleteSelectedEvent, MatAutocompleteTrigger } from '@angular/material/autocomplete';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { SelectOption } from '../ui-select/ui-select';

const MAX_VISIBLE_OPTIONS = 10;

/** Labelled type-to-filter combobox over a FormControl — same {value,label} options shape
 *  as `UiSelect`, for fields with a long enough option list that scrolling a dropdown is
 *  slower than typing a few letters (e.g. Package Type in the item grid). The control's
 *  value is the option `value` (a string), never the typed text: an unmatched entry snaps back
 *  to the current choice when the box is left. Shows at most 10 matches. */
@Component({
  selector: 'app-autocomplete',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatAutocompleteModule, MatFormFieldModule, MatInputModule],
  template: `
    <label class="ac">
      @if (label()) { <span class="ac__label">{{ label() }}</span> }
      <mat-form-field appearance="outline" class="ac__field" subscriptSizing="dynamic">
        <input #inputEl matInput autocomplete="off" [placeholder]="placeholder()" [matAutocomplete]="auto" [disabled]="disabled()"
               (focus)="onFocus()" (input)="onType($event)" (blur)="onBlur()" />
        <mat-autocomplete #auto="matAutocomplete" [class]="wrap() ? 'ui-opt-panel ui-opt-panel--wrap' : 'ui-opt-panel'" [panelWidth]="panelW()" (optionSelected)="onPick($event)" (closed)="onClosed()">
          @for (opt of filtered(); track opt.value) {
            <mat-option [value]="opt.value" [title]="opt.hint ? opt.label + ' · ' + opt.hint : opt.label">
              <span class="ui-opt__main">{{ opt.label }}</span>
              @if (opt.hint) { <span class="ui-opt__hint">{{ opt.hint }}</span> }
            </mat-option>
          }
        </mat-autocomplete>
      </mat-form-field>
    </label>
  `,
  styles: [`
    .ac { display:flex; flex-direction:column; gap:6px; }
    .ac__label { font:500 16px var(--font-sans); color:var(--content-fg); }
    .ac__field { width:100%; }
    .ac__field ::ng-deep .mdc-notched-outline > * { border-color:transparent !important; }
    .ac__field ::ng-deep .mat-mdc-text-field-wrapper {
      background:var(--surface-muted); border-radius:var(--r-field); box-shadow:var(--shadow-clay-inset);
    }
    .ac__field ::ng-deep .mat-mdc-form-field-flex { min-height:44px; align-items:center; }
    .ac__field.mat-focused ::ng-deep .mat-mdc-text-field-wrapper { box-shadow:var(--shadow-clay-inset), 0 0 0 3px var(--brand-100); }
  `]
})
export class UiAutocomplete {
  readonly control = input.required<FormControl>();
  readonly options = input<SelectOption[]>([]);
  readonly label = input('');
  readonly placeholder = input('Type to search…');
  /** Suggestion panel width (CSS, e.g. `480px`); empty = same width as the field. For narrow
   *  fields whose option labels are long. */
  readonly panelWidth = input('');
  /** Let long option labels wrap onto more lines instead of being cut with "…" — for lists
   *  whose entries share a long prefix (e.g. many branches of one company), where the end of
   *  the label (the code) is what tells them apart. */
  readonly wrap = input(false);

  /** Empty keeps Material's default (panel as wide as the field). */
  protected readonly panelW = computed(() => (this.panelWidth() || undefined) as unknown as string);

  protected readonly query = signal('');
  protected readonly disabled = signal(false);
  /** Bumped on every control change so the displayed text re-syncs. */
  private readonly tick = signal(0);

  protected readonly filtered = computed(() => {
    // Every typed word must appear somewhere, in any order: "welmade lock" finds
    // "WELMADE-LOCKWELL", and a trailing space changes nothing.
    const words = this.query().toLowerCase().split(/\s+/).filter(Boolean);
    this.tick();
    const v = this.control().value;
    // `hidden` options (e.g. vendor branches) are not offered, unless already the value.
    const opts = this.options().filter((o) => !o.hidden || o.value === v);
    const matches = words.length
      ? opts.filter((o) => { const text = `${o.label} ${o.hint ?? ''}`.toLowerCase(); return words.every((w) => text.includes(w)); })
      : opts;
    return matches.slice(0, MAX_VISIBLE_OPTIONS);
  });

  private readonly inputEl = viewChild<ElementRef<HTMLInputElement>>('inputEl');
  private readonly trigger = viewChild(MatAutocompleteTrigger);

  private labelOf(value: unknown): string {
    return this.options().find((o) => o.value === value)?.label ?? '';
  }

  /** The control only ever holds an option's value: typing searches, picking sets it. The text
   *  is re-rendered from the control and options, which often arrive after the value. */
  constructor() {
    effect((onCleanup) => {
      const ctrl = this.control();
      this.disabled.set(ctrl.disabled);
      const subs = [
        ctrl.valueChanges.subscribe(() => this.tick.update((n) => n + 1)),
        ctrl.statusChanges.subscribe(() => this.disabled.set(ctrl.disabled))
      ];
      onCleanup(() => subs.forEach((x) => x.unsubscribe()));
    });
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
    // Clearing the text clears the choice.
    if (!text && this.control().value != null && this.control().value !== '') {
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

  /** Pressing an option takes focus off the box before its click arrives, so while the list is
   *  open the text is reset when it closes instead. */
  protected onBlur(): void {
    this.control().markAsTouched();
    if (!this.trigger()?.panelOpen) this.restoreText();
  }

  /** The panel also closes by itself when the search matches nothing. While the box still has
   *  focus the typed text stays, so a typo can be fixed; leaving the box restores it (onBlur). */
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
