import { ChangeDetectionStrategy, Component, TemplateRef, booleanAttribute, contentChild, input, output } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { UiLoader } from '../ui-loader/ui-loader';
import { PackageIllustration } from '../illustrations/package-illustration';
import { TrackingIllustration } from '../illustrations/tracking-illustration';

export type TableEmptyIllustration = 'package' | 'tracking' | null;

export interface TableColumn<T = Record<string, unknown>> {
  key: string;
  header: string;
  sortable?: boolean;
  width?: string;
  align?: 'left' | 'right' | 'center';
  cell?: (row: T) => string;   // simple text projection; use the row template for rich cells
}

export interface SortState { active: string; direction: 'asc' | 'desc'; }

/**
 * Generic data table. Columns are declared; a `#row` template projects rich cells (badges,
 * actions) when a plain `cell()` is not enough. Emits sort changes; loading/empty are
 * first-class states so every list looks consistent.
 */
@Component({
  selector: 'app-table',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NgTemplateOutlet, MatIconModule, UiLoader, PackageIllustration, TrackingIllustration],
  template: `
    <div class="app-card tbl__wrap app-scroll">
      <table class="tbl" [class.tbl--dense]="dense()">
        <thead>
          <tr>
            <th class="tbl__sno" style="width:52px">#</th>
            @for (col of columns(); track col.key) {
              <th [style.width]="col.width" [style.text-align]="col.align || 'left'"
                  [class.tbl__th--sortable]="col.sortable" (click)="onSort(col)">
                @if (headTpl() && col.key === 'select') {
                  <ng-container [ngTemplateOutlet]="headTpl()!" />
                }
                <span class="tbl__th">{{ col.header }}
                  @if (col.sortable && sort()?.active === col.key) {
                    <mat-icon class="tbl__sort">{{ sort()!.direction === 'asc' ? 'arrow_upward' : 'arrow_downward' }}</mat-icon>
                  }
                </span>
              </th>
            }
          </tr>
        </thead>
        <tbody>
          @if (loading()) {
            <tr><td [attr.colspan]="columns().length + 1"><app-loader [minHeight]="200" caption="Loading…" /></td></tr>
          } @else if (rows().length === 0) {
            <tr><td [attr.colspan]="columns().length + 1">
              <div class="tbl__empty">
                @if (emptyIllustration() === 'package') {
                  <app-package-illustration [size]="72" />
                } @else if (emptyIllustration() === 'tracking') {
                  <app-tracking-illustration [size]="72" />
                } @else {
                  <mat-icon>inbox</mat-icon>
                }
                <p class="text-h3">{{ emptyTitle() }}</p>
                <p class="text-caption">{{ emptyHint() }}</p>
              </div>
            </td></tr>
          } @else {
            @for (row of rows(); track trackId(row); let i = $index) {
              <tr class="tbl__row" [class.tbl__row--link]="rowLink()" (click)="onRowClick(row, $event)">
                <td class="tbl__sno">{{ startIndex() + i + 1 }}</td>
                @if (rowTpl()) {
                  <ng-container [ngTemplateOutlet]="rowTpl()!" [ngTemplateOutletContext]="{ $implicit: row }" />
                } @else {
                  @for (col of columns(); track col.key) {
                    <td [style.text-align]="col.align || 'left'">{{ col.cell ? col.cell(row) : value(row, col.key) }}</td>
                  }
                }
              </tr>
            }
          }
        </tbody>
      </table>
    </div>
  `,
  styles: [`
    .tbl__wrap { overflow:auto; }
    .tbl { width:100%; border-collapse:collapse; font:400 17px var(--font-sans); }
    .tbl thead th { position:sticky; top:0; background:var(--th-bg); color:var(--th-fg);
      font:600 15px var(--font-sans); text-transform:uppercase; letter-spacing:.04em;
      padding:14px 16px; border-bottom:2px solid var(--brand-200); white-space:nowrap; }
    .tbl--dense thead th { padding-left:8px; padding-right:8px; }
    .tbl thead th:first-child { border-top-left-radius:var(--r-card); }
    .tbl thead th:last-child { border-top-right-radius:var(--r-card); }
    .tbl__th { display:inline-flex; align-items:center; gap:4px; }
    .tbl__th--sortable { cursor:pointer; user-select:none; }
    .tbl__sort { font-size:17px; width:14px; height:14px; }
    .tbl tbody td { padding:14px 16px; border-bottom:1px solid var(--surface-border); color:var(--content-fg); }
    .tbl__sno { color:var(--content-muted); text-align:right; }
    .tbl__row { transition:background .12s; cursor:default; }
    .tbl__row:hover { background:var(--surface-muted); }
    .tbl__empty { display:flex; flex-direction:column; align-items:center; gap:6px; padding:48px 0; color:var(--content-muted); }
    .tbl__empty mat-icon { font-size:43px; width:40px; height:40px; opacity:.5; }
  `]
})
export class UiTable<T = Record<string, unknown>> {
  readonly columns = input.required<TableColumn<T>[]>();
  readonly rows = input<T[]>([]);
  readonly loading = input(false);
  readonly sort = input<SortState | null>(null);
  readonly idKey = input('id');
  /** 0-based offset of the first row on this page — S.No continues across pages when a
   *  caller passes its own paginator's `page * size`; defaults to per-page 1, 2, 3…​ */
  readonly startIndex = input(0);
  /** Narrower side padding, for tables with many columns. Cell half is in styles.scss. */
  readonly dense = input(false);
  readonly emptyTitle = input('No records');
  readonly emptyHint = input('Nothing to show yet.');
  readonly emptyIllustration = input<TableEmptyIllustration>(null);
  readonly rowTpl = contentChild<TemplateRef<{ $implicit: T }>>('row');
  /** Optional `#head` template, rendered inside the header cell of the column keyed `select`
   *  (a select-all checkbox) — other columns are untouched. */
  readonly headTpl = contentChild<TemplateRef<unknown>>('head');

  readonly sortChange = output<SortState>();
  readonly rowClick = output<T>();
  /** With `rowLink`, only the first column (the record's code/number/name) opens the row,
   *  styled as a link; clicks anywhere else in the row do nothing, so reading, selecting or
   *  copying text in a row never navigates away. Without it the whole row emits `rowClick`. */
  readonly rowLink = input(false, { transform: booleanAttribute });

  onRowClick(row: T, e: MouseEvent): void {
    if (!this.rowLink()) { this.rowClick.emit(row); return; }
    const target = e.target as Element | null;
    if (target?.closest('a, button')) return;          // the cell's own link/button handles it
    const cell = target?.closest('td');
    if (cell && cell.parentElement === e.currentTarget && (cell as HTMLTableCellElement).cellIndex === 1) {
      this.rowClick.emit(row);
    }
  }

  value(row: T, key: string): unknown { return (row as Record<string, unknown>)[key]; }
  trackId(row: T): unknown { return (row as Record<string, unknown>)[this.idKey()]; }

  onSort(col: TableColumn<T>): void {
    if (!col.sortable) return;
    const cur = this.sort();
    const direction: 'asc' | 'desc' =
      cur?.active === col.key && cur.direction === 'asc' ? 'desc' : 'asc';
    this.sortChange.emit({ active: col.key, direction });
  }
}
